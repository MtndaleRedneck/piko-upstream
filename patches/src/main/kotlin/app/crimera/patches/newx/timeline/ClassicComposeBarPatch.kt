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
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.returnEarly
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val BRIDGE = "Lapp/morphe/extension/newx/misc/ClassicComposeBar;"
private const val OBJ = "Ljava/lang/Object;"
private const val SET = "Ljava/util/Set;"
private const val FN = "Lkotlin/jvm/functions/Function0;"
private const val STR = "Ljava/lang/String;"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val MOD = "Landroidx/compose/ui/Modifier;"

@Suppress("unused")
val classicComposeBarPatch = patch(
    name = "Compose button on bottom bar",
    description = "Move the new-post button to the center of the bottom bar when there is room. Otherwise, X keeps its usual floating button behavior.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29),
            AppTarget(version = "12.54.3-prod.01", minSdk = 29),
            AppTarget(version = "12.54.4-prod.01", minSdk = 29))))
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    dependsOn(customizeNewXNavBarPatch, glassIndicatorPaintPatch)
    newXToggle(id = "newx.experimental.compose_in_nav_bar", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_classic_compose_bar"), order = 30, defaultValue = true, rebootApp = true)

    execute {
        val batch = DetachedNewXMethodBatch()
        fun Method.types() = parameterTypes.map(CharSequence::toString)
        fun Method.body() = implementation?.instructions?.toList().orEmpty()
        // The bar's class and its methods are renamed on each build, so each is picked by its shape.
        val itemMatch = requireExactlyOne("NewX regular navigation button", Fingerprint(definingClass = "Lcom/x/main/",
            returnType = "V", custom = { method, _ -> method.parameterTypes.map(CharSequence::toString).let {
                AccessFlags.STATIC.isSet(method.accessFlags) && it.size == 8 &&
                    it[0].startsWith("Landroidx/compose/foundation/layout/") && it[1] == "Z" &&
                    it[2].startsWith("Lcom/x/navigation/") && it[3].startsWith("Lcom/x/main/api/landing/") &&
                    it.drop(4) == listOf(FN, MOD, COMPOSER, "I")
            } }).scopedMatchAll())
        val bar = itemMatch.originalMethod.definingClass
        val itemTypes = itemMatch.method.types()
        val nav = itemTypes[2]
        val data = itemTypes[3]
        installClassicComposeGlassHooks(batch, nav, data)

        fun MethodReference?.isFabRender() = this != null && returnType == "V" &&
            parameterTypes.map(CharSequence::toString).let { it.size == 9 && it[0] == "Z" && it[1] == FN && it[7] == COMPOSER }
        val fabs = mutableListOf<Pair<ClassDef, Method>>()
        val compactBars = mutableListOf<Pair<ClassDef, Method>>()
        fun MethodReference?.isEntrySet() =
            this?.definingClass == "Ljava/util/LinkedHashMap;" && name == "entrySet"
        fun MethodReference?.isActionButton() = this != null && returnType == "V" &&
            definingClass.startsWith("Landroidx/compose/material3/") &&
            parameterTypes.map(CharSequence::toString).let {
                it.size == 9 && it[0] == "Z" && it[1] == FN && it[3] == MOD && it[4] == "Z" && it[7] == COMPOSER
            }
        classDefForEach { classDef ->
            classDef.methods.forEach { method ->
                val types = method.types()
                if (types.size == 5 && types[0].startsWith("Lcom/x/composer/fab/") && types[1] == FN && types[2] == MOD &&
                    types[3] == COMPOSER && method.body().any { it.getReference<MethodReference>().isFabRender() }
                ) fabs += classDef to method
            }
        }
        // Start from the callers of entrySet in the patcher's index; few methods are among them.
        Fingerprint(filters = listOf(methodCall(definingClass = "Ljava/util/LinkedHashMap;", name = "entrySet")))
            .matchAllOrNull().orEmpty().forEach { match ->
                val method = match.originalMethod
                if (method.body().any { it.getReference<MethodReference>().isActionButton() } &&
                    method.body().any { it.getReference<MethodReference>().isEntrySet() }
                ) compactBars += match.originalClassDef to method
            }
        val (fabClass, fabMethod) = requireExactlyOne("NewX compose FAB lifecycle", fabs)
        val fabIndex = requireExactlyOne("NewX floating action renderer", fabMethod.body().indices.filter {
            fabMethod.body()[it].getReference<MethodReference>().isFabRender()
        })
        val fabDraft = batch.draft(mutableClassDefBy(fabClass), mutableMethodOf(fabClass, fabMethod))
        val fabRegs = fabDraft.instructions[fabIndex].registersUsed
        if (fabRegs.size != 9) throw PatchException("NewX compose renderer shape moved")
        val fabOwner = fabDraft.parameterRegister(0)
        fabDraft.insertHook(index = fabIndex, excludedRegisters = fabRegs + fabOwner, relocateBranchTargets = true) {
            val owner = scratchRegister(RegisterLimit.FOUR_BIT)
            move(owner, fabOwner, OBJ)
            invokeStatic(methodReference("$BRIDGE->bind($OBJ$FN${OBJ}Z)Z"), owner, fabRegs[1], fabRegs[7], fabRegs[0])
            moveResult(fabRegs[0], "Z")
        }

        val regularBar = requireExactlyOne("NewX bottom bar presentation loop",
            Fingerprint(definingClass = bar,
                filters = listOf(methodCall(definingClass = "Ljava/util/LinkedHashMap;", name = "entrySet", returnType = SET))).scopedMatchAll())
        val compactBar = requireExactlyOne("NewX compact bottom bar presentation loop", compactBars)

        // These two render loops consume an iterator separate from the app's navigation state.
        for ((compact, bar) in listOf(false to (regularBar.classDef to (regularBar.method as Method)), true to compactBar)) {
            val (classDef, method) = bar
            val draft = batch.draft(mutableClassDefBy(classDef), mutableMethodOf(classDef, method))
            val call = requireExactlyOne("NewX navigation entries", draft.instructions.indices.filter {
                draft.instructions[it].getReference<MethodReference>().isEntrySet()
            })
            val entry = call + 1
            val move = draft.instructions[entry] as? OneRegisterInstruction
            if (move == null || move.opcode != Opcode.MOVE_RESULT_OBJECT) throw PatchException("Navigation entries result moved")
            val result = move.registerA
            // The composer is the receiver of the last runtime call before the loop.
            val composerCall = (call - 1 downTo 0).firstOrNull {
                draft.instructions[it].getReference<MethodReference>()?.definingClass?.startsWith("Landroidx/compose/runtime/") == true &&
                    draft.instructions[it].opcode == Opcode.INVOKE_VIRTUAL
            } ?: throw PatchException("Navigation composer moved")
            val composerRegister = draft.instructions[composerCall].registersUsed.first()
            val carrier = if (!compact) draft.parameterRegister(3) else draft.parameterRegister(0) - 1
            val target = if (!compact) "entries" else "entriesForHolder"
            draft.insertHook(index = entry + 1, excludedRegisters = listOf(result, composerRegister, carrier), relocateBranchTargets = false) {
                val local = scratchRegister(RegisterLimit.FOUR_BIT)
                move(local, carrier, OBJ)
                invokeStatic(methodReference("$BRIDGE->$target($SET$OBJ$OBJ)$SET"), result, composerRegister, local)
                moveResult(result, SET)
                checkCast(result, SET)
            }
            if (compact) {
                val glyph = requireExactlyOne("NewX compact bar icon state", draft.instructions.indices.filter { i ->
                    val ref = draft.instructions[i].getReference<MethodReference>()
                    i > entry && ref?.name == "<init>" &&
                        ref.parameterTypes.map(CharSequence::toString) == listOf("Z", OBJ, OBJ, "B")
                })
                val glyphRegs = draft.instructions[glyph].registersUsed
                if (glyphRegs.size != 5) throw PatchException("Compact icon registers moved")
                val dataRegister = glyphRegs[2]
                draft.insertHook(index = glyph, excludedRegisters = glyphRegs, relocateBranchTargets = true) {
                    invokeStatic(methodReference("$BRIDGE->selected(${OBJ}Z)Z"), dataRegister, glyphRegs[1])
                    moveResult(glyphRegs[1], "Z")
                }
                val composeCall = requireExactlyOne("NewX compact bar action button", draft.instructions.indices.filter { i ->
                    draft.instructions[i].getReference<MethodReference>().isActionButton()
                })
                val regs = draft.instructions[composeCall].registersUsed
                if (regs.size != 9 || dataRegister in regs) throw PatchException("Compact action button registers moved")
                draft.insertHook(index = composeCall, excludedRegisters = regs + dataRegister, relocateBranchTargets = true) {
                    invokeStatic(methodReference("$BRIDGE->selected(${OBJ}Z)Z"), dataRegister, regs[0])
                    moveResult(regs[0], "Z")
                    invokeStatic(methodReference("$BRIDGE->click($OBJ$FN)$FN"), dataRegister, regs[1])
                    moveResult(regs[1], FN)
                    checkCast(regs[1], FN)
                }
            }
        }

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

        val contentMatch = requireExactlyOne("NewX navigation icon and label", Fingerprint(definingClass = bar,
            returnType = "V", custom = { method, _ -> method.parameterTypes.map(CharSequence::toString).let {
                // Newer builds take a scope before the label; older ones a flag after it.
                it.size == 7 && listOf(STR, data, "J", COMPOSER).all(it::contains) &&
                    it.count { type -> type.startsWith("Lcom/x/icons/") } == 1
            } }).scopedMatchAll())
        val composeIcon = resolveComposeIconField().toString()
        val content = batch.draft(contentMatch.classDef, contentMatch.method)
        val contentTypes = contentMatch.method.types()
        val text = content.parameterRegister(contentTypes.indexOf(STR))
        val iconIndex = contentTypes.indexOfFirst { it.startsWith("Lcom/x/icons/") }
        val iconType = contentTypes[iconIndex]
        val icon = content.parameterRegister(iconIndex)
        val tabData = content.parameterRegister(contentTypes.indexOf(data))
        val tint = content.parameterRegister(contentTypes.indexOf("J"))
        content.insertHook(index = 0, excludedRegisters = listOf(text, icon, tabData, tint, tint + 1), relocateBranchTargets = false) {
            val data = scratchRegister(RegisterLimit.FOUR_BIT)
            val current = scratchRegister(RegisterLimit.FOUR_BIT)
            val plus = scratchRegister(RegisterLimit.FOUR_BIT)
            move(data, tabData, OBJ)
            move(current, icon, OBJ)
            sget(plus, fieldReference(composeIcon))
            invokeStatic(methodReference("$BRIDGE->icon($OBJ$OBJ$OBJ)$OBJ"), data, current, plus)
            moveResult(current, iconType)
            checkCast(current, iconType)
            move(icon, current, iconType)
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/ClassicComposeIcon;->isTwoColorBarIcon($OBJ)Z"), current)
            moveResult(current, "Z")
            ifEqz(current, Target.Local("piko_plain_bar_icon"))
            // X's Compose icon renderer treats Color.Unspecified as no tint/filter.
            // Color.Unspecified: all-zero channels in the "None" color space (id 16). No build-specific names.
            constLong(tint, 16L)
            label("piko_plain_bar_icon")
            move(current, text, STR)
            invokeStatic(methodReference("$BRIDGE->title($OBJ$STR)$STR"), data, current)
            moveResult(current, STR)
            move(text, current, STR)
        }

        registerBridgeNames(batch, data, fabMethod.types()[0])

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
            val shapes = listOf("bar", "glass")
            val files = shapes.flatMap { shape ->
                glyphs.flatMap { glyph -> variants.map { variant -> "piko_compose_${shape}_${glyph}$variant.xml" } }
            }
            copyResources("newx/compose", ResourceGroup("drawable", *files.toTypedArray()))
        }
    }
}

