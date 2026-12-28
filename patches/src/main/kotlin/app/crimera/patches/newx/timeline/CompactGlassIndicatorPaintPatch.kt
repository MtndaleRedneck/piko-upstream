package app.crimera.patches.newx.timeline

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val DRAW_SCOPE = "Landroidx/compose/ui/graphics/drawscope/d;"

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
