package app.crimera.patches.newx.timeline

import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import app.crimera.patches.common.requireExactlyOne
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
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

/** LayoutCoordinates, the onPlaced modifier and boundsInWindow, whose short names differ per build. */
internal data class LayoutNames(val coordinates: String, val owner: String, val onPlaced: String, val boundsOwner: String, val bounds: String)

internal fun resolveLayoutNames(): LayoutNames {
    val layout = "Landroidx/compose/ui/layout/"
    val modifier = "Landroidx/compose/ui/Modifier;"
    val classes = mutableListOf<ClassDef>()
    classDefForEach { if (it.type.startsWith(layout)) classes += it }
    fun Method.types() = parameterTypes.map(CharSequence::toString)
    fun Method.created() = instructionList().filter { it.opcode == Opcode.NEW_INSTANCE }
        .mapNotNull { it.getReference<TypeReference>()?.type }
    // onPlaced is the modifier whose node is also told its size: LayoutAwareModifierNode.
    val placed = classes.flatMap { owner ->
        owner.methods.filter {
            AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == modifier &&
                it.types() == listOf(modifier, "Lkotlin/jvm/functions/Function1;")
        }.mapNotNull { method ->
            val element = method.created().singleOrNull()?.let { classDefByOrNull(it) } ?: return@mapNotNull null
            val node = element.methods.filter { it.name != "<init>" }.flatMap { it.created() }.distinct()
                .singleOrNull()?.let { classDefByOrNull(it) } ?: return@mapNotNull null
            val coordinates = node.interfaces.mapNotNull { classDefByOrNull(it) }.firstNotNullOfOrNull { contract ->
                val methods = contract.methods.filter { it.returnType == "V" && it.parameterTypes.size == 1 }
                if (methods.none { it.types() == listOf("J") }) null
                else methods.singleOrNull { it.types().single().startsWith(layout) }?.types()?.single()
            } ?: return@mapNotNull null
            Triple(owner.type, method.name, coordinates)
        }
    }
    val (owner, onPlaced, coordinates) = requireExactlyOne("Compose onPlaced modifier", placed)
    val (boundsOwner, bounds) = requireExactlyOne("Compose bounds in window", classes.flatMap { candidate ->
        candidate.methods.filter {
            AccessFlags.STATIC.isSet(it.accessFlags) && it.types() == listOf(coordinates, "Z") &&
                it.returnType.startsWith("Landroidx/compose/ui/geometry/")
        }.map { candidate.type to it.name }
    })
    return LayoutNames(coordinates, owner, onPlaced, boundsOwner, bounds)
}

/**
 * The lazy layout result's visible rows, viewport start and end, item count, reversed flag, orientation
 * and end padding. Its constructor stores them in the order they are declared in Compose, which does not
 * depend on how R8 letters the fields.
 */
internal fun resolveLazyWindowFields(layoutInfo: String): List<String> {
    val constructor = requireExactlyOne("NewX lazy layout result constructor",
        classDefBy(layoutInfo).methods.filter { it.name == "<init>" })
    val members = constructor.implementation!!.instructions.mapNotNull { instruction ->
        instruction.takeIf { it.opcode.name.startsWith("iput") }?.getReference<FieldReference>()
            ?.takeIf { it.definingClass == layoutInfo }
    }
    val rows = requireExactlyOne("NewX lazy visible rows", members.indices.filter {
        members[it].type == "Ljava/util/List;"
    })
    val window = members.subList(rows, minOf(rows + 7, members.size))
    if (window.size != 7 || window.map { it.type.takeIf { type -> type.length == 1 } ?: "L" } !=
        listOf("L", "I", "I", "I", "Z", "L", "I")
    ) throw PatchException("NewX lazy layout result members moved")
    return window.map { it.name }
}

