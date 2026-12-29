package app.crimera.patches.newx.timeline

import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val BAR = "Lapp/morphe/extension/newx/timeline/CompactGlassBar;"
private const val MODIFIER = "Landroidx/compose/ui/Modifier;"

@Suppress("unused")
val compactGlassBottomBarPatch = patch(
    name = "Compact glass navigation bar",
    description = "Make the glass pill and its contents smaller.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(COMPATIBILITY_NEW_X)
    category("Experimental")
    dependsOn(newXExtensionPatch)
    newXToggle(
        id = "newx.experimental.compact_navigation_bar", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_compact_navigation_bar"),
        order = 67, defaultValue = false, rebootApp = true,
    )
    execute {
        // Scaling the one Modifier X gives the bar shrinks everything inside it, touch targets
        // included. No X class, size, field or register is named, so a redrawn bar still shrinks.
        val glassHost = requireExactlyOne("NewX glass bottom-bar renderer", Fingerprint(
            definingClass = "Lcom/x/ui/common/glass/", filters = listOf(string("GlassBottomBarPress")),
        ).scopedMatchAll()).originalMethod.definingClass
        fun MethodReference?.isGlassBar() = this != null && definingClass == glassHost && returnType == "V" &&
            parameterTypes.firstOrNull()?.toString() == "Lkotlin/jvm/functions/Function3;"
        val host = requireExactlyOne("NewX main bottom-bar presentation", Fingerprint(
            definingClass = "Lcom/x/main/", returnType = "V", custom = { method, _ ->
                method.implementation?.instructions?.any { it.getReference<MethodReference>().isGlassBar() } == true
            },
        ).scopedMatchAll()).method
        val site = requireExactlyOne("NewX glass bottom-bar call", host.instructions.let { code ->
            code.indices.filter { code[it].getReference<MethodReference>().isGlassBar() }
        })
        val call = host.instructions[site] as? Instruction3rc
            ?: throw PatchException("NewX glass bottom-bar call is not a range invoke")
        if ((call as Instruction).opcode != Opcode.INVOKE_STATIC_RANGE) {
            throw PatchException("NewX glass bottom-bar call is not static: ${(call as Instruction).opcode}")
        }
        val types = call.getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString)
        val index = requireExactlyOne("NewX glass bar Modifier argument", types.indices.filter { types[it] == MODIFIER })
        val modifier = call.startRegister + types.take(index).sumOf { if (it == "J" || it == "D") 2 else 1 as Int }

        // Modifier.scale(x, y): the draw helper with this shape that returns early at 1.0.
        val scales = mutableListOf<String>()
        classDefForEach { classDef ->
            if (classDef.type.startsWith("Landroidx/compose/ui/draw/")) classDef.methods.forEach {
                if (AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == MODIFIER &&
                    it.parameterTypes.map(CharSequence::toString) == listOf(MODIFIER, "F", "F")
                ) {
                    scales += "${it.definingClass}->${it.name}($MODIFIER" + "FF)$MODIFIER"
                }
            }
        }
        val scale = requireExactlyOne("Compose Modifier.scale", scales)

        mutableClassDefBy(BAR).methods.single { it.name == "scale" }.addInstructions(0, """
            check-cast p0, $MODIFIER
            invoke-static { p0, p1, p2 }, $scale
            move-result-object p0
            return-object p0
        """.trimIndent())
        host.addInstructions(site, """
            invoke-static/range { v$modifier .. v$modifier }, $BAR->compact(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v$modifier
            check-cast v$modifier, $MODIFIER
        """.trimIndent())
    }
}
