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

private const val RENDERER = "Lcom/x/urt/ui/x1;"
private const val KIND = "Lcom/x/models/timelines/u;"
private const val STATE = "Landroidx/compose/foundation/lazy/o0;"
private const val SCOPE_INTERFACE = "Landroidx/compose/foundation/lazy/d0;"
private const val SCOPE = "Landroidx/compose/foundation/lazy/p;"
private const val PROVIDER = "Landroidx/compose/foundation/lazy/r;"
private const val MEASURER = "Landroidx/compose/foundation/lazy/u;"
private const val MEASURED_ROW = "Landroidx/compose/foundation/lazy/y;"
private const val ROWS = "Lapp/morphe/extension/newx/timeline/FollowingScrollbarRows;"
private const val MODIFIER = "Landroidx/compose/ui/Modifier;"
private const val DRAW_BLOCK = "Lkotlin/jvm/functions/Function1;"
private const val OBJECT = "Ljava/lang/Object;"
private const val THUMB =
    "Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->forTimeline($OBJECT$OBJECT$OBJECT)$DRAW_BLOCK"
private const val DRAW_WITH_CONTENT = "Landroidx/compose/ui/draw/j;->f($MODIFIER$DRAW_BLOCK)$MODIFIER"
private const val PLACEMENT_CALLBACK =
    "Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->placement($DRAW_BLOCK)$DRAW_BLOCK"
private const val ON_PLACED = "Landroidx/compose/ui/layout/n;->t($MODIFIER$DRAW_BLOCK)$MODIFIER"
private val listParameters = listOf(
    STATE, "Landroidx/compose/foundation/layout/d3;", "Landroidx/compose/foundation/gestures/a3;", DRAW_BLOCK,
    MODIFIER, MODIFIER, "Landroidx/compose/runtime/Composer;", "I",
)

