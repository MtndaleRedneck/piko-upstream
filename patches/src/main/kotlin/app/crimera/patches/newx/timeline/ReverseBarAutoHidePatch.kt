package app.crimera.patches.newx.timeline

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import com.android.tools.smali.dexlib2.AccessFlags
import app.morphe.patcher.patch.classDefByOrNull
import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.ClassDef
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.extensions.InstructionExtensions.instructions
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
private const val NESTED_SCROLL_PACKAGE = "Landroidx/compose/ui/input/nestedscroll/"
private const val UNIT_PACKAGE = "Landroidx/compose/ui/unit/"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"

@Suppress("unused")
val reverseBarAutoHidePatch = patch(
    name = "Reverse bar auto-hide",
    description = "Reverse the scroll direction that hides or shows the top bar and bottom navigation, including glass navigation.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(COMPATIBILITY_NEW_X)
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
        // R8 renames these classes on every X build, so every owner is resolved by shape.
        val tabObservers = mutableListOf<ClassDef>()
        val homeClasses = mutableListOf<ClassDef>()
        classDefForEach { classDef ->
            if (classDef.type.startsWith("Lcom/x/main/tabs/") &&
                classDef.interfaces.any { it.startsWith(NESTED_SCROLL_PACKAGE) }) tabObservers += classDef
            if (classDef.type.startsWith("Lcom/x/home/tabbed/")) homeClasses += classDef
        }
        // NestedScrollConnection is obfuscated as well: take it from the tab observers that implement it.
        val nestedScroll = requireExactlyOne("Compose NestedScrollConnection", tabObservers
            .flatMap { it.interfaces }.filter { it.startsWith(NESTED_SCROLL_PACKAGE) }.distinct())
        fun Method.body() = implementation?.instructions?.toList().orEmpty()
        fun ClassDef.preScroll() = methods.singleOrNull {
            it.returnType == "J" && it.parameterTypes.map(CharSequence::toString) == listOf("I", "J")
        }
        fun Instruction.visibilityCall() = getReference<MethodReference>()?.takeIf {
            it.definingClass.startsWith("Lcom/x/ui/common/") && it.returnType == "V" &&
                it.parameterTypes.size == 2 && it.parameterTypes[1].toString() == "Z"
        }
        fun Instruction.accumulatorCall() = getReference<MethodReference>()?.takeIf {
            it.definingClass.startsWith("Lcom/x/main/tabs/") && it.returnType == "Ljava/lang/Boolean;" &&
                it.parameterTypes.map(CharSequence::toString) == listOf("F")
        }
        val simpleOwner = requireExactlyOne("Main tabs simple chrome scroll observer", tabObservers.filter { owner ->
            owner.preScroll()?.body()?.count { it.visibilityCall() != null } == 2
        })
        val snapOwner = requireExactlyOne("Main tabs snap chrome scroll observer", tabObservers.filter { owner ->
            owner.preScroll()?.body()?.count { it.accumulatorCall() != null } == 2
        })
        fun MutableClass.preScrollMethod() = methods.single {
            it.returnType == "J" && it.parameterTypes.map(CharSequence::toString) == listOf("I", "J")
        }
        val simple = mutableClassDefBy(simpleOwner.type).preScrollMethod()
        val simpleBody = simple.instructions
        val readY = requireExactlyOne("Main tabs simple vertical delta extraction", simpleBody.indices.filter { index ->
            val ref = simpleBody[index].getReference<MethodReference>()
            ref?.definingClass == "Ljava/lang/Float;" && ref.name == "intBitsToFloat" && ref.returnType == "F"
        })
        val y = simpleBody.getOrNull(readY + 1) as? OneRegisterInstruction
            ?: throw PatchException("Missing simple chrome vertical delta")
        val visibility = simpleBody.mapNotNull { it.visibilityCall() }
        val visibilityCalls = visibility.size
        val chromeClass = requireExactlyOne("Main tabs chrome owner", visibility.map { it.definingClass }.distinct())
        val providerClass = requireExactlyOne("Main tabs chrome provider",
            visibility.map { it.parameterTypes[0].toString() }.distinct())
        if (y.opcode != Opcode.MOVE_RESULT || simpleBody.getOrNull(readY - 1)?.opcode != Opcode.LONG_TO_INT ||
            simpleBody.getOrNull(readY - 2)?.opcode != Opcode.AND_LONG_2ADDR || visibilityCalls != 2) {
            throw PatchException("Main tabs simple chrome accumulator has changed")
        }
        simple.insertHook(index = readY + 2, excludedRegisters = listOf(y.registerA), relocateBranchTargets = false) {
            invokeStatic(methodReference("$REVERSE_BAR->simpleDelta(F)F"), y.registerA)
            moveResult(y.registerA, "F")
        }

        val snapClass = mutableClassDefBy(snapOwner.type)
        val snap = snapClass.preScrollMethod()
        val snapBody = snap.instructions
        val accumulator = requireExactlyOne("Main tabs snap accumulator",
            snapBody.mapNotNull { it.accumulatorCall()?.definingClass }.distinct())
        val accumulatorCalls = snapBody.indices.filter { snapBody[it].accumulatorCall() != null }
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
                it.definingClass == accumulator && it.name == "d" && it.type == "F"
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

        // Where a top bar registers its collapsed fraction, the snap observer copies it and never
        // reads a delta. Reverse makes Home's top bar copy the chrome, so route every read of
        // that fraction (pre-scroll, post-scroll and fling settle) through the extension.
        fun Method.fractionReads(): List<Pair<Int, String>> {
            val body = body()
            return body.indices.mapNotNull { index ->
                val field = body[index].getReference<FieldReference>() ?: return@mapNotNull null
                val call = body.getOrNull(index + 1)?.getReference<MethodReference>() ?: return@mapNotNull null
                if (body[index].opcode != Opcode.IGET_OBJECT || field.definingClass != snapOwner.type ||
                    call.name != "invoke" || call.returnType != "Ljava/lang/Object;" || call.parameterTypes.isNotEmpty() ||
                    body.getOrNull(index + 2)?.opcode != Opcode.MOVE_RESULT_OBJECT
                ) return@mapNotNull null
                index to field.name
            }
        }
        val fractionField = requireExactlyOne("Main tabs snap collapsed fraction provider",
            snapClass.methods.flatMap { method ->
                val body = method.body()
                method.fractionReads().filter { (index, _) ->
                    body.getOrNull(index + 3)?.getReference<TypeReference>()?.type == "Ljava/lang/Float;"
                }.map { it.second }
            }.distinct())
        val fractionSites = snapClass.methods.flatMap { method ->
            method.fractionReads().filter { it.second == fractionField }.map { method to it.first + 3 }
        }
        if (fractionSites.map { it.first }.distinct().size != 3 || fractionSites.size != 3) {
            throw PatchException("Main tabs snap collapsed fraction reads changed: ${fractionSites.size}")
        }
        fractionSites.forEach { (method, index) ->
            val result = (method.instructions[index - 1] as OneRegisterInstruction).registerA
            method.insertHook(index = index, excludedRegisters = listOf(result), relocateBranchTargets = false) {
                invokeStatic(methodReference("$REVERSE_BAR->chromeFraction(Ljava/lang/Object;)Ljava/lang/Object;"), result)
                moveResult(result, "Ljava/lang/Object;")
            }
        }

        // The bottom controller is the one field of the provider the snap observer drives.
        val bottomField = requireExactlyOne("Main tabs bottom chrome controller", snapClass.methods.flatMap { method ->
            method.body().mapNotNull { instruction ->
                instruction.getReference<FieldReference>()?.takeIf { it.definingClass == providerClass }?.name
            }
        }.distinct())
        // The CompositionLocal that supplies the provider, read where the chrome owner consumes it.
        val localField = requireExactlyOne("Main tabs chrome composition local", classDefBy(chromeClass).methods.flatMap { method ->
            val body = method.body()
            body.indices.mapNotNull { index ->
                val local = body[index].getReference<FieldReference>()
                    ?.takeIf { body[index].opcode == Opcode.SGET_OBJECT && it.definingClass == chromeClass }
                    ?: return@mapNotNull null
                local.name.takeIf {
                    body.getOrNull(index + 3)?.opcode == Opcode.CHECK_CAST &&
                        body[index + 3].getReference<TypeReference>()?.type == providerClass
                }
            }
        }.distinct())
        // Home creates one Material behavior used by its regular scaffold and glass header.
        // Subscribe to the same native bottom visibility inside that Home composition.
        val behaviors = homeClasses.mapNotNull { owner ->
            if (owner.methods.none { it.parameterTypes.isEmpty() && it.returnType == nestedScroll }) return@mapNotNull null
            val observer = owner.fields.mapNotNull { field ->
                homeClasses.singleOrNull { it.type == field.type && nestedScroll in it.interfaces }
            }.singleOrNull() ?: return@mapNotNull null
            owner.type to observer.type
        }
        val (behaviorType, observerType) = requireExactlyOne("NewX Home Material behavior", behaviors)
        // The Material behavior's state, found by what each member does.
        val behaviorClass = classDefBy(behaviorType)
        val observerField = requireExactlyOne("NewX Home Material observer field",
            behaviorClass.fields.filter { it.type == observerType }).name
        val (stateGetter, stateClass) = requireExactlyOne("NewX Home Material top state", behaviorClass.methods.mapNotNull { method ->
            val type = classDefByOrNull(method.returnType)?.takeIf { it.type.startsWith("Landroidx/compose/material3/") }
            type?.takeIf { state ->
                method.parameterTypes.isEmpty() && state.methods.any {
                    it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf("F", "F", "F")
                }
            }?.let { method.name to it }
        }.distinct())
        val limitField = requireExactlyOne("NewX top bar height limit",
            stateClass.fields.filter { it.type == "F" && !AccessFlags.FINAL.isSet(it.accessFlags) }).name
        val fraction = requireExactlyOne("NewX top bar collapsed fraction", stateClass.methods.filter { method ->
            method.returnType == "F" && method.parameterTypes.isEmpty() &&
                method.body().any { it.getReference<FieldReference>()?.name == limitField }
        }).name
        // The height offset is the setter that clamps to the limit.
        val offset = requireExactlyOne("NewX top bar height offset", stateClass.methods.filter { method ->
            method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf("F") &&
                method.body().any { it.getReference<MethodReference>()?.name == "coerceIn" }
        }).name
        mutableClassDefBy(HOME_TOP).methods.single { it.name == "chromeNames" }.returnEarly(
            listOf(chromeClass.removeSurrounding("L", ";").replace('/', '.'), localField, bottomField,
                observerField, stateGetter, limitField, fraction, offset, resolveSideEffect()).joinToString("|"),
        )

        fun Instruction.isBehaviorCast() = opcode == Opcode.CHECK_CAST && getReference<TypeReference>()?.type == behaviorType
        // R8 moves this composable into unrelated packages, so match it across every class.
        val homeOwners = mutableListOf<Pair<ClassDef, Method>>()
        classDefForEach { owner ->
            owner.methods.forEach { method ->
                val types = method.parameterTypes.map(CharSequence::toString)
                // Older builds add a second Compose flags word at the end.
                if (method.returnType == "V" && types.size in 7..8 && types.subList(2, 7) == listOf(
                        "Z", "Landroidx/compose/ui/Modifier;", "Lkotlin/jvm/functions/Function1;", COMPOSER, "I",
                    ) && types.drop(7).all { it == "I" } && method.body().any { it.isBehaviorCast() }
                ) homeOwners += owner to method
            }
        }
        val (homeOwner, homeMethod) = requireExactlyOne("NewX Home top bar owner", homeOwners)
        val home = mutableClassDefBy(homeOwner.type).methods.single {
            it.name == homeMethod.name && it.parameterTypes == homeMethod.parameterTypes
        }
        val homeBody = home.instructions
        val top = requireExactlyOne("NewX remembered Home Material behavior",
            homeBody.indices.filter { homeBody[it].isBehaviorCast() })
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
        val observerClass = mutableClassDefBy(observerType)
        val delegateType = requireExactlyOne("NewX Home Material delegate type",
            observerClass.fields.map { it.type }.filter { it.startsWith("Landroidx/compose/material3/") })
        // Velocity's obfuscated name changes between X versions (unit/q on one, unit/r on the next).
        // Read it from what the app's own onPostFling implementations construct.
        val velocities = mutableSetOf<String>()
        classDefForEach { owner ->
            if (nestedScroll in owner.interfaces) owner.methods.filter {
                it.returnType == "Ljava/lang/Object;" && it.parameterTypes.map(CharSequence::toString) ==
                    listOf("J", "J", "Lkotlin/coroutines/Continuation;")
            }.forEach { method ->
                method.implementation?.instructions?.forEach {
                    val type = it.getReference<TypeReference>()?.type
                    if (it.opcode == Opcode.NEW_INSTANCE && type != null && type.startsWith(UNIT_PACKAGE)) {
                        velocities += type
                    }
                }
            }
        }
        val velocity = requireExactlyOne("NewX scroll Velocity type", velocities.toList())
        for ((params, returnType) in listOf(
            listOf("I", "J") to "J",
            listOf("I", "J", "J") to "J",
            listOf("J", "J", "Lkotlin/coroutines/Continuation;") to "Ljava/lang/Object;",
        )) {
            val name = when (params.size) { 2 -> "v"; else -> if (returnType == "J") "H" else "l" }
            val original = requireExactlyOne("NewX Home Material scroll callback $name", observerClass.methods.filter {
                it.returnType == returnType && it.parameterTypes.map(CharSequence::toString) == params
            })
            val body = original.instructions
            val firstParameter = original.parameterRegister(0)
            val receiver = firstParameter - 1
            val site = if (name == "v") requireExactlyOne("NewX Home Material delegate after refresh", body.indices.filter { i ->
                val field = body[i].getReference<FieldReference>()
                body[i].opcode == Opcode.IGET_OBJECT && field?.definingClass == observerType && field.type == delegateType
            }) else 0
            if (name != "v" && body[site].getReference<FieldReference>()?.let {
                    it.definingClass == observerType && it.type == nestedScroll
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
                    newInstance(receiver, velocity)
                    invokeDirect(methodReference("$velocity-><init>(J)V"),
                        receiver, firstParameter, firstParameter + 1)
                    returnObject(receiver)
                }
            }
            observerClass.methods.remove(original)
            observerClass.methods.add(observer)
        }
    }
}
