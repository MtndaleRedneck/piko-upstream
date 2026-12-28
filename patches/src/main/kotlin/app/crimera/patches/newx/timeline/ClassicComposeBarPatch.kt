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
private const val BAR = "Lcom/x/main/e0;"

@Suppress("unused")
val classicComposeBarPatch = patch(
    name = "Compose button on bottom bar",
    description = "Move the new-post button to the center of the bottom bar when there is room. Otherwise, X keeps its usual floating button behavior.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29),
            AppTarget(version = "12.54.3-prod.01", minSdk = 29))))
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    dependsOn(customizeNewXNavBarPatch, glassIndicatorPaintPatch)
    newXToggle(id = "newx.experimental.compose_in_nav_bar", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_classic_compose_bar"), order = 30, defaultValue = true, rebootApp = true)

    execute {
        val batch = DetachedNewXMethodBatch()
        fun Method.types() = parameterTypes.map(CharSequence::toString)
        fun Method.body() = implementation?.instructions?.toList().orEmpty()
        val itemMatch = requireExactlyOne("NewX regular navigation button", Fingerprint(definingClass = BAR, name = "e",
            returnType = "V").scopedMatchAll())
        val itemTypes = itemMatch.method.types()
        if (itemTypes.size != 8 || itemTypes[1] != "Z" || itemTypes[4] != FN) throw PatchException("Navigation button shape moved")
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
                if (method.body().any { it.getReference<MethodReference>().isActionButton() } &&
                    method.body().any { it.getReference<MethodReference>().isEntrySet() }
                ) compactBars += classDef to method
            }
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
            Fingerprint(definingClass = BAR, name = "b",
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

        val contentMatch = requireExactlyOne("NewX navigation icon and label", Fingerprint(definingClass = BAR, name = "f",
            returnType = "V", custom = { method, _ -> method.parameterTypes.map(CharSequence::toString).let {
                it.size == 7 && it[1] == STR && it[2] == COMPOSE_ICON_TYPE && it[3] == data && it[4] == "J" && it[5] == COMPOSER
            } }).scopedMatchAll())
        val composeIcon = resolveComposeIconField().toString()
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
            sget(plus, fieldReference(composeIcon))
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
            val shapes = listOf("bar", "glass", "compact")
            val files = shapes.flatMap { shape ->
                glyphs.flatMap { glyph -> variants.map { variant -> "piko_compose_${shape}_${glyph}$variant.xml" } }
            }
            copyResources("newx/compose", ResourceGroup("drawable", *files.toTypedArray()))
        }
    }
}

/** Hands the in-app bridges the names they reflect on, which X changes between builds. */
private fun registerBridgeNames(batch: DetachedNewXMethodBatch, data: String, fabContent: String) {
    val observer = "Landroidx/compose/runtime/y2;"
    fun com.android.tools.smali.dexlib2.iface.Method.calls() =
        implementation?.instructions?.mapNotNull { it.getReference<MethodReference>() }.orEmpty()
    // DisposableEffect's holder: remembering runs the effect, forgetting disposes it.
    val effects = mutableListOf<ClassDef>()
    classDefForEach { classDef ->
        if (classDef.interfaces.contains(observer) && classDef.type.startsWith("Landroidx/compose/runtime/") &&
            classDef.fields.any { it.type == "Lkotlin/jvm/functions/Function1;" }
        ) effects += classDef
    }
    val effect = requireExactlyOne("Compose disposable effect", effects)
    val callbacks = effect.methods.filter { it.returnType == "V" && it.parameterTypes.isEmpty() && it.name != "<init>" }
    val remembered = requireExactlyOne("Compose remembered callback", callbacks.filter { method ->
        method.calls().any { it.definingClass == "Lkotlin/jvm/functions/Function1;" && it.name == "invoke" }
    }).name
    val forgotten = requireExactlyOne("Compose forgotten callback", callbacks.filter { method ->
        method.calls().any { it.name == "dispose" }
    }).name
    val abandoned = requireExactlyOne("Compose abandoned callback", callbacks.filter {
        it.name != remembered && it.name != forgotten
    }).name
    val state = requireExactlyOne("Compose animation value field",
        classDefBy("Landroidx/compose/animation/core/p;").fields.filter { it.name == "b" }).type
    val factory = requireExactlyOne("Compose snapshot state factory", Fingerprint(
        definingClass = "Landroidx/compose/runtime/", returnType = state, parameters = listOf(OBJ),
        custom = { method, _ -> AccessFlags.STATIC.isSet(method.accessFlags) },
    ).scopedMatchAll()).originalMethod
    fun String.dotted() = removeSurrounding("L", ";").replace('/', '.')
    val size = requireExactlyOne("NewX native glass indicator draw", glassIndicatorDraw().scopedMatchAll()).originalMethod
        .implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }.first {
            it.definingClass == "Landroidx/compose/ui/graphics/drawscope/d;" && it.parameterTypes.isEmpty() && it.returnType == "J"
        }.name
    // The wide Compose button draws the item's own content with drawContent() by name, during a
    // draw pass. Prove the name here, so a rename fails the patch instead of the app.
    val contentScopes = mutableListOf<ClassDef>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith("Landroidx/compose/ui/node/") &&
            classDef.interfaces.contains("Landroidx/compose/ui/graphics/drawscope/d;") &&
            classDef.methods.any { it.name == "a" && it.returnType == "V" && it.parameterTypes.isEmpty() }
        ) contentScopes += classDef
    }
    requireExactlyOne("Compose content draw scope", contentScopes)

    val names = listOf(remembered, forgotten, abandoned, factory.definingClass.dotted(), factory.name,
        data.dotted(), fabContent.dotted()).joinToString("|")
    for ((type, method, value) in listOf(
        Triple(BRIDGE, "hostNames", names),
        Triple("Lapp/morphe/extension/newx/misc/FullGlassComposePaint;", "sizeName", size),
    )) {
        val target = requireExactlyOne("In-app name carrier $method",
            mutableClassDefBy(type).methods.filter { it.name == method })
        batch.draft(mutableClassDefBy(type), target).returnEarly(value)
    }
}