/** LayoutCoordinates.isAttached: the coordinator asks its tail node, unlike the other boolean. */
internal fun resolveAttachedCheck(): String {
    val contract = resolveLayoutNames().coordinates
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

/**
 * The Compose runtime members the in-app code calls by reflection. R8 renames them between X builds,
 * so all of them are read from DisposableEffect: its holder implements the lifetime observer, and the
 * effect function reads and writes the composer's remembered slot.
 */
internal data class RememberContract(
    val observer: String,
    val remembered: String,
    val forgotten: String,
    val abandoned: String,
    val read: String,
    val write: String,
    val startGroup: String,
    val endGroup: String,
    val consume: String,
)

private const val RUNTIME = "Landroidx/compose/runtime/"
private const val EFFECT_CALLBACK = "Lkotlin/jvm/functions/Function1;"

internal fun resolveRememberContract(): RememberContract {
    val effects = mutableListOf<Pair<ClassDef, ClassDef>>()
    classDefForEach { owner ->
        if (!owner.type.startsWith(RUNTIME) || owner.fields.none { it.type == EFFECT_CALLBACK }) return@classDefForEach
        val observer = owner.interfaces.singleOrNull()?.takeIf { it.startsWith(RUNTIME) }
            ?.let { classDefByOrNull(it) } ?: return@classDefForEach
        val callbacks = observer.methods.toList()
        if (callbacks.size != 3 || callbacks.any { it.returnType != "V" || it.parameterTypes.isNotEmpty() }) return@classDefForEach
        if (owner.methods.any { method -> method.calls().any { it.name == "dispose" } }) effects += owner to observer
    }
    val (effect, observer) = requireExactlyOne("Compose disposable effect", effects)
    val callbacks = effect.methods.filter { it.returnType == "V" && it.parameterTypes.isEmpty() && it.name != "<init>" }
    val remembered = requireExactlyOne("Compose remembered callback", callbacks.filter { method ->
        method.calls().any { it.definingClass == EFFECT_CALLBACK && it.name == "invoke" }
    }).name
    val forgotten = requireExactlyOne("Compose forgotten callback", callbacks.filter { method ->
        method.calls().any { it.name == "dispose" }
    }).name
    val abandoned = requireExactlyOne("Compose abandoned callback", callbacks.filter {
        it.name != remembered && it.name != forgotten
    }).name

    // Every DisposableEffect overload: construct the holder, read the slot, store the new holder.
    val reads = mutableSetOf<String>()
    val writes = mutableSetOf<String>()
    val composers = mutableSetOf<String>()
    classDefForEach { owner ->
        if (!owner.type.startsWith(RUNTIME)) return@classDefForEach
        owner.methods.filter { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.instructionList().any {
                it.opcode == Opcode.NEW_INSTANCE && it.getReference<TypeReference>()?.type == effect.type
            }
        }.forEach { method ->
            method.calls().filter { it.definingClass.startsWith(RUNTIME) }.forEach { call ->
                val parameters = call.parameterTypes.map(CharSequence::toString)
                if (parameters.isEmpty() && call.returnType == "Ljava/lang/Object;") {
                    reads += call.name
                    composers += call.definingClass
                }
                if (parameters == listOf("Ljava/lang/Object;") && call.returnType == "V") writes += call.name
            }
        }
    }
    val composer = composerImplementation(requireExactlyOne("Compose composer implementation", composers.toList()))
    val publicMethods = composer.methods.filter { AccessFlags.PUBLIC.isSet(it.accessFlags) }
    fun Method.takes(vararg types: String) = parameterTypes.map(CharSequence::toString) == types.toList()
    // startReplaceGroup is the group start that itself checks no node is expected. Its siblings
    // delegate that check or don't make it.
    val startGroup = requireExactlyOne("Compose replace group start", publicMethods.filter { method ->
        method.returnType == "V" && method.takes("I") && method.instructionList().any {
            it.getReference<StringReference>()?.string == "A call to createNode(), emitNode() or useNode() expected"
        }
    }).name
    val endGroup = requireExactlyOne("Compose group end", publicMethods.filter {
        it.returnType == "V" && it.takes("Z")
    }).name
    val consume = requireExactlyOne("Compose CompositionLocal read", publicMethods.filter { method ->
        method.returnType == "Ljava/lang/Object;" && method.parameterTypes.size == 1 &&
            method.parameterTypes.single().startsWith(RUNTIME)
    }).name
    return RememberContract(
        observer.type.removeSurrounding("L", ";").replace('/', '.'),
        remembered, forgotten, abandoned,
        requireExactlyOne("Compose remembered value read", reads.toList()),
        requireExactlyOne("Compose remembered value write", writes.toList()),
        startGroup, endGroup, consume,
    )
}

/** [type] itself, or its one implementation when calls name the Composer interface. */
private fun composerImplementation(type: String): ClassDef {
    val owner = classDefByOrNull(type) ?: throw PatchException("Compose composer missing")
    if (!AccessFlags.INTERFACE.isSet(owner.accessFlags)) return owner
    val implementations = mutableListOf<ClassDef>()
    classDefForEach { if (type in it.interfaces) implementations += it }
    return requireExactlyOne("Compose composer implementation", implementations)
}

private fun Method.calls() = instructionList().mapNotNull { it.getReference<MethodReference>() }

private const val ANIMATION = "Landroidx/compose/animation/core/"

internal data class SnapshotState(
    /** Compose's AnimationState class. */
    val animationState: String,
    /** Its field holding the observable value. */
    val valueField: String,
    /** The MutableState class, and the static factory that builds one. */
    val stateType: String,
    val factory: MethodReference,
)

/** AnimationState keeps its readable toString, which leads to the snapshot state it is built on. */
internal fun resolveSnapshotState(): SnapshotState {
    val states = mutableListOf<Pair<String, FieldReference>>()
    classDefForEach { owner ->
        if (!owner.type.startsWith(ANIMATION)) return@classDefForEach
        val toString = owner.methods.singleOrNull { it.name == "toString" && it.parameterTypes.isEmpty() }
            ?: return@classDefForEach
        val code = toString.instructionList()
        if (code.none { it.getReference<StringReference>()?.string == "AnimationState(value=" }) return@classDefForEach
        // "value" is the first thing printed, so the first runtime object read is its state.
        code.firstOrNull { it.opcode == Opcode.IGET_OBJECT && it.getReference<FieldReference>()?.type?.startsWith(RUNTIME) == true }
            ?.getReference<FieldReference>()?.let { states += owner.type to it }
    }
    val (animationState, value) = requireExactlyOne("Compose AnimationState value", states)
    val factories = mutableListOf<MethodReference>()
    classDefForEach { owner ->
        if (!owner.type.startsWith(RUNTIME)) return@classDefForEach
        owner.methods.filter { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == value.type &&
                method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
        }.forEach { factories += it }
    }
    return SnapshotState(animationState, value.name, value.type, requireExactlyOne("Compose snapshot state factory", factories))
}

/** SideEffect(effect, composer), as "class|method". Its delegating overload is skipped. */
internal fun resolveSideEffect(): String {
    // Older runtimes take the effect first and the composer second.
    val signature = listOf("Landroidx/compose/runtime/Composer;", "Lkotlin/jvm/functions/Function0;")
    val signatures = listOf(signature, signature.reversed())
    val matches = mutableListOf<Method>()
    classDefForEach { owner ->
        if (!owner.type.startsWith(RUNTIME)) return@classDefForEach
        owner.methods.filter { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
                method.parameterTypes.map(CharSequence::toString) in signatures &&
                method.calls().none { it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) in signatures }
        }.forEach { matches += it }
    }
    val effect = requireExactlyOne("Compose SideEffect", matches)
    return effect.definingClass.removeSurrounding("L", ";").replace('/', '.') + "|" + effect.name
}

/** ContentDrawScope.drawContent(): the only no-argument action on the node's content scope. */
internal fun resolveDrawContent(): String {
    val scope = "Landroidx/compose/ui/graphics/drawscope/d;"
    val names = mutableListOf<String>()
    classDefForEach { owner ->
        if (!owner.type.startsWith("Landroidx/compose/ui/node/") || scope !in owner.interfaces) return@classDefForEach
        owner.methods.filter {
            it.returnType == "V" && it.parameterTypes.isEmpty() && !AccessFlags.CONSTRUCTOR.isSet(it.accessFlags) &&
                AccessFlags.PUBLIC.isSet(it.accessFlags)
        }.forEach { names += it.name }
    }
    return requireExactlyOne("Compose drawContent", names)
}
