package app.crimera.patches.newx.misc.customsharingdomain

import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.Method
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.fieldReference
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.inlineactions.controlFlowSuccessors
import app.crimera.patches.newx.misc.inlineactions.hasOnlyFallThroughInto
import app.crimera.patches.newx.misc.inlineactions.reachableIndicesFrom
import app.crimera.patches.newx.misc.inlineactions.provesParameterValue
import app.crimera.patches.newx.misc.inlineactions.provesValueFromInstruction
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.crimera.patches.newx.utils.Constants.SETTINGS_REGISTRY_DESCRIPTOR
import app.crimera.patches.newx.utils.editDetachedMethod
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/**
 * The native share types, all found on the build being patched: the payloads by the names X's own
 * toString prints, everything else from how the stock post menu uses them.
 */
private class ShareTypes(
    val presenter: String, val menu: String, val post: String, val item: String, val args: String,
    val scribe: String, val sharer: String, val menuArgs: String, val postArgs: String,
    val nativeArgs: String, val nativeShare: String, val sharerField: String, val scribeField: String,
)

private lateinit var types: ShareTypes

private fun shareType(label: String): ClassDef {
    val matches = mutableListOf<ClassDef>()
    classDefForEach { classDef ->
        if (!classDef.type.startsWith("Lcom/x/share/")) return@classDefForEach
        if (classDef.methods.any { method ->
                method.name == "toString" && method.implementation?.instructions?.any {
                    it.getReference<StringReference>()?.string?.startsWith(label) == true
                } == true
            }
        ) matches += classDef
    }
    return requireExactlyOne("NewX share type printing $label", matches)
}

private fun Method.calls() = implementation?.instructions?.mapNotNull { it.getReference<MethodReference>() }.orEmpty()

private fun resolveShareTypes(): Pair<ClassDef, Method> {
    val menu = shareType("ShareArgs(shareItem=").type
    val args = shareType("SystemShareArgs(shareItem=").type
    val postClass = shareType("SharePost(post=")
    val post = postClass.type
    val item = requireExactlyOne("NewX share item interface", postClass.interfaces)
    val dispatchers = mutableListOf<Pair<ClassDef, Method>>()
    classDefForEach { classDef ->
        if (!classDef.type.startsWith("Lcom/x/inlineactionbar/")) return@classDefForEach
        classDef.methods.forEach { method ->
            val built = method.calls().filter { it.name == "<init>" }.map { it.definingClass }.toSet()
            if (menu in built && args in built && post in built) dispatchers += classDef to method
        }
    }
    val (owner, method) = requireExactlyOne("NewX post action dispatcher", dispatchers)
    val presenter = owner.type
    if (method.parameterTypes.firstOrNull()?.toString() != presenter) {
        throw PatchException("NewX post action dispatcher no longer receives its presenter")
    }
    val calls = method.calls()
    fun constructorOf(type: String, label: String, filter: (MethodReference) -> Boolean = { true }) =
        requireExactlyOne(label, calls.filter { it.definingClass == type && it.name == "<init>" && filter(it) }
            .map { it.toString() }.distinct())
    val nativeArgs = constructorOf(args, "NewX system share payload constructor")
    val menuArgs = constructorOf(menu, "NewX share menu payload constructor")
    val postArgs = constructorOf(post, "NewX share post item constructor")
    val nativeParameters = calls.first { it.toString() == nativeArgs }.parameterTypes.map(CharSequence::toString)
    if (nativeParameters.size != 2 || nativeParameters[0] != item) {
        throw PatchException("NewX system share payload constructor changed")
    }
    val scribe = nativeParameters[1]
    val share = requireExactlyOne("NewX system share launch", calls.filter {
        it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(args)
    }.distinctBy { it.toString() })
    val sharer = share.definingClass
    val accepted = setOf(sharer) + classDefBy(sharer).interfaces
    val sharerField = requireExactlyOne("NewX share launcher field", owner.fields.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.type in accepted
    }).toString()
    val scribeField = requireExactlyOne("NewX share metadata field", owner.fields.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == scribe
    }).toString()
    types = ShareTypes(presenter, menu, post, item, args, scribe, sharer, menuArgs, postArgs,
        nativeArgs, share.toString(), sharerField, scribeField)
    return owner to method
}

