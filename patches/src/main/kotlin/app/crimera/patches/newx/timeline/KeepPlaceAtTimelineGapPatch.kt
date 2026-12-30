package app.crimera.patches.newx.timeline

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.patch.classDefBy
import app.crimera.bytecode.Target
import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXAction
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.AccessFlags
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.string
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22s
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val GAP_OBJECT = "Ljava/lang/Object;"
private const val GAP_COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val GAP_MODIFIER = "Landroidx/compose/ui/Modifier;"
private const val GAP_CALLBACK = "Lkotlin/jvm/functions/Function1;"
private const val GAP_EXTENSION = "Lapp/morphe/extension/newx/timeline/TimelineGapBridge;"
private const val GAP_URT_UI = "Lcom/x/urt/ui/"
private const val GAP_CURSOR_UI = "Lcom/x/urt/items/cursor/"
private const val GAP_MODELS = "Lcom/x/models/timelines/"

private fun Method.gapBody() = implementation?.instructions?.toList().orEmpty()
private fun Method.gapTypes() = parameterTypes.map(CharSequence::toString)
private fun String.dotted() = removeSurrounding("L", ";").replace('/', '.')

@Suppress("unused")
val keepPlaceAtTimelineGapPatch = patch(
    name = "Keep your place on Show more posts",
    description = "Keeps the post below a Home timeline gap in place when its posts load. Optional: open visible gaps automatically.",
    default = true,
) {
    category("Experimental")
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(
        name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM, appIconColor = 0x000000,
        targets = COMPATIBILITY_NEW_X.targets.map { AppTarget(version = it.version, minSdk = 32) },
    ))
    newXToggle(
        id = "newx.timeline.auto_open_post_gaps", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_auto_open_post_gaps"), order = 11, defaultValue = false,
    )
    newXAction(id = "newx.experimental.following_jump_diagnostics", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_following_jump_diagnostics"), order = 71,
        handlerClassDescriptor = "Lapp/morphe/extension/newx/timeline/FollowingJumpDiagnostics;")
    execute {
        // R8 renames these classes on every X build, so every one is resolved by shape.
        val urtUi = mutableListOf<ClassDef>()
        val cursorUi = mutableListOf<ClassDef>()
        val models = mutableListOf<ClassDef>()
        val repositories = mutableListOf<ClassDef>()
        classDefForEach { classDef ->
            val type = classDef.type
            if (type.startsWith(GAP_URT_UI)) urtUi += classDef
            if (type.startsWith(GAP_CURSOR_UI)) cursorUi += classDef
            if (type.startsWith(GAP_MODELS)) models += classDef
            if (type.startsWith("Lcom/x/repositories/urt/")) repositories += classDef
        }
        val content = requireExactlyOne("NewX timeline item builder", urtUi.filter { owner ->
            owner.methods.any { method -> method.name == "invoke" && method.gapBody().any {
                it.getReference<StringReference>()?.string == "timeline_footer_key"
            } }
        })
        val renderer = requireExactlyOne("NewX Home gap list binding", urtUi.flatMap { owner ->
            owner.methods.filter { method ->
                val types = method.gapTypes()
                method.returnType == "V" && types.size == 8 && types[0].startsWith("Landroidx/compose/foundation/lazy/") &&
                    types.drop(3) == listOf(GAP_CALLBACK, GAP_MODIFIER, GAP_MODIFIER, GAP_COMPOSER, "I")
            }.map { owner to it }
        })
        val stateType = renderer.second.gapTypes()[0]
        val requestType = requireExactlyOne("NewX timeline request kind", models.filter { owner ->
            owner.fields.any { it.name == "GAP" && it.type == owner.type }
        }).type

        // The inline click lambda builds one cursor event in each of its four arms.
        val clicks = cursorUi.mapNotNull { owner ->
            val method = owner.methods.singleOrNull { it.name == "invoke" && it.parameterTypes.isEmpty() }
                ?: return@mapNotNull null
            val body = method.gapBody()
            val events = body.indices.filter { i ->
                body[i].getReference<MethodReference>()?.toString() == "$GAP_CALLBACK->invoke($GAP_OBJECT)$GAP_OBJECT"
            }.mapNotNull { body.getOrNull(it - 1)?.getReference<MethodReference>() }
                .filter { it.name == "<init>" && it.parameterTypes.size == 1 &&
                    it.parameterTypes[0].startsWith("${GAP_MODELS}items/") }
            if (events.size == 4 && events.distinctBy { it.definingClass }.size == 1) owner to events[0] else null
        }
        val (clickClass, eventInit) = requireExactlyOne("NewX native inline gap click", clicks)
        val eventType = eventInit.definingClass
        val cursorType = eventInit.parameterTypes[0].toString()
        val loadParameters = listOf(requestType, cursorType)
        val repoInterfaces = repositories.filter { owner ->
            AccessFlags.INTERFACE.isSet(owner.accessFlags) &&
                owner.methods.any { it.returnType == "V" && it.gapTypes() == loadParameters }
        }
        val repoInterface = requireExactlyOne("NewX timeline repository contract", repoInterfaces).type

        // The loader field is the only repository field whose AtomicBoolean the load method reads.
        data class Loader(val owner: ClassDef, val method: Method, val field: String, val active: String, val closing: String)
        val loaders = repositories.filter { repoInterface in it.interfaces }.flatMap { owner ->
            owner.methods.filter { it.returnType == "V" && it.gapTypes() == loadParameters }.mapNotNull { method ->
                val body = method.gapBody()
                val gate = body.indexOfFirst {
                    it.getReference<MethodReference>()?.toString() == "Ljava/util/concurrent/atomic/AtomicBoolean;->get()Z"
                }
                if (gate < 0) return@mapNotNull null
                val gateRegister = body[gate].registersUsed.single()
                val reads = body.take(gate).filter { it.opcode == Opcode.IGET_OBJECT }.mapNotNull { instruction ->
                    val field = instruction.getReference<FieldReference>() ?: return@mapNotNull null
                    Triple((instruction as TwoRegisterInstruction).registerA, instruction.registerB, field)
                }
                val closing = reads.lastOrNull { it.first == gateRegister } ?: return@mapNotNull null
                val holder = reads.lastOrNull { it.first == closing.second && it.third.definingClass == owner.type }
                    ?: return@mapNotNull null
                val active = reads.filter {
                    it.second == closing.second && it.third.definingClass == closing.third.definingClass &&
                        it.third.name != closing.third.name
                }.map { it.third.name }.distinct().singleOrNull() ?: return@mapNotNull null
                Loader(owner, method, holder.third.name, active, closing.third.name)
            }
        }
        // Older builds have no in-flight set: each load cancels the last one, kept as a Job reference.
        val jobLoaders = if (loaders.isNotEmpty()) emptyList() else {
            repositories.filter { repoInterface in it.interfaces }.flatMap { owner ->
                owner.methods.filter { it.returnType == "V" && it.gapTypes() == loadParameters }.mapNotNull { method ->
                    val body = method.gapBody()
                    val calls = body.mapNotNull { it.getReference<MethodReference>() }
                    val reference = "Ljava/util/concurrent/atomic/AtomicReference;"
                    if (calls.none { it.definingClass == reference && it.name == "set" } ||
                        calls.none { it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/util/concurrent/CancellationException;") }
                    ) return@mapNotNull null
                    val field = body.mapNotNull { it.getReference<FieldReference>() }
                        .filter { it.definingClass == owner.type && it.type == reference }
                        .map { it.name }.distinct().singleOrNull() ?: return@mapNotNull null
                    Loader(owner, method, field, "", "")
                }
            }
        }
        val loader = requireExactlyOne("NewX native timeline load", loaders + jobLoaders)
        val batch = DetachedNewXMethodBatch()
        val list = requireExactlyOne("NewX Home gap list binding", Fingerprint(
            definingClass = renderer.first.type, name = renderer.second.name, returnType = "V",
            parameters = renderer.second.gapTypes(),
        ).scopedMatchAll())
        val request = requireExactlyOne("NewX native timeline load", Fingerprint(
            definingClass = loader.owner.type, name = loader.method.name, parameters = loadParameters, returnType = "V",
        ).scopedMatchAll())
        // Only the optional diagnostics need this. A miss must not abort the gap hooks themselves.
        val timelineKindType = classDefBy(content.type).fields.singleOrNull {
            !AccessFlags.STATIC.isSet(it.accessFlags) && it.type.startsWith(GAP_MODELS) && isEnumType(it.type)
        }?.type
        val kindGetter = loader.owner.methods.singleOrNull {
            it.parameterTypes.isEmpty() && it.returnType == timelineKindType && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
                !AccessFlags.STATIC.isSet(it.accessFlags)
        }?.name.orEmpty()
        val load = batch.draft(request.classDef, request.method)
        val repo = load.p0Register
        load.insertHook(0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$GAP_EXTENSION->beforeLoad($GAP_OBJECT$GAP_OBJECT$GAP_OBJECT)V"), repo, repo + 1, repo + 2)
        }
        val measure = requireExactlyOne("NewX lazy timeline measure", Fingerprint(
            definingClass = "Landroidx/compose/foundation/lazy/", returnType = "Landroidx/compose/ui/layout/",
            custom = { method, _ -> method.gapTypes().let { types ->
                    types.size == 2 && types[0].startsWith("Landroidx/compose/foundation/lazy/layout/") && types[1] == "J" } },
            filters = listOf(string("invalid beforeContentPadding"), string("negative currentFirstItemScrollOffset")),
        ).scopedMatchAll())
        val layout = batch.draft(measure.classDef, measure.method)
        val locate = requireExactlyOne("NewX scroll key lookup", layout.instructions.indices.filter { i ->
            val ref = layout.instructions[i].getReference<MethodReference>() ?: return@filter false
            val types = ref.parameterTypes.map(CharSequence::toString)
            // The same lookup takes its provider, key and last index in a different order between builds.
            ref.returnType == "I" && types.size == 3 && GAP_OBJECT in types && "I" in types &&
                types.count { it.startsWith("Landroidx/compose/foundation/lazy/layout/") } == 1
        })
        val call = layout.instructions[locate] as? FiveRegisterInstruction
            ?: throw PatchException("NewX timeline key lookup is not a five-register invoke")
        val lookupTypes = layout.instructions[locate].getReference<MethodReference>()!!.parameterTypes
            .map(CharSequence::toString)
        val arguments = listOf(call.registerC, call.registerD, call.registerE)
        val provider = arguments[lookupTypes.indexOfFirst { it.startsWith("Landroidx/compose/foundation/lazy/layout/") }]
        val keyArgument = arguments[lookupTypes.indexOf(GAP_OBJECT)]
        // The list provider's members are renamed too; each has its own signature on the interface.
        val providerType = lookupTypes.single { it.startsWith("Landroidx/compose/foundation/lazy/layout/") }
        val providerMembers = listOf("" to "I", "I" to "Ljava/lang/Object;", "Ljava/lang/Object;" to "I")
            .map { (argument, result) ->
                requireExactlyOne("NewX lazy provider ($argument)$result", classDefBy(providerType).methods.filter {
                    AccessFlags.ABSTRACT.isSet(it.accessFlags) && it.returnType == result &&
                        it.parameterTypes.joinToString("") == argument
                }).name
            }
        val keyRead = layout.instructions[locate - 1] as? TwoRegisterInstruction
        val positionRead = layout.instructions[locate - 5] as? TwoRegisterInstruction
        val start = locate - 5
        val anchorField = layout.instructions[start].getReference<FieldReference>()
        val positionKeyField = layout.instructions[locate - 1].getReference<FieldReference>()
        if (call.registerCount != 3 || keyRead?.opcode != Opcode.IGET_OBJECT || keyRead.registerA != keyArgument ||
            anchorField == null || anchorField.definingClass != stateType || anchorField.name != "e" ||
            positionKeyField?.definingClass != anchorField.type || positionKeyField.name != "e" ||
            positionKeyField.type != GAP_OBJECT ||
            positionRead?.opcode != Opcode.IGET_OBJECT || positionRead.registerA != keyRead.registerB) {
            throw PatchException("NewX lazy measure anchor registers changed")
        }
        layout.insertHook(start, relocateBranchTargets = true) {
            invokeStatic(methodReference("$GAP_EXTENSION->beforeMeasure($GAP_OBJECT$GAP_OBJECT)V"),
                positionRead.registerB, provider)
        }
        val (rowClass, rowMethod) = requireExactlyOne("NewX real cursor row drawing", cursorUi.flatMap { owner ->
            owner.methods.filter { method ->
                val types = method.gapTypes()
                method.returnType == "V" && types.size in 6..7 && types[0].startsWith("Lcom/x/urt/scroll/") &&
                    types[1] == "Z" && types[2].startsWith("Landroidx/compose/foundation/layout/") &&
                    // Newer builds pass one more flag between the modifier and the composer.
                    types.drop(3).filterNot { it == "Z" } == listOf(GAP_MODIFIER, GAP_COMPOSER, "I")
            }.map { owner to it }
        })
        val row = requireExactlyOne("NewX real cursor row drawing", Fingerprint(
            definingClass = rowClass.type, name = rowMethod.name, returnType = "V", parameters = rowMethod.gapTypes(),
        ).scopedMatchAll())
        val draw = batch.draft(row.classDef, row.method)
        val model = draw.p0Register
        val flags = model + rowMethod.parameterTypes.size
        val composer = flags - 1
        draw.insertHook(0, excludedRegisters = (model..flags).toList(), relocateBranchTargets = false) {
            val replacement = scratchRegister(RegisterLimit.FOUR_BIT)
            invokeStatic(methodReference("$GAP_EXTENSION->withDraw($GAP_OBJECT$GAP_OBJECT$GAP_OBJECT)$GAP_OBJECT"), model, model + 4, composer)
            moveResult(replacement, GAP_OBJECT)
            ifEqz(replacement, Target.Original)
            checkCast(replacement, GAP_MODIFIER)
            move(model + 4, replacement, GAP_MODIFIER)
            // Slot three is the modifier in the cursor row's original Compose flags.
            add(BuilderInstruction22s(Opcode.AND_INT_LIT16, flags, flags, 0x1c00.inv()))
        }
        val click = requireExactlyOne("NewX native inline gap click", Fingerprint(
            definingClass = clickClass.type, name = "invoke", returnType = GAP_OBJECT,
            parameters = emptyList(),
        ).scopedMatchAll())
        val tap = batch.draft(click.classDef, click.method)
        val calls = tap.instructions.indices.filter { index ->
            tap.instructions[index].getReference<MethodReference>()?.toString() == "$GAP_CALLBACK->invoke($GAP_OBJECT)$GAP_OBJECT"
        }
        if (calls.size != 4) throw PatchException("NewX native cursor click arms changed")
        for (index in calls.asReversed()) {
            val send = tap.instructions[index] as? FiveRegisterInstruction
            val ctor = tap.instructions.getOrNull(index - 1) as? FiveRegisterInstruction
            if (send?.opcode != Opcode.INVOKE_INTERFACE || send.registerCount != 2 ||
                ctor?.opcode != Opcode.INVOKE_DIRECT || ctor.registerC != send.registerD ||
                tap.instructions[index - 1].getReference<MethodReference>()?.toString() != "$eventType-><init>($cursorType)V") {
                throw PatchException("NewX cursor click event construction changed")
            }
            tap.insertHook(index, relocateBranchTargets = true) {
                invokeStatic(methodReference("$GAP_EXTENSION->noteClick($GAP_OBJECT$GAP_OBJECT)V"), send.registerC, send.registerD)
            }
        }
        // Capture the same event identity after coroutine dispatch, while the
        // original event and the target repo are both still in live registers.
        val callDescriptor = "$repoInterface->${request.method.name}($requestType$cursorType)V"
        val continuation = requireExactlyOne("NewX native cursor request origin", Fingerprint(
            definingClass = "Lcom/x/", name = "invokeSuspend", returnType = GAP_OBJECT, parameters = listOf(GAP_OBJECT),
            custom = { method, _ -> method.implementation?.instructions?.any {
                it.getReference<MethodReference>()?.toString() == callDescriptor &&
                    method.implementation!!.instructions.any { instruction ->
                        instruction.getReference<FieldReference>()?.toString() == "$requestType->GAP:$requestType"
                    }
            } == true },
        ).scopedMatchAll())
        val relay = batch.draft(continuation.classDef, continuation.method)
        val relayIndex = requireExactlyOne("NewX native cursor request origin site", relay.instructions.indices.filter { i ->
            relay.instructions[i].getReference<MethodReference>()?.toString() == callDescriptor
        })
        val nativeCall = relay.instructions[relayIndex] as? FiveRegisterInstruction
        val eventRead = relay.instructions.getOrNull(relayIndex - 1) as? TwoRegisterInstruction
        val requestField = relay.instructions.getOrNull(relayIndex - 3)?.getReference<FieldReference>()
        if (nativeCall?.opcode != Opcode.INVOKE_INTERFACE || nativeCall.registerCount != 3 ||
            eventRead?.opcode != Opcode.IGET_OBJECT || eventRead.registerA != nativeCall.registerE ||
            eventRead.registerB == nativeCall.registerC || eventRead.registerB == eventRead.registerA ||
            requestField?.toString() != "$requestType->GAP:$requestType" ||
            relay.instructions[relayIndex - 1].getReference<FieldReference>()?.toString() != "$eventType->a:$cursorType") {
            throw PatchException("NewX cursor origin event or native request register changed")
        }
        relay.insertHook(relayIndex, relocateBranchTargets = true) {
            invokeStatic(methodReference("$GAP_EXTENSION->nativeOrigin($GAP_OBJECT$GAP_OBJECT)V"),
                nativeCall.registerC, eventRead.registerB)
        }
        val seek = requireExactlyOne("NewX native scroll-position request", Fingerprint(
            definingClass = stateType, returnType = "V", parameters = listOf("I", "I", "Z"),
        ).scopedMatchAll())
        val jump = batch.draft(seek.classDef, seek.method)
        jump.insertHook(0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$GAP_EXTENSION->cancelAnchor($GAP_OBJECT)V"), jump.p0Register)
        }
        val scroll = requireExactlyOne("NewX native scroll transaction", Fingerprint(
            definingClass = stateType, returnType = GAP_OBJECT, custom = { method, _ ->
                val types = method.gapTypes()
                types.size == 3 && types[0].startsWith("Landroidx/compose/foundation/") &&
                    types.drop(1) == listOf("Lkotlin/jvm/functions/Function2;", "Lkotlin/coroutines/Continuation;")
            },
        ).scopedMatchAll())
        val transaction = batch.draft(scroll.classDef, scroll.method)
        transaction.insertHook(0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$GAP_EXTENSION->scrollTransaction($GAP_OBJECT)V"), transaction.p0Register)
        }
        val presenters = cursorUi.filter { owner ->
            val types = owner.fields.filterNot { AccessFlags.STATIC.isSet(it.accessFlags) }.map { it.type }
            cursorType in types && repoInterface in types
        }
        val presenter = requireExactlyOne("NewX cursor presenter", presenters)
        val sink = requireExactlyOne("NewX cursor event sink", presenter.methods.flatMap { method ->
            method.gapBody().filter { it.opcode == Opcode.NEW_INSTANCE }
                .mapNotNull { it.getReference<TypeReference>()?.type }
                .filter { classDefByOrNull(it)?.interfaces?.contains(GAP_CALLBACK) == true }
        }.distinct())
        val key = requireExactlyOne("NewX timeline row key", urtUi.filter { owner ->
            owner.fields.any { it.name == "CREATOR" } &&
                owner.fields.filterNot { AccessFlags.STATIC.isSet(it.accessFlags) }
                    .map { it.name to it.type } == listOf("a" to "Ljava/lang/String;", "b" to "J")
        }).type
        val (drawWithContentOwner, drawWithContent) = resolveDrawWithContent()
        val attached = resolveAttachedCheck()
        val immutable = "Lkotlinx/collections/immutable/"
        val cursorId = labelledField(cursorType, ", entryId=")
        val cursorStrings = classDefBy(cursorType).fields.filter {
            !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "Ljava/lang/String;" && it.name != cursorId
        }
        // Everything below is appended to the bridge's name list, in the order Names reads it.
        val members = listOf(
            onlyField("NewX timeline kind", content.type) { it.startsWith(GAP_MODELS) && isEnumType(it) },
            onlyField("NewX timeline items", content.type) { it.startsWith(immutable) },
            onlyField("NewX cursor row item", rowClass.type) { it == cursorType },
            labelledField(rowClass.type, ", isLoadingContentForCursor="),
            onlyField("NewX cursor row sink", rowClass.type) { it == GAP_CALLBACK },
            onlyField("NewX cursor presenter item", presenter.type) { it == cursorType },
            onlyField("NewX cursor presenter repository", presenter.type) { it == repoInterface },
            cursorId,
            onlyField("NewX cursor sort index", cursorType) { it == "J" },
            labelledField(cursorType, ", hostingModuleMetadata="),
            requireExactlyOne("NewX cursor value", cursorStrings).name,
            onlyField("NewX cursor kind", cursorType) { it.startsWith(GAP_MODELS) && isEnumType(it) },
            onlyField("NewX row key id", key) { it == "Ljava/lang/String;" },
            onlyField("NewX row key order", key) { it == "J" },
            onlyField("NewX cursor click item", eventType) { it == cursorType },
        ) + resolveWindowBoundsFields() + resolveRememberContract().consume + resolveDrawContent()
        requireHostMembers(rowClass.type, "${labelledField(rowClass.type, ", isLoadingContentForCursor=")}:Z")
        requireHostMembers(stateType, "h()", "a():Z", "h:F", "e")
        // The lazy list's own measure result and scroll position carry no printable labels.
        val stateClass = classDefBy(stateType)
        val window = resolveLazyWindowFields(requireExactlyOne("NewX lazy layout result", stateClass.methods.filter {
            it.name == "h" && it.parameterTypes.isEmpty()
        }).returnType)
        val layoutNames = resolveLayoutNames()
        val position = requireExactlyOne("NewX lazy scroll position", stateClass.fields.filter { it.name == "e" }).type
        requireHostMembers(position, "e", "a(II)")
        mutableClassDefBy(GAP_EXTENSION).methods.single { it.name == "hostNames" }.returnEarly(
            listOf(content.type.dotted(), loader.owner.type.dotted(), rowClass.type.dotted(), sink.dotted(),
                presenter.type.dotted(), key.dotted(), eventType.dotted(), stateType.dotted(),
                drawWithContentOwner.dotted(), drawWithContent, attached, loader.field, loader.active, loader.closing,
            ).plus(members).plus(listOf(layoutNames.coordinates.dotted(), layoutNames.boundsOwner.dotted(),
                layoutNames.bounds, layoutNames.owner.dotted(), layoutNames.onPlaced)).plus(window).plus(providerMembers).plus(kindGetter).joinToString("|"),
        )
        // The scrollbar also annotates this entry. Edit the indexed live method in
        // place so its dormant fingerprint does not retain a replaced method object.
        batch.commit {
            val bind = requireExactlyOne("NewX shared list renderer", list.classDef.methods.filter { it == list.method })
            val arg = bind.implementation!!.registerCount - 8
            bind.insertHook(0, excludedRegisters = (arg until arg + 8).toList(), relocateBranchTargets = false) {
                invokeStatic(methodReference("$GAP_EXTENSION->bind($GAP_OBJECT$GAP_OBJECT$GAP_OBJECT)V"),
                    arg, arg + 3, arg + 6)
            }
        }
    }
}
