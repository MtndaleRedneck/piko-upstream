package app.crimera.patches.newx.timeline

import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.fieldReference
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.inlineactions.provesValueFromInstruction
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.misc.inlineactions.provesValueFromInstructionOnSourcePaths
import app.crimera.patches.newx.misc.inlineactions.provesValueFromInstructions
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.SettingsRegistrationState
import app.crimera.patches.settings.SettingReadRegisterConstraint
import app.crimera.patches.settings.injectRead
import app.crimera.patches.settings.settingStrings
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val OBJECT = "Ljava/lang/Object;"
private const val MOSAIC = "Lapp/morphe/extension/newx/timeline/TimelinePhotoMosaic;"
private const val GRID_GUARD = "$MOSAIC->supportsGrid(Ljava/util/List;)Z"

private fun mediaModel(label: String) = Fingerprint(
    definingClass = "Lcom/x/models/",
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(string("MediaContent$label(mediaId=")),
)

/**
 * R8 renames these models and moves composables between unrelated classes on every build, so the
 * data classes are found by their generated `toString` text and everything else by relationship.
 */
private fun modelType(label: String, text: String) = requireExactlyOne(
    "NewX $label",
    Fingerprint(
        definingClass = "Lcom/x/",
        name = "toString",
        returnType = "Ljava/lang/String;",
        parameters = emptyList(),
        filters = listOf(string(text)),
    ).scopedMatchAll(),
).originalMethod.definingClass

private fun Instruction.isNativeGrid(type: String): Boolean = opcode == Opcode.SGET_OBJECT &&
    getReference<FieldReference>()?.let { it.definingClass == type && it.type == type } == true

private fun allocationOf(type: String) = Fingerprint(
    name = "invoke",
    returnType = OBJECT,
    parameters = listOf(OBJECT, OBJECT),
    custom = { method, _ ->
        method.implementation?.instructions?.any {
            it.opcode == Opcode.NEW_INSTANCE && it.getReference<TypeReference>()?.type == type
        } == true
    },
)

