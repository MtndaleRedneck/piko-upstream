package app.crimera.patches.newx.models

import app.crimera.bytecode.Target
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.newx.misc.inlineactions.destinationRegisterOrNull
import app.crimera.patches.newx.utils.Constants.SETTINGS_REGISTRY_DESCRIPTOR
import app.morphe.patcher.util.registersUsed
import app.morphe.util.cloneMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.crimera.bytecode.Block
import app.crimera.patches.common.semantic.ModelFieldAccessor as SharedModelFieldAccessor
import app.crimera.patches.common.semantic.fieldForBooleanToStringLabel as sharedFieldForBooleanToStringLabel
import app.crimera.patches.common.semantic.fieldForToStringLabel as sharedFieldForToStringLabel
import app.crimera.patches.common.semantic.fieldForToStringLabelOrNull as sharedFieldForToStringLabelOrNull
import app.crimera.patches.common.semantic.fieldForToStringName as sharedFieldForToStringName
import app.crimera.patches.common.semantic.fieldForToStringNameOrNull as sharedFieldForToStringNameOrNull
import app.crimera.patches.common.semantic.patchBooleanAccessorGetter as sharedPatchBooleanAccessorGetter
import app.crimera.patches.common.semantic.patchBooleanFieldGetter as sharedPatchBooleanFieldGetter
import app.crimera.patches.common.semantic.patchBooleanMethodGetter as sharedPatchBooleanMethodGetter
import app.crimera.patches.common.semantic.patchBridge as sharedPatchBridge
import app.crimera.patches.common.semantic.patchObjectAccessorGetter as sharedPatchObjectAccessorGetter
import app.crimera.patches.common.semantic.patchObjectFieldGetter as sharedPatchObjectFieldGetter
import app.crimera.patches.common.semantic.patchObjectMethodGetter as sharedPatchObjectMethodGetter
import app.crimera.patches.common.semantic.patchWideAccessorGetter as sharedPatchWideAccessorGetter
import app.crimera.patches.common.semantic.patchWideFieldGetter as sharedPatchWideFieldGetter
import app.crimera.patches.common.semantic.patchWideMethodGetter as sharedPatchWideMethodGetter
import app.crimera.patches.common.semantic.readModelAccessor as sharedReadModelAccessor
import app.crimera.patches.common.semantic.requireBridge as sharedRequireBridge
import app.crimera.patches.common.semantic.requireGetter as sharedRequireGetter
import app.crimera.patches.common.semantic.requirePublicFields as sharedRequirePublicFields
import app.crimera.patches.common.semantic.requireSingle as sharedRequireSingle
import app.crimera.patches.common.semantic.requireSingleInstanceField as sharedRequireSingleInstanceField
import app.crimera.patches.common.semantic.resolveCurrentMethod as sharedResolveCurrentMethod
import app.crimera.patches.common.semantic.resolveFieldAccessor as sharedResolveFieldAccessor
import app.crimera.patches.common.semantic.resolveMutableMethodOwner as sharedResolveMutableMethodOwner
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val OBJECT_DESCRIPTOR = "Ljava/lang/Object;"

internal typealias ModelFieldAccessor = SharedModelFieldAccessor

internal fun Fingerprint.requireSingle(target: String): Match =
    this.sharedRequireSingle("NewX $target")

private inline fun <T> withNewXDiagnostic(block: () -> T): T {
    try {
        return block()
    } catch (exception: PatchException) {
        val detail = exception.message?.takeIf { it.isNotBlank() } ?: "semantic resolution failed"
        if (detail.startsWith("NewX ")) throw exception
        throw PatchException("NewX $detail", exception)
    }
}

internal fun Match.fieldForToStringLabel(label: String): FieldReference =
    withNewXDiagnostic { this.sharedFieldForToStringLabel(label) }

internal fun Method.fieldForToStringLabel(label: String): FieldReference =
    withNewXDiagnostic { this.sharedFieldForToStringLabel(label) }

/** Resolves a field by its Kotlin name, whether `toString()` prints it first (`"($fieldName="`) or later. */
internal fun Method.fieldForToStringName(fieldName: String): FieldReference =
    withNewXDiagnostic { this.sharedFieldForToStringName(fieldName) }

internal fun Method.fieldForToStringNameOrNull(fieldName: String): FieldReference? =
    withNewXDiagnostic { this.sharedFieldForToStringNameOrNull(fieldName) }

internal fun Method.fieldForToStringLabelOrNull(label: String): FieldReference? =
    withNewXDiagnostic { this.sharedFieldForToStringLabelOrNull(label) }

internal fun Match.fieldForBooleanToStringLabel(label: String): FieldReference =
    withNewXDiagnostic { this.sharedFieldForBooleanToStringLabel(label) }

internal fun ClassDef.requireSingleInstanceField(
    type: String,
    semanticName: String,
): FieldReference =
    withNewXDiagnostic { this.sharedRequireSingleInstanceField(type, semanticName) }

