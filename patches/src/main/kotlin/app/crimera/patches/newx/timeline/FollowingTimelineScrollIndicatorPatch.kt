package app.crimera.patches.newx.timeline

import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.fieldReference
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.misc.inlineactions.provesParameterValue
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.SettingReadRegisterConstraint
import app.crimera.patches.settings.injectRead
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.ClassDef
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22s
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val ROWS = "Lapp/morphe/extension/newx/timeline/FollowingScrollbarRows;"
private const val MODIFIER = "Landroidx/compose/ui/Modifier;"
private const val DRAW_BLOCK = "Lkotlin/jvm/functions/Function1;"
private const val OBJECT = "Ljava/lang/Object;"
private const val THUMB =
    "Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->forTimeline($OBJECT$OBJECT$OBJECT)$DRAW_BLOCK"
private const val PLACEMENT_CALLBACK =
    "Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->placement($DRAW_BLOCK)$DRAW_BLOCK"
/** The lazy-list scroll callback asks its state whether it can still move in each direction. */
private fun lazyState(references: List<String>): Boolean = listOf("c", "d").all { name ->
    references.any { it.startsWith("Landroidx/compose/foundation/lazy/") && !it.contains("/grid/") &&
        !it.contains("/staggeredgrid/") && !it.contains("/layout/") && it.endsWith(";->$name()Z") }
}

