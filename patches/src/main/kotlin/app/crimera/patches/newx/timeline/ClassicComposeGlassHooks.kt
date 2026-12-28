package app.crimera.patches.newx.timeline

import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.fieldReference
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.misc.inlineactions.controlFlowSuccessors
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val BRIDGE = "Lapp/morphe/extension/newx/misc/ClassicComposeBar;"
private const val OBJ = "Ljava/lang/Object;"
private const val LIST = "Ljava/util/List;"
private const val ARRAY = "[Ljava/lang/Object;"
private const val FN0 = "Lkotlin/jvm/functions/Function0;"
private const val FN1 = "Lkotlin/jvm/functions/Function1;"
private const val HIGHLIGHT = "Lapp/morphe/extension/newx/misc/GlassComposeHighlight;"
private const val COMPOSER_TYPE = "Landroidx/compose/runtime/Composer;"
private const val MODIFIER_TYPE = "Landroidx/compose/ui/Modifier;"

internal fun mutableMethodOf(owner: ClassDef, method: Method) =
    mutableClassDefBy(owner).methods.single { com.android.tools.smali.dexlib2.util.MethodUtil.methodSignaturesMatch(it, method) }

/** Extends only the glass presentation list, leaving the host tab map and callbacks untouched. */
/** The glass bar's own class: it keeps its press label while R8 renames everything around it. */
private fun glassHostType() = requireExactlyOne("NewX glass bottom-bar renderer", Fingerprint(
    definingClass = GLASS_PACKAGE, filters = listOf(string("GlassBottomBarPress")),
).scopedMatchAll()).originalMethod.definingClass

private fun MethodReference?.isGlassBar(glass: String) = this != null && definingClass == glass && returnType == "V" &&
    parameterTypes.firstOrNull()?.toString() == "Lkotlin/jvm/functions/Function3;"

