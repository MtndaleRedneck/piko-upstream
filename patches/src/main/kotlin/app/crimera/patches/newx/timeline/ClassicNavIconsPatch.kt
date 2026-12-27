package app.crimera.patches.newx.timeline

import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val OBJ = "Ljava/lang/Object;"
private const val CHOICE = "Lcom/x/main/p0;"
private const val TAB = "Lcom/x/navigation/"
private const val DATA = "Lcom/x/main/api/landing/"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val HOST = "Lcom/x/main/e0;"
private const val ICON_BRIDGE = "Lapp/morphe/extension/newx/misc/ClassicNavIcons;"

private val classicNavGlyphAssets = patch {
    execute {
        val files = listOf("home", "explore", "grok", "notifications", "dm", "communities", "spaces")
            .flatMap { tab -> listOf("piko_nav_legacy_${tab}_line.xml", "piko_nav_legacy_${tab}_fill.xml") }
        copyResources("newx/old-nav", ResourceGroup("drawable", *files.toTypedArray()))
    }
}

@Suppress("unused")
val classicNavigationIconsPatch = patch(
    name = "Classic bottom bar icons",
    description = "Restore the OldX bottom bar icons.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29))))
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    dependsOn(newXExtensionPatch, classicNavGlyphAssets)
    newXToggle(id = "newx.experimental.classic_navigation_icons", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_classic_navigation_icons"), order = 50, defaultValue = true, rebootApp = true)
    execute {
        val renderer = requireExactlyOne("NewX bottom navigation glyph context", Fingerprint(definingClass = HOST, name = "r",
            parameters = listOf("Z", CHOICE, DATA, TAB, "Ljava/lang/String;", COMPOSER, "I", "I"), returnType = "V").scopedMatchAll()).method
        val code = renderer.instructions
        // The tab-to-icon mappers move between classes per build. Stock calls the filled one
        // first and the outline one second.
        val mappers = code.indices.filter { index ->
            val ref = code[index].getReference<MethodReference>()
            ref != null && ref.returnType == COMPOSE_ICON_TYPE && ref.parameterTypes.size == 1 &&
                ref.parameterTypes.single().startsWith(TAB)
        }
        if (mappers.size != 2 || mappers[1] - mappers[0] != 3) {
            throw PatchException("NewX bottom navigation native icon mappers moved: ${mappers.size}")
        }
        val outline = mappers[1]
        val join = outline + 3
        val tint = code.getOrNull(join) as? TwoRegisterInstruction
        if (code.getOrNull(outline + 2) !is OffsetInstruction || tint?.opcode != Opcode.SHL_INT_LIT8 || tint.registerA != 5) {
            throw PatchException("NewX bottom navigation glyph join moved")
        }
        val data = renderer.parameterRegister(2)
        // Hook before the drawer replacement override. Genuine user-configured replacements still win.
        renderer.insertHook(index = join, excludedRegisters = listOf(1, 2, 9, 15, data), relocateBranchTargets = true) {
            val item = scratchRegister(RegisterLimit.FOUR_BIT)
            move(item, data, OBJ)
            invokeStatic(methodReference("$ICON_BRIDGE->icon($OBJ${OBJ}Z$OBJ$OBJ)$OBJ"), 2, 15, 1, item, 9)
            moveResult(9, OBJ)
            checkCast(9, COMPOSE_ICON_TYPE)
        }
    }
}
