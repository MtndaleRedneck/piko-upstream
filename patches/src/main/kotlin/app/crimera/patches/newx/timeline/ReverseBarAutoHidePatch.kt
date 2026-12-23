package app.crimera.patches.newx.timeline

import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.numberOfParameterRegisters
import app.morphe.util.cloneMutable
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val REVERSE_BAR = "Lapp/morphe/extension/newx/timeline/ReverseBarAutoHide;"
private const val HOME_TOP = "Lapp/morphe/extension/newx/timeline/HomeTopChrome;"
private const val HOME_BEHAVIOR = "Lcom/x/home/tabbed/h1;"
private const val HOME_OBSERVER = "Lcom/x/home/tabbed/g1;"
private const val SIMPLE_SCROLL = "Lcom/x/main/tabs/s0;"
private const val SNAP_SCROLL = "Lcom/x/main/tabs/m0;"
private const val SNAP_ACCUMULATOR = "Lcom/x/main/tabs/o0;"

@Suppress("unused")
val reverseBarAutoHidePatch = patch(
    name = "Reverse bar auto-hide",
    description = "Reverse the scroll direction that hides or shows the top bar and bottom navigation, including glass navigation.",
    default = false,
) {
    unsupportedOnMount(default = false)
    compatibleWith(Compatibility(
        name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29)),
    ))
    category("Experimental")
    dependsOn(postBottomBarPolicyPatch)
    newXToggle(
        id = "newx.experimental.reverse_bar_auto_hide",
        category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_reverse_bar_auto_hide"),
        order = 65,
        defaultValue = false,
        rebootApp = true,
    )
    execute {
        val simple = requireExactlyOne("Main tabs simple chrome scroll observer", Fingerprint(
            definingClass = SIMPLE_SCROLL, name = "v", parameters = listOf("I", "J"), returnType = "J",
        ).scopedMatchAll()).method
        val simpleBody = simple.instructions
        val readY = requireExactlyOne("Main tabs simple vertical delta extraction", simpleBody.indices.filter { index ->
            val ref = simpleBody[index].getReference<MethodReference>()
            ref?.definingClass == "Ljava/lang/Float;" && ref.name == "intBitsToFloat" && ref.returnType == "F"
        })
        val y = simpleBody.getOrNull(readY + 1) as? OneRegisterInstruction
            ?: throw PatchException("Missing simple chrome vertical delta")
        val visibilityCalls = simpleBody.count { instruction ->
            val ref = instruction.getReference<MethodReference>()
            ref?.definingClass == "Lcom/x/ui/common/f4;" && ref.name == "e" && ref.returnType == "V"
        }
        if (y.opcode != Opcode.MOVE_RESULT || simpleBody.getOrNull(readY - 1)?.opcode != Opcode.LONG_TO_INT ||
            simpleBody.getOrNull(readY - 2)?.opcode != Opcode.AND_LONG_2ADDR || visibilityCalls != 2) {
            throw PatchException("Main tabs simple chrome accumulator has changed")
        }
        simple.insertHook(index = readY + 2, excludedRegisters = listOf(y.registerA), relocateBranchTargets = false) {
            invokeStatic(methodReference("$REVERSE_BAR->simpleDelta(F)F"), y.registerA)
            moveResult(y.registerA, "F")
        }

        val snap = requireExactlyOne("Main tabs snap chrome scroll observer", Fingerprint(
            definingClass = SNAP_SCROLL, name = "v", parameters = listOf("I", "J"), returnType = "J",
        ).scopedMatchAll()).method
        val snapBody = snap.instructions
        val accumulatorCalls = snapBody.indices.filter { index ->
            val ref = snapBody[index].getReference<MethodReference>()
            ref?.definingClass == SNAP_ACCUMULATOR && ref.name == "a" && ref.parameterTypes == listOf("F") &&
                ref.returnType == "Ljava/lang/Boolean;"
        }
        val physicalGuardCall = accumulatorCalls.firstOrNull()
            ?: throw PatchException("Main tabs snap physical guard was not found")
        val step = requireExactlyOne("Main tabs snap's ordinary signed collapse delta", accumulatorCalls.filter { index ->
            val call = snapBody[index] as? Instruction35c ?: return@filter false
            val negate = snapBody.getOrNull(index - 1) as? TwoRegisterInstruction ?: return@filter false
            call.opcode == Opcode.INVOKE_VIRTUAL && call.registerCount == 2 && negate.opcode == Opcode.NEG_FLOAT &&
                negate.registerA == call.registerD && negate.registerB == call.registerD
        })
        if (accumulatorCalls.size != 2 || step <= physicalGuardCall ||
            snapBody.getOrNull(physicalGuardCall - 1)?.getReference<FieldReference>()?.let {
                it.definingClass == SNAP_ACCUMULATOR && it.name == "d" && it.type == "F"
            } != true) {
            throw PatchException("Main tabs snap top-of-feed guard changed")
        }
        val delta = (snapBody[step] as Instruction35c).registerD
        // Leave the earlier physical scroll distance, top-edge recovery, native overscroll and
        // the forced-collapse/snap callbacks intact. Only the normal chrome accumulator gets it.
        snap.insertHook(index = step, excludedRegisters = listOf(delta), relocateBranchTargets = false) {
            invokeStatic(methodReference("$REVERSE_BAR->snapDelta(F)F"), delta)
            moveResult(delta, "F")
        }

        // Home creates one Material behavior used by its regular scaffold and glass header.
        // Subscribe to the same native bottom visibility inside that Home composition.
        val home = requireExactlyOne("NewX Home top bar owner", Fingerprint(
            definingClass = "Lcom/x/home/tabbed/a;", name = "f", returnType = "V",
            parameters = listOf("Lcom/x/compose/core/q3;", "Lcom/x/home/v;", "Z", "Landroidx/compose/ui/Modifier;",
                "Lkotlin/jvm/functions/Function1;", "Landroidx/compose/runtime/Composer;", "I"),
        ).scopedMatchAll()).method
        val homeBody = home.instructions
        val top = requireExactlyOne("NewX remembered Home Material behavior", homeBody.indices.filter { i ->
            homeBody[i].opcode == Opcode.CHECK_CAST &&
                homeBody[i].getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type == HOME_BEHAVIOR
        })
        val topRegister = (homeBody[top] as OneRegisterInstruction).registerA
        val composeParam = home.parameterRegister(5)
        val composer = requireExactlyOne("NewX Home top bar composer", (0 until top).mapNotNull { i ->
            val move = homeBody[i] as? TwoRegisterInstruction ?: return@mapNotNull null
            move.registerA.takeIf { move.opcode == Opcode.MOVE_OBJECT_FROM16 && move.registerB == composeParam }
        }.distinct())
        home.insertHook(index = top + 1, excludedRegisters = listOf(topRegister, composer), relocateBranchTargets = false) {
            invokeStatic(methodReference("$HOME_TOP->bind(Ljava/lang/Object;Ljava/lang/Object;)V"), topRegister, composer)
        }

        // Only this Home wrapper is gated, and only after a shared visibility binding succeeds.
        // The pre-scroll refresh prefix stays intact. No target scroll deltas or flings are edited.
        for ((name, params, returnType) in listOf(
            Triple("v", listOf("I", "J"), "J"),
            Triple("H", listOf("I", "J", "J"), "J"),
            Triple("l", listOf("J", "J", "Lkotlin/coroutines/Continuation;"), "Ljava/lang/Object;"),
        )) {
            val match = requireExactlyOne("NewX Home Material scroll callback $name", Fingerprint(
                definingClass = HOME_OBSERVER, name = name, parameters = params, returnType = returnType,
            ).scopedMatchAll())
            val original = match.method
            val body = original.instructions
            val firstParameter = original.parameterRegister(0)
            val receiver = firstParameter - 1
            val site = if (name == "v") requireExactlyOne("NewX Home Material delegate after refresh", body.indices.filter { i ->
                val field = body[i].getReference<FieldReference>()
                body[i].opcode == Opcode.IGET_OBJECT && field?.definingClass == HOME_OBSERVER && field.name == "b" &&
                    field.type == "Landroidx/compose/material3/s4;"
            }) else 0
            if (name != "v" && body[site].getReference<FieldReference>()?.let {
                    it.definingClass == HOME_OBSERVER && it.name == "a" && it.type == "Landroidx/compose/ui/input/nestedscroll/a;"
                } != true) throw PatchException("NewX Home Material scroll delegate changed")
            // The short native delegates have no dead local at entry. The clone's prologue
            // copies inputs back to their original DEX registers and reserves one byte slot.
            val observer = original.cloneMutable(additionalRegisters = original.numberOfParameterRegisters + 1)
            val prefix = observer.instructions.size - body.size
            observer.insertHook(index = site + prefix, excludedRegisters = listOf(receiver), relocateBranchTargets = name == "v") {
                val takeOver = scratchRegister(RegisterLimit.BYTE)
                invokeStatic(methodReference("$HOME_TOP->suppressMaterialScroll(Ljava/lang/Object;)Z"), receiver)
                moveResult(takeOver, "Z")
                ifEqz(takeOver, Target.Original)
                // All parameter words are dead on this return path. Stock NestedScrollConnection
                // returns zero Offset or zero Velocity when it has no participating effect.
                constLong(firstParameter, 0)
                if (returnType == "J") returnWide(firstParameter)
                else {
                    newInstance(receiver, "Landroidx/compose/ui/unit/q;")
                    invokeDirect(methodReference("Landroidx/compose/ui/unit/q;-><init>(J)V"),
                        receiver, firstParameter, firstParameter + 1)
                    returnObject(receiver)
                }
            }
            match.classDef.methods.remove(original)
            match.classDef.methods.add(observer)
        }
    }
}