internal fun installClassicComposeGlassHooks(batch: DetachedNewXMethodBatch, nav: String, data: String) {
    val glass = glassHostType()
    val hostMatch = requireExactlyOne("NewX main navigation renderer", Fingerprint(
        definingClass = "Lcom/x/main/", returnType = "V", custom = { method, _ ->
            method.implementation?.instructions?.any { it.getReference<MethodReference>().isGlassBar(glass) } == true
        },
    ).scopedMatchAll())
    val hostType = hostMatch.originalMethod.definingClass
    val host = batch.draft(hostMatch.classDef, hostMatch.method)
    val display = requireExactlyOne("NewX glass presentation boundary", host.instructions.indices.filter { index ->
        host.instructions[index].getReference<MethodReference>().isGlassBar(glass)
    })
    val shownTypes = host.instructions[display].getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString)
    val shown = host.instructions[display].registersUsed
    if (shownTypes.any { it == "J" || it == "D" } || shown.size != shownTypes.size) {
        throw PatchException("Glass presentation registers moved")
    }
    val toList = (display - 1 downTo 0).firstOrNull { index ->
        val ref = host.instructions[index].getReference<MethodReference>()
        ref?.definingClass == "Lkotlin/collections/CollectionsKt;" && ref.name == "toList" && ref.returnType == LIST
    } ?: throw PatchException("Glass presentation list moved")
    val result = host.instructions[toList + 1] as? OneRegisterInstruction
    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT) throw PatchException("Glass list result moved")
    val list = result.registerA
    // The register the bar call's argument was copied from, which already holds it at the new list.
    fun sourceOfArgument(label: String, type: (String) -> Boolean): Int {
        var register = shown[requireExactlyOne("Glass $label argument", shownTypes.indices.filter { type(shownTypes[it]) })]
        for (index in display - 1 downTo toList + 2) {
            val instruction = host.instructions[index]
            if (!instruction.opcode.setsRegister() || (instruction as? OneRegisterInstruction)?.registerA != register) continue
            if (instruction.opcode !in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)) {
                throw PatchException("Glass $label is rebuilt after the presentation list")
            }
            register = (instruction as TwoRegisterInstruction).registerB
        }
        return register
    }
    val composerRegister = sourceOfArgument("composer") { it == COMPOSER_TYPE }
    val selected = sourceOfArgument("selection") { it == nav }
    if (listOf(list, composerRegister, selected).any { it > 15 } || setOf(list, composerRegister, selected).size != 3) {
        throw PatchException("Glass presentation registers moved")
    }
    host.insertHook(index = toList + 2, excludedRegisters = listOf(list, composerRegister, selected), relocateBranchTargets = false) {
        invokeStatic(methodReference("$BRIDGE->glassItems($LIST$OBJ$OBJ)$LIST"), list, composerRegister, selected)
        moveResult(list, LIST)
    }

    // R8 folds this closure into unrelated classes, so select it by what it draws.
    fun MethodReference?.isGlyph() = this?.definingClass == hostType && parameterTypes.size == 8 &&
        parameterTypes[2].toString() == data && parameterTypes[3].toString() == nav
    val closures = mutableListOf<Pair<ClassDef, Method>>()
    classDefForEach { classDef ->
        classDef.methods.forEach { method ->
            if (method.name == "invoke" && method.parameterTypes.map(CharSequence::toString) == List(4) { OBJ } &&
                method.implementation?.instructions?.any { it.getReference<MethodReference>().isGlyph() } == true
            ) closures += classDef to method
        }
    }
    val data_type = data
    val closure = requireExactlyOne("NewX glass navigation content closure", closures)
    val icon = batch.draft(mutableClassDefBy(closure.first), mutableMethodOf(closure.first, closure.second))
    val paint = requireExactlyOne("NewX glass navigation glyph", icon.instructions.indices.filter { index ->
        icon.instructions[index].getReference<MethodReference>().isGlyph()
    })
    val contentKey = icon.parameterRegister(0)
    val iconArgs = icon.instructions[paint].registersUsed
    if (iconArgs.size != 8) throw PatchException("Glass glyph registers moved")
    val iconCast = (paint - 1 downTo 0).firstOrNull { index ->
        val insn = icon.instructions[index]
        insn.opcode == Opcode.CHECK_CAST &&
            insn.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type == nav
    } ?: throw PatchException("Glass presentation key cast moved")
    val keyRegister = (icon.instructions[iconCast] as OneRegisterInstruction).registerA
    icon.insertHook(index = paint, excludedRegisters = iconArgs + contentKey, relocateBranchTargets = true) {
        val raw = scratchRegister(RegisterLimit.FOUR_BIT)
        val data = scratchRegister(RegisterLimit.FOUR_BIT)
        move(raw, contentKey, OBJ)
        move(data, iconArgs[2], OBJ)
        invokeStatic(methodReference("$BRIDGE->glassIconData($OBJ$OBJ)$OBJ"), raw, data)
        moveResult(data, OBJ)
        checkCast(data, data_type)
        move(iconArgs[2], data, data_type)
    }
    icon.insertHook(index = iconCast, excludedRegisters = listOf(keyRegister, contentKey), relocateBranchTargets = true) {
        invokeStatic(methodReference("$BRIDGE->glassIconCarrier($OBJ)$OBJ"), keyRegister)
        moveResult(keyRegister, OBJ)
    }

    val rowMatch = glassItemRow()
    val row = batch.draft(rowMatch.classDef, rowMatch.method)
    val rowList = row.parameterRegister(row.parameterTypes.indexOfFirst { it.toString() == LIST })
    val tap = requireExactlyOne("NewX glass selectable tap", row.instructions.indices.filter { index ->
        val ref = row.instructions[index].getReference<MethodReference>()
        ref?.definingClass?.startsWith("Landroidx/compose/foundation/selection/") == true &&
            ref.parameterTypes.getOrNull(6)?.toString() == FN0
    })
    // The item of the row loop is what the list's iterator just yielded.
    val next = requireExactlyOne("NewX glass item loop", row.instructions.indices.filter { index ->
        row.instructions[index].getReference<MethodReference>()?.toString() == "Ljava/util/Iterator;->next()$OBJ"
    })
    val item = (row.instructions[next + 1] as? OneRegisterInstruction)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT }
        ?.registerA ?: throw PatchException("Glass item loop moved")
    val tapArgs = row.instructions[tap].registersUsed
    if (tapArgs.size != 8 || next >= tap || item > 15 || (next + 2 until tap).any { index ->
            val instruction = row.instructions[index]
            instruction.opcode.setsRegister() && instruction.opcode != Opcode.CHECK_CAST &&
                (instruction as? OneRegisterInstruction)?.registerA == item
        }
    ) throw PatchException("Glass tap registers moved")
    row.insertHook(index = tap, excludedRegisters = tapArgs + listOf(item, rowList), relocateBranchTargets = true) {
        val click = scratchRegister(RegisterLimit.FOUR_BIT)
        move(click, tapArgs[6], FN0)
        invokeStatic(methodReference("$BRIDGE->glassClick($OBJ$FN0)$FN0"), item, click)
        moveResult(click, FN0)
        checkCast(click, FN0)
        move(tapArgs[6], click, FN0)
    }
    val pointer = requireExactlyOne("NewX glass drag handler", row.instructions.indices.filter { index ->
        val ref = row.instructions[index].getReference<MethodReference>()
        ref?.definingClass?.startsWith(GLASS_PACKAGE) == true && ref.name == "<init>" &&
            ref.parameterTypes.size == 7 && ref.parameterTypes.lastOrNull() == FN1
    })
    val pointerArgs = row.instructions[pointer].registersUsed
    if (pointerArgs.size != 8 || pointerArgs.last() != 9) throw PatchException("Glass drag registers moved")
    row.insertHook(index = pointer, excludedRegisters = pointerArgs + listOf(rowList, 13, 14, 15), relocateBranchTargets = false) {
        val saved = scratchRegister(RegisterLimit.BYTE)
        move(saved, 13, ARRAY)
        move(13, rowList, LIST)
        invokeStatic(methodReference("$BRIDGE->glassDrag($LIST$FN1)$FN1"), 13, 9)
        moveResult(9, FN1)
        checkCast(9, FN1)
        move(13, saved, ARRAY)
    }
    val subscribe = requireExactlyOne("NewX glass pointer key boundary", row.instructions.indices.filter { index ->
        val ref = row.instructions[index].getReference<MethodReference>()
        ref?.definingClass?.startsWith("Landroidx/compose/ui/input/pointer/") == true && ref.returnType == MODIFIER_TYPE &&
            ref.parameterTypes.size == 3 && ref.parameterTypes[1].toString() == ARRAY
    })
    val pointerInput = row.instructions[subscribe].registersUsed
    if (pointerInput.size != 3 || pointerInput[1] != 13) throw PatchException("Glass pointer input registers moved")
    row.insertHook(index = subscribe, excludedRegisters = pointerInput + listOf(rowList, 15), relocateBranchTargets = false) {
        val saved = scratchRegister(RegisterLimit.BYTE)
        move(saved, 2, OBJ)
        move(2, rowList, LIST)
        invokeStatic(methodReference("$BRIDGE->glassPointerKeys($ARRAY$LIST)$ARRAY"), 13, 2)
        moveResult(13, ARRAY)
        checkCast(13, ARRAY)
        move(2, saved, OBJ)
    }
    installFullGlassComposePaint(row, resolveComposeIconField(), glass, item)
}