@Suppress("unused")
val newXDirectSystemSharePatch = patch(
    name = "NewX: Open system share directly",
    description = "Open Android's share sheet directly from the Share button on a post.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(COMPATIBILITY_NEW_X.excluding(
        *COMPATIBILITY_NEW_X.targets.map { it.version }.filter { it != "12.53.0-prod.01" && it != "12.54.3-prod.01" }.toTypedArray(),
    ))
    category("Experimental")
    val setting = newXToggle(
        id = "newx.links.direct_system_share",
        category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_direct_system_share"),
        order = 71,
        defaultValue = false,
    )

    execute {
        val (owner, dispatcher) = resolveShareTypes()
        val method = mutableClassDefBy(owner).methods.single { it.toString() == dispatcher.toString() }
        val plan = resolveDirectSharePlan(method, owner)
        // The metadata comes from stock's live snapshot. The same presenter's constructor-only
        // launcher field is read again because the menu arm can reuse the snapshot register.
        // Off and unsupported launchers continue directly to the original menu.
        mutableClassDefBy(owner).editDetachedMethod(method) { draft ->
            draft.insertHook(
                plan.index,
                excludedRegisters = listOf(plan.presenter, plan.post, plan.scribe),
                relocateBranchTargets = false,
            ) {
                val launcher = scratchRegister(RegisterLimit.FOUR_BIT)
                val meta = scratchRegister(RegisterLimit.FOUR_BIT)
                val args = scratchRegister(RegisterLimit.FOUR_BIT)
                constString(launcher, setting.id)
                invokeStatic(methodReference("$SETTINGS_REGISTRY_DESCRIPTOR->getBooleanOrDefault(Ljava/lang/String;)Z"), launcher)
                moveResult(launcher, "Z")
                ifEqz(launcher, Target.Original)
                iget(launcher, plan.presenter, fieldReference(types.sharerField))
                instanceOf(meta, launcher, types.sharer)
                ifEqz(meta, Target.Original)
                checkCast(launcher, types.sharer)
                move(meta, plan.scribe, types.scribe)
                newInstance(args, types.args)
                invokeDirect(methodReference(types.nativeArgs), args, plan.post, meta)
                invokeVirtual(methodReference(types.nativeShare), launcher, args)
                returnVoid()
            }
        }
    }
}

private data class DirectSharePlan(val index: Int, val presenter: Int, val post: Int, val scribe: Int)

