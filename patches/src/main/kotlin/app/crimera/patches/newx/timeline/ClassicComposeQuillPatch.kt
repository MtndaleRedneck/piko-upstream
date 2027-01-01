package app.crimera.patches.newx.timeline

import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import app.crimera.patches.newx.misc.inlineactions.provesValueFromInstructionOnSourcePaths
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.settings.settingStrings
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.literal
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import app.morphe.patcher.util.getReference
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.registersUsed
import app.crimera.patches.newx.misc.inlineactions.controlFlowSuccessors
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val ICONS_PACKAGE = "Lcom/x/icons/"
private const val COMPOSE_ICON_DRAWABLE = "ic_vector_plus"
private const val QUILL_ICON_DRAWABLE = "ic_vector_feather"
private const val COMPOSE_LABEL_STRING = "tweet_fab_item"
internal const val COMPOSE_ICON_SELECT = "Lapp/morphe/extension/newx/timeline/ClassicComposeIcon;->select(Ljava/lang/Object;)Ljava/lang/Object;"

/** The stock icon catalog entry backed by the plus drawable. */
private object ComposeIconCatalogFingerprint : Fingerprint(
    definingClass = ICONS_PACKAGE,
    name = "<clinit>",
    filters = listOf(literal({ resourceId(ResourceType.DRAWABLE, COMPOSE_ICON_DRAWABLE) })),
)

/** The stock quill entry; some builds already draw it on the large-screen compose button. */
private object QuillIconCatalogFingerprint : Fingerprint(
    definingClass = ICONS_PACKAGE,
    name = "<clinit>",
    filters = listOf(literal({ resourceId(ResourceType.DRAWABLE, QUILL_ICON_DRAWABLE) })),
)

/** Every renderer that labels a button with the stock new-post string. */
private object ComposeButtonFingerprint : Fingerprint(
    filters = listOf(literal({ resourceId(ResourceType.STRING, COMPOSE_LABEL_STRING) })),
)

private data class IconSite(val method: Method, val index: Int)

private data class Construction(val caller: Method, val discriminator: Int?)

/** The catalog field holding the stock plus icon; X renames it between builds. */
internal fun resolveComposeIconField(): FieldReference =
    catalogField(requireExactlyOne("NewX compose icon catalog", ComposeIconCatalogFingerprint.scopedMatchAll()))

private fun catalogField(catalog: Match): FieldReference {
    val literalIndex = catalog.instructionMatches.first().index
    return catalog.method.instructions.drop(literalIndex)
        .firstOrNull { it.opcode == Opcode.SPUT_OBJECT }
        ?.getReference<FieldReference>()
        ?: throw PatchException("NewX compose icon field missing")
}

/** Every place that constructs [type], with the byte that picks the lambda's switch arm. */
/** The single literal that reaches [register] at [index], following moves; null if it can vary. */
private fun Method.constantAt(index: Int, register: Int): Int? {
    val code = implementation?.instructions?.toList() ?: return null
    val edges = controlFlowSuccessors() ?: return null
    val predecessors = List(code.size) { mutableListOf<Int>() }
    edges.forEachIndexed { from, targets -> targets.forEach { predecessors[it] += from } }
    val values = mutableSetOf<Int>()
    val seen = mutableSetOf<Pair<Int, Int>>()
    val queue = ArrayDeque(predecessors[index].map { it to register })
    while (queue.isNotEmpty()) {
        val state = queue.removeFirst()
        if (!seen.add(state)) continue
        val (at, wanted) = state
        val instruction = code[at]
        var source = wanted
        val written = if (instruction.opcode.setsRegister()) {
            (instruction as? OneRegisterInstruction)?.registerA ?: return null
        } else null
        if (written == wanted) {
            if (instruction is NarrowLiteralInstruction) {
                values += instruction.narrowLiteral
                continue
            }
            if (!instruction.opcode.name.startsWith("move") || instruction !is TwoRegisterInstruction) return null
            source = instruction.registerB
        }
        if (predecessors[at].isEmpty()) return null
        predecessors[at].forEach { queue += it to source }
    }
    return values.singleOrNull()
}