/** The row the glass bar draws its items in: the glass list renderer with the Compose restart mask. */
private fun glassItemRow() = requireExactlyOne("NewX glass navigation item renderer", Fingerprint(
    definingClass = GLASS_PACKAGE, returnType = "V",
    custom = { method, _ -> method.parameterTypes.lastOrNull()?.toString() == "I" &&
        AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.count { it.toString() == LIST } == 1 &&
        method.parameterTypes.getOrNull(1)?.toString()?.startsWith(GLASS_PACKAGE) == true },
).scopedMatchAll())

/**
 * Every name and register here is read from the matched instructions; the checks then require the
 * same data flow the two stock layouts (12.53 and 12.54) have, and refuse anything else.
 */
private fun installFullGlassComposePaint(
    row: app.morphe.patcher.util.proxy.mutableTypes.MutableMethod,
    composeIcon: com.android.tools.smali.dexlib2.iface.reference.FieldReference,
    glass: String,
    itemRegister: Int,
) {
    val modifier = MODIFIER_TYPE
    val paintFunction = "Lkotlin/jvm/functions/Function1;"
    fun call(index: Int) = row.instructions.getOrNull(index)?.getReference<MethodReference>()
    fun MethodReference?.shape(owner: String, returns: String, vararg parameters: String) = this != null &&
        definingClass.startsWith(owner) && returnType == returns && parameterTypes.size == parameters.size &&
        parameterTypes.map(CharSequence::toString).zip(parameters.asList()).all { (actual, expected) -> actual.startsWith(expected) }
    val boundary = requireExactlyOne("NewX glass Compose artwork modifier", row.instructions.indices.filter { i ->
        call(i).let { it.shape(glass, modifier, modifier, "Z", FN0) || it.shape(glass, modifier, modifier, FN0, "Z") }
    })
    val innerFrame = requireExactlyOne("NewX glass Compose inner frame before artwork wrapping", (boundary - 16 until boundary).filter { i ->
        call(i).shape("Landroidx/compose/foundation/layout/", modifier, modifier, "Landroidx/compose/ui/", "I")
    })
    fun isLayout(i: Int) = call(i).shape("Landroidx/compose/ui/layout/", modifier, modifier, "Lkotlin/jvm/functions/Function3;")
    val animation = requireExactlyOne("NewX native exact-slot coordinator", (innerFrame - 18 until innerFrame).filter { i ->
        isLayout(i) && row.instructions[i].registersUsed.getOrNull(1) == 0 &&
            call(i - 1)?.definingClass?.startsWith(GLASS_PACKAGE) == true
    })
    val animationModifier = row.instructions[animation].registersUsed[0]
    val layout = call(animation)!!.toString()
    val center = requireExactlyOne("NewX native child-centering coordinator", (animation + 1 until innerFrame).filter { i ->
        call(i)?.toString() == layout && row.instructions[i].registersUsed.firstOrNull() == 0 &&
            call(i - 1)?.definingClass?.startsWith("Lcom/x/") == true
    })
    val centerModifier = row.instructions[center].registersUsed[1]
    val outer = requireExactlyOne("NewX glass centered item Box", (animation - 55 until animation).filter { i ->
        call(i).shape("Landroidx/compose/ui/", modifier, COMPOSER_TYPE, modifier) &&
            row.instructions[i].registersUsed.getOrNull(1) == 1
    })
    val composer = row.instructions[outer].registersUsed[0]
    val itemSave = row.instructions[outer - 6] as? TwoRegisterInstruction
    val outerResult = row.instructions[outer + 1] as? OneRegisterInstruction
    val compareSelected = row.instructions[animation - 9] as? TwoRegisterInstruction
    val animatedGate = row.instructions[animation - 5] as? OneRegisterInstruction
    val animatedResult = row.instructions[animation + 1] as? OneRegisterInstruction
    val result = row.instructions.getOrNull(boundary + 1) as? OneRegisterInstruction
    val content = requireExactlyOne("NewX glass Compose artwork layout", (boundary + 2..boundary + 75).filter { i ->
        call(i).let { it?.name == "invoke" && it.shape("Landroidx/compose/runtime/internal/", OBJ, OBJ, OBJ, OBJ, OBJ) }
    })
    val item = row.instructions[content - 1] as? TwoRegisterInstruction
    if (center <= animation || row.instructions[innerFrame].registersUsed.take(2) != listOf(0, centerModifier) ||
        itemSave?.opcode != Opcode.MOVE_OBJECT_FROM16 || itemSave.registerB != itemRegister ||
        outerResult?.opcode != Opcode.MOVE_RESULT_OBJECT || outerResult.registerA != 1 ||
        compareSelected?.opcode != Opcode.IF_NE || compareSelected.registerA != 3 ||
        animatedGate?.opcode != Opcode.IF_EQZ ||
        animatedResult?.opcode != Opcode.MOVE_RESULT_OBJECT || animatedResult.registerA != 0 ||
        result?.opcode != Opcode.MOVE_RESULT_OBJECT || result.registerA != 0 ||
        item?.opcode != Opcode.MOVE_OBJECT_FROM16 || item.registerB != itemSave.registerA
    ) throw PatchException("Native glass Compose artwork registers moved")
    val saved = itemSave.registerA
    val unselected = compareSelected.registerB
    val gate = animatedGate.registerA
    val paint = methodReference("Lapp/morphe/extension/newx/misc/FullGlassComposePaint;->forItem($OBJ$OBJ)$paintFunction")
    val iconField = fieldReference(composeIcon.toString())
    val (drawOwner, drawName) = resolveDrawWithContent()
    val draw = methodReference("$drawOwner->$drawName($modifier$paintFunction)$modifier")
    // Animated branch: attach outside both x0 and participants/e, which may measure the
    // downstream artwork at smaller bounds despite reporting the exact frame to their parent.
    // Do not replace v14: it's the stock modifier reused by the list on other iterations.
    row.insertHook(animation, excludedRegisters = listOf(0, animationModifier, saved), relocateBranchTargets = false) {
        val callback = scratchRegister(RegisterLimit.FOUR_BIT)
        val icon = scratchRegister(RegisterLimit.BYTE)
        move(callback, saved, OBJ)
        sget(icon, iconField)
        invokeStatic(paint, callback, icon)
        moveResult(callback, paintFunction)
        ifEqz(callback, Target.Original)
        invokeStatic(draw, animationModifier, callback)
        moveResult(callback, modifier)
        invokeStatic(methodReference(layout), callback, 0)
        moveResult(0, modifier)
        goto(Target.AfterOriginal(2))
    }
    // The plain arm's outer Box clears its child's size minima. Attach to the Box's
    // own exact slot, not its narrower child. Use the same plain-arm gates as stock.
    row.insertHook(outer, excludedRegisters = listOf(1, 3, unselected, composer, saved, gate), relocateBranchTargets = true) {
        val callback = scratchRegister(RegisterLimit.FOUR_BIT)
        val icon = scratchRegister(RegisterLimit.BYTE)
        move(callback, gate, "Z")
        ifEqz(callback, Target.Local("plain"))
        ifNe(3, unselected, Target.Original)
        label("plain")
        move(callback, saved, OBJ)
        sget(icon, iconField)
        invokeStatic(paint, callback, icon)
        moveResult(callback, paintFunction)
        ifEqz(callback, Target.Original)
        invokeStatic(draw, 1, callback)
        moveResult(1, modifier)
    }
}

