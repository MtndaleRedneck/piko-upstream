package app.crimera.patches.newx.timeline

import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.value.FloatEncodedValue

private const val SIZE = "Lapp/morphe/extension/newx/timeline/CompactGlassSize;"

/** X's glass bar heights in dp: the pill, the space inside its inset, and the pill once shrunk by scrolling. */
private const val PILL = 62f
private const val INNER = 54f
private const val COLLAPSED = 48f

@Suppress("unused")
val compactGlassBottomBarPatch = patch(
    name = "Compact glass navigation bar",
    description = "Make the glass pill shorter.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(
        name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(
            "12.48.1-prod.01", "12.49.0-prod.01", "12.50.0-prod.01", "12.53.0-prod.01", "12.54.3-prod.01",
        ).map { AppTarget(version = it, minSdk = 29) },
    ))
    category("Experimental")
    dependsOn(newXExtensionPatch)
    newXToggle(
        id = "newx.experimental.compact_navigation_bar", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_compact_navigation_bar"),
        order = 67, defaultValue = false, rebootApp = true,
    )
    execute {
        // Nothing here names an X class, method, field or register. The bar is X's glass package,
        // and its sizes are the dp values that package hands to Compose.
        val pillFields = mutableSetOf<String>()
        classDefForEach { classDef ->
            if (classDef.type.startsWith(GLASS_PACKAGE)) classDef.fields
                .filter { it.type == "F" && (it.initialValue as? FloatEncodedValue)?.value == PILL }
                .forEach { pillFields += "${it.definingClass}->${it.name}:F" }
        }
        val found = mutableListOf<Pair<Method, List<Pair<Int, Int>>>>()
        classDefForEach { classDef ->
            if (classDef.type.startsWith(GLASS_PACKAGE)) classDef.methods.forEach { method ->
                val sites = dimensionSites(method, pillFields)
                if (sites.isNotEmpty()) found += method to sites
            }
        }
        // The pill height is read by the renderer, its measure step and the highlight geometry.
        // Far fewer means X redrew the bar, so stop instead of shrinking only part of it.
        val count = found.sumOf { it.second.size }
        if (count < 3) throw PatchException("NewX glass bar heights moved: $count size reads found")

        found.forEach { (method, sites) ->
            val mutable = mutableClassDefBy(method.definingClass).methods.single {
                it.name == method.name && it.returnType == method.returnType &&
                    it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
            }
            sites.sortedByDescending { it.first }.forEach { (index, register) ->
                mutable.addInstructions(index + 1, """
                    invoke-static/range {v$register .. v$register}, $SIZE->dp(F)F
                    move-result v$register
                """.trimIndent())
            }
        }
    }
}

/** How a loaded height is consumed. Only these count; anything else leaves the value stock. */
private enum class Sink {
    /** Converted to pixels by Compose's Density. */
    PIXELS,

    /** Handed to a layout size modifier, or stored as a glass dp field after float math. */
    SIZE,
}

/** (instruction index, register) of every load of a bar height that is then used as a size. */
private fun dimensionSites(method: Method, pillFields: Set<String>): List<Pair<Int, Int>> {
    val body = method.implementation?.instructions?.toList() ?: return emptyList()
    fun value(instruction: Instruction): Float? = when (instruction.opcode) {
        Opcode.CONST, Opcode.CONST_HIGH16 ->
            Float.fromBits((instruction as NarrowLiteralInstruction).narrowLiteral)
                .takeIf { it == PILL || it == INNER || it == COLLAPSED }
        Opcode.SGET -> PILL.takeIf { instruction.getReference<FieldReference>()?.toString() in pillFields }
        else -> null
    }
    val loads = body.indices.mapNotNull { index ->
        val size = value(body[index]) ?: return@mapNotNull null
        val register = (body[index] as OneRegisterInstruction).registerA
        val sink = sinkOf(body, index, register) ?: return@mapNotNull null
        Load(index, register, size, sink)
    }
    // 48dp is also the ordinary touch target, declared as a modifier size. It is the shrunk pill
    // only where this method turns both it and the full pill height into pixels.
    val measuresPill = loads.any { it.size == PILL && it.sink == Sink.PIXELS }
    return loads.filter { it.size != COLLAPSED || (measuresPill && it.sink == Sink.PIXELS) }
        .map { it.index to it.register }
}

private class Load(val index: Int, val register: Int, val size: Float, val sink: Sink)

/**
 * Follows the loaded value forward through moves and float addition to what consumes it. Gives up
 * at any branch (the other path could use the value differently), when the register is overwritten,
 * or when the consumer is not a known size use.
 */
private fun sinkOf(body: List<Instruction>, load: Int, register: Int): Sink? {
    var current = register
    var index = load + 1
    while (index < body.size) {
        val instruction = body[index++]
        val opcode = instruction.opcode
        val name = opcode.name
        if (name.startsWith("if-") || name.startsWith("goto") || name.startsWith("return") ||
            name.endsWith("switch") || opcode == Opcode.THROW
        ) {
            return null
        }
        val written = (instruction as? OneRegisterInstruction)?.registerA?.takeIf { opcode.setsRegister() }
        val addition = opcode == Opcode.ADD_FLOAT || opcode == Opcode.ADD_FLOAT_2ADDR
        val moved = name.startsWith("move") && instruction is TwoRegisterInstruction && instruction.registerB == current
        when {
            moved -> current = written ?: return null
            addition && current in instruction.registersUsed -> current = written ?: return null
            written == current -> return null
            current !in instruction.registersUsed -> Unit
            opcode == Opcode.SPUT -> {
                val field = instruction.getReference<FieldReference>() ?: return null
                return Sink.SIZE.takeIf { field.type == "F" && field.definingClass.startsWith(GLASS_PACKAGE) }
            }
            else -> {
                val call = instruction.getReference<MethodReference>() ?: return null
                val static = name.startsWith("invoke-static")
                // Instance calls list the receiver first; wide arguments take two registers.
                var position = if (static) 0 else 1
                var passedAsFloat = false
                for (type in call.parameterTypes.map(CharSequence::toString)) {
                    if (type == "F" && instruction.registersUsed.getOrNull(position) == current) passedAsFloat = true
                    position += if (type == "J" || type == "D") 2 else 1
                }
                if (!passedAsFloat) return null
                // Density's dp conversions take one float and give pixels back.
                if (call.definingClass.startsWith("Landroidx/compose/ui/unit/")) {
                    return Sink.PIXELS.takeIf {
                        call.parameterTypes.size == 1 && (call.returnType == "I" || call.returnType == "F")
                    }
                }
                if (call.definingClass.startsWith("Landroidx/compose/foundation/layout/")) {
                    return Sink.SIZE.takeIf { call.returnType == "Landroidx/compose/ui/Modifier;" }
                }
                // A float helper (R8 merges the dp arithmetic into one): follow its result.
                val result = body.getOrNull(index)
                if (!static || call.returnType != "F" || result?.opcode != Opcode.MOVE_RESULT) return null
                current = (result as OneRegisterInstruction).registerA
                index++
            }
        }
    }
    return null
}
