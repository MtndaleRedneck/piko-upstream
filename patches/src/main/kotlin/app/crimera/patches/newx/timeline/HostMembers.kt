package app.crimera.patches.newx.timeline

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import com.android.tools.smali.dexlib2.AccessFlags

private val MEMBER = Regex("""([\w$]+)(\([^)]*\))?(?::(.+))?""")

/**
 * The in-app code reflects on some host members by name. Prove each one exists on this build, so a
 * renamed member fails the patch instead of leaving a feature silently dead on the phone.
 *
 * A spec is `name` for a field or `name(parameterDescriptors)` for a method, matched exactly as reflection will, optionally followed by
 * `:descriptor` for the field or return type. Members must be public, as reflection requires.
 */
internal fun requireHostMembers(type: String, vararg specs: String) {
    specs.forEach { spec ->
        val (name, parameters, returns) = MEMBER.matchEntire(spec)?.destructured
            ?: throw PatchException("Bad host member spec: $spec")
        if (!hasMember(type, name, parameters.ifEmpty { null }?.removeSurrounding("(", ")"), returns.ifEmpty { null }, mutableSetOf())) {
            throw PatchException("NewX host member changed: $type->$spec")
        }
    }
}

private fun hasMember(type: String, name: String, parameters: String?, returns: String?, seen: MutableSet<String>): Boolean {
    if (!seen.add(type)) return false
    val owner = classDefByOrNull(type) ?: return false
    val public = AccessFlags.PUBLIC.value
    val declared = if (parameters == null) {
        owner.fields.any { it.name == name && it.accessFlags and public != 0 && (returns == null || it.type == returns) }
    } else {
        owner.methods.any {
            it.name == name && it.accessFlags and public != 0 && it.parameterTypes.joinToString("") == parameters &&
                (returns == null || it.returnType == returns)
        }
    }
    return declared || (listOfNotNull(owner.superclass) + owner.interfaces)
        .any { hasMember(it, name, parameters, returns, seen) }
}