private const val DRAW_SCOPE = "Landroidx/compose/ui/graphics/drawscope/d;"
private const val COMPACT = "Lapp/morphe/extension/newx/timeline/CompactGlassPaint;"

private fun rememberIndicatorSlots(row: app.morphe.patcher.util.proxy.mutableTypes.MutableMethod) {
    val types = row.parameterTypes.map(CharSequence::toString)
    if (types.getOrNull(1)?.startsWith(GLASS_PACKAGE) != true || types.count { it == LIST } != 1) {
        throw PatchException("Glass highlight selection geometry moved")
    }
    row.addInstructions(0, """
        move-object/from16 t0, p1
        move-object/from16 t1, v${row.parameterRegister(types.indexOf(LIST))}
        invoke-static {t0, t1}, $HIGHLIGHT->rememberSlots($OBJ$LIST)V
    """.trimIndent())
}

// Compact and the optional in-bar Compose action share the stock painter. Install once.
internal val glassIndicatorPaintPatch = patch {
    // Writes into the extension, so it cannot rely on another selected patch having merged it.
    dependsOn(newXExtensionPatch)
    execute {
        val batch = DetachedNewXMethodBatch()
        val row = glassItemRow()
        rememberIndicatorSlots(batch.draft(row.classDef, row.method))
        installGlassIndicatorPaint(batch)
        registerDensityConversion(batch)
        batch.commit()
    }
}