/** Hands the in-app bridges the names they reflect on, which X changes between builds. */
private fun registerBridgeNames(batch: DetachedNewXMethodBatch, data: String, fabContent: String) {
    val remember = resolveRememberContract()
    val factory = resolveSnapshotState().factory
    fun String.dotted() = removeSurrounding("L", ";").replace('/', '.')
    val indicator = requireExactlyOne("NewX native glass indicator draw", glassIndicatorDraw().scopedMatchAll())
    val drawCalls = indicator.originalMethod.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }
    val drawScope = requireExactlyOne("Compose draw scope", drawCalls
        .filter { it.definingClass.startsWith(DRAW_SCOPE_PACKAGE) && it.parameterTypes.isEmpty() && it.returnType == "J" }
        .map { it.definingClass }.distinct())
    val size = drawScopeSizeGetter(drawCalls, classDefBy(drawScope))
    // The wide Compose button draws the item's own content with drawContent(), during a draw
    // pass. Resolve it here, so a rename reaches the in-app code instead of crashing it.
    val drawContent = resolveDrawContent()

    val names = listOf(remember.remembered, remember.forgotten, remember.abandoned,
        factory.definingClass.dotted(), factory.name, data.dotted(), fabContent.dotted(),
        remember.observer, remember.read, remember.write,
        onlyField("NewX tab badge count", data) { it == "I" },
        onlyField("NewX compose button kind", fabContent) { isEnumType(it) },
        remember.startGroup, remember.endGroup, remember.consume).joinToString("|")
    for ((type, method, value) in listOf(
        Triple(BRIDGE, "hostNames", names),
        Triple("Lapp/morphe/extension/newx/misc/FullGlassComposePaint;", "sizeName", size),
        Triple("Lapp/morphe/extension/newx/misc/FullGlassComposePaint;", "drawContentName", drawContent),
    )) {
        val target = requireExactlyOne("In-app name carrier $method",
            mutableClassDefBy(type).methods.filter { it.name == method })
        batch.draft(mutableClassDefBy(type), target).returnEarly(value)
    }
}
