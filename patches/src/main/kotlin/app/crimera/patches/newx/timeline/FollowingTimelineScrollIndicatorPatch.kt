package app.crimera.patches.newx.timeline

import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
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
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22s
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val RENDERER = "Lcom/x/urt/ui/x1;"
private const val KIND = "Lcom/x/models/timelines/u;"
private const val STATE = "Landroidx/compose/foundation/lazy/o0;"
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
    default = false,
) {
    unsupportedOnMount(default = false)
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
        // The old RecyclerView renews its native fade on an attempted drag even when its
        // LayoutManager consumes zero. Match the actual blocked-forward state arm here,
        // not a generic "is scrolling" flag or a list-count change inside the draw callback.
        val scrollDelta = requireExactlyOne("NewX stock lazy-list scroll-delta callback", Fingerprint(
            definingClass = "Lai/x/grok/datastore/e;", name = "invoke", returnType = OBJECT,
            parameters = listOf(OBJECT),
        ).scopedMatchAll())
        val stockDelta = batch.draft(scrollDelta.classDef, scrollDelta.method)
        val scrollBody = stockDelta.instructions
        val forward = requireExactlyOne("NewX lazy-list forward consumption gate", scrollBody.indices.filter { index ->
            val insn = scrollBody[index] as? Instruction35c
            insn?.opcode == Opcode.INVOKE_VIRTUAL && insn.registerCount == 1 &&
                insn.getReference<MethodReference>()?.toString() == "$STATE->c()Z"
        })
        val forwardAccess = scrollBody[forward] as Instruction35c
        val allowed = scrollBody.getOrNull(forward + 1) as? OneRegisterInstruction
            ?: throw PatchException("NewX forward consumption result moved")
        val noConsumption = scrollBody.getOrNull(forward + 2) as? BuilderInstruction21t
            ?: throw PatchException("NewX forward consumption branch moved")
        val signedGuard = scrollBody.getOrNull(forward - 1) as? BuilderInstruction21t
            ?: throw PatchException("NewX forward scroll sign guard moved")
        val zeroReturn = noConsumption.target.location.index
        if (allowed.opcode != Opcode.MOVE_RESULT || noConsumption.opcode != Opcode.IF_EQZ ||
            allowed.registerA != noConsumption.registerA || forwardAccess.registerC == allowed.registerA ||
            signedGuard.opcode != Opcode.IF_GEZ || signedGuard.target.location.index != forward + 3 ||
            scrollBody.getOrNull(forward - 2)?.opcode != Opcode.CMPG_FLOAT ||
            scrollBody.getOrNull(zeroReturn)?.opcode != Opcode.NEG_FLOAT ||
            scrollBody.getOrNull(zeroReturn + 1)?.getReference<MethodReference>()?.toString() !=
                "Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;" ||
            scrollBody.getOrNull(zeroReturn + 3)?.opcode != Opcode.RETURN_OBJECT) {
            throw PatchException("NewX exact zero-consumption forward arm changed")
        }
        stockDelta.insertHook(index = forward + 2, relocateBranchTargets = false) {
            ifNez(allowed.registerA, Target.Original)
            invokeStatic(methodReference("Lapp/morphe/extension/newx/timeline/FollowingTimelineThumb;" +
                "->onBlockedForwardScroll(Ljava/lang/Object;)V"), forwardAccess.registerC)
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
