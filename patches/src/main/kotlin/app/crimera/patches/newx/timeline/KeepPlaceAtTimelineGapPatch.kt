package app.crimera.patches.newx.timeline

import app.crimera.bytecode.Target
import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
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
private const val GAP_STATE = "Landroidx/compose/foundation/lazy/o0;"
private const val GAP_EVENT = "Lcom/x/urt/items/cursor/a;"
private const val GAP_CALLBACK = "Lkotlin/jvm/functions/Function1;"
private const val GAP_REPO_INTERFACE = "Lcom/x/repositories/urt/u2;"
private const val GAP_CURSOR = "Lcom/x/models/timelines/items/k0;"
private const val GAP_REPO = "Lcom/x/repositories/urt/f0;"
private const val GAP_REQUEST = "Lcom/x/models/timelines/d;"
private const val GAP_ROW = "Lcom/x/urt/items/cursor/g;"
private const val GAP_EXTENSION = "Lapp/morphe/extension/newx/timeline/TimelineGapBridge;"
private const val GAP_RENDERER = "Lcom/x/urt/ui/x1;"
private const val GAP_POSITION = "Landroidx/compose/foundation/lazy/e0;"
private const val GAP_LOOKUP = "Landroidx/compose/foundation/lazy/layout/w;->p(Landroidx/compose/foundation/lazy/layout/q0;Ljava/lang/Object;I)I"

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
        targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 32)),
    ))
    newXToggle(
        id = "newx.timeline.auto_open_post_gaps", category = Categories.TIMELINE,
        strings = settingStrings("piko_newx_auto_open_post_gaps"), order = 205, defaultValue = false,
    )
    execute {
        val batch = DetachedNewXMethodBatch()
        val list = requireExactlyOne("NewX Home gap list binding", Fingerprint(
            definingClass = GAP_RENDERER, returnType = "V", parameters = listOf(
                GAP_STATE, "Landroidx/compose/foundation/layout/d3;", "Landroidx/compose/foundation/gestures/a3;",
                "Lkotlin/jvm/functions/Function1;", GAP_MODIFIER, GAP_MODIFIER, GAP_COMPOSER, "I",
            ),
        ).scopedMatchAll())
        val request = requireExactlyOne("NewX native timeline load", Fingerprint(
            definingClass = GAP_REPO, parameters = listOf(GAP_REQUEST, GAP_CURSOR), returnType = "V",
        ).scopedMatchAll())
        val load = batch.draft(request.classDef, request.method)
        val repo = load.p0Register
        load.insertHook(0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$GAP_EXTENSION->beforeLoad($GAP_OBJECT$GAP_OBJECT$GAP_OBJECT)V"), repo, repo + 1, repo + 2)
        }
        val measure = requireExactlyOne("NewX lazy timeline measure", Fingerprint(
            definingClass = "Landroidx/compose/foundation/lazy/", returnType = "Landroidx/compose/ui/layout/f1;",
            parameters = listOf("Landroidx/compose/foundation/lazy/layout/v0;", "J"),
            filters = listOf(string("invalid beforeContentPadding"), string("negative currentFirstItemScrollOffset")),
        ).scopedMatchAll())
        val layout = batch.draft(measure.classDef, measure.method)
        val locate = requireExactlyOne("NewX scroll key lookup", layout.instructions.indices.filter { i ->
            layout.instructions[i].getReference<MethodReference>()?.toString() == GAP_LOOKUP
        })
        val call = layout.instructions[locate] as? FiveRegisterInstruction
            ?: throw PatchException("NewX timeline key lookup is not a five-register invoke")
        val keyRead = layout.instructions[locate - 1] as? TwoRegisterInstruction
        val positionRead = layout.instructions[locate - 5] as? TwoRegisterInstruction
        val start = locate - 5
        if (call.registerCount != 3 || keyRead?.opcode != Opcode.IGET_OBJECT || keyRead.registerA != call.registerD ||
            layout.instructions[locate - 1].getReference<FieldReference>()?.toString() != "$GAP_POSITION->e:$GAP_OBJECT" ||
            positionRead?.opcode != Opcode.IGET_OBJECT || positionRead.registerA != keyRead.registerB ||
            layout.instructions[start].getReference<FieldReference>()?.toString() != "$GAP_STATE->e:$GAP_POSITION") {
            throw PatchException("NewX lazy measure anchor registers changed")
        }
        layout.insertHook(start, relocateBranchTargets = true) {
            invokeStatic(methodReference("$GAP_EXTENSION->beforeMeasure($GAP_OBJECT$GAP_OBJECT)V"),
                positionRead.registerB, call.registerC)
        }
        val row = requireExactlyOne("NewX real cursor row drawing", Fingerprint(
            definingClass = GAP_ROW, returnType = "V", parameters = listOf(
                "Lcom/x/urt/scroll/w;", "Z", "Landroidx/compose/foundation/layout/d3;", GAP_MODIFIER, "Z", GAP_COMPOSER, "I",
            ),
        ).scopedMatchAll())
        val draw = batch.draft(row.classDef, row.method)
        val model = draw.p0Register
        draw.insertHook(0, excludedRegisters = (model..model + 7).toList(), relocateBranchTargets = false) {
            val replacement = scratchRegister(RegisterLimit.FOUR_BIT)
            invokeStatic(methodReference("$GAP_EXTENSION->withDraw($GAP_OBJECT$GAP_OBJECT$GAP_OBJECT)$GAP_OBJECT"), model, model + 4, model + 6)
            moveResult(replacement, GAP_OBJECT)
            ifEqz(replacement, Target.Original)
            checkCast(replacement, GAP_MODIFIER)
            move(model + 4, replacement, GAP_MODIFIER)
            // Slot three is the modifier in the cursor row's original Compose flags.
            add(BuilderInstruction22s(Opcode.AND_INT_LIT16, model + 7, model + 7, 0x1c00.inv()))
        }
        val click = requireExactlyOne("NewX native inline gap click", Fingerprint(
            definingClass = "Lcom/x/urt/items/cursor/h;", name = "invoke", returnType = GAP_OBJECT,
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
                tap.instructions[index - 1].getReference<MethodReference>()?.toString() != "$GAP_EVENT-><init>($GAP_CURSOR)V") {
                throw PatchException("NewX cursor click event construction changed")
            }
            tap.insertHook(index, relocateBranchTargets = true) {
                invokeStatic(methodReference("$GAP_EXTENSION->noteClick($GAP_OBJECT$GAP_OBJECT)V"), send.registerC, send.registerD)
            }
        }
        // Capture the same event identity after coroutine dispatch, while the
        // original event and the target repo are both still in live registers.
        val callDescriptor = "$GAP_REPO_INTERFACE->${request.method.name}($GAP_REQUEST$GAP_CURSOR)V"
        val continuation = requireExactlyOne("NewX native cursor request origin", Fingerprint(
            definingClass = "Lcom/x/", name = "invokeSuspend", returnType = GAP_OBJECT, parameters = listOf(GAP_OBJECT),
            custom = { method, _ -> method.implementation?.instructions?.any {
                it.getReference<MethodReference>()?.toString() == callDescriptor &&
                    method.implementation!!.instructions.any { instruction ->
                        instruction.getReference<FieldReference>()?.toString() == "$GAP_REQUEST->GAP:$GAP_REQUEST"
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
            requestField?.toString() != "$GAP_REQUEST->GAP:$GAP_REQUEST" ||
            relay.instructions[relayIndex - 1].getReference<FieldReference>()?.toString() != "$GAP_EVENT->a:$GAP_CURSOR") {
            throw PatchException("NewX cursor origin event or native request register changed")
        }
        relay.insertHook(relayIndex, relocateBranchTargets = true) {
            invokeStatic(methodReference("$GAP_EXTENSION->nativeOrigin($GAP_OBJECT$GAP_OBJECT)V"),
                nativeCall.registerC, eventRead.registerB)
        }
        val seek = requireExactlyOne("NewX native scroll-position request", Fingerprint(
            definingClass = GAP_STATE, returnType = "V", parameters = listOf("I", "I", "Z"),
        ).scopedMatchAll())
        val jump = batch.draft(seek.classDef, seek.method)
        jump.insertHook(0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$GAP_EXTENSION->cancelAnchor($GAP_OBJECT)V"), jump.p0Register)
        }
        val scroll = requireExactlyOne("NewX native scroll transaction", Fingerprint(
            definingClass = GAP_STATE, returnType = GAP_OBJECT, parameters = listOf(
                "Landroidx/compose/foundation/y1;", "Lkotlin/jvm/functions/Function2;", "Lkotlin/coroutines/Continuation;",
            ),
        ).scopedMatchAll())
        val transaction = batch.draft(scroll.classDef, scroll.method)
        transaction.insertHook(0, relocateBranchTargets = false) {
            invokeStatic(methodReference("$GAP_EXTENSION->cancelAnchor($GAP_OBJECT)V"), transaction.p0Register)
        }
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
