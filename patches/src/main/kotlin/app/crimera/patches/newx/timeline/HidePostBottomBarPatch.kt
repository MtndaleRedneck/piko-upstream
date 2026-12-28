package app.crimera.patches.newx.timeline

import app.crimera.patches.newx.models.fieldForToStringLabel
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
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.string
import app.crimera.patches.settings.SettingsRegistrationState
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction21t
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val POST_BAR_POLICY = "Lapp/morphe/extension/newx/timeline/PostBottomBarPolicy;"
private const val GLASS_POST = "Lapp/morphe/extension/newx/timeline/GlassPostChrome;"
private const val POLICY = "Lapp/morphe/extension/newx/timeline/PostBottomBarPolicy;"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"

/** One common route guard, whether Reverse, the glass-only option, or both are installed. */
internal val postBottomBarPolicyPatch = patch(default = false) {
    dependsOn(classicDeviceDiagnosticsPatch)
    execute {
        fun typeWith(label: String, text: String, filter: (ClassDef) -> Boolean = { true }) = requireExactlyOne(
            label,
            Fingerprint(definingClass = "Lcom/x/", filters = listOf(string(text)),
                custom = { _, classDef -> filter(classDef) }).scopedMatchAll(),
        ).originalMethod.definingClass

        // R8 renames these on every build; the strings and shapes around them stay.
        val GLASS_HOST = typeWith("NewX glass bottom-bar renderer", "GlassBottomBarPress")
        val ACTIVE_DESTINATION = typeWith("NewX active destination", "SideColumnScreen(destination=")
        val postDestination = typeWith("NewX post destination", "https://x.com/i/status/") {
            it.type.startsWith("Lcom/x/navigation/") && AccessFlags.ABSTRACT.isSet(it.accessFlags)
        }
        fun MethodReference?.isGlassBar() = this != null && definingClass == GLASS_HOST && returnType == "V" &&
            parameterTypes.firstOrNull()?.toString() == "Lkotlin/jvm/functions/Function3;"
        val host = requireExactlyOne("NewX bottom navigation host", Fingerprint(
            definingClass = "Lcom/x/main/", returnType = "V", custom = { method, _ ->
                method.implementation?.instructions?.any { it.getReference<MethodReference>().isGlassBar() } == true
            },
        ).scopedMatchAll()).method
        val signature = host.parameterTypes.map(CharSequence::toString)
        // Main Tabs passes the last active navigation configuration, not the selected tab enum.
        val route = host.parameterRegister(requireExactlyOne("NewX active screen parameter",
            signature.indices.filter { signature[it] == ACTIVE_DESTINATION }))
        // The native hidden flag is whichever boolean parameter the host passes to the glass bar.
        val booleans = signature.indices.filter { signature[it] == "Z" }.map { host.parameterRegister(it) }.toSet()
        val originalHide = requireExactlyOne("NewX native bottom navigation hidden flag", host.instructions.let { code ->
            code.indices.filter { code[it].getReference<MethodReference>().isGlassBar() }.mapNotNull { site ->
                val call = code[site] as? Instruction3rc ?: return@mapNotNull null
                val parameters = call.getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString)
                if (parameters.getOrNull(3) != "Z") return@mapNotNull null
                val register = call.startRegister + parameters.take(3).sumOf { if (it == "J" || it == "D") 2 else 1 as Int }
                val move = (site - 1 downTo maxOf(0, site - 18)).firstNotNullOfOrNull { i ->
                    (code[i] as? TwoRegisterInstruction)?.takeIf {
                        code[i].opcode == Opcode.MOVE_FROM16 && it.registerA == register
                    }
                }
                move?.registerB?.takeIf { it in booleans }
            }.distinct()
        })
        // The regular bar's renderer is also renamed per build, so match its hidden-flag slot.
        fun MethodReference.takesHidden(argument: Int) =
            parameterTypes.getOrNull(argument)?.toString() == "Z"
        val slots = listOf<Triple<String, Int, (MethodReference) -> Boolean>>(
            Triple("glass", 3) { it.isGlassBar() },
            Triple("regular", 6) {
                it.definingClass.startsWith("Lcom/x/ui/common/") && it.definingClass != GLASS_HOST && it.takesHidden(6)
            },
        )
        val targets = slots.map { (label, argument, isSlot) ->
            val code = host.instructions
            val hiddenMoves = fun(site: Int): Boolean {
                val call = code[site] as Instruction3rc
                val ref = call.getReference<MethodReference>() ?: return false
                val register = call.startRegister + ref.parameterTypes.take(argument).sumOf {
                    if (it.toString() == "J" || it.toString() == "D") 2 else 1
                }
                return (maxOf(0, site - 18) until site).any { i ->
                    val move = code[i] as? TwoRegisterInstruction ?: return@any false
                    move.opcode == Opcode.MOVE_FROM16 && move.registerA == register && move.registerB == originalHide
                }
            }
            val callSite = requireExactlyOne("NewX native bottom slot $label", code.indices.filter { i ->
                val ref = code[i].getReference<MethodReference>()
                code[i] is Instruction3rc && ref != null && ref.returnType == "V" && isSlot(ref) && hiddenMoves(i)
            })
            val call = code[callSite] as Instruction3rc
            val ref = call.getReference<MethodReference>() ?: throw PatchException("Missing NewX native bottom slot")
            val parameters = ref.parameterTypes.map(CharSequence::toString)
            if (parameters.getOrNull(argument) != "Z") throw PatchException("NewX bottom slot native visibility moved")
            fun register(index: Int) = call.startRegister + parameters.take(index).fold(0) { n, type ->
                n + if (type == "J" || type == "D") 2 else 1
            }
            if (label == "glass") {
                if (parameters.takeLast(2) != listOf(COMPOSER, "I")) throw PatchException("NewX glass Compose inputs changed")
                Triple(callSite, -1, register(parameters.lastIndex - 1))
            } else Triple(callSite, register(argument), -1)
        }
        // Older builds drive the glass bar's visibility with animate*AsState and have no
        // Animatable progress to take over, so there the hidden argument is decided at the call.
        val snapshot = resolveSnapshotState()
        val animatedGlass = Fingerprint(
            definingClass = GLASS_HOST, returnType = "V",
            custom = { method, _ ->
                method.parameterTypes.firstOrNull()?.toString() == "Lkotlin/jvm/functions/Function3;"
            },
        ).scopedMatchAll().any { match ->
            match.method.instructions.any {
                val ref = it.getReference<FieldReference>()
                it.opcode == Opcode.IGET_OBJECT && ref?.type == snapshot.animationState &&
                    ref.definingClass.startsWith("Landroidx/compose/animation/core/")
            }
        }
        for ((site, register, composer) in targets.sortedByDescending { it.first }) {
            if (composer >= 0 && !animatedGlass) {
                val call = host.instructions[site] as Instruction3rc
                val parameters = call.getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString)
                fun slot(index: Int) = call.startRegister + parameters.take(index).sumOf {
                    if (it == "J" || it == "D") 2 else 1 as Int
                }
                val hidden = slot(3)
                // Parameter 3's "already compared" bits, so the bar re-reads the value it now gets.
                val changed = slot(parameters.lastIndex)
                // The host is out of free registers here, so each call passes one register as a range.
                host.addInstructions(site, """
                    invoke-static/range {v$route .. v$route}, $POLICY->noteRoute(Ljava/lang/Object;)V
                    invoke-static/range {v$hidden .. v$hidden}, $POLICY->glass(Z)Z
                    move-result v$hidden
                    invoke-static/range {v$changed .. v$changed}, $POLICY->recheckHidden(I)I
                    move-result v$changed
                """.trimIndent())
            } else if (composer >= 0) {
                // Scope the override to the real Main Tabs caller, not every use of glass.
                // Preserve all arguments, including the stock Compose default/changed mask.
                host.insertHook(index = site + 1, relocateBranchTargets = false) {
                    invokeStatic(methodReference("$GLASS_POST->end()V"))
                }
                host.insertHook(index = site, excludedRegisters = listOf(route, composer), relocateBranchTargets = false) {
                    invokeStatic(methodReference("$GLASS_POST->begin(Ljava/lang/Object;Ljava/lang/Object;)V"), route, composer)
                }
            } else {
                host.insertHook(index = site, excludedRegisters = listOf(register, route), relocateBranchTargets = false) {
                    invokeStatic(methodReference("$POST_BAR_POLICY->regular(ZLjava/lang/Object;)Z"), register, route)
                    moveResult(register, "Z")
                }
            }
        }
        if (!animatedGlass) {
            val destination = requireExactlyOne("NewX active destination description", classDefBy(ACTIVE_DESTINATION)
                .methods.filter { it.name == "toString" && it.parameterTypes.isEmpty() })
                .fieldForToStringLabel("SideColumnScreen(destination=").name
            SettingsRegistrationState.inject {
                val first = scratchRegister(RegisterLimit.FOUR_BIT)
                val second = scratchRegister(RegisterLimit.FOUR_BIT)
                constClass(first, ACTIVE_DESTINATION); constClass(second, postDestination)
                invokeStatic(methodReference("$POLICY->registerDestinations(Ljava/lang/Class;Ljava/lang/Class;)V"),
                    first, second)
                constString(first, destination)
                invokeStatic(methodReference("$POLICY->registerDestinationField(Ljava/lang/String;)V"), first)
            }
            return@execute
        }

        val glassMatch = requireExactlyOne("NewX remembered glass visibility owner", Fingerprint(
            definingClass = GLASS_HOST, returnType = "V",
            custom = { method, _ ->
                method.parameterTypes.firstOrNull()?.toString() == "Lkotlin/jvm/functions/Function3;"
            },
        ).scopedMatchAll())
        val glassOrig = glassMatch.method
        val glassCode = glassOrig.instructions
        val stockHard = glassOrig.parameterRegister(3)
        // The remembered visibility holder is the glass class that answers a no-argument boolean.
        val castAt = requireExactlyOne("NewX remembered glass visibility state", glassCode.indices.filter { i ->
            val type = glassCode[i].getReference<TypeReference>()?.type
            glassCode[i].opcode == Opcode.CHECK_CAST && type?.startsWith("Lcom/x/ui/common/glass/") == true &&
                classDefByOrNull(type)?.instanceFields?.any { !AccessFlags.FINAL.isSet(it.accessFlags) } == true &&
                classDefByOrNull(type)?.methods?.any {
                    it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == "Z" &&
                        it.implementation?.instructions?.count { i -> i.opcode == Opcode.RETURN } == 2
                } == true
        })
        val GLASS_VISIBILITY = requireNotNull(glassCode[castAt].getReference<TypeReference>()).type
        val animationState = snapshot.animationState
        val stateFactory = snapshot.factory
        val behavior = (glassCode[castAt] as OneRegisterInstruction).registerA
        val progressAt = requireExactlyOne("NewX glass's native animation progress", glassCode.indices.filter { i ->
            val ref = glassCode[i].getReference<FieldReference>()
            glassCode[i].opcode == Opcode.IGET_OBJECT && ref?.type == animationState &&
                ref.definingClass.startsWith("Landroidx/compose/animation/core/")
        })
        val progress = (glassCode[progressAt] as TwoRegisterInstruction).registerA
        val endpoint = requireExactlyOne("NewX glass structural hidden state", (progressAt + 1 until glassCode.size).filter { i ->
            val call = glassCode[i] as? Instruction3rc ?: return@filter false
            val ref = call.getReference<MethodReference>()
            call.startRegister == stockHard && call.registerCount == 1 && ref?.definingClass == "Ljava/lang/Boolean;" && ref.name == "valueOf"
        })
        val carrier = (endpoint - 1 downTo progressAt + 1).mapNotNull { i ->
            val move = glassCode[i] as? TwoRegisterInstruction ?: return@mapNotNull null
            move.registerA.takeIf { move.opcode == Opcode.MOVE_OBJECT_FROM16 && move.registerB == behavior }
        }.firstOrNull() ?: throw PatchException("NewX glass behavior carrier shifted")
        val addresses = glassCode.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        val branches = glassCode.indices.mapNotNull { i ->
            val branch = glassCode[i] as? Instruction21t ?: return@mapNotNull null
            if (i <= endpoint || branch.opcode != Opcode.IF_NEZ || branch.registerA != stockHard) return@mapNotNull null
            val destination = addresses.binarySearch(addresses[i] + branch.codeOffset)
            if (destination <= i || destination >= glassCode.size) throw PatchException("NewX glass slot branch moved")
            i to (destination - i)
        }
        if (branches.size != 4) throw PatchException("NewX glass slot has a different structural branch count")
        // Keep the original methods, original hard-hide argument and original Compose restart
        // capture. An added endpoint condition takes exactly the native hard-hide branch.
        for ((site, branchOffset) in branches.asReversed()) {
            glassOrig.insertHook(index = site, excludedRegisters = listOf(carrier), relocateBranchTargets = true) {
                val hidden = scratchRegister(RegisterLimit.BYTE)
                invokeStatic(methodReference("$GLASS_POST->removeAtRest(Ljava/lang/Object;)Z"), carrier)
                moveResult(hidden, "Z")
                ifNez(hidden, Target.AfterOriginal(branchOffset))
            }
        }
        val boxed = glassCode.getOrNull(endpoint + 1) as? OneRegisterInstruction
            ?: throw PatchException("NewX glass native hidden boxing moved")
        if (boxed.opcode != Opcode.MOVE_RESULT_OBJECT) throw PatchException("NewX glass native hidden box missing")
        glassOrig.insertHook(index = endpoint + 2, excludedRegisters = listOf(boxed.registerA, carrier), relocateBranchTargets = false) {
            invokeStatic(methodReference("$GLASS_POST->boxHardHide(Ljava/lang/Boolean;Ljava/lang/Object;)Ljava/lang/Boolean;"), boxed.registerA, carrier)
            moveResult(boxed.registerA, "Ljava/lang/Boolean;")
        }
        val composer = glassOrig.parameterRegister(glassOrig.parameterTypes.lastIndex - 1)
        glassOrig.insertHook(index = progressAt + 1, excludedRegisters = listOf(behavior, progress), relocateBranchTargets = false) {
            invokeStatic(methodReference("$GLASS_POST->captureProgress(Ljava/lang/Object;Ljava/lang/Object;)V"), behavior, progress)
        }
        glassOrig.insertHook(index = castAt + 1, excludedRegisters = listOf(behavior, composer), relocateBranchTargets = false) {
            invokeStatic(methodReference("$GLASS_POST->bind(Ljava/lang/Object;Ljava/lang/Object;)V"), behavior, composer)
        }

        val method = requireExactlyOne("NewX live glass animation's visibility", Fingerprint(
            definingClass = GLASS_VISIBILITY, name = "a", parameters = emptyList(), returnType = "Z",
        ).scopedMatchAll()).method
        if (method.instructions.count { it.opcode == Opcode.RETURN } != 2) throw PatchException("NewX native glass visibility return changed")
        val receiver = method.implementation!!.registerCount - 1
        method.insertHook(index = 0, excludedRegisters = listOf(receiver), relocateBranchTargets = false) {
            val hidden = scratchRegister(RegisterLimit.BYTE)
            invokeStatic(methodReference("$GLASS_POST->forcedHidden(Ljava/lang/Object;)Z"), receiver)
            moveResult(hidden, "Z")
            ifEqz(hidden, Target.Original)
            constInt(hidden, 0)
            returnValue(hidden)
        }

        val sideEffect = resolveSideEffect()
        val destinationField = requireExactlyOne("NewX active destination description", classDefBy(ACTIVE_DESTINATION)
            .methods.filter { it.name == "toString" && it.parameterTypes.isEmpty() })
            .fieldForToStringLabel("SideColumnScreen(destination=").name
        SettingsRegistrationState.inject {
            val first = scratchRegister(RegisterLimit.FOUR_BIT)
            val second = scratchRegister(RegisterLimit.FOUR_BIT)
            constClass(first, ACTIVE_DESTINATION); constClass(second, postDestination)
            invokeStatic(methodReference("$POLICY->registerDestinations(Ljava/lang/Class;Ljava/lang/Class;)V"),
                first, second)
            constClass(first, stateFactory.definingClass); constString(second, stateFactory.name)
            invokeStatic(methodReference("$GLASS_POST->registerStateFactory(Ljava/lang/Class;Ljava/lang/String;)V"),
                first, second)
            constString(first, animationState.removeSurrounding("L", ";").replace('/', '.'))
            constString(second, snapshot.valueField)
            val third = scratchRegister(RegisterLimit.FOUR_BIT)
            constString(third, sideEffect)
            invokeStatic(methodReference("$GLASS_POST->registerNames(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"),
                first, second, third)
            constString(first, destinationField)
            invokeStatic(methodReference("$POLICY->registerDestinationField(Ljava/lang/String;)V"), first)
        }
    }
}

@Suppress("unused")
val hideGlassBarOnPostPatch = patch(
    name = "Hide glass bottom bar in posts",
    description = "Hide the glass bottom bar while viewing a post.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(COMPATIBILITY_NEW_X)
    category("Experimental")
    dependsOn(postBottomBarPolicyPatch)
    newXToggle(
        id = "newx.experimental.hide_glass_bar_on_post",
        category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_hide_glass_bar_on_post"),
        order = 66,
        defaultValue = false,
        rebootApp = true,
    )
}