/**
 * Density has two float conversions that only differ in direction. Hand the highlight bridge the
 * one X's own glass code calls to turn dp into pixels.
 */
private fun registerDensityConversion(batch: DetachedNewXMethodBatch) {
    val calls = mutableSetOf<String>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith(GLASS_PACKAGE)) classDef.methods.forEach { method ->
            method.implementation?.instructions?.forEach { instruction ->
                val call = instruction.getReference<MethodReference>()
                if (call != null && call.definingClass.startsWith("Landroidx/compose/ui/unit/") &&
                    call.returnType == "F" && call.parameterTypes.map(CharSequence::toString) == listOf("F")
                ) calls += call.definingClass.removeSurrounding("L", ";").replace('/', '.') + "|" + call.name
            }
        }
    }
    val conversion = requireExactlyOne("NewX glass dp to pixel conversion", calls.toList())
    val owner = mutableClassDefBy(HIGHLIGHT)
    val carrier = requireExactlyOne("Glass highlight name carrier", owner.methods.filter { it.name == "toPxName" })
    batch.draft(owner, carrier).returnEarly(conversion)
}

/**
 * The fields of [owner] that its (int) constructor fills with an object built from that int,
 * following the value through conversion, boxing and the call that wraps it. Every other register
 * write drops the trail, and a constructor with branches is refused.
 */