/** The register carrying parameter [position] of a static call. */
private fun Instruction.argumentRegister(position: Int): Int {
    val types = getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString)
    val word = types.take(position).sumOf { (if (it == "J" || it == "D") 2 else 1) as Int }
    return if (this is RegisterRangeInstruction) startRegister + word else registersUsed[word]
}

private typealias ClassWalker = ((ClassDef) -> Unit) -> Unit

private fun constructionsOf(types: Set<String>, forEachClass: ClassWalker): Map<String, List<Construction>> {
    val result = mutableMapOf<String, MutableList<Construction>>()
    forEachClass { classDef ->
        classDef.methods.forEach methods@{ method ->
            val code = method.implementation?.instructions?.toList() ?: return@methods
            code.forEachIndexed { index, instruction ->
                val call = instruction.getReference<MethodReference>() ?: return@forEachIndexed
                if (call.name != "<init>" || call.definingClass !in types) return@forEachIndexed
                val parameters = call.parameterTypes.map(CharSequence::toString)
                val position = parameters.indexOf("B")
                var value: Int? = null
                if (position >= 0) {
                    val slot = 1 + parameters.take(position).sumOf { if (it == "J" || it == "D") 2 else 1 }
                    value = method.constantAt(index, instruction.registersUsed[slot])
                        ?: throw PatchException("NewX lambda discriminator is not a constant in $method")
                }
                result.getOrPut(call.definingClass) { mutableListOf() } += Construction(method, value)
            }
        }
    }
    return result
}

/**
 * Icon loads inside the content lambdas that [button] constructs. Only the switch arm selected by
 * this button's discriminator counts, and no other caller or arm may reach the same load.
 */
private fun iconLambdaSites(button: Method, forEachClass: ClassWalker, iconLoads: (Method) -> List<Int>): List<IconSite> {
    val constructed = button.implementation?.instructions
        ?.mapNotNull { it.getReference<MethodReference>() }
        ?.filter { it.name == "<init>" }
        ?.map { it.definingClass }
        ?.toSet()
        .orEmpty()
    val invokes = mutableMapOf<String, List<Method>>()
    forEachClass { classDef ->
        if (classDef.type in constructed) {
            val loading = classDef.methods.filter { it.name == "invoke" && iconLoads(it).isNotEmpty() }
            if (loading.isNotEmpty()) invokes[classDef.type] = loading.toList()
        }
    }
    // Ask the patcher's call index who builds these lambdas instead of reading every method.
    val constructions = constructionsOf(invokes.keys) { action ->
        invokes.keys.flatMap { type ->
            Fingerprint(filters = listOf(methodCall(definingClass = type, name = "<init>")))
                .matchAllOrNull().orEmpty().map { it.originalClassDef }
        }.distinctBy { it.type }.forEach(action)
    }
    val sites = mutableListOf<IconSite>()
    invokes.forEach { (type, methods) ->
        val invoke = methods.singleOrNull() ?: throw PatchException("NewX icon lambda is ambiguous: $type")
        val own = constructions[type].orEmpty().filter { MethodUtil.methodSignaturesMatch(it.caller, button) &&
            it.caller.definingClass == button.definingClass }
        val values = own.map { it.discriminator }.toSet()
        val code = invoke.implementation!!.instructions.toList()
        val edges = invoke.controlFlowSuccessors() ?: throw PatchException("NewX icon lambda flow unreadable: $type")
        fun reachable(starts: List<Int>): Set<Int> {
            val seen = mutableSetOf<Int>()
            val queue = ArrayDeque(starts)
            while (queue.isNotEmpty()) {
                val next = queue.removeFirst()
                if (seen.add(next)) queue.addAll(edges[next])
            }
            return seen
        }
        val switchIndex = code.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH }
        val loads = if (switchIndex < 0) {
            if (constructions[type].orEmpty().size != own.size) {
                throw PatchException("NewX icon lambda is shared by another caller: $type")
            }
            iconLoads(invoke)
        } else {
            val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
            val switchAddress = addresses[switchIndex]
            val payload = code[addresses.indexOf(switchAddress + (code[switchIndex] as OffsetInstruction).codeOffset)]
                as SwitchPayload
            val arms = payload.switchElements.associate { it.key to addresses.indexOf(switchAddress + it.offset) }
            val value = values.singleOrNull() ?: throw PatchException("NewX icon lambda arm is ambiguous: $type")
            val arm = arms[value] ?: switchIndex + 1
            if (constructions[type].orEmpty().count { it.discriminator == value } != own.size) {
                throw PatchException("NewX icon lambda arm is shared by another caller: $type")
            }
            val others = (arms.values + (switchIndex + 1)).filter { it != arm }
            val mine = reachable(listOf(arm))
            val theirs = reachable(others)
            val found = iconLoads(invoke).filter { it in mine }
            if (found.any { it in theirs }) throw PatchException("NewX icon load is shared between arms: $type")
            found
        }
        sites += loads.map { IconSite(invoke, it) }
    }
    return sites
}