internal fun MutableClass.requirePublicFields(fields: List<FieldReference>) =
    withNewXDiagnostic { this.sharedRequirePublicFields(fields) }

internal fun MutableClass.resolveFieldAccessor(
    field: FieldReference,
    semanticName: String,
): ModelFieldAccessor =
    withNewXDiagnostic { this.sharedResolveFieldAccessor(field, semanticName) }

internal fun MutableClass.requireGetter(
    field: FieldReference,
    semanticName: String,
): MethodReference =
    withNewXDiagnostic { this.sharedRequireGetter(field, semanticName) }

internal fun Block.readModelAccessor(
    accessor: ModelFieldAccessor,
    receiver: Int,
    destination: Int = receiver,
) = withNewXDiagnostic {
    this.sharedReadModelAccessor(accessor, receiver, destination)
}

internal fun MutableClass.patchObjectFieldGetter(
    name: String,
    ownerDescriptor: String,
    field: FieldReference,
    returnType: String = OBJECT_DESCRIPTOR,
) = withNewXDiagnostic {
    this.sharedPatchObjectFieldGetter(name, ownerDescriptor, field, returnType)
}

internal fun MutableClass.patchObjectMethodGetter(
    name: String,
    ownerDescriptor: String,
    getter: MethodReference,
    returnType: String = OBJECT_DESCRIPTOR,
) = withNewXDiagnostic {
    this.sharedPatchObjectMethodGetter(name, ownerDescriptor, getter, returnType)
}

internal fun MutableClass.patchObjectAccessorGetter(
    name: String,
    ownerDescriptor: String,
    accessor: ModelFieldAccessor,
    returnType: String = OBJECT_DESCRIPTOR,
) = withNewXDiagnostic {
    this.sharedPatchObjectAccessorGetter(name, ownerDescriptor, accessor, returnType)
}

internal fun MutableClass.patchBooleanFieldGetter(
    name: String,
    ownerDescriptor: String,
    field: FieldReference,
) = withNewXDiagnostic {
    this.sharedPatchBooleanFieldGetter(name, ownerDescriptor, field)
}

internal fun MutableClass.patchBooleanMethodGetter(
    name: String,
    ownerDescriptor: String,
    getter: MethodReference,
) = withNewXDiagnostic {
    this.sharedPatchBooleanMethodGetter(name, ownerDescriptor, getter)
}

internal fun MutableClass.patchBooleanAccessorGetter(
    name: String,
    ownerDescriptor: String,
    accessor: ModelFieldAccessor,
) = withNewXDiagnostic {
    this.sharedPatchBooleanAccessorGetter(name, ownerDescriptor, accessor)
}

internal fun MutableClass.patchWideFieldGetter(
    name: String,
    ownerDescriptor: String,
    field: FieldReference,
) = withNewXDiagnostic {
    this.sharedPatchWideFieldGetter(name, ownerDescriptor, field)
}

internal fun MutableClass.patchWideMethodGetter(
    name: String,
    ownerDescriptor: String,
    getter: MethodReference,
) = withNewXDiagnostic {
    this.sharedPatchWideMethodGetter(name, ownerDescriptor, getter)
}

internal fun MutableClass.patchWideAccessorGetter(
    name: String,
    ownerDescriptor: String,
    accessor: ModelFieldAccessor,
) = withNewXDiagnostic {
    this.sharedPatchWideAccessorGetter(name, ownerDescriptor, accessor)
}

internal fun MutableClass.requireBridge(
    name: String,
    parameters: String,
    returnType: String,
): MutableMethod =
    withNewXDiagnostic { this.sharedRequireBridge(name, parameters, returnType) }

internal fun MutableMethod.patchBridge(block: Block.() -> Unit) =
    withNewXDiagnostic { this.sharedPatchBridge(block) }

internal fun MethodReference.resolveCurrentMethod(label: String): Method =
    withNewXDiagnostic { this.sharedResolveCurrentMethod(label) }

internal fun MethodReference.resolveMutableMethodOwner(label: String): Pair<MutableClass, MutableMethod> =
    withNewXDiagnostic { this.sharedResolveMutableMethodOwner(label) }

internal fun MethodReference.toSmaliDescriptor(): String =
    "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

internal fun MutableClass.patchInstanceOfBridge(
    name: String,
    targetDescriptor: String,
) {
    val bridge = requireBridge(name, OBJECT_DESCRIPTOR, "Z")
    bridge.patchBridge {
        val receiver = bridge.p0Register
        instanceOf(receiver, receiver, targetDescriptor)
        returnValue(receiver)
    }
}