private fun fieldsBuiltFromIndex(owner: String, constructor: Method): List<FieldReference> {
    val implementation = constructor.implementation ?: throw PatchException("NewX glass selection start moved")
    val body = implementation.instructions.toList()
    if (body.any { it is OffsetInstruction }) throw PatchException("NewX glass selection start branches")
    val derived = mutableSetOf(implementation.registerCount - 1)
    var result: String? = null // type of the pending call result, when it carries the index
    val built = mutableListOf<FieldReference>()
    for (instruction in body) {
        val call = instruction.getReference<MethodReference>()
        if (call != null) {
            val carries = instruction.registersUsed.any { it in derived }
            result = null
            if (carries && call.name == "<init>") derived += instruction.registersUsed.first()
            else if (carries) result = call.returnType
            continue
        }
        val opcode = instruction.opcode
        if (opcode == Opcode.IPUT_OBJECT) {
            val store = instruction as TwoRegisterInstruction
            val field = instruction.getReference<FieldReference>()!!
            if (field.definingClass == owner && store.registerA in derived) built += field
        }
        if (opcode.setsRegister()) {
            val target = (instruction as OneRegisterInstruction).registerA
            val carries = when (opcode) {
                Opcode.MOVE_RESULT_OBJECT, Opcode.MOVE_RESULT -> result != null
                Opcode.INT_TO_FLOAT, Opcode.MOVE, Opcode.MOVE_OBJECT, Opcode.MOVE_FROM16,
                Opcode.MOVE_OBJECT_FROM16, -> (instruction as TwoRegisterInstruction).registerB in derived
                else -> false
            }
            if (carries) derived += target else derived -= target
            if (opcode.setsWideRegister()) derived -= target + 1
        }
        result = null
    }
    return built.distinctBy { it.toString() }
}

/**
 * The fields the highlight reads, each picked by what X's own code does with it, as
 * "selection animation|its value getter|count|padding|extra|positions|widths".
 */