/** Resolve the complete native route before opening the edit. No selection or compatibility broadening. */
private fun resolveDirectSharePlan(method: MutableMethod, owner: ClassDef): DirectSharePlan {
    val body = method.instructions
    fun calls(signature: String) = body.indices.filter {
        body[it].getReference<MethodReference>()?.toString() == signature
    }
    val menu = requireExactlyOne("NewX stock post menu payload", calls(types.menuArgs))
    val nativeArgs = requireExactlyOne("NewX stock system sharing payload", calls(types.nativeArgs))
    val nativeShare = requireExactlyOne("NewX stock system share launch", calls(types.nativeShare))
    val menuStart = requireExactlyOne("NewX normal share menu allocation", (0 until menu).filter {
        body[it].opcode == Opcode.NEW_INSTANCE && body[it].getReference<TypeReference>()?.type == types.menu
    })
    val post = requireExactlyOne("NewX validated post share item", calls(types.postArgs).filter { it in (menuStart + 1) until menu })
    val gate = requireExactlyOne("NewX post permission check", (0 until menuStart).filter {
        body[it].getReference<MethodReference>()?.let { check ->
            check.definingClass.startsWith("Lcom/x/subsystem/limitedactions/") && check.parameterTypes.size == 2 &&
                check.returnType.startsWith("Lcom/x/models/limitedactions/")
        } == true
    })
    val original = body[post + 1] as? TwoRegisterInstruction
    if (!(gate < menuStart && post < menu && menu < nativeArgs && nativeArgs < nativeShare) ||
        original?.opcode != Opcode.IGET_OBJECT ||         original.getReference<FieldReference>()?.let {
            it.definingClass == types.presenter && it.type == "Lkotlin/jvm/functions/Function0;"
        } != true ||
        body[post].opcode != Opcode.INVOKE_DIRECT ||
        !sameNativeDispatchOperands(body, nativeArgs, nativeShare) ||
        method.implementation?.tryBlocks?.isEmpty() != true ||
        !method.hasOnlyFallThroughInto(post + 1) ||
        body[post].registersUsed.isEmpty()) {
        throw PatchException("NewX normal post sharing branch no longer matches the verified target")
    }
    // Register allocation differs between builds; read it from the stock instructions.
    val presenterRegister = original.registerB
    val postRegister = body[post].registersUsed.first()
    val menuRegisters = body[menu].registersUsed.toList()
    val nativeRegisters = body[nativeArgs].registersUsed.toList()
    val dispatchRegisters = body[nativeShare].registersUsed.toList()
    if (menuRegisters.size != (method.instructions[menu].getReference<MethodReference>()!!.parameterTypes.size + 1) || nativeRegisters.size != 3 || dispatchRegisters.size != 2 ||
        !method.provesParameterValue(post + 1, presenterRegister, method.p0Register)
    ) throw PatchException("NewX share call operands or presenter origin changed")

    fun proveAllocation(type: String, start: Int, constructor: Int, receiver: Int): Int {
        val allocation = requireExactlyOne("NewX share allocation for $type", (start until constructor).filter { i ->
            body[i].opcode == Opcode.NEW_INSTANCE && body[i].getReference<TypeReference>()?.type == type &&
                body[i].registersUsed.singleOrNull() == receiver
        })
        if (!method.provesValueFromInstruction(allocation, receiver, constructor, receiver)) {
            throw PatchException("NewX share allocation does not reach its constructor on every path: $type")
        }
        return allocation
    }
    // Both the original post menu and the existing native system-share arm must consume their own
    // initialized stock Post item. Do not accept an alias that only matches on one incoming edge.
    val normalPost = proveAllocation(types.post, menuStart + 1, post, postRegister)
    val nativePostCtor = requireExactlyOne("NewX native system-share post item", calls(types.postArgs).filter {
        it in (menu + 1) until nativeArgs
    })
    val nativePost = proveAllocation(types.post, menu + 1, nativePostCtor, nativeRegisters[1])
    val nativePayload = proveAllocation(types.args, menu + 1, nativeArgs, nativeRegisters[0])
    fun provePresenterField(field: String, sites: List<Pair<Int, Int>>): Boolean {
        val candidates = (0 until menuStart).filter { i ->
            val read = body[i] as? TwoRegisterInstruction
            read?.opcode == Opcode.IGET_OBJECT &&
                read.getReference<FieldReference>()?.toString() == field &&
                method.provesParameterValue(i, read.registerB, method.p0Register)
        }
        val i = candidates.singleOrNull() ?: return false
        val read = body[i] as TwoRegisterInstruction
        return sites.all { (at, operand) -> method.provesValueFromInstruction(i, read.registerA, at, operand) }
    }
    // Resolve the live metadata snapshot from the move into the stock menu operand.
    val menuScribe = (post + 1 until menu).mapNotNull { i ->
        val op = body[i] as? TwoRegisterInstruction ?: return@mapNotNull null
        op.takeIf { it.opcode in OBJECT_MOVES && it.registerA == menuRegisters[2] }?.registerB
    }.singleOrNull() ?: throw PatchException("Missing unique stock menu metadata snapshot")
    val edges = method.controlFlowSuccessors() ?: throw PatchException("Cannot decode stock Share flow")
    if (body[nativePostCtor].opcode != Opcode.INVOKE_DIRECT ||
        body[nativePostCtor].registersUsed.firstOrNull() != nativeRegisters[1] ||
        !method.provesValueFromInstruction(normalPost, postRegister, post + 1, postRegister) ||
        !method.provesValueFromInstruction(normalPost, postRegister, menu, menuRegisters[1]) ||
        !method.provesValueFromInstruction(nativePost, nativeRegisters[1], nativeArgs, nativeRegisters[1]) ||
        !method.provesValueFromInstruction(nativePayload, nativeRegisters[0], nativeShare, dispatchRegisters[1])
    ) throw PatchException("NewX share operand failed its all-path allocation check")
    val routes = listOf(
        Triple(normalPost, post, post + 1),
        Triple(normalPost, post, menu),
        Triple(nativePost, nativePostCtor, nativeArgs),
        Triple(nativePayload, nativeArgs, nativeShare),
    )
    if (routes.any { (allocation, constructor, use) -> !passesConstructor(edges, allocation, constructor, use) }) {
        throw PatchException("NewX share use can bypass its verified constructor")
    }
    if (!provePresenterField(types.scribeField, listOf(post + 1 to menuScribe, menu to menuRegisters[2], nativeArgs to nativeRegisters[2]))) {
        throw PatchException("NewX share metadata snapshot failed its all-path check")
    }
    if (!provePresenterField(types.sharerField, listOf(nativeShare to dispatchRegisters[0])) ||
        !hasConstructorOnlyLauncher(owner)) {
        throw PatchException("NewX launcher is not the same constructor-initialized presenter field")
    }
    return DirectSharePlan(post + 1, presenterRegister, postRegister, menuScribe)
}

