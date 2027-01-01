package app.crimera.patches.newx.timeline

import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.misc.inlineactions.controlFlowSuccessors
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val OBJ = "Ljava/lang/Object;"
private const val TAB = "Lcom/x/navigation/"
private const val DATA = "Lcom/x/main/api/landing/"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val HOST_PACKAGE = "Lcom/x/main/"
private const val ICONS_PACKAGE = "Lcom/x/icons/"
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
    compatibleWith(COMPATIBILITY_NEW_X)
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    dependsOn(newXExtensionPatch, classicNavGlyphAssets)
    newXToggle(id = "newx.experimental.classic_navigation_icons", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_classic_navigation_icons"), order = 50, defaultValue = true, rebootApp = true)
    execute {
        // The bar's item renderer is the one method that hands a tab to both native icon mappers.
        val renderers = mutableListOf<Pair<ClassDef, Method>>()
        classDefForEach { classDef ->
            if (!classDef.type.startsWith(HOST_PACKAGE)) return@classDefForEach
            classDef.methods.forEach { method ->
                if (method.parameterTypes.any { it.startsWith(DATA) } && method.mapperCalls().size == 2) {
                    renderers += classDef to method
                }
            }
        }
        val (owner, stock) = requireExactlyOne("NewX bottom navigation item renderer", renderers)
        val renderer = mutableClassDefBy(owner).methods.single { it.toString() == stock.toString() }
        val code = renderer.instructions
        val (filled, outline) = renderer.mapperCalls()
        // Stock branches to the outline mapper when the tab is not selected. Both results meet at
        // one move into the glyph register; the replacement goes right after that move.
        val selected = code.getOrNull(filled - 1)?.takeIf { it.opcode == Opcode.IF_EQZ } as? OneRegisterInstruction
        val edges = renderer.controlFlowSuccessors()
            ?: throw PatchException("Cannot decode NewX bottom navigation item flow")
        val merge = edges.getOrNull(outline + 2)?.singleOrNull()
        val move = merge?.let { code.getOrNull(it) } as? TwoRegisterInstruction
        val tab = code[filled].registersUsed.singleOrNull()
        val result = (code[filled + 1] as? OneRegisterInstruction)?.registerA
        if (selected == null || tab == null || merge == null || move == null ||
            edges.getOrNull(filled + 2)?.singleOrNull() != merge ||
            code[outline].registersUsed.singleOrNull() != tab ||
            (code[outline + 1] as? OneRegisterInstruction)?.registerA != result ||
            move.opcode !in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16) || move.registerB != result ||
            edges[merge] != listOf(merge + 1) || code.getOrNull(merge + 1)?.opcode !in setOf(Opcode.GOTO, Opcode.GOTO_16)
        ) {
            throw PatchException("NewX bottom navigation glyph join moved")
        }
        val types = renderer.parameterTypes.map(CharSequence::toString)
        val dataIndex = requireExactlyOne("NewX navigation item data parameter", types.indices.filter { types[it].startsWith(DATA) })
        // Builds with several bar styles pass one in; earlier builds only have the sliding bar.
        val styles = types.indices.filter { types[it].startsWith(HOST_PACKAGE) && !types[it].startsWith(DATA) }
        if (styles.size > 1) throw PatchException("NewX bottom navigation style parameter is ambiguous")
        val data = renderer.parameterRegister(dataIndex)
        val style = styles.singleOrNull()?.let { renderer.parameterRegister(it) }
        val glyph = move.registerA
        val glyphType = code[filled].getReference<MethodReference>()!!.returnType
        val on = selected.registerA
        // Hook before the drawer replacement override. Genuine user-configured replacements still win.
        renderer.insertHook(
            index = merge + 1,
            excludedRegisters = listOfNotNull(on, tab, glyph, data, style),
            relocateBranchTargets = true,
        ) {
            val item = scratchRegister(RegisterLimit.FOUR_BIT)
            val bar = scratchRegister(RegisterLimit.FOUR_BIT)
            move(item, data, OBJ)
            if (style == null) constString(bar, "SlidingBar") else move(bar, style, OBJ)
            invokeStatic(methodReference("$ICON_BRIDGE->icon($OBJ${OBJ}Z$OBJ$OBJ)$OBJ"), bar, tab, on, item, glyph)
            moveResult(glyph, OBJ)
            checkCast(glyph, glyphType)
        }
    }
}

private fun Method.mapperCalls(): List<Int> {
    val code = implementation?.instructions?.toList() ?: return emptyList()
    val calls = code.indices.filter { index ->
        val ref = code[index].getReference<MethodReference>()
        ref != null && ref.returnType.startsWith(ICONS_PACKAGE) && ref.parameterTypes.size == 1 &&
            ref.parameterTypes.single().startsWith(TAB)
    }
    // The filled mapper comes first and the outline one directly after its result and jump.
    return if (calls.size == 2 && calls[1] - calls[0] == 3 &&
        calls.map { code[it].getReference<MethodReference>()!!.returnType }.distinct().size == 1
    ) calls else emptyList()
}
