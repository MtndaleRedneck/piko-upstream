package app.crimera.patches.newx.timeline

import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.fieldReference
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.misc.navbar.customizeNewXNavBarPatch
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.hasResourceId
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val BRIDGE = "Lapp/morphe/extension/newx/misc/ClassicComposeBar;"
private const val OBJ = "Ljava/lang/Object;"
private const val SET = "Ljava/util/Set;"
private const val FN = "Lkotlin/jvm/functions/Function0;"
private const val STR = "Ljava/lang/String;"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val DATA = "Lcom/x/main/api/landing/l1;"
private const val NAV = "Lcom/x/navigation/cf;"
private const val MOD = "Landroidx/compose/ui/Modifier;"
private const val BAR = "Lcom/x/main/e0;"
private const val COMPACT_BAR = "Lcom/x/main/l;"
private const val FAB = "Lcom/google/firebase/b;"

@Suppress("unused")
val classicComposeBarPatch = patch(
    name = "Compose button on bottom bar",
    description = "Move the new-post button to the center of the bottom bar when there is room. Otherwise, X keeps its usual floating button behavior.",
    default = false,
) {
    unsupportedOnMount(default = false)
    compatibleWith(Compatibility(name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29))))
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    dependsOn(customizeNewXNavBarPatch, glassIndicatorPaintPatch)
    newXToggle(id = "newx.experimental.compose_in_nav_bar", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_classic_compose_bar"), order = 30, defaultValue = true, rebootApp = true)

    execute {
        val batch = DetachedNewXMethodBatch()
        installClassicComposeGlassHooks(batch)

        val outerFab = requireExactlyOne("NewX compose FAB lifecycle", Fingerprint(definingClass = FAB, name = "c",
            parameters = listOf("Lcom/x/composer/fab/o;", FN, MOD, COMPOSER, "I"), returnType = "V",
            filters = listOf(methodCall(definingClass = FAB, name = "d", returnType = "V"))).scopedMatchAll())
        val fabIndex = requireExactlyOne("NewX floating action renderer", outerFab.instructionMatches).index
        val fabRegs = outerFab.method.instructions[fabIndex].registersUsed
        if (fabRegs.size != 9) throw PatchException("NewX compose renderer shape moved")
        val fabOwner = outerFab.method.parameterRegister(0)
        batch.draft(outerFab.classDef, outerFab.method).insertHook(index = fabIndex, excludedRegisters = fabRegs + fabOwner, relocateBranchTargets = true) {
            val owner = scratchRegister(RegisterLimit.FOUR_BIT)
            move(owner, fabOwner, OBJ)
            invokeStatic(methodReference("$BRIDGE->bind($OBJ$FN${OBJ}Z)Z"), owner, fabRegs[1], fabRegs[7], fabRegs[0])
            moveResult(fabRegs[0], "Z")
        }

        // These two render loops consume an iterator separate from the app's navigation state.
        for ((type, name, composerRegister) in listOf(Triple(BAR, "b", 14), Triple(COMPACT_BAR, "invoke", 8))) {
            val rowLoop = requireExactlyOne("NewX bottom bar presentation loop $type->$name",
                Fingerprint(definingClass = type, name = name,
                    filters = listOf(methodCall(definingClass = "Ljava/util/LinkedHashMap;", name = "entrySet", returnType = SET))).scopedMatchAll())
            val draft = batch.draft(rowLoop.classDef, rowLoop.method)
            val entry = requireExactlyOne("NewX navigation entries", rowLoop.instructionMatches).index + 1
            val move = draft.instructions[entry] as? OneRegisterInstruction
            if (move == null || move.opcode != Opcode.MOVE_RESULT_OBJECT) throw PatchException("Navigation entries result moved")
            val result = move.registerA
            val carrier = if (type == BAR) rowLoop.method.parameterRegister(3) else rowLoop.method.parameterRegister(0) - 1
            val target = if (type == BAR) "entries" else "entriesForHolder"
            draft.insertHook(index = entry + 1, excludedRegisters = listOf(result, composerRegister, carrier), relocateBranchTargets = false) {
                val local = scratchRegister(RegisterLimit.FOUR_BIT)
                move(local, carrier, OBJ)
                invokeStatic(methodReference("$BRIDGE->$target($SET$OBJ$OBJ)$SET"), result, composerRegister, local)
                moveResult(result, SET)
                checkCast(result, SET)
            }
            if (type == COMPACT_BAR) {
                val glyph = requireExactlyOne("NewX compact bar icon state", draft.instructions.indices.filter { i ->
                    val ref = draft.instructions[i].getReference<MethodReference>()
                    ref?.definingClass == "Lcom/x/gifs/c0;" && ref.name == "<init>" &&
                        ref.parameterTypes.map(CharSequence::toString) == listOf("Z", OBJ, OBJ, "B")
                })
                val glyphRegs = draft.instructions[glyph].registersUsed
                if (glyphRegs.size != 5 || glyphRegs[1] != 11 || glyphRegs[2] != 9) throw PatchException("Compact icon registers moved")
                draft.insertHook(index = glyph, excludedRegisters = glyphRegs, relocateBranchTargets = true) {
                    invokeStatic(methodReference("$BRIDGE->selected(${OBJ}Z)Z"), glyphRegs[2], glyphRegs[1])
                    moveResult(glyphRegs[1], "Z")
                }
                val composeCall = requireExactlyOne("NewX compact bar action button", draft.instructions.indices.filter { i ->
                    val ref = draft.instructions[i].getReference<MethodReference>()
                    ref?.definingClass == "Landroidx/compose/material3/k8;" && ref.name == "b" && ref.returnType == "V"
                })
                val regs = draft.instructions[composeCall].registersUsed
                if (regs.size != 9 || regs[0] != 10 || regs[1] != 11) throw PatchException("Compact action button registers moved")
                draft.insertHook(index = composeCall, excludedRegisters = regs + 9, relocateBranchTargets = true) {
                    invokeStatic(methodReference("$BRIDGE->selected(${OBJ}Z)Z"), 9, regs[0])
                    moveResult(regs[0], "Z")
                    invokeStatic(methodReference("$BRIDGE->click($OBJ$FN)$FN"), 9, regs[1])
                    moveResult(regs[1], FN)
                    checkCast(regs[1], FN)
                }
            }
        }

        val itemMatch = requireExactlyOne("NewX regular navigation button", Fingerprint(definingClass = BAR, name = "e",
            parameters = listOf("Landroidx/compose/foundation/layout/r3;", "Z", NAV, DATA, FN, MOD, COMPOSER, "I"),
            returnType = "V").scopedMatchAll())
        val item = batch.draft(itemMatch.classDef, itemMatch.method)
        val selected = item.parameterRegister(1)
        val model = item.parameterRegister(3)
        val click = item.parameterRegister(4)
        item.insertHook(index = 0, excludedRegisters = listOf(selected, model, click), relocateBranchTargets = false) {
            val data = scratchRegister(RegisterLimit.FOUR_BIT)
            val current = scratchRegister(RegisterLimit.FOUR_BIT)
            move(data, model, OBJ)
            move(current, selected, "Z")
            invokeStatic(methodReference("$BRIDGE->selected(${OBJ}Z)Z"), data, current)
            moveResult(current, "Z")
            move(selected, current, "Z")
            move(current, click, FN)
            invokeStatic(methodReference("$BRIDGE->click($OBJ$FN)$FN"), data, current)
            moveResult(current, FN)
            checkCast(current, FN)
            move(click, current, FN)
        }

        val contentMatch = requireExactlyOne("NewX navigation icon and label", Fingerprint(definingClass = BAR, name = "f",
            parameters = listOf("Lcom/x/main/l0;", STR, COMPOSE_ICON_TYPE, DATA, "J", COMPOSER, "I"), returnType = "V").scopedMatchAll())
        val content = batch.draft(contentMatch.classDef, contentMatch.method)
        val text = content.parameterRegister(1)
        val icon = content.parameterRegister(2)
        val tabData = content.parameterRegister(3)
        val tint = content.parameterRegister(4)
        content.insertHook(index = 0, excludedRegisters = listOf(text, icon, tabData, tint, tint + 1), relocateBranchTargets = false) {
            val data = scratchRegister(RegisterLimit.FOUR_BIT)
            val current = scratchRegister(RegisterLimit.FOUR_BIT)
            val plus = scratchRegister(RegisterLimit.FOUR_BIT)
            move(data, tabData, OBJ)
            move(current, icon, OBJ)
            sget(plus, app.crimera.bytecode.fieldReference(CURRENT_COMPOSE_ICON))
            invokeStatic(methodReference("$BRIDGE->icon($OBJ$OBJ$OBJ)$OBJ"), data, current, plus)
            moveResult(current, COMPOSE_ICON_TYPE)
            checkCast(current, COMPOSE_ICON_TYPE)
            move(icon, current, COMPOSE_ICON_TYPE)
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/ClassicComposeIcon;->isTwoColorBarIcon($OBJ)Z"), current)
            moveResult(current, "Z")
            ifEqz(current, Target.Local("piko_plain_bar_icon"))
            // Use the same Color.Unspecified construction as X's Compose icon renderer: no tint/filter.
            constInt(current, 0)
            sget(plus, fieldReference("Landroidx/compose/ui/graphics/colorspace/c;->u:Landroidx/compose/ui/graphics/colorspace/p;"))
            invokeStatic(methodReference("Landroidx/compose/ui/graphics/n0;->a(FFFFLandroidx/compose/ui/graphics/colorspace/b;)J"), current, current, current, current, plus)
            moveResult(tint, "J")
            label("piko_plain_bar_icon")
            move(current, text, STR)
            invokeStatic(methodReference("$BRIDGE->title($OBJ$STR)$STR"), data, current)
            moveResult(current, STR)
            move(text, current, STR)
        }

        // All Compose-only hooks are proven before adding their assets or changing live methods.
        batch.commit {
            // Stock assets work without the optional palette. Only link themed vectors when the
            // donor owns every color that they reference, independent of enabled patch choices.
            val hasAccentRoles = listOf("light", "dark").all { theme ->
                listOf("primary", "on_primary").all { role ->
                    hasResourceId(ResourceType.COLOR, "m3_sys_color_dynamic_${theme}_$role")
                }
            }
            val variants = if (hasAccentRoles) listOf("", "_light", "_dark") else listOf("")
            val glyphs = listOf("plus", "quill")
            val shapes = listOf("bar", "glass", "compact")
            val files = shapes.flatMap { shape ->
                glyphs.flatMap { glyph -> variants.map { variant -> "piko_compose_${shape}_${glyph}$variant.xml" } }
            }
            copyResources("newx/compose", ResourceGroup("drawable", *files.toTypedArray()))
        }
    }
}
