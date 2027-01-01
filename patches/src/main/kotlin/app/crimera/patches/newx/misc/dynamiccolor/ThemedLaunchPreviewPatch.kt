package app.crimera.patches.newx.misc.dynamiccolor

import app.crimera.patches.newx.misc.inlineactions.controlFlowSuccessors
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.utils.Constants.EXTENSION_PACKAGE
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.classDefForEach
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
private const val FOREGROUND = "android:colorForeground"
private const val BACKGROUND = "windowSplashScreenBackground"
private const val REVEAL_PACKAGE = "Lcom/x/android/main/launchreveal/"
private const val SPLASH_VIEW = "Landroid/window/SplashScreenView;"
// X renames these per build; the parameter shapes are stable.
private const val REVEAL_OWNER = "Lcom/x/launchreveal/"
private const val REVEAL_DRAW = "(${SPLASH_VIEW}IILkotlin/jvm/functions/Function1;)V"
private const val REVEAL_DISMISS = "(${SPLASH_VIEW}Lkotlin/jvm/functions/Function0;)V"

/** Private dependency of the existing scheduled theme patch, not a separate Manager choice. */
internal val themedLaunchPreviewPatch = patch {
    dependsOn(newXExtensionPatch)
    execute {
        // 12.50+ overrides onResume in MainActivity. Older builds only override onStart.
        val main = mutableClassDefBy("Lcom/x/android/main/MainActivity;")
        fun lifecycle(name: String) = main.methods.filter {
            it.name == name && it.returnType == "V" && it.parameterTypes.isEmpty() &&
                it.implementation != null
        }
        val onResume = lifecycle("onResume")
        val resume = requireExactlyOne("NewX MainActivity resume", onResume.ifEmpty { lifecycle("onStart") })
        if (resume.instructions.firstOrNull()?.opcode != Opcode.INVOKE_SUPER) {
            throw PatchException("NewX MainActivity resume contract moved")
        }
        // Only onResume keeps its single exit. onStart returns early, so hook right after super.
        val exit = if (onResume.isEmpty()) 1 else requireExactlyOne("NewX MainActivity resume exit",
            resume.instructions.indices.filter { i -> resume.instructions[i].opcode == Opcode.RETURN_VOID })
        resume.insertHook(exit, relocateBranchTargets = true) {
            invokeStatic(methodReference("$BRIDGE->resume(Landroid/app/Activity;)V"), resume.p0Register)
        }

        // X renames the schedule enum, its parser and the flow methods between builds. The
        // "dark_mode_state" preference key and the call shapes stay.
        val schedule = nativeScheduleSetter()
        val nativeMode = schedule.parameterTypes.single().toString()

        val nativeInit = requireExactlyOne("native schedule initialization", Fingerprint(
            definingClass = schedule.definingClass, name = "<init>", returnType = "V",
            custom = { method, _ -> method.parameterTypes.size == 2 &&
                method.parameterTypes.first().toString() == "Landroid/content/Context;" },
        ).scopedMatchAll()).method
        val initCode = nativeInit.instructions
        val convert = requireExactlyOne("native stored schedule conversion", initCode.indices.filter { i ->
            initCode[i].getReference<MethodReference>()?.let {
                it.returnType == nativeMode &&
                    it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
            } == true
        })
        val firstStateWrite = initCode.getOrNull(convert + 2) as? FiveRegisterInstruction
            ?: throw PatchException("X native stored schedule StateFlow call moved")
        if (initCode.getOrNull(convert + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT ||
            firstStateWrite.registerCount != 2 ||
            !firstStateWrite.getReference<MethodReference>().isFlowCall("(Ljava/lang/Object;)V") ||
            (initCode[convert + 1] as OneRegisterInstruction).registerA != firstStateWrite.registerD
        ) throw PatchException("X native stored schedule StateFlow signature moved")
        val initialState = firstStateWrite.registerD
        // That write must go to the very flow the setter updates, not to a neighbouring one.
        val scheduleField = requireExactlyOne("X native schedule flow field", schedule.instructions.mapNotNull {
            it.getReference<FieldReference>()?.takeIf { field ->
                field.definingClass == schedule.definingClass &&
                    field.type.startsWith("Lkotlinx/coroutines/flow/")
            }?.toString()
        }.distinct())
        val receiver = firstStateWrite.registerC
        val bound = (0 until convert + 2).lastOrNull { i ->
            initCode[i].getReference<FieldReference>()?.toString() == scheduleField &&
                (initCode[i] as? TwoRegisterInstruction)?.registerA == receiver
        } ?: throw PatchException("X initial schedule flow is not the stored schedule field")
        if ((initCode[bound] as TwoRegisterInstruction).registerB != nativeInit.p0Register) {
            throw PatchException("X initial schedule flow belongs to another instance")
        }
        if ((bound + 1 until convert + 2).any { i ->
                initCode[i].opcode.setsRegister() && (initCode[i] as? OneRegisterInstruction)?.registerA == receiver
            }) throw PatchException("X initial schedule flow register is reused")
        val initSuccessors = nativeInit.controlFlowSuccessors()
            ?: throw PatchException("X theme manager constructor cannot be decoded")
        // Nothing may jump between the field access, the conversion and the initial write.
        if ((bound + 1..convert + 2).any { target ->
                initSuccessors.indices.filter { target in initSuccessors[it] } != listOf(target - 1)
            } || initCode.count { it.opcode == Opcode.IPUT_OBJECT &&
                it.getReference<FieldReference>()?.toString() == scheduleField } != 1
        ) throw PatchException("X initial schedule flow can be bypassed or replaced")
        nativeInit.insertHook(convert + 3, excludedRegisters = listOf(initialState), relocateBranchTargets = false) {
            invokeStatic(methodReference("$BRIDGE->nativeModeChanged(Ljava/lang/Object;)V"), initialState)
        }

        val setter = schedule.instructions
        val ret = requireExactlyOne("X native theme schedule commit exit", setter.indices.filter { i ->
            setter[i].opcode == Opcode.RETURN_VOID
        })
        if (setter.getOrNull(ret - 1)?.getReference<MethodReference>()?.toString()?.endsWith("->apply()V") != true ||
            setter.getOrNull(ret - 4)?.getReference<MethodReference>()?.toString() != "$nativeMode->getPrefValue()Ljava/lang/String;"
        ) throw PatchException("X native theme schedule storage contract moved")
        val stateWrite = requireExactlyOne("X native schedule StateFlow update", (0 until ret - 4).filter { i ->
            setter[i].getReference<MethodReference>().isFlowCall("(Ljava/lang/Object;Ljava/lang/Object;)Z")
        })
        // The write is flow.compareAndSet(null, newMode) on the schedule field. In straight-line code
        // the last write to each argument register is what the call receives. A null expectation
        // cannot fail, and with no branches the preference write always follows.
        val successors = schedule.controlFlowSuccessors()
        if (successors == null || schedule.implementation!!.tryBlocks.isNotEmpty() ||
            (0 until setter.lastIndex).any { successors[it] != listOf(it + 1) }
        ) throw PatchException("X native theme schedule setter is no longer straight-line")
        fun lastWrite(register: Int) = (0 until stateWrite).lastOrNull { i ->
            val written = (setter[i] as? OneRegisterInstruction)?.registerA ?: return@lastOrNull false
            setter[i].opcode.setsRegister() &&
                (written == register || setter[i].opcode.setsWideRegister() && written + 1 == register)
        }
        val write = setter[stateWrite] as? FiveRegisterInstruction
        if (write?.registerCount != 3 ||
            lastWrite(write.registerC)?.let { i ->
                setter[i].opcode == Opcode.IGET_OBJECT &&
                    (setter[i] as TwoRegisterInstruction).registerB == schedule.p0Register &&
                    setter[i].getReference<FieldReference>()?.toString() == scheduleField
            } != true ||
            lastWrite(write.registerD)?.let { i -> (setter[i] as? NarrowLiteralInstruction)?.narrowLiteral == 0 } != true ||
            write.registerE != schedule.p0Register + 1 || lastWrite(write.registerE) != null ||
            setter[stateWrite + 1].opcode == Opcode.MOVE_RESULT
        ) throw PatchException("X native schedule StateFlow write does not publish the new mode")
        // The call must be the flow's own unconditional write: the value setter the constructor uses
        // (renamed on some builds) is that same method with a literal null expectation.
        val target = setter[stateWrite].getReference<MethodReference>()!!
        val initialWrite = firstStateWrite.getReference<MethodReference>()!!
        val own = mutableClassDefBy(target.definingClass).methods.filter {
            it.name == initialWrite.name && it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
        }.singleOrNull()?.takeIf { initialWrite.definingClass == target.definingClass }?.instructions?.toList()
        val delegate = own?.indices?.singleOrNull { i ->
            own[i].getReference<MethodReference>()?.toString() == target.toString()
        }
        val call = delegate?.let { own[it] as? FiveRegisterInstruction }
        if (own == null || call == null || (0 until delegate).lastOrNull { i ->
                (own[i] as? OneRegisterInstruction)?.registerA == call.registerD && own[i].opcode.setsRegister()
            }?.let { (own[it] as? NarrowLiteralInstruction)?.narrowLiteral == 0 } != true
        ) throw PatchException("X schedule StateFlow write is no longer the flow's unconditional setValue")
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

        // The color the splash theme itself names, looked up in this build's resource table, so the
        // reveal hook only accepts the load of that exact color.
        val splashColor = resourceXml("res/values/styles.xml").use { doc ->
            doc.resource(LAUNCH_THEME).children("item").toList()
                .singleOrNull { it.attribute("name") == BACKGROUND }?.text
        }?.takeIf { it.startsWith("@color/") }?.removePrefix("@color/")
            ?: throw PatchException("X splash theme background color moved")
        val splashColorId = resourceXml("res/values/public.xml").use { doc ->
            doc.elements("public").toList().singleOrNull {
                it.attribute("type") == "color" && it.attribute("name") == splashColor
            }?.attribute("id")
        }?.removePrefix("0x")?.toLongOrNull(16)?.toInt()
            ?: throw PatchException("X splash background color has no resource id: $splashColor")
        matchNativeRevealToSplashFill(splashColorId)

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

private fun MethodReference?.isFlowCall(shape: String): Boolean =
    this != null && definingClass.startsWith("Lkotlinx/coroutines/flow/") && toString().endsWith(shape)

/** The theme manager's setter that stores the dark mode schedule, found by its preference key. */
internal fun nativeScheduleSetter() = requireExactlyOne("X native theme schedule setter",
    Fingerprint(
        returnType = "V",
        filters = listOf(string("dark_mode_state")),
        custom = { method, _ -> method.parameterTypes.size == 1 },
    ).matchAllOrNull().orEmpty().map { it.method }.distinctBy { it.toString() })

/** The platform preview is already themed. Only pass its colors into X's custom exit renderer. */
private fun matchNativeRevealToSplashFill(splashBackground: Int) {
    // The controller class is renamed between builds. It is the one static launch-reveal method
    // that takes its own class and the platform splash view.
    val controllers = mutableListOf<Pair<String, String>>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith(REVEAL_PACKAGE)) classDef.methods.forEach {
            if (it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == listOf(classDef.type, SPLASH_VIEW)
            ) controllers += classDef.type to it.name
        }
    }
    val (controller, name) = requireExactlyOne("NewX splash exit callback", controllers)
    val callback = requireExactlyOne("NewX splash exit callback body",
        mutableClassDefBy(controller).methods.filter {
            it.name == name && it.parameterTypes.map(CharSequence::toString) == listOf(controller, SPLASH_VIEW)
        })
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
        resource?.opcode != Opcode.CONST ||
        (resource as? NarrowLiteralInstruction)?.narrowLiteral != splashBackground ||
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