private val classicComposeQuillResourcePatch = patch {
    execute {
        copyResources("newx/compose", ResourceGroup("drawable", "piko_ic_vector_classic_compose.xml"))
    }
}

@Suppress("unused")
val classicComposeQuillPatch = patch(
    name = "Classic quill icon",
    description = "Use the classic quill icon for the new-post button.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(COMPATIBILITY_NEW_X)
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    dependsOn(newXExtensionPatch, classicComposeQuillResourcePatch)
    newXToggle(id = "newx.experimental.classic_compose_quill", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_classic_compose_quill"), order = 40, defaultValue = true,
        rebootApp = true)

    execute {
        val iconField = resolveComposeIconField()

        // R8 moves these composables between unrelated classes on every build, so select them by
        // the label they set and the icon they load. The shared plus icon stays stock elsewhere.
        fun Method.iconLoads(): List<Int> = implementation?.instructions?.withIndex()?.filter { (_, instruction) ->
            instruction.opcode == Opcode.SGET_OBJECT &&
                instruction.getReference<FieldReference>()?.toString() == iconField.toString()
        }?.map { it.index }.orEmpty()

        val sites = linkedSetOf<IconSite>()
        val quillField = QuillIconCatalogFingerprint.scopedMatchAll().singleOrNull()?.let { catalogField(it).toString() }
        // Only a quill that is handed to an icon parameter counts; merely loading it does not.
        fun Method.drawsStockQuill(): Boolean {
            val code = implementation?.instructions?.toList() ?: return false
            return code.indices.any { load ->
                if (quillField == null || code[load].opcode != Opcode.SGET_OBJECT ||
                    code[load].getReference<FieldReference>()?.toString() != quillField
                ) return@any false
                val register = (code[load] as OneRegisterInstruction).registerA
                (load + 1..minOf(load + 24, code.lastIndex)).any { use ->
                    val types = code[use].getReference<MethodReference>()?.parameterTypes?.map(CharSequence::toString)
                    (code[use].opcode == Opcode.INVOKE_STATIC || code[use].opcode == Opcode.INVOKE_STATIC_RANGE) &&
                        types != null && types.count { it.startsWith(ICONS_PACKAGE) } == 1 &&
                        provesValueFromInstructionOnSourcePaths(load, register, use,
                            code[use].argumentRegister(types.indexOfFirst { it.startsWith(ICONS_PACKAGE) }))
                }
            }
        }
        ComposeButtonFingerprint.scopedMatchAll().forEach { match ->
            val direct = match.method.iconLoads().map { IconSite(match.method, it) }
            // Some buttons only set the label here and draw the icon in a content lambda.
            val found = direct.ifEmpty {
                iconLambdaSites(match.method, { action -> classDefForEach { action(it) } }) { it.iconLoads() }
            }
            if (found.isEmpty() && !match.method.drawsStockQuill()) {
                throw PatchException("NewX compose button has no icon site: ${match.method}")
            }
            sites += found
        }

        if (sites.isEmpty()) throw PatchException("NewX compose button has no icon site")
        sites.groupBy { it.method }.forEach { (method, methodSites) ->
            val target = mutableClassDefBy(method.definingClass).methods.single {
                MethodUtil.methodSignaturesMatch(it, method)
            }
            methodSites.map { it.index }.sortedDescending().forEach { index ->
                val register = (target.instructions[index] as OneRegisterInstruction).registerA
                target.insertHook(index = index + 1, relocateBranchTargets = false) {
                    invokeStatic(methodReference(COMPOSE_ICON_SELECT), register)
                    moveResult(register, iconField.type)
                    checkCast(register, iconField.type)
                }
            }
        }

    }
}
