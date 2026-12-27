package app.crimera.patches.newx.misc.dynamiccolor

import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.utils.Constants.EXTENSION_PACKAGE
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.resourceXmlOrNull
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.xml.XmlElement
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val LAUNCH_THEME = "Theme.X.SplashScreen"
private const val BRIDGE = "$EXTENSION_PACKAGE/theme/ThemedLaunchPreview;"
private const val NATIVE_MODE = "Lcom/x/android/theme/api/d;"
private const val FOREGROUND = "android:colorForeground"
private const val BACKGROUND = "windowSplashScreenBackground"
private const val REVEAL_CONTROLLER = "Lcom/x/android/main/launchreveal/d;"
private const val SPLASH_VIEW = "Landroid/window/SplashScreenView;"
// X renames these per build; the parameter shapes are stable.
private const val REVEAL_OWNER = "Lcom/x/launchreveal/o;->"
private const val REVEAL_DRAW = "(${SPLASH_VIEW}IILkotlin/jvm/functions/Function1;)V"
private const val REVEAL_DISMISS = "(${SPLASH_VIEW}Lkotlin/jvm/functions/Function0;)V"
private const val STOCK_APP_BACKGROUND_ID = 0x7f06001e

/** Private dependency of the existing scheduled theme patch, not a separate Manager choice. */
internal val themedLaunchPreviewPatch = patch {
    dependsOn(newXExtensionPatch)
    execute {
        val resume = requireExactlyOne("NewX MainActivity resume", Fingerprint(
            definingClass = "Lcom/x/android/main/MainActivity;", name = "onResume",
            returnType = "V", parameters = emptyList(),
        ).scopedMatchAll()).method
        val exit = requireExactlyOne("NewX MainActivity resume exit", resume.instructions.indices.filter { i ->
            resume.instructions[i].opcode == Opcode.RETURN_VOID
        })
        if (resume.instructions.firstOrNull()?.opcode != Opcode.INVOKE_SUPER) {
            throw PatchException("NewX MainActivity resume contract moved")
        }
        resume.insertHook(exit, relocateBranchTargets = true) {
            invokeStatic(methodReference("$BRIDGE->resume(Landroid/app/Activity;)V"), resume.p0Register)
        }

        val nativeInit = requireExactlyOne("native schedule initialization", Fingerprint(
            definingClass = "Lcom/x/android/theme/impl/a;", name = "<init>", returnType = "V",
            parameters = listOf("Landroid/content/Context;", "Lcom/x/common/api/q;"),
        ).scopedMatchAll()).method
        val initCode = nativeInit.instructions
        val convert = requireExactlyOne("native stored schedule conversion", initCode.indices.filter { i ->
            initCode[i].getReference<MethodReference>()?.toString() ==
                "Lcom/x/android/theme/api/c;->a(Ljava/lang/String;)$NATIVE_MODE"
        })
        val firstStateWrite = initCode.getOrNull(convert + 2) as? FiveRegisterInstruction
            ?: throw PatchException("X native stored schedule StateFlow call moved")
        if (initCode.getOrNull(convert + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT ||
            firstStateWrite.registerCount != 2 ||
            !firstStateWrite.getReference<MethodReference>().isFlowCall("setValue", "(Ljava/lang/Object;)V")
        ) throw PatchException("X native stored schedule StateFlow signature moved")
        val initialState = firstStateWrite.registerD
        nativeInit.insertHook(convert + 3, excludedRegisters = listOf(initialState), relocateBranchTargets = false) {
            invokeStatic(methodReference("$BRIDGE->nativeModeChanged(Ljava/lang/Object;)V"), initialState)
        }

        val schedule = requireExactlyOne("X native theme schedule setter", Fingerprint(
            definingClass = "Lcom/x/android/theme/impl/a;", name = "c", returnType = "V",
            parameters = listOf(NATIVE_MODE),
        ).scopedMatchAll()).method
        val setter = schedule.instructions
        val ret = requireExactlyOne("X native theme schedule commit exit", setter.indices.filter { i ->
            setter[i].opcode == Opcode.RETURN_VOID
        })
        if (setter.none { it.getReference<StringReference>()?.string == "dark_mode_state" } ||
            setter.getOrNull(ret - 1)?.getReference<MethodReference>()?.toString() != "Lcom/x/common/api/p;->apply()V" ||
            setter.getOrNull(ret - 4)?.getReference<MethodReference>()?.toString() != "$NATIVE_MODE->getPrefValue()Ljava/lang/String;"
        ) throw PatchException("X native theme schedule storage contract moved")
        val stateWrite = requireExactlyOne("X native schedule StateFlow update", (0 until ret - 4).filter { i ->
            setter[i].getReference<MethodReference>().isFlowCall("g", "(Ljava/lang/Object;Ljava/lang/Object;)Z")
        })
        // Schedule is now effective in the native flow. The enum is still in p1, before
        // the original preference conversion reuses its register for the string value.
        val state = schedule.p0Register + 1
        schedule.insertHook(stateWrite + 1, excludedRegisters = listOf(state), relocateBranchTargets = false) {
            invokeStatic(methodReference("$BRIDGE->nativeModeChanged(Ljava/lang/Object;)V"), state)
        }

        val restart = requireExactlyOne("NewX extension's shared settings restart", Fingerprint(
            definingClass = "Lapp/morphe/extension/shared/Utils;", name = "restartApp",
            returnType = "V", parameters = listOf("Landroid/content/Context;"),
        ).scopedMatchAll()).method
        val launch = requireExactlyOne("shared restart's final startActivity", restart.instructions.indices.filter { i ->
            restart.instructions[i].opcode == Opcode.INVOKE_VIRTUAL &&
                restart.instructions[i].getReference<MethodReference>()?.toString() ==
                "Landroid/content/Context;->startActivity(Landroid/content/Intent;)V"
        })
        val start = restart.instructions[launch] as? FiveRegisterInstruction
        if (start?.registerCount != 2 || start.registerC != restart.p0Register) {
            throw PatchException("Shared restart context or launch boundary moved")
        }
        restart.insertHook(launch, excludedRegisters = listOf(start.registerC, start.registerD), relocateBranchTargets = true) {
            invokeStatic(methodReference("$BRIDGE->beforeSettingsRestart(Landroid/content/Context;)V"), start.registerC)
        }

        matchNativeRevealToSplashFill()

        resourceXml("res/values/styles.xml").use { doc ->
            doc.resource(LAUNCH_THEME).item(FOREGROUND, "#FFFFFFFF")
        }
        resourceXml("res/drawable/\$splash_screen_icon_animated__0.xml").use { doc ->
            val path = doc.elementByAttribute("android:name", "x_logo_path")
            val fill = path.attribute("android:fillColor")?.uppercase()
            if (fill != "#FFFFFFFF" && fill != "#FFFFFF") throw PatchException("X splash vector fill moved")
            path.setAttribute("android:fillColor", "?android:attr/colorForeground")
        }
        val light = linkedMapOf("Light" to "#FFFFFFFF", "MaterialLight" to "@color/m3_sys_color_dynamic_light_surface")
        val dark = linkedMapOf("Black" to "#FF000000", "Dim" to "#FF15202B", "Charcoal" to "#FF171719",
            "MaterialDark" to "@color/m3_sys_color_dynamic_dark_surface")
        val dayValues = "res/values-v31/styles.xml"
        (resourceXmlOrNull(dayValues) ?: resourceXml(dayValues, copy = false)).use { doc ->
            light.forEach { (key, value) -> doc.root.style("PikoLaunch$key", value, false) }
            dark.forEach { (key, value) -> doc.root.style("PikoLaunch$key", value, true) }
            light.forEach { (day, value) ->
                dark.keys.forEach { night -> doc.root.style("PikoLaunchAuto$day$night", value, false) }
            }
        }
        val nightValues = "res/values-night-v31/styles.xml"
        (resourceXmlOrNull(nightValues) ?: resourceXml(nightValues, copy = false)).use { doc ->
            light.keys.forEach { day ->
                dark.forEach { (night, value) -> doc.root.style("PikoLaunchAuto$day$night", value, true) }
            }
        }
    }
}

private fun MethodReference?.isFlowCall(name: String, shape: String): Boolean =
    this != null && definingClass.startsWith("Lkotlinx/coroutines/flow/") && this.name == name &&
        toString().endsWith(shape)

/** The platform preview is already themed. Only pass its colors into X's custom exit renderer. */
private fun matchNativeRevealToSplashFill() {
    val callback = requireExactlyOne("NewX splash exit callback", Fingerprint(
        definingClass = REVEAL_CONTROLLER, name = "c", returnType = "V",
        parameters = listOf(REVEAL_CONTROLLER, SPLASH_VIEW),
    ).scopedMatchAll()).method
    val code = callback.instructions
    val reveal = requireExactlyOne("NewX custom splash reveal", code.indices.filter { i ->
        code[i].opcode == Opcode.INVOKE_STATIC && code[i].getReference<MethodReference>()?.toString().orEmpty()
            .let { it.startsWith(REVEAL_OWNER) && it.endsWith(REVEAL_DRAW) }
    })
    val dismiss = requireExactlyOne("NewX normal splash dismiss", code.indices.filter { i ->
        code[i].opcode == Opcode.INVOKE_STATIC && code[i].getReference<MethodReference>()?.toString().orEmpty()
            .let { it.startsWith(REVEAL_OWNER) && it.endsWith(REVEAL_DISMISS) }
    })
    val call = code[reveal] as? FiveRegisterInstruction
        ?: throw PatchException("NewX splash reveal registers moved")
    val view = call.registerC
    val bg = call.registerD
    val fg = call.registerE
    val resource = code.getOrNull(reveal - 6)
    val getColor = code.getOrNull(reveal - 5) as? FiveRegisterInstruction
    val bgResult = code.getOrNull(reveal - 4)
    val stockForeground = code.getOrNull(reveal - 1)
    if (call.registerCount != 4 || setOf(view, bg, fg, call.registerF).size != 4 ||
        resource?.opcode != Opcode.CONST || (resource as? NarrowLiteralInstruction)?.narrowLiteral != STOCK_APP_BACKGROUND_ID ||
        getColor?.opcode != Opcode.INVOKE_VIRTUAL || getColor.registerCount != 2 ||
        getColor.getReference<MethodReference>()?.toString() != "Landroid/content/Context;->getColor(I)I" ||
        (resource as? OneRegisterInstruction)?.registerA != getColor.registerD ||
        bgResult?.opcode != Opcode.MOVE_RESULT || (bgResult as? OneRegisterInstruction)?.registerA != bg ||
        stockForeground?.opcode != Opcode.CONST_4 ||
        (stockForeground as? NarrowLiteralInstruction)?.narrowLiteral != -1 ||
        (stockForeground as? OneRegisterInstruction)?.registerA != fg ||
        dismiss <= reveal || code.getOrNull(reveal + 1)?.opcode != Opcode.RETURN_VOID
    ) throw PatchException("NewX splash reveal colors or dismissal moved")

    callback.insertHook(reveal, excludedRegisters = listOf(view, bg, fg, call.registerF), relocateBranchTargets = true) {
        invokeStatic(methodReference("$BRIDGE->revealBackground(Landroid/view/View;I)I"), view, bg)
        moveResult(bg, "I")
        invokeStatic(methodReference("$BRIDGE->revealForeground(Landroid/view/View;I)I"), view, fg)
        moveResult(fg, "I")
    }
}

private fun XmlElement.style(name: String, background: String, dark: Boolean) {
    appendChild("style") {
        setAttribute("name", name)
        setAttribute("parent", "@style/$LAUNCH_THEME")
        item(BACKGROUND, background)
        item(FOREGROUND, if (dark) "#FFFFFFFF" else "#FF000000")
    }
}

private fun XmlElement.item(key: String, value: String) {
    val existing = children("item").firstOrNull { it.attribute("name") == key }
    if (existing != null) existing.text = value else appendChild("item") {
        setAttribute("name", key)
        text = value
    }
}