private object FollowingTimelineRendererFingerprint : Fingerprint(
    definingClass = RENDERER,
    name = "e",
    returnType = "V",
)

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
            targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29)),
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
        val batch = DetachedNewXMethodBatch()
        val renderer = requireExactlyOne("NewX URT timeline renderer", FollowingTimelineRendererFingerprint.scopedMatchAll())
        val method = batch.draft(renderer.classDef, renderer.method)
        val kindIndex = requireExactlyOne("NewX timeline kind argument", method.parameterTypes.indices.filter {
            method.parameterTypes[it].toString() == KIND
        })
        val kindParameter = method.parameterRegister(kindIndex)
        val site = requireExactlyOne("NewX existing timeline list rendering", method.instructions.indices.filter { index ->
            val instruction = method.instructions[index] as? Instruction3rc ?: return@filter false
            val reference = instruction.getReference<MethodReference>() ?: return@filter false
            instruction.opcode == Opcode.INVOKE_STATIC_RANGE && instruction.registerCount == 8 &&
                reference.definingClass == RENDERER && reference.name == "c" && reference.returnType == "V" &&
                reference.parameterTypes.map(CharSequence::toString) == listParameters
        })
        // The native prologue copies its parameters down before reusing the parameter
        // registers. Use the retained enum read by stock prefetch/visibility code, not
        // the original parameter slot, which may now hold an unrelated callback.
        val body = method.instructions
        val kindReads = body.indices.filter { index ->
            val ref = body[index].getReference<MethodReference>()?.toString()
            ref == "Lcom/x/urt/scroll/l;->d($KIND)Lcom/x/urt/scroll/r;" ||
                ref == "Lcom/x/urt/visibility/g;->A($KIND)Z"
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
            invokeStatic(methodReference(DRAW_WITH_CONTENT), modifier, callback)
            moveResult(modifier, MODIFIER)
            // Clear just slot four's dirty bits so the child compares the new modifier itself.
            add(BuilderInstruction22s(Opcode.AND_INT_LIT16, flags, flags, 0x7000.inv()))
        }
        // Observe the exact LazyList arm before either sign gate can return zero. The
        // synthetic callback is shared with other scrollables, so validate both gates
        // and the signed float being passed to them before emitting the call.
        val scrollDelta = requireExactlyOne("NewX stock lazy-list scroll-delta callback", Fingerprint(
            definingClass = "Lai/x/grok/datastore/e;", name = "invoke", returnType = OBJECT,
            parameters = listOf(OBJECT),
        ).scopedMatchAll())
        val stockDelta = batch.draft(scrollDelta.classDef, scrollDelta.method)
        val scrollBody = stockDelta.instructions
        fun gate(name: String) = requireExactlyOne("NewX LazyList $name consumption gate", scrollBody.indices.filter { index ->
            val insn = scrollBody[index] as? Instruction35c
            insn?.opcode == Opcode.INVOKE_VIRTUAL && insn.registerCount == 1 &&
                insn.getReference<MethodReference>()?.toString() == "$STATE->$name()Z"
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
        val signChange = scrollBody.getOrNull(forward - 3) as? TwoRegisterInstruction
        val conversionResult = scrollBody.getOrNull(forward - 4) as? OneRegisterInstruction
        val zeroReturn = blockedForward?.target?.location?.index ?: -1
        if (backward != forward + 5 || (scrollBody[backward] as Instruction35c).registerC != receiver ||
            forwardCmp?.opcode != Opcode.CMPG_FLOAT || backwardCmp?.opcode != Opcode.CMPL_FLOAT ||
            forwardCmp.registerB != backwardCmp.registerB || forwardCmp.registerC != backwardCmp.registerC ||
            forwardGuard?.opcode != Opcode.IF_GEZ || backwardGuard?.opcode != Opcode.IF_LEZ ||
            forwardGuard.registerA != forwardCmp.registerA || backwardGuard.registerA != backwardCmp.registerA ||
            forwardGuard.target.location.index != forward + 3 || backwardGuard.target.location.index != backward + 3 ||
            forwardResult?.opcode != Opcode.MOVE_RESULT || backwardResult?.opcode != Opcode.MOVE_RESULT ||
            blockedForward?.opcode != Opcode.IF_EQZ || blockedBackward?.opcode != Opcode.IF_EQZ ||
            blockedForward.registerA != forwardResult.registerA || blockedBackward.registerA != backwardResult.registerA ||
            blockedBackward.target.location.index != zeroReturn ||
            scrollBody.getOrNull(zeroReturn)?.opcode != Opcode.NEG_FLOAT ||
            scrollBody.getOrNull(zeroReturn + 1)?.getReference<MethodReference>()?.toString() !=
                "Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;" ||
            scrollBody.getOrNull(zeroReturn + 3)?.opcode != Opcode.RETURN_OBJECT ||
            signChange?.opcode != Opcode.NEG_FLOAT || signChange.registerA != forwardCmp.registerB ||
            conversionResult?.opcode != Opcode.MOVE_RESULT || signChange.registerB != conversionResult.registerA ||
            receiver == signChange.registerA ||
            scrollBody.getOrNull(forward - 5)?.getReference<MethodReference>()?.toString() != "Ljava/lang/Float;->floatValue()F") {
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
            definingClass = STATE, name = "j", returnType = "V", parameters = listOf("I", "I"),
        ).scopedMatchAll())
        val jump = batch.draft(jumpMatch.classDef, jumpMatch.method)
        val jumpBody = jump.instructions
        val tail = jumpBody.getOrNull(jumpBody.size - 2) as? Instruction35c
        if (tail?.opcode != Opcode.INVOKE_VIRTUAL || tail.registerCount != 4 ||
            tail.registerC != jump.p0Register || tail.registerD != jump.parameterRegister(0) ||
            tail.registerE != jump.parameterRegister(1) ||
            tail.getReference<MethodReference>()?.toString() != "$STATE->l(IIZ)V" ||
            jumpBody.lastOrNull()?.opcode != Opcode.RETURN_VOID) {
            throw PatchException("NewX exact LazyList position request changed")
        }
        jump.insertHook(index = jumpBody.size - 1) {
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;" +
                "->onProgrammaticScroll($OBJECT)V"), tail.registerC)
        }

        val headerMatch = requireExactlyOne("NewX Home X header placement owner", Fingerprint(
            definingClass = "Lcom/x/home/tabbed/a;", name = "o", returnType = "V",
            parameters = listOf("Lcom/x/profilepicture/c;", "Lkotlin/jvm/functions/Function0;",
                "Lkotlin/jvm/functions/Function0;", "Lkotlin/jvm/functions/Function0;",
                "Lcom/x/home/tabbed/refresh/t;", "Z", "Lcom/x/home/f;", "Lkotlin/jvm/functions/Function0;",
                MODIFIER, "Landroidx/compose/runtime/Composer;", "I"),
        ).scopedMatchAll())
        val header = batch.draft(headerMatch.classDef, headerMatch.method)
        val fill = requireExactlyOne("NewX full-width Home X header", header.instructions.indices.filter { index ->
            val result = header.instructions.getOrNull(index + 1) as? OneRegisterInstruction
            result?.registerA == 3 && result.opcode == Opcode.MOVE_RESULT_OBJECT &&
                header.instructions[index].getReference<MethodReference>()?.toString() ==
                "Landroidx/compose/foundation/layout/v3;->g(${MODIFIER}F)$MODIFIER"
        })
        val placedModifier = (header.instructions.getOrNull(fill + 1) as? OneRegisterInstruction)?.registerA
            ?: throw PatchException("Missing NewX Home header modifier")
        val materialize = requireExactlyOne("NewX Home header root modifier realization", (fill + 2..fill + 14).mapNotNull { index ->
            val call = header.instructions.getOrNull(index) as? Instruction35c ?: return@mapNotNull null
            val descriptor = "Landroidx/compose/ui/a;->d(Landroidx/compose/runtime/Composer;$MODIFIER)$MODIFIER"
            call.takeIf { it.getReference<MethodReference>()?.toString() == descriptor && it.registerD == placedModifier }
        })
        // v10 is the composer in this exact local layout block, not a different scaffold.
        if (placedModifier != 3 || materialize.registerC != 10) throw PatchException("NewX Home header placement boundary changed")
        header.insertHook(fill + 2, excludedRegisters = listOf(placedModifier, 10), relocateBranchTargets = false) {
            val callback = scratchRegister(RegisterLimit.FOUR_BIT)
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->headerPlacement($OBJECT)$DRAW_BLOCK"), 10)
            moveResult(callback, DRAW_BLOCK)
            ifEqz(callback, Target.Original)
            invokeStatic(methodReference(ON_PLACED), placedModifier, callback)
            moveResult(placedModifier, MODIFIER)
        }

        // Observe the existing animation/placement-owned bottom bar in both native modes.
        // Preserve its stock callback, modifier chain, visibility, and Compose flags.
        data class BottomSite(val owner: String, val name: String, val modifier: Int,
                              val callback: Int, val composer: Int, val glass: Boolean)
        for (track in listOf(
            BottomSite("Lcom/x/ui/common/i4;", "a", 8, 1, 9, false),
            BottomSite("Lcom/x/ui/common/glass/c;", "f", 1, 4, 5, true),
        )) {
            val barMatch = requireExactlyOne("NewX bottom navigation ${track.owner}", Fingerprint(
                definingClass = track.owner, name = track.name, returnType = "V",
            ).scopedMatchAll())
            val bar = batch.draft(barMatch.classDef, barMatch.method)
            val placementSite = requireExactlyOne("NewX bottom navigation placement ${track.owner}",
                bar.instructions.indices.filter { index ->
                    val call = bar.instructions[index] as? Instruction35c
                    call?.registerCount == 2 && call.registerC == track.modifier &&
                        call.registerD == track.callback &&
                        call.getReference<MethodReference>()?.toString() == ON_PLACED
                })
            val callbackCast = bar.instructions.getOrNull(placementSite - 1) as? OneRegisterInstruction
            if (callbackCast?.opcode != Opcode.CHECK_CAST || callbackCast.registerA != track.callback) {
                throw PatchException("NewX native bottom placement callback moved")
            }
            val wrapper = if (track.glass) "glassBottomPlacement" else "regularBottomPlacement"
            bar.insertHook(placementSite, excludedRegisters = listOf(track.modifier, track.callback, track.composer),
                relocateBranchTargets = true) {
                invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;->$wrapper($DRAW_BLOCK$OBJECT)$DRAW_BLOCK"),
                    track.callback, track.composer)
                moveResult(track.callback, DRAW_BLOCK)
            }
        }

        // Witness exactly the synthetic outer rows stock really emits, including the
        // arm where stock assigns a null content type. Never alter keys, types, list
        // contents, paging predicates or the consumed draw/scroll paths.
        val items = requireExactlyOne("NewX timeline item builder", Fingerprint(
            definingClass = "Lcom/x/urt/ui/s1;", name = "invoke", returnType = OBJECT,
            parameters = listOf(OBJECT),
        ).scopedMatchAll())
        val builder = batch.draft(items.classDef, items.method)
        val builderBody = builder.instructions
        val pagingMarker = "Lcom/x/urt/ui/m1;->PagingIndicator:Lcom/x/urt/ui/m1;"
        val pagingAdd = "$SCOPE_INTERFACE->c(${SCOPE_INTERFACE}Ljava/lang/String;${OBJECT}Lkotlin/jvm/functions/Function3;I)V"
        val footerAdd = "$SCOPE_INTERFACE->a($OBJECT${OBJECT}Lkotlin/jvm/functions/Function3;)V"
        val paging = builderBody.indices.filter { i ->
            builderBody[i].opcode == Opcode.INVOKE_STATIC &&
                builderBody[i].getReference<MethodReference>()?.toString() == pagingAdd &&
                (maxOf(0, i - 17) until i).any { j ->
                    builderBody[j].getReference<FieldReference>()?.toString() == pagingMarker
                }
        }
        val footer = requireExactlyOne("NewX outer timeline footer append", builderBody.indices.filter { i ->
            val call = builderBody[i] as? Instruction35c
            val key = builderBody.getOrNull(i - 1) as? OneRegisterInstruction
            call?.opcode == Opcode.INVOKE_INTERFACE && key?.opcode == Opcode.CONST_STRING &&
                call.registerD == key.registerA && call.getReference<MethodReference>()?.toString() == footerAdd &&
                builderBody[i - 1].getReference<StringReference>()?.string == "timeline_footer_key"
        })
        if (paging.size != 2 || paging[1] >= footer) {
            throw PatchException("NewX top and bottom paging-row append contracts changed")
        }
        val scopeCast = builderBody.getOrNull(2) as? OneRegisterInstruction
        if (scopeCast?.opcode != Opcode.CHECK_CAST || scopeCast.registerA != 1 ||
            !builder.provesParameterValue(2, 1, builder.parameterRegister(0))) {
            throw PatchException("NewX timeline item builder scope contract changed")
        }
        for (site in (paging + footer).sortedDescending()) {
            val call = builderBody[site] as? Instruction35c
                ?: throw PatchException("NewX decoration append instruction changed")
            if (call.registerC != 1) throw PatchException("NewX decoration append scope changed")
            builder.insertHook(site + 1, excludedRegisters = listOf(1), relocateBranchTargets = false) {
                // A branch that skipped the stock append must also skip this observation.
                val temp = scratchRegister(RegisterLimit.FOUR_BIT)
                instanceOf(temp, 1, SCOPE)
                ifEqz(temp, Target.Original)
                move(temp, 1, OBJECT)
                checkCast(temp, SCOPE)
                iget(temp, temp, fieldReference("$SCOPE->c:Landroidx/appcompat/widget/y;"))
                iget(temp, temp, fieldReference("Landroidx/appcompat/widget/y;->a:I"))
                invokeStatic(methodReference("$ROWS->excludeLastAddedRow(${OBJECT}I)V"), 1, temp)
            }
        }

        // Carry the exclusions through the same provider that created each measured
        // row. A composition for another page/list must not reclassify older offsets.
        val measureMatch = requireExactlyOne("NewX lazy measured row", Fingerprint(
            definingClass = MEASURER, name = "L", returnType = MEASURED_ROW,
            parameters = listOf("I", "J"),
        ).scopedMatchAll())
        val measured = batch.draft(measureMatch.classDef, measureMatch.method)
        val measuredBody = measured.instructions
        val returned = measuredBody.lastOrNull() as? OneRegisterInstruction
        val constructor = measuredBody.getOrNull(measuredBody.size - 2) as? Instruction3rc
        if (returned?.opcode != Opcode.RETURN_OBJECT || constructor?.opcode != Opcode.INVOKE_DIRECT_RANGE ||
            constructor.startRegister != returned.registerA ||
            constructor.getReference<MethodReference>()?.let { it.definingClass == MEASURED_ROW && it.name == "<init>" } != true ||
            measuredBody.count { it.opcode == Opcode.RETURN_OBJECT } != 1 ||
            !listOf("$MEASURER->c:$PROVIDER", "$PROVIDER->b:$SCOPE", "$MEASURER->h:I").all { descriptor ->
                measuredBody.any { it.getReference<FieldReference>()?.toString() == descriptor }
            }) throw PatchException("NewX measured-row provider/return contract changed")
        val resultReg = returned.registerA
        val measureThis = measured.p0Register
        measured.insertHook(measuredBody.size - 1, excludedRegisters = listOf(resultReg, measureThis)) {
            val provider = scratchRegister(RegisterLimit.FOUR_BIT)
            val total = scratchRegister(RegisterLimit.FOUR_BIT)
            move(provider, measureThis, MEASURER)
            iget(total, provider, fieldReference("$MEASURER->h:I"))
            iget(provider, provider, fieldReference("$MEASURER->c:$PROVIDER"))
            iget(provider, provider, fieldReference("$PROVIDER->b:$SCOPE"))
            invokeStatic(methodReference("$ROWS->measured($OBJECT${OBJECT}I)V"), provider, resultReg, total)
        }

        method.insertHook(index = 0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$DEVICE_DIAG->timelineRoot()V"))
        }
        for ((owner, name, probe) in listOf(
            Triple(RENDERER, "c", "listRenderer"),
            Triple("Lcom/x/home/tabbed/a;", "i", "homeScaffoldI"),
            Triple("Lcom/x/home/tabbed/a;", "j", "homeScaffoldJ"),
        )) {
            val hits = Fingerprint(definingClass = owner, name = name).scopedMatchAll()
            if (hits.isEmpty()) throw PatchException("Missing device diagnostic probe: $owner->$name")
            hits.distinctBy { it.method }.forEach { entry ->
                batch.draft(entry.classDef, entry.method).insertHook(index = 0, relocateBranchTargets = false) {
                    invokeStatic(methodReference("$DEVICE_DIAG->$probe()V"))
                }
            }
        }
        batch.commit()
    }
}