/** The single normal initializer stores the final field on this before any call can hand this away. */
internal fun hasConstructorOnlyLauncher(owner: ClassDef): Boolean {
    if (owner.type != types.presenter || owner.superclass != "Ljava/lang/Object;") return false
    val field = owner.fields.singleOrNull { it.toString() == types.sharerField } ?: return false
    if (!AccessFlags.FINAL.isSet(field.accessFlags) || AccessFlags.STATIC.isSet(field.accessFlags)) return false
    val constructor = owner.methods.singleOrNull { it.name == "<init>" } ?: return false
    val stores = owner.methods.flatMap { method ->
        method.implementation?.instructions?.withIndex()?.mapNotNull { (i, insn) ->
            if (insn.opcode in FIELD_STORES && insn.getReference<FieldReference>()?.toString() == types.sharerField) {
                method to i
            } else null
        }.orEmpty()
    }
    val store = stores.singleOrNull()?.takeIf { it.first == constructor }?.second ?: return false
    val code = constructor.implementation?.instructions?.toList() ?: return false
    val edges = constructor.controlFlowSuccessors() ?: return false
    if (edges[store] != listOf(store + 1) ||
        edges.reachableIndicesFrom(store + 1)?.let { store in it } != false) return false
    val write = code[store] as? TwoRegisterInstruction ?: return false
    if (write.opcode != Opcode.IPUT_OBJECT || !constructor.provesParameterValue(store, write.registerB, constructor.p0Register)) return false
    var calledObjectConstructor = false
    for (i in 0 until store) {
        val insn = code[i]
        if (edges[i] != listOf(i + 1)) return false
        val method = insn.getReference<MethodReference>()?.toString()
        when {
            insn.opcode in CONSTRUCTOR_MOVES -> Unit
            insn.opcode in FIELD_STORES -> {
                val put = insn as? TwoRegisterInstruction ?: return false
                if (!calledObjectConstructor || insn.getReference<FieldReference>()?.definingClass != owner.type ||
                    !constructor.provesParameterValue(i, put.registerB, constructor.p0Register)) return false
            }
            insn.opcode == Opcode.INVOKE_VIRTUAL && method == "Ljava/lang/Object;->getClass()Ljava/lang/Class;" -> {
                // This non-overridable prologue null check has no publication side effect.
                if (calledObjectConstructor) return false
            }
            insn.opcode == Opcode.INVOKE_DIRECT && method == "Ljava/lang/Object;-><init>()V" -> {
                val receiver = insn.registersUsed.singleOrNull() ?: return false
                if (calledObjectConstructor || !constructor.provesParameterValue(i, receiver, constructor.p0Register)) return false
                calledObjectConstructor = true
            }
            else -> return false
        }
    }
    return calledObjectConstructor
}

private val FIELD_STORES = setOf(Opcode.IPUT, Opcode.IPUT_OBJECT, Opcode.IPUT_WIDE, Opcode.IPUT_BOOLEAN,
    Opcode.IPUT_BYTE, Opcode.IPUT_CHAR, Opcode.IPUT_SHORT)
private val CONSTRUCTOR_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)
private val OBJECT_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

/** No normal path may go from entry or any repetition of this allocation to use without the constructor. */
internal fun passesConstructor(edges: List<List<Int>>, allocation: Int, constructor: Int, use: Int): Boolean {
    if (listOf(allocation, constructor, use).any { it !in edges.indices } ||
        allocation == constructor || constructor == use || allocation == use ||
        edges[constructor] != listOf(constructor + 1)) return false
    val withoutConstructor = edges.mapIndexed { i, successors ->
        if (i == constructor) emptyList() else successors
    }
    val fromEntry = withoutConstructor.reachableIndicesFrom(0) ?: return false
    val fromAllocation = withoutConstructor.reachableIndicesFrom(allocation) ?: return false
    val withConstructor = edges.reachableIndicesFrom(allocation) ?: return false
    return use in withConstructor && use !in fromEntry && use !in fromAllocation
}

/** Confirm the stock constructed payload is the same value sent to the checked launcher. */
private fun sameNativeDispatchOperands(body: List<Instruction>, constructor: Int, dispatch: Int): Boolean {
    val ctor = body[constructor]
    val send = body[dispatch]
    val args = ctor.registersUsed.toList()
    val sent = send.registersUsed.toList()
    val copy = body.getOrNull(constructor + 1) as? TwoRegisterInstruction ?: return false
    val cast = body.getOrNull(dispatch - 1) ?: return false
    val continuation = body.getOrNull(dispatch + 1) ?: return false
    return ctor.opcode == Opcode.INVOKE_DIRECT && send.opcode == Opcode.INVOKE_VIRTUAL &&
        args.size == 3 && args.distinct().size == args.size && sent.size == 2 &&
        sent[1] == args[0] && sent[0] !in args && dispatch == constructor + 3 &&
        copy.opcode in OBJECT_MOVES &&
        copy.registerA == sent[0] && copy.registerB !in args && copy.registerA != copy.registerB &&
        cast.opcode == Opcode.CHECK_CAST && cast.registersUsed.singleOrNull() == sent[0] &&
        cast.getReference<TypeReference>()?.type == types.sharer && continuation.opcode == Opcode.RETURN_VOID
}
