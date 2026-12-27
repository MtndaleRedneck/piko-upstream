package app.crimera.patches.newx.timeline

import app.crimera.patches.common.requireExactlyOne
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val UI_MODIFIER = "Landroidx/compose/ui/Modifier;"
private const val BLOCK = "Lkotlin/jvm/functions/Function1;"

private fun Method.instructionList() = implementation?.instructions?.toList().orEmpty()

/**
 * Compose's Modifier.drawWithContent. Its siblings drawBehind and drawWithCache share the signature;
 * only this one's node runs the block without ever calling drawContent itself.
 */
internal fun resolveDrawWithContent(): Pair<String, String> {
    val matches = mutableListOf<Pair<String, String>>()
    classDefForEach { owner ->
        if (!owner.type.startsWith("Landroidx/compose/ui/draw/")) return@classDefForEach
        owner.methods.filter { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == UI_MODIFIER &&
                method.parameterTypes.map(CharSequence::toString) == listOf(UI_MODIFIER, BLOCK)
        }.forEach { method ->
            val element = method.instructionList().filter { it.opcode == Opcode.NEW_INSTANCE }
                .mapNotNull { it.getReference<TypeReference>()?.type }.singleOrNull() ?: return@forEach
            val node = classDefByOrNull(element)?.methods
                ?.filter { it.parameterTypes.isEmpty() && it.returnType.startsWith("Landroidx/compose/ui/") }
                ?.flatMap { it.instructionList() }
                ?.filter { it.opcode == Opcode.NEW_INSTANCE }
                ?.mapNotNull { it.getReference<TypeReference>()?.type }
                ?.singleOrNull() ?: return@forEach
            val draws = classDefByOrNull(node)?.methods?.filter { candidate ->
                candidate.returnType == "V" && candidate.parameterTypes.size == 1 && candidate.instructionList().any {
                    it.getReference<MethodReference>()?.toString() == "$BLOCK->invoke(Ljava/lang/Object;)Ljava/lang/Object;"
                }
            }.orEmpty()
            val onlyBlock = draws.singleOrNull()?.instructionList()?.none { instruction ->
                val call = instruction.getReference<MethodReference>()
                call != null && call.parameterTypes.isEmpty() && call.returnType == "V" &&
                    call.definingClass.startsWith("Landroidx/compose/ui/node/")
            }
            if (onlyBlock == true) matches += owner.type to method.name
        }
    }
    return requireExactlyOne("Compose drawWithContent modifier", matches)
}

/** LayoutCoordinates.isAttached: the coordinator asks its tail node, unlike the other boolean. */
internal fun resolveAttachedCheck(): String {
    val contract = "Landroidx/compose/ui/layout/h0;"
    val names = classDefByOrNull(contract)?.methods
        ?.filter { it.parameterTypes.isEmpty() && it.returnType == "Z" }?.map { it.name }.orEmpty()
    val coordinators = mutableListOf<ClassDef>()
    classDefForEach { if (it.type.startsWith("Landroidx/compose/ui/node/") && contract in it.interfaces) coordinators += it }
    return requireExactlyOne("LayoutCoordinates attachment check", names.filter { name ->
        coordinators.any { owner ->
            owner.methods.any { method ->
                method.name == name && method.parameterTypes.isEmpty() && method.returnType == "Z" &&
                    method.instructionList().let { body ->
                        body.any { it.opcode == Opcode.INVOKE_VIRTUAL } && body.any { it.opcode == Opcode.IGET_BOOLEAN }
                    }
            }
        }
    })
}
