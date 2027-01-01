package app.crimera.patches.newx.premium

import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.settings.SettingReadRegisterConstraint
import app.crimera.patches.settings.injectRead
import app.crimera.patches.settings.settingStrings
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.crimera.patches.common.hasComposeShape
import app.crimera.patches.common.parameterDescriptors
import app.crimera.patches.common.requireAtMostOne
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAllOrNull
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import app.morphe.patcher.Fingerprint
import app.crimera.bytecode.Target
import app.crimera.bytecode.insertHook
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.p0Register

private const val HOME_STATE_SCOPE = "Lcom/x/home/"
private const val HOME_TABBED_SCOPE = "Lcom/x/home/tabbed/"
private const val FUNCTION_PREFIX = "Lkotlin/jvm/functions/Function"
private const val FUNCTION0_DESCRIPTOR = "Lkotlin/jvm/functions/Function0;"

/**
 * The home-nav header's nullable state is both the sibling discriminator and the value the hook
 * nulls to skip the upsell chip. Its position is not stable (12.32 inserted a refresh-state
 * parameter before it), so it is resolved by role: the only parameter owned by the home package
 * outside its tabbed UI package. The header takes only `Function0` callbacks, which separates it
 * from the scaffold siblings that also carry the state but take `Function1`/`Function2` callbacks.
 */
private fun homeNavStateParameterIndex(parameters: List<String>): Int? {
    val callbacks = parameters.filter { it.startsWith(FUNCTION_PREFIX) }
    if (callbacks.size < 3 || callbacks.any { it != FUNCTION0_DESCRIPTOR }) return null
    return requireAtMostOne(
        label = "NewX home-nav state parameter",
        candidates =
            parameters.indices.filter { index ->
                parameters[index].startsWith(HOME_STATE_SCOPE) &&
                    !parameters[index].startsWith(HOME_TABBED_SCOPE)
            },
    )
}

/**
 * Top bar header composable in Compose home tabbed scaffold.
 *
 * Anchors directly on `"home_navigation_bar_title"` rather than a package prefix or the
 * `scaffold_home_tabbed` owner (R8 split those composables across `com/x/promoted/` and
 * `com/x/subscriptions/` in 12.54.2). The header's nullable home-nav state parameter is the
 * mutation contract: the header's only branch on it renders the upsell chip.
 */
private object NewXHomeNavUpsellComposableFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(string("home_navigation_bar_title")),
    custom = { method, _ ->
        val parameters = method.parameterDescriptors()
        parameters.hasComposeShape(
            required =
                listOf(
                    "Landroidx/compose/ui/Modifier;",
                    "Landroidx/compose/runtime/Composer;",
                ),
            last = "I",
            objectFirst = true,
        ) &&
            homeNavStateParameterIndex(parameters) != null
    },
)

private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val MODIFIER = "Landroidx/compose/ui/Modifier;"

/**
 * Some builds (12.53) hand the header's CTA state to a router that draws the Follow button itself
 * and passes everything else to the upgrade renderer. It is recognised by behaviour: a method the
 * header calls with the state, which reads one of the state's singleton variants (Follow).
 */
private fun Method.readsSingletonOf(variants: List<String>) =
    implementation?.instructions?.any {
        val field = it.getReference<FieldReference>()
        it.opcode == Opcode.SGET_OBJECT && field != null &&
            field.type == field.definingClass && field.type in variants
    } == true

private fun ctaRouterShape(state: String) =
    listOf("Z", FUNCTION0_DESCRIPTOR, state, FUNCTION0_DESCRIPTOR, COMPOSER, "I")

