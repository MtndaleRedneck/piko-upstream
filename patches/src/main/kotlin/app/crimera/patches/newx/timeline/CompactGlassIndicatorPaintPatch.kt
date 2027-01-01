package app.crimera.patches.newx.timeline

import app.crimera.patches.common.requireExactlyOne
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Compose is obfuscated too, so its types are matched by package, never by their short class names. */
internal const val DRAW_SCOPE_PACKAGE = "Landroidx/compose/ui/graphics/drawscope/"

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
                it.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type?.startsWith(DRAW_SCOPE_PACKAGE) == true } &&
            code.any { it.opcode == Opcode.CHECK_CAST && it.getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()
                ?.type?.startsWith(GLASS_PACKAGE) == true }
    },
)


/**
 * The draw scope's size getter among [calls]. The scope also has a center getter with the same
 * shape, which derives its value from the size, so require a plain read of the draw context.
 */
internal fun drawScopeSizeGetter(calls: List<MethodReference>, scope: ClassDef): String {
    val name = requireExactlyOne("Compose draw scope size getter", calls
        .filter { it.definingClass == scope.type && it.parameterTypes.isEmpty() && it.returnType == "J" }
        .map { it.name }.distinct())
    val getter = requireExactlyOne("Compose draw scope size declaration", scope.methods.filter {
        it.name == name && it.returnType == "J" && it.parameterTypes.isEmpty()
    })
    if (getter.implementation?.instructions?.none { it.opcode == Opcode.INVOKE_STATIC } != true) {
        throw PatchException("Compose draw scope size getter derives its value: $name")
    }
    return name
}
