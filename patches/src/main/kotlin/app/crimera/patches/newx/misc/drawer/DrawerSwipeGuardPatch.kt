/*
 * Adapted from DrawerSwipeGuardPatch in richomeless/x-swipe-patch
 * (https://github.com/richomeless/x-swipe-patch), GPL-3.0.
 * Modified for Piko on 2026-12-27: covers both side menus and does not change which one X uses.
 */
package app.crimera.patches.newx.misc.drawer

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.crimera.bytecode.insertHook
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.Opcode
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.getReference
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach

private const val GUARD = "Lapp/morphe/extension/newx/navigation/DrawerSwipeGuard;"
private const val DRAWER_PACKAGE = "Lcom/x/ui/common/drawer/"
private const val GESTURES_PACKAGE = "Landroidx/compose/foundation/gestures/"
private const val CONTINUATION = "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"

@Suppress("unused")
val drawerSwipeGuardPatch = patch(
    name = "Ignore diagonal side menu swipes",
    description = "Only a nearly flat swipe or your profile picture opens the side menu.",
    default = true,
) {
    category("Experimental")
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(
        name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM, appIconColor = 0x000000,
        targets = COMPATIBILITY_NEW_X.targets.map { AppTarget(version = it.version, minSdk = 32) },
    ))
    newXToggle(
        id = "newx.navigation.block_diagonal_drawer_swipes", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_block_diagonal_drawer_swipes"), order = 12, defaultValue = true,
    )

    execute {
        fun match(label: String, type: String, method: String, returns: String, vararg parameters: String) =
            requireExactlyOne(label, Fingerprint(
                definingClass = type, name = method, returnType = returns, parameters = parameters.toList(),
            ).scopedMatchAll())

        val application = match("NewX application start", "Lcom/x/android/XApplication;", "onCreate", "V")

        // R8 renames the newer menu's state class and its methods, so resolve them by shape.
        fun Method.types() = parameterTypes.map(CharSequence::toString)
        fun Method.body() = implementation?.instructions?.toList().orEmpty()
        fun Method.isFling() = returnType == "Ljava/lang/Object;" && types().let {
            it.size == 3 && it[0] == "F" && it[1].startsWith(DRAWER_PACKAGE) && it[2] == CONTINUATION
        }
        val menus = mutableListOf<ClassDef>()
        classDefForEach { if (it.type.startsWith(DRAWER_PACKAGE) && it.methods.any { method -> method.isFling() }) menus += it }
        val menu = requireExactlyOne("newer side menu state", menus)
        val drags = menu.methods.filter { it.returnType == "V" && it.types() == listOf("F") }
        if (drags.size != 2) throw PatchException("Newer side menu drag methods changed")
        val settleMethod = requireExactlyOne("newer side menu settle", drags.filter { method ->
            method.body().any { it.getReference<FieldReference>()?.name == "Closed" }
        })
        val dragMethod = requireExactlyOne("newer side menu drag", drags.filter { it.name != settleMethod.name })
        // The drag writes the open progress through the float state's setter.
        val dragBody = dragMethod.body()
        val progressState = requireExactlyOne("newer side menu open progress", dragBody.mapNotNull { instruction ->
            val write = instruction.getReference<MethodReference>()?.takeIf {
                it.definingClass.startsWith("Landroidx/compose/runtime/") && it.returnType == "V" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf("F")
            } ?: return@mapNotNull null
            val register = instruction.registersUsed.first()
            dragBody.lastOrNull {
                it.opcode == Opcode.IGET_OBJECT && (it as TwoRegisterInstruction).registerA == register &&
                    it.getReference<FieldReference>()?.type == write.definingClass
            }?.getReference<FieldReference>()
        }.distinctBy { it.toString() })
        val progressRead = requireExactlyOne("newer side menu progress getter", dragBody.mapNotNull { instruction ->
            instruction.getReference<MethodReference>()?.takeIf {
                it.definingClass == progressState.type && it.returnType == "F" && it.parameterTypes.isEmpty()
            }
        }.distinctBy { it.toString() })
        val settle = match("newer side menu settle", menu.type, settleMethod.name, "V", "F")
        val drag = match("newer side menu drag", menu.type, dragMethod.name, "V", "F")
        val flingMethod = requireExactlyOne("newer side menu fling", menu.methods.filter { it.isFling() })
        val fling = match("newer side menu fling", menu.type, flingMethod.name, "Ljava/lang/Object;",
            *flingMethod.types().toTypedArray())
        // The classic menu drags Compose's anchored state. R8 renames it and its members too.
        val gestures = mutableListOf<ClassDef>()
        classDefForEach { if (it.type.startsWith(GESTURES_PACKAGE)) gestures += it }
        val anchored = requireExactlyOne("classic side menu state", gestures.filter { owner ->
            owner.methods.any { it.name == "<init>" && it.types() == listOf("Ljava/lang/Enum;", "Lkotlin/jvm/functions/Function1;") }
        })
        // newOffsetForDelta is the clamping (F)F; dispatchRawDelta, its sibling, calls it.
        val offsetForDelta = requireExactlyOne("classic side menu drag", anchored.methods.filter { method ->
            method.returnType == "F" && method.types() == listOf("F") && method.body().any {
                it.getReference<MethodReference>()?.toString() == "Lkotlin/ranges/RangesKt;->coerceIn(FFF)F"
            }
        })
        // The current value is the first state the initial value is stored into.
        val valueField = requireExactlyOne("classic side menu state constructor", anchored.methods.filter {
            it.name == "<init>" && it.types() == listOf("Ljava/lang/Object;")
        }).body().firstNotNullOfOrNull { instruction ->
            instruction.getReference<FieldReference>()?.takeIf {
                instruction.opcode == Opcode.IPUT_OBJECT && it.definingClass == anchored.type &&
                    it.type.startsWith("Landroidx/compose/runtime/")
            }
        } ?: throw PatchException("Classic side menu current value moved")
        fun Method.isRelease() = returnType == "Ljava/lang/Object;" && types() == listOf("F", CONTINUATION)
        val (node, nodeState) = requireExactlyOne("classic side menu node", gestures.flatMap { owner ->
            if (owner.methods.none { it.isRelease() }) emptyList()
            else owner.fields.filter { it.type == anchored.type }.map { owner to it }
        })
        val releaseMethod = requireExactlyOne("classic side menu release", node.methods.filter { it.isRelease() })
        val delta = match("classic side menu drag", anchored.type, offsetForDelta.name, "F", "F")
        val release = match("classic side menu release", node.type, releaseMethod.name, "Ljava/lang/Object;", "F", CONTINUATION)

        val batch = DetachedNewXMethodBatch()
        batch.draft(application.classDef, application.method).addInstructions(
            0, "invoke-static/range {p0 .. p0}, $GUARD->install(Landroid/app/Application;)V",
        )
        // The newer menu's open progress, 0 when closed.
        val progress = """
            iget-object v0, p0, $progressState
            invoke-virtual {v0}, $progressRead
            move-result v0
        """
        listOf(settle, drag).forEach {
            batch.draft(it.classDef, it.method).addInstructions(0, progress + """
                invoke-static {v0, p1}, $GUARD->filterUnderlay(FF)F
                move-result p1
            """)
        }
        batch.draft(fling.classDef, fling.method).addInstructions(0, progress + """
            invoke-static {v0, p1, p2}, $GUARD->filterUnderlayFling(FFLjava/lang/Object;)F
            move-result p1
        """)
        // The classic menu is a material drawer on the shared anchored-draggable state.
        val valueRead = """
            iget-object v0, v0, $valueField
            invoke-virtual {v0}, ${valueField.type}->getValue()Ljava/lang/Object;
            move-result-object v0
            invoke-static {v0, p1}, $GUARD->filterClassic(Ljava/lang/Object;F)F
            move-result p1
        """
        batch.draft(delta.classDef, delta.method).addInstructions(0, "move-object/from16 v0, p0\n" + valueRead)
        batch.draft(release.classDef, release.method).addInstructions(0, "iget-object v0, p0, $nodeState\n" + valueRead)
        batch.commit()
    }
}
