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
        if (usedAsSize(body, index, register)) Triple(index, register, size) else null
    }
    // 48 is also an ordinary touch target. It is the shrunk pill only beside the full pill height.
    val hasPill = loads.any { it.third == PILL }
    return loads.filter { it.third != COLLAPSED || hasPill }.map { it.first to it.second }
}

/** The first read of the loaded value passes it on as a float size, not as a count or a ratio. */
private fun usedAsSize(body: List<Instruction>, load: Int, register: Int): Boolean {
    var current = register
    for (instruction in body.subList(load + 1, body.size)) {
        if (current !in instruction.registersUsed) continue
        val name = instruction.opcode.name
        when {
            name.startsWith("move") && instruction is TwoRegisterInstruction && instruction.registerB == current ->
                current = instruction.registerA
            instruction.opcode == Opcode.SPUT || instruction.opcode == Opcode.ADD_FLOAT ||
                instruction.opcode == Opcode.ADD_FLOAT_2ADDR -> return true
            else -> {
                val call = instruction.getReference<MethodReference>() ?: return false
                // Instance calls list the receiver first; wide arguments take two registers.
                var position = if (instruction.opcode.name.startsWith("invoke-static")) 0 else 1
                for (type in call.parameterTypes.map(CharSequence::toString)) {
                    if (type == "F" && instruction.registersUsed.getOrNull(position) == current) return true
                    position += if (type == "J" || type == "D") 2 else 1
                }
                return false
            }
        }
    }
    return false
}