internal fun MutableClass.replaceBridge(
    name: String,
    parameters: String,
    returnType: String,
    minLocals: Int = 0,
    additionalRegisters: Int = 0,
    clearBody: Boolean = true,
    block: Block.(MutableMethod) -> Unit,
): MutableMethod {
    val original = requireBridge(name, parameters, returnType)
    val impl = original.implementation
        ?: throw PatchException("NewX bridge $type->$name($parameters)$returnType has no implementation")
    val paramWords = parseDescriptorParameters(parameters).sumOf { if (it == "J" || it == "D") 2 else 1 }
    val currentLocals = impl.registerCount - paramWords
    val growBy = maxOf(additionalRegisters, minLocals - currentLocals, 0)
    val target: MutableMethod = if (growBy > 0) {
        original.cloneMutable(additionalRegisters = growBy).also { grown ->
            methods.remove(original)
            methods.add(grown)
        }
    } else {
        original
    }
    if (clearBody) {
        val mutableImpl = target.implementation
            ?: throw PatchException("NewX bridge $type->$name($parameters)$returnType has no implementation")
        for (i in mutableImpl.instructions.lastIndex downTo 0) {
            mutableImpl.removeInstruction(i)
        }
    }
    target.insertHook(index = 0, relocateBranchTargets = false) { block(target) }
    return target
}

private fun parseDescriptorParameters(parameters: String): List<String> {
    val result = mutableListOf<String>()
    var i = 0
    while (i < parameters.length) {
        val start = i
        while (parameters[i] == '[') i++
        if (parameters[i] == 'L') {
            i = parameters.indexOf(';', i) + 1
        } else {
            i++
        }
        result += parameters.substring(start, i)
    }
    return result
}

internal fun MutableClass.clearFieldsInConstructorWhenEnabled(
    settingId: String,
    fields: List<FieldReference>,
    label: String,
) {
    fields.forEach { field ->
        if (!field.type.startsWith("L") && field.type != "Z") {
            throw PatchException("Expected object or boolean field for $label, got $field")
        }
    }
    val constructor = requireExactlyOne(
        "$label constructor",
        methods.filter { method ->
            if (method.name != "<init>") return@filter false
            val insns = method.implementation?.instructions.orEmpty()
            fields.all { field ->
                val expectedOpcode = if (field.type == "Z") Opcode.IPUT_BOOLEAN else Opcode.IPUT_OBJECT
                insns.any {
                    it.opcode == expectedOpcode &&
                        it.getReference<FieldReference>()?.toString() == field.toString()
                }
            }
        },
    ) { it.toString() }
    val impl = constructor.implementation
        ?: throw PatchException("$label constructor has no implementation: $constructor")
    if (impl.registerCount < 2) {
        throw PatchException("$label constructor needs at least 2 registers: ${impl.registerCount}")
    }
    val thisRegister = constructor.p0Register
    val constructorInstructions = constructor.instructions.toList()
    if (constructorInstructions.any { insn ->
            val dst = insn.destinationRegisterOrNull() ?: return@any false
            dst == thisRegister || (insn.opcode.setsWideRegister() && dst + 1 == thisRegister)
        }
    ) {
        throw PatchException("$label constructor overwrites receiver register v$thisRegister: $constructor")
    }
    val returnIndices = constructorInstructions.indices
        .filter { constructorInstructions[it].opcode == Opcode.RETURN_VOID }
        .sortedDescending()
    if (returnIndices.isEmpty()) {
        throw PatchException("$label constructor has no return-void instruction: $constructor")
    }
    val receiverReg = if (thisRegister <= 15) thisRegister else 0
    val scratchReg = if (thisRegister <= 15) (if (thisRegister == 0) 1 else 0) else 1
    returnIndices.forEach { returnIndex ->
        constructor.insertHook(index = returnIndex, relocateBranchTargets = true) {
            constString(scratchReg, settingId)
            invokeStatic(
                methodReference("$SETTINGS_REGISTRY_DESCRIPTOR->getBooleanOrDefault(Ljava/lang/String;)Z"),
                scratchReg,
            )
            moveResult(scratchReg, "Z")
            ifEqz(scratchReg, Target.Original)
            if (thisRegister > 15) move(receiverReg, thisRegister, type)
            constInt(scratchReg, 0)
            fields.forEach { field -> iput(scratchReg, receiverReg, field) }
        }
    }
}

private const val STRING_DESCRIPTOR = "Ljava/lang/String;"

/**
 * Builds a package-agnostic, field-order-agnostic `toString()` fingerprint for a Kotlin data class.
 *
 * Anchors on `"$className("` (never `"$className(firstField="`, which breaks whenever upstream
 * prepends a field) and verifies that every [requiredFieldNames] entry resolves in `toString()`
 * whether it is first (`"($field="`) or subsequent (`", $field="`), including R8-outlined helpers.
 */
internal fun toStringModelFingerprint(
    className: String,
    vararg requiredFieldNames: String,
): Fingerprint =
    Fingerprint(
        name = "toString",
        returnType = STRING_DESCRIPTOR,
        parameters = emptyList(),
        filters = listOf(string("$className(", comparison = StringComparisonType.STARTS_WITH)),
        custom = { method, _ ->
            requiredFieldNames.all { fieldName ->
                method.fieldForToStringNameOrNull(fieldName) != null
            }
        },
    )