@Suppress("unused")
val timelinePhotoMosaicPatch = patch(
    name = "Classic media grid",
    description = "Show two to four photos, videos, or GIFs together in the classic grid instead of a carousel on regular posts.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(COMPATIBILITY_NEW_X)
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    val showPhotoMosaic = newXToggle(
        id = "newx.experimental.timeline_photo_mosaic",
        category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_timeline_photo_mosaic"),
        order = 30,
        defaultValue = true,
    )

    execute {
        fun onlyInterface(type: String) =
            requireExactlyOne("interface of $type", classDefBy(type).interfaces.toList())

        fun onlyField(owner: String, type: String): String {
            val field = requireExactlyOne("$type field of $owner", classDefBy(owner).fields.filter { it.type == type })
            return "$owner->${field.name}:$type"
        }

        val REGULAR_MEDIA = modelType("regular media state", "RegularMedia(media=")
        val SENSITIVE_MEDIA = modelType("per-item sensitive media", "PerItemSensitiveMedia(coveredMediaIds=")
        val CAROUSEL_STYLE = modelType("carousel style", "Carousel(showPageIndicator=")
        val POST_STATE = modelType("post state", "AvailablePost(entryId=")
        val MEDIA_STATE = onlyInterface(REGULAR_MEDIA)
        // The immutable list interface has a different short name per build.
        fun extendsList(type: String): Boolean = type == "Ljava/util/List;" ||
            classDefByOrNull(type)?.interfaces?.any { extendsList(it) } == true
        val DISPLAY_MEDIA_LIST = requireExactlyOne("NewX display media list type", classDefBy(REGULAR_MEDIA).fields
            .map { it.type }.filter { it.startsWith("Lkotlinx/collections/immutable/") && extendsList(it) }.distinct())
        val MEDIA_STYLE = onlyInterface(CAROUSEL_STYLE)
        val NATIVE_GRID = requireExactlyOne("NewX native grid style", Fingerprint(
            definingClass = "Lcom/x/", name = "toString", returnType = "Ljava/lang/String;", parameters = emptyList(),
            filters = listOf(string("Default")),
            custom = { _, classDef -> classDef.interfaces.contains(MEDIA_STYLE) },
        ).scopedMatchAll()).originalMethod.definingClass
        val POST_TYPE = requireExactlyOne("NewX post type enum", Fingerprint(
            definingClass = "Lcom/x/models/", name = "<clinit>",
            filters = listOf(string("CondensedPost"), string("MediaShort")),
            custom = { _, classDef -> classDef.superclass == "Ljava/lang/Enum;" },
        ).scopedMatchAll()).originalMethod.definingClass
        val PER_ITEM_SENSITIVE = onlyField(REGULAR_MEDIA, SENSITIVE_MEDIA)
        val POST_TYPE_FIELD = onlyField(POST_STATE, POST_TYPE)

        val types = listOf("Image", "Video", "Gif").map { label ->
            requireExactlyOne("NewX $label grid media model", mediaModel(label).scopedMatchAll())
                .originalMethod.definingClass
        }
        // The stock grid must still know how to draw all three resolved media types.
        val tiles = Fingerprint(definingClass = "Lcom/x/ui/common/", returnType = "V", custom = { method, _ ->
            val checked = method.implementation?.instructions?.filter { it.opcode == Opcode.INSTANCE_OF }
                ?.mapNotNull { it.getReference<TypeReference>()?.type }?.toSet().orEmpty()
            checked.containsAll(types)
        }).scopedMatchAll()
        if (types.distinct().size != 3 || tiles.isEmpty()) {
            throw PatchException("Native grid does not dispatch all three resolved media types")
        }
        val batch = DetachedNewXMethodBatch()
        val feedMatch = requireExactlyOne("NewX post media renderer", allocationOf(CAROUSEL_STYLE).scopedMatchAll()
            .filter { match -> match.classDef.fields.any { it.type == POST_STATE } })
        val method = batch.draft(feedMatch.classDef, feedMatch.method)
        val body = method.instructions
        val allocation = requireExactlyOne("NewX post carousel allocation", body.indices.filter { index ->
            body[index].opcode == Opcode.NEW_INSTANCE && body[index].getReference<TypeReference>()?.type == CAROUSEL_STYLE
        })
        val branchIndex = allocation - 1
        val branch = body.getOrNull(branchIndex) as? OneRegisterInstruction
            ?: throw PatchException("Missing NewX carousel layout branch")
        val ratioLoad = body.getOrNull(branchIndex - 1) as? TwoRegisterInstruction
            ?: throw PatchException("Missing NewX carousel post-state anchor")
        val ratioReference = body[branchIndex - 1].getReference<FieldReference>()
        if (branch.opcode != Opcode.IF_EQZ || ratioLoad.opcode != Opcode.IGET_OBJECT ||
            ratioReference?.definingClass != POST_STATE || ratioReference.type != "Ljava/lang/Float;"
        ) throw PatchException("NewX carousel branch or post state changed")
        val stateRegister = ratioLoad.registerB
        val nativeMediaHook = requireExactlyOne("NewX existing post media render call", body.indices.filter { index ->
            if (index !in allocation + 1..allocation + 55) return@filter false
            val invoke = body[index] as? Instruction35c ?: return@filter false
            val reference = invoke.getReference<MethodReference>() ?: return@filter false
            invoke.opcode == Opcode.INVOKE_STATIC && invoke.registerCount == 4 &&
                reference.parameterTypes.firstOrNull()?.toString() == MEDIA_STATE && reference.returnType == "V"
        })
        val mediaRegister = (body[nativeMediaHook] as Instruction35c).registerC
        val referenceMediaLoad = body.take(branchIndex).any { instruction ->
            instruction.opcode == Opcode.INSTANCE_OF &&
                (instruction as? TwoRegisterInstruction)?.registerB == mediaRegister &&
                instruction.getReference<TypeReference>()?.type == REGULAR_MEDIA
        }
        val nativeRegularMediaList = body.take(branchIndex).mapNotNull { instruction ->
            instruction.getReference<FieldReference>()?.takeIf { reference ->
                instruction.opcode == Opcode.IGET_OBJECT && reference.definingClass == REGULAR_MEDIA &&
                    reference.type == DISPLAY_MEDIA_LIST
            }
        }.distinctBy { it.toString() }
        if (!referenceMediaLoad || nativeRegularMediaList.size != 1) {
            throw PatchException("NewX regular post media data moved")
        }
        val nativeGridIndex = requireExactlyOne("NewX feed native grid fallback", body.indices.filter { index ->
            index in allocation + 1..allocation + 35 && body[index].isNativeGrid(NATIVE_GRID)
        })
        val layoutRegister = branch.registerA
        val keep = listOf(layoutRegister, mediaRegister, stateRegister)
        val setting = showPhotoMosaic.injectRead(
            method = method,
            index = branchIndex,
            excludedRegisters = keep,
            registerConstraint = SettingReadRegisterConstraint.FOUR_BIT,
        )
        method.insertHook(
            index = setting.nextIndex,
            excludedRegisters = keep + setting.register,
            relocateBranchTargets = false,
        ) {
            // Only replace a selected carousel on regular posts. The native non-carousel
            // branch renders the count-based tiles, with native player and click callbacks.
            val work = setting.register
            val value = scratchRegister(RegisterLimit.FOUR_BIT)
            ifEqz(layoutRegister, Target.Original)
            ifEqz(work, Target.Original)
            iget(work, stateRegister, fieldReference(POST_TYPE_FIELD))
            sget(value, fieldReference("$POST_TYPE->Post:$POST_TYPE"))
            ifNe(work, value, Target.Original)
            invokeStatic(methodReference("$DEVICE_DIAG->feedGridHook()V"))
            instanceOf(work, mediaRegister, REGULAR_MEDIA)
            ifEqz(work, Target.Original)
            move(work, mediaRegister, OBJECT)
            checkCast(work, REGULAR_MEDIA)
            iget(value, work, fieldReference(PER_ITEM_SENSITIVE))
            ifNez(value, Target.Original)
            iget(work, work, nativeRegularMediaList.single())
            invokeStatic(methodReference(GRID_GUARD), work)
            moveResult(work, "Z")
            ifEqz(work, Target.Original)
            invokeStatic(methodReference("$DEVICE_DIAG->feedGridAccept()V"))
            // The stock branch at this hook already has the grid fallback among its successors.
            // Let the app build the default layout directly, without other photo/card styles.
            goto(Target.AfterOriginal(nativeGridIndex - branchIndex))
        }

        val detailMatch = requireExactlyOne("NewX primary post detail renderer", Fingerprint(returnType = "V", custom = { method, _ ->
            val parameters = method.parameterTypes.map(CharSequence::toString)
            // Some builds pass a leading state object, so match the tail around the post state.
            val post = parameters.indexOf(POST_STATE)
            parameters.size in 7..8 && post >= 3 && post == parameters.size - 4 &&
                parameters[post - 3] == "Z" && parameters[post - 2] == "Landroidx/compose/ui/Modifier;" &&
                parameters[post + 1] == "Z" &&
                parameters[post + 2] == "Landroidx/compose/runtime/Composer;" && parameters[post + 3] == "I" &&
                method.implementation?.instructions?.any {
                    it.opcode == Opcode.NEW_INSTANCE && it.getReference<TypeReference>()?.type == CAROUSEL_STYLE
                } == true
        }).scopedMatchAll())
        val detail = batch.draft(detailMatch.classDef, detailMatch.method)
        val detailBody = detail.instructions
        val detailAllocation = requireExactlyOne("NewX detail initial carousel layout", detailBody.indices.filter { index ->
            detailBody[index].opcode == Opcode.NEW_INSTANCE && detailBody[index].getReference<TypeReference>()?.type == CAROUSEL_STYLE
        })
        val constructorCall = requireExactlyOne("NewX detail carousel constructor", detailBody.indices.filter { index ->
            if (index !in detailAllocation + 1..detailAllocation + 12) return@filter false
            val ref = detailBody[index].getReference<MethodReference>()
            detailBody[index] is Instruction3rc && ref?.definingClass == CAROUSEL_STYLE && ref.name == "<init>"
        })
        val constructor = detailBody[constructorCall] as Instruction3rc
        val nativeLayout = constructor.startRegister
        val layoutJoin = constructorCall + 1
        // Either both style arms move into a joined register, or (older builds) both write the
        // style register directly and the carousel arm jumps over the plain one.
        val join = detailBody[layoutJoin] as? TwoRegisterInstruction
        val moved = join?.opcode == Opcode.MOVE_OBJECT_FROM16 && join.registerB == nativeLayout
        val styleRegister: Int
        val styleSources: List<Int>
        if (moved) {
            styleRegister = join!!.registerA
            styleSources = listOf(layoutJoin)
        } else {
            val plain = (detailAllocation + 1..constructorCall + 3).singleOrNull { index ->
                detailBody.getOrNull(index)?.let {
                    it.opcode == Opcode.SGET_OBJECT && (it as OneRegisterInstruction).registerA == nativeLayout
                } == true
            }
            if (detailBody[layoutJoin].opcode.name.startsWith("goto") != true || plain != constructorCall + 2) {
                throw PatchException("NewX detail style join changed")
            }
            styleRegister = nativeLayout
            styleSources = listOf(detailAllocation, plain)
        }
        val detailAllocInsn = detailBody[detailAllocation] as? OneRegisterInstruction
        if (detailAllocInsn?.registerA != nativeLayout) throw PatchException("NewX detail layout register changed")
        val listUse = requireExactlyOne("NewX detail pre-layout list size", detailBody.indices.filter { index ->
            if (index !in detailAllocation - 16 until detailAllocation) return@filter false
            val ref = detailBody[index].getReference<MethodReference>()
            val insn = detailBody[index] as? Instruction3rc
            insn?.registerCount == 1 && ref?.definingClass == "Ljava/util/List;" && ref.name == "size" && ref.returnType == "I"
        })
        val photoList = (detailBody[listUse] as Instruction3rc).startRegister
        val listOrigin = requireExactlyOne("NewX detail display list after native fallback", detailBody.indices.filter { index ->
            if (index !in listUse - 8 until listUse) return@filter false
            val insn = detailBody[index] as? TwoRegisterInstruction
            insn?.opcode == Opcode.MOVE_OBJECT_FROM16 && insn.registerA == photoList
        })
        if (!detail.provesValueFromInstruction(listOrigin, photoList, listUse, photoList)) {
            throw PatchException("NewX detail media count no longer consumes the resolved display list")
        }
        // Without a joined move the hook sits inside the carousel arm, just before its jump.
        val photoGuardSite = if (moved) layoutJoin + 1 else layoutJoin
        if (!detail.provesValueFromInstruction(listOrigin, photoList, photoGuardSite, photoList)) {
            throw PatchException("NewX detail shared photo guard no longer sees the resolved display list")
        }
        // The callback consumes its own captured style/list and the outer Post separately consumes
        // both. Prove the shared incoming objects at both calls before rewriting the style join.
        val consumers = detailBody.indices.filter { index ->
            if (index <= layoutJoin + (if (moved) 0 else 1)) return@filter false
            val insn = detailBody[index] as? Instruction3rc ?: return@filter false
            val ref = insn.getReference<MethodReference>() ?: return@filter false
            ref.returnType == "V" && ref.parameterTypes.count { it.toString() == DISPLAY_MEDIA_LIST } == 1 &&
                ref.parameterTypes.count { it.toString() == MEDIA_STYLE } == 1
        }
        // The inline media callback and the outer post card both consume the list and style.
        // Older builds' callback captures no style, leaving the card as the only consumer.
        if (consumers.size < (if (moved) 2 else 1)) throw PatchException("NewX detail media consumers moved: ${consumers.size}")
        for (consumer in consumers) {
            val call = detailBody[consumer] as Instruction3rc
            val ref = call.getReference<MethodReference>() ?: throw PatchException("Missing NewX detail media consumer")
            val signature = ref.parameterTypes.map(CharSequence::toString)
            fun argument(type: String): Int = call.startRegister + (if (ref.name == "<init>") 1 else 0) +
                signature.takeWhile { it != type }.fold(0) { words, parameter -> words + if (parameter == "J" || parameter == "D") 2 else 1 }
            if (!detail.provesValueFromInstruction(listOrigin, photoList, consumer, argument(DISPLAY_MEDIA_LIST)) ||
                !detail.provesValueFromInstructions(styleSources, styleRegister, consumer, argument(MEDIA_STYLE))) {
                throw PatchException("NewX detail style or display list no longer reaches ${ref.definingClass}->${ref.name}")
            }
        }
        val nativeGrid = requireExactlyOne("NewX detail native grid type", detailBody.mapNotNull { instruction ->
            instruction.getReference<FieldReference>()?.takeIf { instruction.isNativeGrid(NATIVE_GRID) }
        }.distinctBy { it.toString() })
        val detailState = detail.parameterRegister(detail.parameterTypes.indexOfFirst { it.toString() == POST_STATE })
        val detailMedia = requireExactlyOne("NewX detail regular media state field", detailBody.take(photoGuardSite)
            .mapNotNull { it.getReference<FieldReference>() }.filter { it.definingClass == POST_STATE && it.type == MEDIA_STATE }
            .distinctBy { it.toString() })
        // After the stock style join, leave single, special and already-default layouts alone.
        val keepDetail = listOf(photoList, styleRegister, detailState)
        val detailSetting = showPhotoMosaic.injectRead(method = detail, index = photoGuardSite,
            excludedRegisters = keepDetail, registerConstraint = SettingReadRegisterConstraint.FOUR_BIT)
        detail.insertHook(index = detailSetting.nextIndex, excludedRegisters = keepDetail + detailSetting.register,
            relocateBranchTargets = false) {
            val flag = detailSetting.register
            val work = scratchRegister(RegisterLimit.FOUR_BIT)
            invokeStatic(methodReference("$DEVICE_DIAG->postGridHook()V"))
            ifEqz(flag, Target.Original)
            invokeStatic(methodReference("$DEVICE_DIAG->postGridEnabled()V"))
            move(work, styleRegister, OBJECT)
            instanceOf(flag, work, CAROUSEL_STYLE)
            ifEqz(flag, Target.Original)
            move(work, detailState, POST_STATE)
            iget(flag, work, detailMedia)
            instanceOf(work, flag, REGULAR_MEDIA)
            ifEqz(work, Target.Original)
            checkCast(flag, REGULAR_MEDIA)
            iget(work, flag, fieldReference(PER_ITEM_SENSITIVE))
            ifNez(work, Target.Original)
            move(work, photoList, "Ljava/util/List;")
            invokeStatic(methodReference(GRID_GUARD), work)
            moveResult(work, "Z")
            ifNez(work, Target.Local("diagnostic_grid_accepted"))
            invokeStatic(methodReference("$DEVICE_DIAG->postGridReject()V"))
            goto(Target.Original)
            label("diagnostic_grid_accepted")
            invokeStatic(methodReference("$DEVICE_DIAG->postGridAccept()V"))
            // This is before the inline media callback is constructed. The callback and its
            // outer post card must capture the same native grid style, not just the outer card.
            sget(work, nativeGrid)
            move(styleRegister, work, MEDIA_STYLE)
        }
        // Alternate Post (separate from the nested quote above): l2.c creates the Post arm
        // of this merged lambda, which builds its own style and passes it to ordinary media.
        // Anchor the final Post-only call, never change the shared renderer or other lambda arms.
        val alternateMatch = requireExactlyOne("NewX alternate Post body renderer",
            allocationOf(CAROUSEL_STYLE).scopedMatchAll()
                // R8 moves this content lambda into unrelated classes, so match what it does.
                .filter { match ->
                    match.originalMethod.name == "invoke" && match.originalMethod.parameterTypes.size == 2 &&
                        match.originalMethod.definingClass != feedMatch.originalMethod.definingClass &&
                        match.originalMethod.implementation?.instructions?.any {
                            val ref = it.getReference<FieldReference>()
                            it.opcode == Opcode.IGET_OBJECT && ref?.definingClass == POST_STATE && ref.type == MEDIA_STATE
                        } == true
                })
        val alternatePost = batch.draft(alternateMatch.classDef, alternateMatch.method)
        val alternateBody = alternatePost.instructions
        val alternateTerminals = alternateBody.indices.filter { i ->
            val ref = alternateBody[i].getReference<MethodReference>()
            alternateBody[i] is Instruction3rc && alternateBody[i].opcode == Opcode.INVOKE_STATIC_RANGE && ref != null &&
                ref.parameterTypes.count { it.toString() == MEDIA_STATE } == 1 &&
                ref.parameterTypes.count { it.toString() == MEDIA_STYLE } == 1 && ref.returnType == "V"
        }
        if (alternateTerminals.isNotEmpty()) {
            val alternateTerminal = requireExactlyOne("NewX alternate Post native media call", alternateTerminals)
            val alternateCall = alternateBody[alternateTerminal] as Instruction3rc
            val alternateRef = alternateCall.getReference<MethodReference>() ?: throw PatchException("Missing alternate Post media reference")
            fun alternateArg(type: String) = alternateCall.startRegister + alternateRef.parameterTypes
                .map(CharSequence::toString).takeWhile { it != type }.fold(0) { words, parameter ->
                    words + if (parameter == "J" || parameter == "D") 2 else 1
                }
            val alternateMedia = alternateArg(MEDIA_STATE)
            val alternateStyle = alternateArg(MEDIA_STYLE)
            val alternateMediaLoad = requireExactlyOne("NewX alternate Post state media load", alternateBody.indices.filter { i ->
                val ref = alternateBody[i].getReference<FieldReference>()
                i < alternateTerminal && alternateBody[i].opcode == Opcode.IGET_OBJECT &&
                    ref?.definingClass == POST_STATE && ref.type == MEDIA_STATE
            })
            val alternateOrigin = (alternateBody[alternateMediaLoad] as TwoRegisterInstruction).registerA
            if (!alternatePost.provesValueFromInstruction(alternateMediaLoad, alternateOrigin, alternateTerminal, alternateMedia)) {
                throw PatchException("NewX alternate renderer no longer passes Post state media to the native call")
            }
            val alternateGrid = requireExactlyOne("NewX alternate Post native grid style", alternateBody.mapNotNull { instruction ->
                instruction.getReference<FieldReference>()?.takeIf { instruction.isNativeGrid(NATIVE_GRID) }
            }.distinctBy { it.toString() })
            val nativeArguments = (alternateCall.startRegister until alternateCall.startRegister + alternateCall.registerCount).toList()
            val alternateSetting = showPhotoMosaic.injectRead(method = alternatePost, index = alternateTerminal,
                excludedRegisters = nativeArguments, registerConstraint = SettingReadRegisterConstraint.FOUR_BIT)
            alternatePost.insertHook(index = alternateSetting.nextIndex, excludedRegisters = nativeArguments + alternateSetting.register,
                relocateBranchTargets = false) {
                val work = alternateSetting.register
                val media = scratchRegister(RegisterLimit.FOUR_BIT)
                invokeStatic(methodReference("$DEVICE_DIAG->alternatePostMediaEntry()V"))
                ifEqz(work, Target.Original)
                move(media, alternateStyle, OBJECT)
                instanceOf(work, media, CAROUSEL_STYLE)
                ifEqz(work, Target.Original)
                move(media, alternateMedia, OBJECT)
                instanceOf(work, media, REGULAR_MEDIA)
                ifEqz(work, Target.Original)
                checkCast(media, REGULAR_MEDIA)
                iget(work, media, fieldReference(PER_ITEM_SENSITIVE))
                ifNez(work, Target.Original)
                iget(media, media, nativeRegularMediaList.single())
                invokeStatic(methodReference("$DEVICE_DIAG->alternatePostMediaInputs(Ljava/lang/Object;)V"), media)
                invokeStatic(methodReference(GRID_GUARD), media)
                moveResult(work, "Z")
                ifEqz(work, Target.Original)
                invokeStatic(methodReference("$DEVICE_DIAG->alternatePostMediaAccepted()V"))
                sget(work, alternateGrid)
                move(alternateStyle, work, MEDIA_STYLE)
            }
        } else {
            // Older builds hand the style to a composition-local content lambda instead. Change it
            // inside the carousel arm only, before it joins the other styles.
            val carousel = requireExactlyOne("NewX alternate Post carousel style", alternateBody.indices.filter { i ->
                val ref = alternateBody[i].getReference<MethodReference>()
                alternateBody[i] is Instruction3rc && ref?.definingClass == CAROUSEL_STYLE && ref.name == "<init>"
            })
            val style = (alternateBody[carousel] as Instruction3rc).startRegister
            val site = carousel + 1
            val move = alternateBody[site] as? TwoRegisterInstruction
            if (move?.opcode != Opcode.MOVE_OBJECT_FROM16 || move.registerB != style) {
                throw PatchException("NewX alternate carousel style join changed")
            }
            val joined = move.registerA
            val consumed = alternateBody.indices.any { i ->
                val call = alternateBody[i] as? Instruction3rc
                i > site && call?.opcode == Opcode.INVOKE_DIRECT_RANGE &&
                    joined in call.startRegister until call.startRegister + call.registerCount &&
                    alternatePost.provesValueFromInstructionOnSourcePaths(site, joined, i, joined)
            }
            if (!consumed) throw PatchException("NewX alternate carousel style is no longer captured")
            val load = requireExactlyOne("NewX alternate Post state media load", alternateBody.indices.filter { i ->
                val ref = alternateBody[i].getReference<FieldReference>()
                i < carousel && alternateBody[i].opcode == Opcode.IGET_OBJECT &&
                    ref?.definingClass == POST_STATE && ref.type == MEDIA_STATE
            })
            val mediaRegister2 = (alternateBody[load] as TwoRegisterInstruction).registerA
            if (!alternatePost.provesValueFromInstruction(load, mediaRegister2, site, mediaRegister2)) {
                throw PatchException("NewX alternate carousel arm no longer holds the Post state media")
            }
            val keepAlternate = listOf(style, mediaRegister2)
            val alternateSetting = showPhotoMosaic.injectRead(method = alternatePost, index = site,
                excludedRegisters = keepAlternate, registerConstraint = SettingReadRegisterConstraint.FOUR_BIT)
            alternatePost.insertHook(index = alternateSetting.nextIndex,
                excludedRegisters = keepAlternate + alternateSetting.register, relocateBranchTargets = false) {
                val work = alternateSetting.register
                val media = scratchRegister(RegisterLimit.FOUR_BIT)
                invokeStatic(methodReference("$DEVICE_DIAG->alternatePostMediaEntry()V"))
                ifEqz(work, Target.Original)
                move(media, mediaRegister2, OBJECT)
                instanceOf(work, media, REGULAR_MEDIA)
                ifEqz(work, Target.Original)
                checkCast(media, REGULAR_MEDIA)
                iget(work, media, fieldReference(PER_ITEM_SENSITIVE))
                ifNez(work, Target.Original)
                iget(media, media, nativeRegularMediaList.single())
                invokeStatic(methodReference("$DEVICE_DIAG->alternatePostMediaInputs(Ljava/lang/Object;)V"), media)
                invokeStatic(methodReference(GRID_GUARD), media)
                moveResult(work, "Z")
                ifEqz(work, Target.Original)
                invokeStatic(methodReference("$DEVICE_DIAG->alternatePostMediaAccepted()V"))
                sget(work, nativeGrid)
                move(style, work, MEDIA_STYLE)
            }
        }

        detail.insertHook(index = 0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$DEVICE_DIAG->postRoot()V"))
        }
        batch.commit {
            SettingsRegistrationState.inject {
                val photo = scratchRegister(RegisterLimit.FOUR_BIT)
                val video = scratchRegister(RegisterLimit.FOUR_BIT)
                val gif = scratchRegister(RegisterLimit.FOUR_BIT)
                constClass(photo, types[0]); constClass(video, types[1]); constClass(gif, types[2])
                invokeStatic(methodReference("$MOSAIC->registerGridMediaTypes(Ljava/lang/Class;Ljava/lang/Class;Ljava/lang/Class;)V"),
                    photo, video, gif)
            }
        }
    }
}