private fun indicatorNames(geometry: String, selection: String, draw: List<Instruction>): List<String> {
    val geometryClass = classDefBy(geometry)
    fun fields(type: String) = geometryClass.fields
        .filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == type }.map { it.name }
    fun reads(label: String, parameters: List<String>, returns: String, type: String): String {
        val method = requireExactlyOne("NewX glass geometry $label method", geometryClass.methods.filter {
            it.returnType == returns && it.parameterTypes.map(CharSequence::toString) == parameters
        })
        return requireExactlyOne("NewX glass geometry $label", method.implementation!!.instructions
            .mapNotNull { it.getReference<FieldReference>() }
            .filter { it.definingClass == geometry && it.type == type }.map { it.name }.distinct())
    }
    // Interpolating between items reads the item count; an item's offset adds the padding to its position.
    val count = reads("count", listOf("[F", "F"), "F", "I")
    val padding = reads("padding", listOf("I"), "I", "F")
    val positions = reads("positions", listOf("I"), "I", "[F")
    val extra = requireExactlyOne("NewX glass geometry second inset", fields("F").filter { it != padding })
    val widths = requireExactlyOne("NewX glass geometry widths", fields("[F").filter { it != positions })

    // The selected position is the animation the constructor starts from the initial index.
    val constructor = requireExactlyOne("NewX glass selection constructor", classDefBy(selection).methods.filter {
        it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf("I")
    })
    val animation = requireExactlyOne("NewX glass selection animation", fieldsBuiltFromIndex(selection, constructor))
    val getter = requireExactlyOne("NewX glass selection value read", draw.indices.mapNotNull { i ->
        val read = draw[i].getReference<FieldReference>()
        if (read?.toString() != animation.toString()) return@mapNotNull null
        draw.getOrNull(i + 1)?.getReference<MethodReference>()?.takeIf {
            it.definingClass == animation.type && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;"
        }?.name
    }.distinct())
    val names = listOf(animation.name, getter, count, padding, extra, positions, widths)
    requireHostMembers(geometry, "$padding:F", "$extra:F", "$count:I", "$positions:[F", "$widths:[F")
    requireHostMembers(selection, animation.name)
    requireHostMembers(animation.type, "$getter()")
    return names
}

