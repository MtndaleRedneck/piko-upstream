package app.crimera.patches.newx.timeline

import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.inlineactions.controlFlowSuccessors
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val DRAW_SCOPE = "Landroidx/compose/ui/graphics/drawscope/d;"
private const val COMPACT = "Lapp/morphe/extension/newx/timeline/CompactGlassPaint;"

private const val OBJ = "Ljava/lang/Object;"
internal const val GLASS_PACKAGE = "Lcom/x/ui/common/glass/"

/** The indicator's draw lambda, identified by what it draws with rather than by its R8 name. */
internal fun glassIndicatorDraw() = Fingerprint(
    name = "invoke",
    returnType = OBJ,
    parameters = listOf(OBJ),
    custom = { method, _ ->
        val code = method.implementation?.instructions?.toList().orEmpty()
        val references = code.mapNotNull { it.getReference<MethodReference>()?.toString() }
        "Ljava/lang/Math;->min(FF)F" in references && "Ljava/lang/Float;->floatToRawIntBits(F)I" in references &&
            // R8 merges unrelated lambdas into one switch; only the indicator interpolates glass geometry.
            code.any { instruction ->
                val call = instruction.getReference<MethodReference>()
                call != null && call.definingClass.startsWith(GLASS_PACKAGE) &&
                    call.parameterTypes.map(CharSequence::toString) == listOf("[F", "F")
            } &&
            code.any { it.opcode == Opcode.CHECK_CAST &&
                it.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type == DRAW_SCOPE } &&
            code.any { it.opcode == Opcode.CHECK_CAST && it.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()
                ?.type?.startsWith(GLASS_PACKAGE) == true }
    },
)

internal val compactGlassIndicatorPaintPatch = patch {
    execute {
        val batch = DetachedNewXMethodBatch()
        installGlassIndicatorPaint(batch)
        batch.commit()
    }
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
    val pivot = requireExactlyOne("native indicator corner radius", body.indices.filter { i ->
        val call = body[i]
        call.getReference<MethodReference>()?.toString() == "Ljava/lang/Math;->min(FF)F" &&
            body.subList(maxOf(0, i - 3), i).any {
                it.getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()?.toString() == "$geometry->i:I"
            }
    })
    val frame = body.take(pivot).takeLast(135)
    fun has(prefix: String) = body.take(pivot).any { it.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type == prefix }
    if (body[pivot].registersUsed != listOf(1, 2) || !has(selection) || !has(geometry) || !has(DRAW_SCOPE) ||
        frame.none { it.getReference<MethodReference>()?.toString() == "$geometry->a([FF)F" }) {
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
        invoke-static {v2}, $COMPACT->indicatorInsets(F)[F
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
