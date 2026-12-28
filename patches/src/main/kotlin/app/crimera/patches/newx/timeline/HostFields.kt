package app.crimera.patches.newx.timeline

import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.newx.models.fieldForToStringLabel
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/*
 * Names of the host fields the in-app code reads. Each is picked by what the field holds, its type
 * or the label X's own toString prints for it, never by the obfuscated name.
 */

/** The one instance field of [type] that matches. */
internal fun onlyField(label: String, type: String, predicate: (String) -> Boolean): String =
    requireExactlyOne(label, classDefBy(type).fields.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && predicate(it.type)
    }).name

/** The field X's toString prints after [text]. */
internal fun labelledField(type: String, text: String): String =
    requireExactlyOne("toString of $type", classDefBy(type).methods.filter {
        it.name == "toString" && it.parameterTypes.isEmpty()
    }).fieldForToStringLabel(text).name

internal fun isEnumType(type: String) = classDefByOrNull(type)?.superclass == "Ljava/lang/Enum;"

/** Left, top, right and bottom of the Rect that bounds-in-window returns, in its printed order. */
internal fun resolveWindowBoundsFields(): List<String> {
    val coordinates = "Landroidx/compose/ui/layout/h0;"
    val bounds = requireExactlyOne("Compose bounds in window", classDefBy("Landroidx/compose/ui/layout/n;").methods.filter {
        it.name == "g" && it.parameterTypes.map(CharSequence::toString) == listOf(coordinates, "Z")
    }).returnType
    val toString = requireExactlyOne("Compose Rect description", classDefBy(bounds).methods.filter {
        it.name == "toString" && it.parameterTypes.isEmpty()
    })
    val names = toString.implementation!!.instructions.filter { it.opcode == Opcode.IGET }
        .mapNotNull { it.getReference<FieldReference>() }
        .filter { it.definingClass == bounds && it.type == "F" }.map { it.name }.distinct()
    requireExactlyOne("Compose Rect edges", listOf(names).filter { it.size == 4 })
    return names
}