@Suppress("unused")
val followingTimelineScrollIndicatorPatch = patch(
    name = "Restore scrollbar",
    description = "Bring back the classic right-edge scrollbar on Following.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(
        Compatibility(
            name = "NewX",
            packageName = "com.twitter.android",
            apkFileType = ApkFileType.APKM,
            appIconColor = 0x000000,
            targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29), AppTarget(version = "12.54.3-prod.01", minSdk = 29)),
        ),
    )
    category("Experimental")
    dependsOn(classicDeviceDiagnosticsPatch)
    val scrollIndicator = newXToggle(
        id = "newx.experimental.following_scroll_indicator",
        category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_following_scroll_indicator"),
        order = 20,
        defaultValue = true,
    )

    execute {
        // R8 renames or moves these on every X build, so every one is resolved by shape.
        fun Method.types() = parameterTypes.map(CharSequence::toString)
        fun Method.body() = implementation?.instructions?.toList().orEmpty()
        val lazyList = mutableListOf<Pair<ClassDef, Method>>()
        val headers = mutableListOf<Pair<ClassDef, Method>>()
        val scrollCallbacks = mutableListOf<Pair<ClassDef, Method>>()
        val itemBuilders = mutableListOf<Pair<ClassDef, Method>>()
        classDefForEach { owner ->
            owner.methods.forEach { candidate ->
                val types = candidate.types()
                if (owner.type.startsWith("Lcom/x/urt/ui/") && candidate.returnType == "V" && types.size == 8 &&
                    types[0].startsWith("Landroidx/compose/foundation/lazy/") &&
                    types.drop(3) == listOf(DRAW_BLOCK, MODIFIER, MODIFIER, COMPOSER, "I")
                ) lazyList += owner to candidate
                // Older builds take one callback fewer.
                if (candidate.returnType == "V" && types.size in 10..11 && types[0].startsWith("Lcom/x/profilepicture/") &&
                    types.takeLast(3) == listOf(MODIFIER, COMPOSER, "I") &&
                    types.indices.any { types[it].startsWith("Lcom/x/home/tabbed/refresh/") && types.getOrNull(it + 1) == "Z" }
                ) headers += owner to candidate
                if (candidate.name == "invoke" && types == listOf(OBJECT) && candidate.returnType == OBJECT) {
                    val references = candidate.body().mapNotNull { it.getReference<MethodReference>()?.toString() }
                    if (owner.type.startsWith("Lcom/x/urt/ui/") &&
                        candidate.body().any { it.getReference<StringReference>()?.string == "timeline_footer_key" }
                    ) itemBuilders += owner to candidate
                    if (lazyState(references)) scrollCallbacks += owner to candidate
                }
            }
        }
        val (rendererClass, listMethod) = requireExactlyOne("NewX URT timeline list", lazyList)
        val rendererType = rendererClass.type
        val listParameters = listMethod.types()
        val stateType = listParameters[0]
        val drawWithContent = resolveDrawWithContent().let { (owner, name) -> "$owner->$name($MODIFIER$DRAW_BLOCK)$MODIFIER" }

        val layout = resolveLayoutNames()
        val ON_PLACED = "${layout.owner}->${layout.onPlaced}($MODIFIER$DRAW_BLOCK)$MODIFIER"
        val batch = DetachedNewXMethodBatch()
        val renderer = requireExactlyOne("NewX URT timeline renderer", Fingerprint(
            definingClass = rendererType, name = "e", returnType = "V",
        ).scopedMatchAll())
        val method = batch.draft(renderer.classDef, renderer.method)
        // The kind is the renderer's one timeline-model enum; its short name differs per build.
        val kindIndex = requireExactlyOne("NewX timeline kind argument", method.parameterTypes.indices.filter {
            val type = method.parameterTypes[it].toString()
            type.startsWith("Lcom/x/models/timelines/") && classDefByOrNull(type)?.superclass == "Ljava/lang/Enum;"
        })
        val KIND = method.parameterTypes[kindIndex].toString()
        val kindParameter = method.parameterRegister(kindIndex)
        val site = requireExactlyOne("NewX existing timeline list rendering", method.instructions.indices.filter { index ->
            val instruction = method.instructions[index] as? Instruction3rc ?: return@filter false
            val reference = instruction.getReference<MethodReference>() ?: return@filter false
            instruction.opcode == Opcode.INVOKE_STATIC_RANGE && instruction.registerCount == 8 &&
                reference.definingClass == rendererType && reference.name == listMethod.name && reference.returnType == "V" &&
                reference.parameterTypes.map(CharSequence::toString) == listParameters
        })
        // The native prologue copies its parameters down before reusing the parameter
        // registers. Use the retained enum read by stock prefetch/visibility code, not
        // the original parameter slot, which may now hold an unrelated callback.
        val body = method.instructions
        // Stock asks the kind for its prefetch policy and visibility; R8 moves both helpers.
        val kindReads = body.indices.filter { index ->
            val ref = body[index].getReference<MethodReference>() ?: return@filter false
            body[index].opcode.name.startsWith("invoke-static") && ref.parameterTypes.map(CharSequence::toString) == listOf(KIND) &&
                (ref.returnType == "Z" || ref.returnType.startsWith("Lcom/x/urt/scroll/"))
        }
        val kind = requireExactlyOne("NewX retained timeline kind register", kindReads.mapNotNull {
            body[it].registersUsed.singleOrNull()
        }.distinct())
        if (kindReads.none { it < site } || kindReads.none { it > site } ||
            !method.provesParameterValue(site, kind, kindParameter)) {
            throw PatchException("NewX list rendering no longer carries the original timeline kind")
        }
        val call = method.instructions[site] as Instruction3rc
        val arguments = (call.startRegister until call.startRegister + call.registerCount).toList()
        val state = arguments[0]
        // The first modifier sizes the wrapped list and is chained directly on the unwrapped list.
        val modifier = arguments[4]
        val flags = arguments[7]
        if (modifier > 15 || flags > 15) throw PatchException("NewX list modifier or dirty flags moved")
        val preserve = arguments + kind
        val setting = scrollIndicator.injectRead(
            method = method,
            index = site,
            excludedRegisters = preserve,
            registerConstraint = SettingReadRegisterConstraint.FOUR_BIT,
        )
        method.insertHook(
            index = setting.nextIndex,
            excludedRegisters = preserve + setting.register,
            relocateBranchTargets = false,
        ) {
            val callback = setting.register
            val lowKind = scratchRegister(RegisterLimit.FOUR_BIT)
            move(lowKind, kind, KIND)
            invokeStatic(methodReference("$DEVICE_DIAG->timeline(Ljava/lang/Object;Z)V"), lowKind, setting.register)
            ifEqz(setting.register, Target.Original)
            invokeStatic(methodReference(THUMB), state, lowKind, arguments[6])
            moveResult(callback, DRAW_BLOCK)
            ifEqz(callback, Target.Original)
            invokeStatic(methodReference(PLACEMENT_CALLBACK), callback)
            moveResult(lowKind, DRAW_BLOCK)
            invokeStatic(methodReference(ON_PLACED), modifier, lowKind)
            moveResult(modifier, MODIFIER)
            invokeStatic(methodReference(drawWithContent), modifier, callback)
            moveResult(modifier, MODIFIER)
            // Clear just slot four's dirty bits so the child compares the new modifier itself.
            add(BuilderInstruction22s(Opcode.AND_INT_LIT16, flags, flags, 0x7000.inv()))
        }
        // Observe the exact LazyList arm before either sign gate can return zero. The
        // synthetic callback is shared with other scrollables, so validate both gates
        // and the signed float being passed to them before emitting the call.
        val (deltaClass, _) = requireExactlyOne("NewX stock lazy-list scroll-delta callback", scrollCallbacks.filter { (_, method) ->
            val references = method.body().map { it.getReference<MethodReference>()?.toString() }
            // The LazyList arm asks forward, then backward five instructions later.
            val forward = references.indexOf("$stateType->c()Z")
            forward >= 0 && references.getOrNull(forward + 5) == "$stateType->d()Z"
        })
        val scrollDelta = requireExactlyOne("NewX stock lazy-list scroll-delta callback", Fingerprint(
            definingClass = deltaClass.type, name = "invoke", returnType = OBJECT, parameters = listOf(OBJECT),
        ).scopedMatchAll())
        val stockDelta = batch.draft(scrollDelta.classDef, scrollDelta.method)
        val scrollBody = stockDelta.instructions
        fun gate(name: String) = requireExactlyOne("NewX LazyList $name consumption gate", scrollBody.indices.filter { index ->
            val insn = scrollBody[index] as? Instruction35c
            insn?.opcode == Opcode.INVOKE_VIRTUAL && insn.registerCount == 1 &&
                insn.getReference<MethodReference>()?.toString() == "$stateType->$name()Z"
        })
        val forward = gate("c")
        val backward = gate("d")
        val receiver = (scrollBody[forward] as Instruction35c).registerC
        val forwardCmp = scrollBody.getOrNull(forward - 2) as? ThreeRegisterInstruction
        val backwardCmp = scrollBody.getOrNull(backward - 2) as? ThreeRegisterInstruction
        val forwardGuard = scrollBody.getOrNull(forward - 1) as? BuilderInstruction21t
        val backwardGuard = scrollBody.getOrNull(backward - 1) as? BuilderInstruction21t
        val forwardResult = scrollBody.getOrNull(forward + 1) as? OneRegisterInstruction
        val backwardResult = scrollBody.getOrNull(backward + 1) as? OneRegisterInstruction
        val blockedForward = scrollBody.getOrNull(forward + 2) as? BuilderInstruction21t
        val blockedBackward = scrollBody.getOrNull(backward + 2) as? BuilderInstruction21t
        // Newer builds load the zero they compare against between the sign change and the test.
        val signOffset = if (scrollBody.getOrNull(forward - 3)?.opcode == Opcode.NEG_FLOAT) 3 else 4
        val signChange = scrollBody.getOrNull(forward - signOffset) as? TwoRegisterInstruction
        val conversionResult = scrollBody.getOrNull(forward - signOffset - 1) as? OneRegisterInstruction
        val zeroReturn = blockedForward?.target?.location?.index ?: -1
        // The blocked arm either returns a negated zero, or zeroes the delta and jumps to the shared return.
        val zeroMove = scrollBody.getOrNull(zeroReturn) as? TwoRegisterInstruction
        val returnsZero = scrollBody.getOrNull(zeroReturn)?.opcode == Opcode.NEG_FLOAT &&
            scrollBody.getOrNull(zeroReturn + 1)?.getReference<MethodReference>()?.toString() ==
            "Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;" &&
            scrollBody.getOrNull(zeroReturn + 3)?.opcode == Opcode.RETURN_OBJECT &&
            blockedBackward?.opcode == Opcode.IF_EQZ && blockedBackward.target.location.index == zeroReturn
        val zeroesDelta = zeroMove?.opcode == Opcode.MOVE && zeroMove.registerA == signChange?.registerA &&
            zeroMove.registerB == forwardCmp?.registerC && zeroReturn == backward + 3 &&
            scrollBody.getOrNull(zeroReturn + 1)?.opcode?.name?.startsWith("goto") == true &&
            blockedBackward?.opcode == Opcode.IF_NEZ && blockedBackward.target.location.index == zeroReturn + 2
        if (backward != forward + 5 || (scrollBody[backward] as Instruction35c).registerC != receiver ||
            forwardCmp?.opcode != Opcode.CMPG_FLOAT || backwardCmp?.opcode != Opcode.CMPL_FLOAT ||
            forwardCmp.registerB != backwardCmp.registerB || forwardCmp.registerC != backwardCmp.registerC ||
            forwardGuard?.opcode != Opcode.IF_GEZ || backwardGuard?.opcode != Opcode.IF_LEZ ||
            forwardGuard.registerA != forwardCmp.registerA || backwardGuard.registerA != backwardCmp.registerA ||
            forwardGuard.target.location.index != forward + 3 || backwardGuard.target.location.index != (if (zeroesDelta) zeroReturn + 2 else backward + 3) ||
            forwardResult?.opcode != Opcode.MOVE_RESULT || backwardResult?.opcode != Opcode.MOVE_RESULT ||
            blockedForward?.opcode != Opcode.IF_EQZ || blockedBackward == null ||
            blockedForward.registerA != forwardResult.registerA || blockedBackward.registerA != backwardResult.registerA ||
            !(returnsZero || zeroesDelta) ||
            signChange?.opcode != Opcode.NEG_FLOAT || signChange.registerA != forwardCmp.registerB ||
            conversionResult?.opcode != Opcode.MOVE_RESULT || signChange.registerB != conversionResult.registerA ||
            receiver == signChange.registerA ||
            scrollBody.getOrNull(forward - signOffset - 2)?.getReference<MethodReference>()?.toString() != "Ljava/lang/Float;->floatValue()F") {
            throw PatchException("NewX exact LazyList signed scroll-attempt contract changed")
        }
        // Leave policy unset: the typed helper must fail if either new insertion point
        // ever becomes a branch target or protected label. Existing labels elsewhere
        // continue to point at their original instructions as dexlib recomputes offsets.
        stockDelta.insertHook(index = forward - 2) {
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;" +
                "->onScrollAttempt(${OBJECT}F)V"), receiver, signChange.registerA)
        }

        val jumpMatch = requireExactlyOne("NewX LazyList requestScrollToItem", Fingerprint(
            definingClass = stateType, returnType = "V", parameters = listOf("I", "I"),
            // The position request is the (index, offset) method that forwards to (index, offset, force).
            custom = { method, _ ->
                method.implementation?.instructions?.any {
                    val call = it.getReference<MethodReference>()
                    call?.definingClass == stateType && call.returnType == "V" &&
                        call.parameterTypes.map(CharSequence::toString) == listOf("I", "I", "Z")
                } == true
            },
        ).scopedMatchAll())
        val jump = batch.draft(jumpMatch.classDef, jumpMatch.method)
        val jumpBody = jump.instructions
        val tail = jumpBody.getOrNull(jumpBody.size - 2) as? Instruction35c
        if (tail?.opcode != Opcode.INVOKE_VIRTUAL || tail.registerCount != 4 ||
            tail.registerC != jump.p0Register || tail.registerD != jump.parameterRegister(0) ||
            tail.registerE != jump.parameterRegister(1) ||
            tail.getReference<MethodReference>()?.let {
                it.definingClass == stateType && it.returnType == "V" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf("I", "I", "Z")
            } != true ||
            jumpBody.lastOrNull()?.opcode != Opcode.RETURN_VOID) {
            throw PatchException("NewX exact LazyList position request changed")
        }
        jump.insertHook(index = jumpBody.size - 1) {
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;" +
                "->onProgrammaticScroll($OBJECT)V"), tail.registerC)
        }

        val (headerClass, headerMethod) = requireExactlyOne("NewX Home X header placement owner", headers.filter { (_, method) ->
            method.body().any { it.getReference<MethodReference>()?.let { ref ->
                ref.definingClass == "Landroidx/compose/ui/a;" && ref.name == "d" } == true }
        })
        val headerMatch = requireExactlyOne("NewX Home X header placement owner", Fingerprint(
            definingClass = headerClass.type, name = headerMethod.name, returnType = "V", parameters = headerMethod.types(),
        ).scopedMatchAll())
        val header = batch.draft(headerMatch.classDef, headerMatch.method)
        // The header's root is the full-width call on its own modifier argument. Registers differ per build.
        val rootModifier = header.parameterRegister(header.parameterTypes.indexOfFirst { it.toString() == MODIFIER })
        fun materializeAfter(index: Int): Pair<Int, Instruction35c>? {
            val result = header.instructions.getOrNull(index + 1) as? OneRegisterInstruction ?: return null
            if (result.opcode != Opcode.MOVE_RESULT_OBJECT) return null
            return (index + 2..index + 14).firstNotNullOfOrNull { at ->
                val call = header.instructions.getOrNull(at) as? Instruction35c
                val descriptor = "Landroidx/compose/ui/a;->d(Landroidx/compose/runtime/Composer;$MODIFIER)$MODIFIER"
                call?.takeIf { it.getReference<MethodReference>()?.toString() == descriptor && it.registerD == result.registerA }
                    ?.let { result.registerA to it }
            }
        }
        val fill = requireExactlyOne("NewX full-width Home X header", header.instructions.indices.filter { index ->
            val instruction = header.instructions[index]
            val fillWidth = instruction.getReference<MethodReference>()
            fillWidth != null && fillWidth.definingClass.startsWith("Landroidx/compose/foundation/layout/") &&
                fillWidth.parameterTypes.map(CharSequence::toString) == listOf(MODIFIER, "F") &&
                fillWidth.returnType == MODIFIER && instruction is Instruction35c &&
                materializeAfter(index) != null &&
                header.provesParameterValue(index, instruction.registerC, rootModifier)
        })
        val (placedModifier, materialize) = materializeAfter(fill)!!
        val headerComposer = materialize.registerC
        if (placedModifier > 15 || headerComposer > 15 || placedModifier == headerComposer) {
            throw PatchException("NewX Home header placement boundary changed")
        }
        header.insertHook(fill + 2, excludedRegisters = listOf(placedModifier, headerComposer), relocateBranchTargets = false) {
            val callback = scratchRegister(RegisterLimit.FOUR_BIT)
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->headerPlacement($OBJECT)$DRAW_BLOCK"), headerComposer)
            moveResult(callback, DRAW_BLOCK)
            ifEqz(callback, Target.Original)
            invokeStatic(methodReference(ON_PLACED), placedModifier, callback)
            moveResult(placedModifier, MODIFIER)
        }

        // Observe the existing animation/placement-owned bottom bar in both native modes.
        // Preserve its stock callback, modifier chain, visibility, and Compose flags.
        val regularBar = requireExactlyOne("NewX regular bottom navigation", buildList {
            classDefForEach { owner ->
                if (!owner.type.startsWith("Lcom/x/ui/common/") || owner.type.startsWith("Lcom/x/ui/common/glass/")) return@classDefForEach
                owner.methods.filter { candidate ->
                    candidate.name == "a" && candidate.returnType == "V" && candidate.types().contains(COMPOSER) &&
                        candidate.body().any { it.getReference<MethodReference>()?.toString() == ON_PLACED } &&
                        candidate.types().any { it.startsWith("Ldev/chrisbanes/haze/") }
                }.forEach { add(owner.type) }
            }
        }.distinct())
        // The glass bar keeps its press label while its class and method are renamed per build.
        val glassOwner = requireExactlyOne("NewX glass bottom-bar renderer", Fingerprint(
            definingClass = "Lcom/x/ui/common/glass/", filters = listOf(string("GlassBottomBarPress")),
        ).scopedMatchAll()).originalMethod.definingClass
        val glassName = requireExactlyOne("NewX glass bottom navigation", classDefBy(glassOwner).methods.filter { candidate ->
            candidate.returnType == "V" && candidate.body().any { it.getReference<MethodReference>()?.toString() == ON_PLACED }
        }.map { it.name }.distinct())
        for ((owner, name, glass) in listOf(Triple(regularBar, "a", false), Triple(glassOwner, glassName, true))) {
            val barMatch = requireExactlyOne("NewX bottom navigation $owner", Fingerprint(
                definingClass = owner, name = name, returnType = "V",
            ).scopedMatchAll())
            val bar = batch.draft(barMatch.classDef, barMatch.method)
            val placementSite = requireExactlyOne("NewX bottom navigation placement $owner",
                bar.instructions.indices.filter { index ->
                    bar.instructions[index].getReference<MethodReference>()?.toString() == ON_PLACED
                })
            val placement = bar.instructions[placementSite] as? Instruction35c
                ?: throw PatchException("NewX native bottom placement call moved")
            val modifierRegister = placement.registerC
            val callbackRegister = placement.registerD
            val composerRegister = (placementSite - 1 downTo maxOf(0, placementSite - 12)).firstNotNullOfOrNull { index ->
                val call = bar.instructions[index] as? Instruction35c ?: return@firstNotNullOfOrNull null
                call.registerC.takeIf {
                    call.getReference<MethodReference>()?.definingClass?.let { owner ->
                        owner.startsWith("Landroidx/compose/runtime/") &&
                            classDefByOrNull(owner)?.interfaces?.contains(COMPOSER) == true
                    } == true
                }
            } ?: throw PatchException("NewX native bottom composer moved")
            val callbackCast = bar.instructions.getOrNull(placementSite - 1) as? OneRegisterInstruction
            if (placement.registerCount != 2 || callbackCast?.opcode != Opcode.CHECK_CAST ||
                callbackCast.registerA != callbackRegister ||
                composerRegister == callbackRegister || composerRegister == modifierRegister
            ) throw PatchException("NewX native bottom placement callback moved")
            val wrapper = if (glass) "glassBottomPlacement" else "regularBottomPlacement"
            bar.insertHook(placementSite, excludedRegisters = listOf(modifierRegister, callbackRegister, composerRegister),
                relocateBranchTargets = true) {
                invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->$wrapper($DRAW_BLOCK$OBJECT)$DRAW_BLOCK"),
                    callbackRegister, composerRegister)
                moveResult(callbackRegister, DRAW_BLOCK)
            }
        }

        // Carry the exclusions through the same provider that created each measured
        // row. A composition for another page/list must not reclassify older offsets.
        val measureMatch = requireExactlyOne("NewX lazy measured row", Fingerprint(
            definingClass = "Landroidx/compose/foundation/lazy/", parameters = listOf("I", "J"),
            custom = { method, classDef -> method.returnType.startsWith("Landroidx/compose/foundation/lazy/") &&
                listOf("/grid/", "/staggeredgrid/").none { it in classDef.type } },
        ).scopedMatchAll())
        val MEASURER = measureMatch.originalMethod.definingClass
        val measured = batch.draft(measureMatch.classDef, measureMatch.method)
        val measuredBody = measured.instructions
        val measuredRow = measureMatch.method.returnType
        fun fieldOf(owner: String, name: String) = requireExactlyOne("NewX measured-row field $owner->$name",
            measuredBody.mapNotNull { it.getReference<FieldReference>() }
                .filter { it.definingClass == owner && it.name == name }.distinctBy { it.toString() })
        val providerField = fieldOf(MEASURER, "c")
        val scopeField = fieldOf(providerField.type, "b")
        val totalField = fieldOf(MEASURER, "h")
        val scopeType = scopeField.type
        val intervals = requireExactlyOne("NewX lazy scope interval list", buildList {
            classDefForEach { owner ->
                if (owner.type == scopeType) owner.fields.filter { it.name == "c" }.forEach { add(it.type) }
            }
        })
        val returned = measuredBody.lastOrNull() as? OneRegisterInstruction
        val constructor = measuredBody.getOrNull(measuredBody.size - 2) as? Instruction3rc
        if (returned?.opcode != Opcode.RETURN_OBJECT || constructor?.opcode != Opcode.INVOKE_DIRECT_RANGE ||
            constructor.startRegister != returned.registerA ||
            constructor.getReference<MethodReference>()?.let { it.definingClass == measuredRow && it.name == "<init>" } != true ||
            measuredBody.count { it.opcode == Opcode.RETURN_OBJECT } != 1 ||
            totalField.type != "I") throw PatchException("NewX measured-row provider/return contract changed")
        // Witness exactly the synthetic outer rows stock really emits, including the
        // arm where stock assigns a null content type. Never alter keys, types, list
        // contents, paging predicates or the consumed draw/scroll paths.
        val (itemClass, _) = requireExactlyOne("NewX timeline item builder", itemBuilders)
        val items = requireExactlyOne("NewX timeline item builder", Fingerprint(
            definingClass = itemClass.type, name = "invoke", returnType = OBJECT, parameters = listOf(OBJECT),
        ).scopedMatchAll())
        val builder = batch.draft(items.classDef, items.method)
        val builderBody = builder.instructions
        // The item builder casts its argument to the public scope interface before appending rows.
        val scopeCast = builderBody.getOrNull(2) as? OneRegisterInstruction
        val scopeInterface = builderBody.getOrNull(2)?.getReference<TypeReference>()?.type
        if (scopeCast?.opcode != Opcode.CHECK_CAST || scopeCast.registerA != 1 || scopeInterface == null ||
            !scopeInterface.startsWith("Landroidx/compose/foundation/lazy/")
        ) throw PatchException("NewX timeline item builder scope contract changed")
        val addContentTyped = listOf(scopeInterface, "Ljava/lang/String;", OBJECT, "Lkotlin/jvm/functions/Function3;", "I")
        val addContent = listOf(OBJECT, OBJECT, "Lkotlin/jvm/functions/Function3;")
        fun Int.appends(parameters: List<String>) = builderBody[this].getReference<MethodReference>()?.let {
            it.definingClass == scopeInterface && it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == parameters
        } == true
        // Older builds append through the default-argument stub: (scope, key, content, flags).
        val addContentDefault = listOf(scopeInterface, OBJECT, "Lkotlin/jvm/functions/Function3;", "I")
        val paging = builderBody.indices.filter { i ->
            builderBody[i].opcode == Opcode.INVOKE_STATIC && i.appends(addContentTyped) &&
                (maxOf(0, i - 27) until i).any { j ->
                    builderBody[j].getReference<FieldReference>()?.name == "PagingIndicator"
                }
        }.ifEmpty {
            // There the paging rows carry no key or content type; they follow the paging state checks.
            builderBody.indices.filter { i ->
                builderBody[i].opcode == Opcode.INVOKE_STATIC && i.appends(addContentDefault) &&
                    (maxOf(0, i - 14) until i).any { j ->
                        builderBody[j].getReference<MethodReference>()?.let {
                            it.definingClass.startsWith("Lcom/x/urt/paging/") && it.returnType == "Z"
                        } == true
                    }
            }
        }
        val footerKeyLoad = requireExactlyOne("NewX outer timeline footer key", builderBody.indices.filter {
            builderBody[it].getReference<StringReference>()?.string == "timeline_footer_key"
        })
        val footer = requireExactlyOne("NewX outer timeline footer append", builderBody.indices.filter { i ->
            val call = builderBody[i] as? Instruction35c ?: return@filter false
            i in footerKeyLoad + 1..footerKeyLoad + 2 &&
                call.registerD == (builderBody[footerKeyLoad] as OneRegisterInstruction).registerA &&
                (call.opcode == Opcode.INVOKE_INTERFACE && i.appends(addContent) ||
                    call.opcode == Opcode.INVOKE_STATIC && i.appends(addContentDefault))
        })
        if (paging.size != 2 || paging[1] >= footer) {
            throw PatchException("NewX top and bottom paging-row append contracts changed")
        }
        if (!builder.provesParameterValue(2, 1, builder.parameterRegister(0))) {
            throw PatchException("NewX timeline item builder scope contract changed")
        }
        for (site in (paging + footer).sortedDescending()) {
            val call = builderBody[site] as? Instruction35c
                ?: throw PatchException("NewX decoration append instruction changed")
            if (call.registerC != 1) throw PatchException("NewX decoration append scope changed")
            builder.insertHook(site + 1, excludedRegisters = listOf(1), relocateBranchTargets = false) {
                // A branch that skipped the stock append must also skip this observation.
                val temp = scratchRegister(RegisterLimit.FOUR_BIT)
                instanceOf(temp, 1, scopeType)
                ifEqz(temp, Target.Original)
                move(temp, 1, OBJECT)
                checkCast(temp, scopeType)
                iget(temp, temp, fieldReference("$scopeType->c:$intervals"))
                iget(temp, temp, fieldReference("$intervals->a:I"))
                invokeStatic(methodReference("$ROWS->excludeLastAddedRow(${OBJECT}I)V"), 1, temp)
            }
        }

        val resultReg = returned.registerA
        val measureThis = measured.p0Register
        measured.insertHook(measuredBody.size - 1, excludedRegisters = listOf(resultReg, measureThis)) {
            val provider = scratchRegister(RegisterLimit.FOUR_BIT)
            val total = scratchRegister(RegisterLimit.FOUR_BIT)
            move(provider, measureThis, MEASURER)
            iget(total, provider, fieldReference(totalField.toString()))
            iget(provider, provider, fieldReference(providerField.toString()))
            iget(provider, provider, fieldReference(scopeField.toString()))
            invokeStatic(methodReference("$ROWS->measured($OBJECT${OBJECT}I)V"), provider, resultReg, total)
        }

        method.insertHook(index = 0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$DEVICE_DIAG->timelineRoot()V"))
        }
        // Diagnostics only. The Home scaffold composables move between classes on each build.
        val scaffoldProbes = if (headerClass.type != "Lcom/x/home/tabbed/a;") emptyList() else listOf(
            Triple(headerClass.type, "i", "homeScaffoldI"),
            Triple(headerClass.type, "j", "homeScaffoldJ"),
        )
        for ((owner, name, probe) in listOf(Triple(rendererType, listMethod.name, "listRenderer")) + scaffoldProbes) {
            val hits = Fingerprint(definingClass = owner, name = name).scopedMatchAll()
            hits.distinctBy { it.method }.forEach { entry ->
                batch.draft(entry.classDef, entry.method).insertHook(index = 0, relocateBranchTargets = false) {
                    invokeStatic(methodReference("$DEVICE_DIAG->$probe()V"))
                }
            }
        }
        mutableClassDefBy("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;")
            .methods.single { it.name == "hostNames" }.returnEarly(
                resolveRememberContract().let { remember ->
                    val attached = resolveAttachedCheck()
                    requireHostMembers(measuredRow, "getIndex():I", "getKey()", "a():I", "m():I", "p:I")
                    val layoutInfo = requireExactlyOne("NewX lazy layout result", classDefBy(stateType).methods.filter {
                        it.name == "h" && it.parameterTypes.isEmpty()
                    }).returnType
                    // The result's members are lettered in declaration order: the visible rows, then
                    // viewport start and end, item count, reversed, orientation and end padding.
                    val members = classDefBy(layoutInfo).instanceFields.sortedBy { it.name }
                    val rows = requireExactlyOne("NewX lazy visible rows", members.indices.filter {
                        members[it].type == "Ljava/util/List;"
                    })
                    val window = members.subList(rows, minOf(rows + 7, members.size))
                    if (window.size != 7 || window.map { it.type.takeIf { type -> type.length == 1 } ?: "L" } !=
                        listOf("L", "I", "I", "I", "Z", "L", "I")
                    ) throw PatchException("NewX lazy layout result members moved")
                    requireHostMembers(layoutInfo, "a")
                    listOf(attached, measuredRow.removeSurrounding("L", ";").replace('/', '.'),
                        remember.observer, remember.remembered, remember.forgotten, remember.abandoned,
                        remember.read, remember.write).plus(resolveWindowBoundsFields())
                        .plus(listOf(remember.startGroup, remember.endGroup, remember.consume, resolveDrawContent()))
                        .plus(listOf(layout.coordinates.removeSurrounding("L", ";").replace('/', '.'),
                            layout.boundsOwner.removeSurrounding("L", ";").replace('/', '.'), layout.bounds))
                        .plus(window.map { it.name })
                        .joinToString("|")
                },
            )
        batch.commit()
    }
}