@Suppress("unused")
val hidePremiumUpsellPatch =
    patch(
        name = "NewX: Hide premium upsell",
        description = "Hides the premium upsell chip from the NewX home top bar.",
    ) {
        unsupportedOnMount()
        compatibleWith(COMPATIBILITY_NEW_X)

        val hidePremiumUpsell =
            newXToggle(
                id = "newx.content.hide_premium_upsell",
                category = Categories.CONTENT,
                strings = settingStrings("piko_newx_hide_premium_upsell"),
                order = 200,
                defaultValue = true,
                rebootApp = true,
            )

        execute {
            val composeMatch =
                requireExactlyOne(
                    label = "NewX home-nav upsell composable",
                    candidates = NewXHomeNavUpsellComposableFingerprint.scopedMatchAllOrNull().orEmpty(),
                )
            val header = composeMatch.method
            // The fingerprint guarantees this parameter is the nullable home-nav state.
            val stateIndex =
                homeNavStateParameterIndex(header.parameterDescriptors())
                    ?: throw PatchException("NewX home-nav upsell composable lost its state parameter")
            val stateType = header.parameterDescriptors()[stateIndex]
            // The CTA variants the state can hold.
            val variants = mutableListOf<String>()
            classDefForEach { classDef ->
                if (classDef.superclass == stateType || stateType in classDef.interfaces) variants += classDef.type
            }

            // With only Follow and the upgrade offer, drop the offer and keep Follow. Builds with
            // more variants (12.54 adds a Grok Bot offer) clear the whole state, as before, and so
            // do builds whose header has no such router (12.48 to 12.50).
            val stateCallees =
                header.instructions.mapNotNull { it.getReference<MethodReference>() }
                    .filter { call ->
                        call.definingClass == header.definingClass &&
                            stateType in call.parameterTypes.map(CharSequence::toString)
                    }
                    .map(MethodReference::toString)
                    .toSet()
            val routers =
                mutableClassDefBy(header.definingClass).methods.filter {
                    it.toString() in stateCallees && it.readsSingletonOf(variants)
                }

            if (variants.size == 2 && routers.isNotEmpty()) {
                val method = requireExactlyOne("NewX Home CTA router", routers)
                // A router that changed shape must fail here, not silently lose the Follow button.
                if (method.parameterTypes.map(CharSequence::toString) != ctaRouterShape(stateType)) {
                    throw PatchException("NewX Home CTA router signature changed: $method")
                }
                val rendererShape = listOf(stateType, FUNCTION0_DESCRIPTOR, MODIFIER, COMPOSER, "I")
                val render =
                    requireExactlyOne(
                        "NewX CTA renderer call",
                        method.instructions.indices.filter { i ->
                            val call = method.instructions[i].getReference<MethodReference>()
                            call?.definingClass == header.definingClass &&
                                call.parameterTypes.map(CharSequence::toString) == rendererShape
                        },
                    )
                val follow =
                    requireExactlyOne(
                        "NewX Follow CTA alternative",
                        method.instructions.indices.filter { i ->
                            val field = method.instructions[i].getReference<FieldReference>()
                            field != null && field.type == field.definingClass && field.type in variants
                        },
                    )
                val followType = method.instructions[follow].getReference<FieldReference>()!!.type
                val upgradeType =
                    requireExactlyOne("NewX upgrade CTA variant", variants.filter { it != followType })
                val state = method.parameterRegister(2)
                val nativeNullGate =
                    requireExactlyOne(
                        "NewX nullable CTA guard",
                        method.instructions.indices.filter { i ->
                            val ins = method.instructions[i]
                            ins.opcode == Opcode.IF_EQZ && (ins as? OneRegisterInstruction)?.registerA == state
                        },
                    )
                if (state > 15 || nativeNullGate >= follow || follow >= render) {
                    throw PatchException("NewX Home CTA state or guard changed")
                }
                val read = hidePremiumUpsell.injectRead(method = method, index = 0,
                    excludedRegisters = listOf(state), registerConstraint = SettingReadRegisterConstraint.FOUR_BIT)
                val liveState = method.parameterRegister(2)
                if (liveState > 15 || liveState == read.register) throw PatchException("NewX Home CTA hook registers moved")
                method.insertHook(index = read.nextIndex, relocateBranchTargets = false) {
                    ifEqz(read.register, Target.Original)
                    instanceOf(read.register, liveState, upgradeType)
                    ifEqz(read.register, Target.Original)
                    constInt(liveState, 0)
                }
                return@execute
            }

            header.apply {
                val stateRegister =
                    p0Register +
                        parameterDescriptors().take(stateIndex).fold(0) { width, descriptor ->
                            width + if (descriptor == "J" || descriptor == "D") 2 else 1
                        }
                val read =
                    hidePremiumUpsell.injectRead(
                        method = this,
                        index = 0,
                        registerConstraint = SettingReadRegisterConstraint.FOUR_BIT,
                    )
                insertHook(index = read.nextIndex, relocateBranchTargets = false) {
                    ifEqz(read.register, Target.Original)
                    constInt(stateRegister, 0)
                }
            }
        }
    }