private fun installGlassIndicatorPaint(batch: DetachedNewXMethodBatch) {
    val drawMatch = requireExactlyOne("NewX native glass indicator draw", glassIndicatorDraw().scopedMatchAll())
    val draw = batch.draft(drawMatch.classDef, drawMatch.method)
    val body = draw.instructions
    // The geometry holder is the glass type with the float interpolator; selection is the other one.
    val glassTypes = body.filter { it.opcode == Opcode.CHECK_CAST }
        .mapNotNull { it.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type }
        .filter { it.startsWith(GLASS_PACKAGE) }.distinct()
    val geometry = requireExactlyOne("NewX glass indicator geometry", glassTypes.filter { type ->
        body.any {
            val ref = it.getReference<MethodReference>()
            ref?.definingClass == type && ref.parameterTypes.map(CharSequence::toString) == listOf("[F", "F")
        }
    })
    val selection = requireExactlyOne("NewX glass indicator selection", glassTypes.filter { it != geometry })
    val names = indicatorNames(geometry, selection, body)
    val owner = mutableClassDefBy(HIGHLIGHT)
    batch.draft(owner, requireExactlyOne("Glass highlight field carrier",
        owner.methods.filter { it.name == "fieldNames" })).returnEarly(names.joinToString("|"))
    val pivot = requireExactlyOne("native indicator corner radius", body.indices.filter { i ->
        val call = body[i]
        call.getReference<MethodReference>()?.toString() == "Ljava/lang/Math;->min(FF)F" &&
            body.subList(maxOf(0, i - 3), i).any {
                it.getReference<FieldReference>()?.let { field -> field.definingClass == geometry && field.type == "I" } == true
            }
    })
    val frame = body.take(pivot).takeLast(135)
    fun has(prefix: String) = body.take(pivot).any { it.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type == prefix }
    if (body[pivot].registersUsed != listOf(1, 2) || !has(selection) || !has(geometry) || !has(DRAW_SCOPE) ||
        frame.none {
            val call = it.getReference<MethodReference>()
            call?.definingClass == geometry && call.returnType == "F" &&
                call.parameterTypes.map(CharSequence::toString) == listOf("[F", "F")
        }) {
        throw PatchException("Native indicator bounds, state or scope moved")
    }
    // Stock packs radiusX and radiusY from one value. Compact has different X/Y scales;
    // compensate each independently, so the round fallback renders round after paint scaling.
    val cornerBits = (pivot + 1 until minOf(pivot + 45, body.size)).filter { i ->
        body[i].getReference<MethodReference>()?.toString() == "Ljava/lang/Float;->floatToRawIntBits(F)I" &&
            body[i].registersUsed == listOf(9)
    }
    if (cornerBits.size != 2 || cornerBits[1] - cornerBits[0] != 3) {
        throw PatchException("NewX native corner radius packing moved")
    }
    val (firstRadius, secondRadius) = cornerBits
    fun matchesOne(index: Int, opcode: Opcode, register: Int): Boolean {
        val instruction = body.getOrNull(index) as? OneRegisterInstruction ?: return false
        return instruction.opcode == opcode && instruction.registerA == register
    }
    fun matchesTwo(index: Int, opcode: Opcode, dest: Int, source: Int): Boolean {
        val instruction = body.getOrNull(index) as? TwoRegisterInstruction ?: return false
        return instruction.opcode == opcode && instruction.registerA == dest && instruction.registerB == source
    }
    // Stock snapshots the adjusted float width in v18 and then reuses v0/v1 as a
    // long pair. v1 at either radius call is LongHi, not the width. v8 has no read
    // after the int-to-long here until the second radius overwrites it with its result.
    val edges = draw.controlFlowSuccessors() ?: throw PatchException("Native corner flow is unverifiable")
    fun hasSinglePredecessor(index: Int): Boolean =
        edges.indices.filter { index in edges[it] } == listOf(index - 1)
    if (!matchesTwo(firstRadius - 5, Opcode.MOVE_FROM16, 18, 1) ||
        !matchesTwo(firstRadius - 4, Opcode.INT_TO_LONG, 0, 8) ||
        listOf(Opcode.SHL_LONG, Opcode.AND_LONG_2ADDR, Opcode.OR_LONG_2ADDR) !=
            body.subList(firstRadius - 3, firstRadius).map { it.opcode } ||
        (firstRadius - 3 until firstRadius).any { 8 in body[it].registersUsed || 18 in body[it].registersUsed } ||
        !matchesOne(firstRadius + 1, Opcode.MOVE_RESULT, 0) ||
        !matchesTwo(firstRadius + 2, Opcode.INT_TO_LONG, 0, 0) ||
        !matchesOne(secondRadius + 1, Opcode.MOVE_RESULT, 8) ||
        (firstRadius - 4..secondRadius + 1).any { !hasSinglePredecessor(it) }
    ) throw PatchException("Native corner width snapshot or scratch register changed")
    val implementation = draw.implementation ?: throw PatchException("Native glass draw body missing")
    for ((index, axis) in cornerBits.zip(listOf("X", "Y"))) {
        implementation.replaceInstruction(index, BuilderInstruction35c(Opcode.INVOKE_STATIC, 3,
            8, 2, 9, 0, 0, methodReference("$COMPACT->corner${axis}Bits(FFF)I")))
    }
    draw.addInstructions(firstRadius, "move/from16 v8, v18")
    // The donor already resolved RTL x, y, width and height. Preserve its center and let its
    // own min(width,height) corner radius, drawing, color, and animation consume the new bounds.
    draw.addInstructions(pivot, """
        invoke-static {v7, v11, v12, v1, v2}, $HIGHLIGHT->insets($OBJ$OBJ${OBJ}FF)[F
        move-result-object t0
        if-eqz t0, :piko_stock_indicator_geometry
        const/4 t1, 0x0
        aget t2, t0, t1
        add-float/2addr v0, t2
        sub-float/2addr v1, t2
        sub-float/2addr v1, t2
        const/4 t1, 0x1
        aget t2, t0, t1
        add-float/2addr v3, t2
        sub-float/2addr v2, t2
        sub-float/2addr v2, t2
        :piko_stock_indicator_geometry
        nop
    """.trimIndent())
}
