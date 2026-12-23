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
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.common.scopedMatchAllOrNull
import app.crimera.patches.newx.misc.inlineactions.parameterRegister
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.methodCall
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.Opcode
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

private object NewXHomeTabbedScaffoldClassFingerprint : Fingerprint(
    definingClass = "Lcom/x/home/tabbed/",
    returnType = "V",
    filters =
        listOf(
            string("scaffold_home_tabbed"),
        ),
)

/**
 * Top bar header composable in Compose home tabbed scaffold.
 *
 * The scaffold and tab bar siblings in the same class also satisfy the generic Compose shape, and
 * the first dex-order match was silently the scaffold. The header's nullable home-nav state
 * parameter is the discriminator, and nulling that parameter is the mutation contract: the
 * header's only branch on it renders the upsell chip.
 */
private object NewXHomeNavUpsellComposableFingerprint : Fingerprint(
    classFingerprint = NewXHomeTabbedScaffoldClassFingerprint,
    returnType = "V",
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

private const val PINNED_HOME = "Lcom/x/home/tabbed/a;"
private const val HOME_CTA = "Lcom/x/home/f;"
private const val FOLLOW_CTA = "Lcom/x/home/d;"
private const val UPGRADE_CTA = "Lcom/x/home/e;"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val MODIFIER = "Landroidx/compose/ui/Modifier;"
private val pinnedCtaRouterShape = listOf("Z", FUNCTION0_DESCRIPTOR, HOME_CTA, FUNCTION0_DESCRIPTOR, COMPOSER, "I")
private val pinnedCtaRenderShape = listOf(HOME_CTA, FUNCTION0_DESCRIPTOR, MODIFIER, COMPOSER, "I")

private object PinnedHomeCtaHeader : Fingerprint(
    definingClass = PINNED_HOME,
    name = "o",
    returnType = "V",
    filters = listOf(
        string("home_navigation_bar_title"),
        methodCall(definingClass = PINNED_HOME, name = "n", parameters = pinnedCtaRouterShape, returnType = "V"),
    ),
)

private object PinnedHomeCtaRouter : Fingerprint(
    definingClass = PINNED_HOME,
    name = "n",
    parameters = pinnedCtaRouterShape,
    returnType = "V",
    filters = listOf(methodCall(definingClass = PINNED_HOME, name = "e", parameters = pinnedCtaRenderShape, returnType = "V")),
)

@Suppress("unused")
val hidePremiumUpsellPatch =
    patch(
        name = "NewX: Hide premium upsell",
        description = "Hides the premium upsell chip from the NewX home top bar.",
    ) {
        unsupportedOnMount()
        compatibleWith(COMPATIBILITY_NEW_X)
        category("NewX patches")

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
            val currentHeader = PinnedHomeCtaHeader.scopedMatchAllOrNull().orEmpty()
            if (currentHeader.isNotEmpty()) {
                requireExactlyOne("NewX pinned Home CTA header", currentHeader)
                val currentRouter = requireExactlyOne("NewX pinned Home CTA router", PinnedHomeCtaRouter.scopedMatchAll())
                val method = currentRouter.method
                val state = method.parameterRegister(2)
                val nativeNullGate = requireExactlyOne("NewX nullable CTA guard", method.instructions.indices.filter { i ->
                    val ins = method.instructions[i]
                    ins.opcode == Opcode.IF_EQZ && (ins as? OneRegisterInstruction)?.registerA == state
                })
                val follow = requireExactlyOne("NewX Follow CTA alternative", method.instructions.indices.filter { i ->
                    val field = method.instructions[i].getReference<FieldReference>()
                    field?.definingClass == FOLLOW_CTA && field.type == FOLLOW_CTA
                })
                val render = requireExactlyOne("NewX CTA renderer call", currentRouter.instructionMatches).index
                if (state > 15 || nativeNullGate >= follow || follow >= render) {
                    throw PatchException("NewX Home CTA state or guard changed")
                }
                val read = hidePremiumUpsell.injectRead(method = method, index = 0,
                    excludedRegisters = listOf(state), registerConstraint = SettingReadRegisterConstraint.FOUR_BIT)
                val liveState = method.parameterRegister(2)
                if (liveState > 15 || liveState == read.register) throw PatchException("NewX Home CTA hook registers moved")
                method.insertHook(index = read.nextIndex, relocateBranchTargets = false) {
                    ifEqz(read.register, Target.Original)
                    instanceOf(read.register, liveState, UPGRADE_CTA)
                    ifEqz(read.register, Target.Original)
                    constInt(liveState, 0)
                }
                return@execute
            }
            // Preserve the previous resolver for older signatures outside the pinned header path.
            val composeMatch =
                requireExactlyOne(
                    label = "NewX home-nav upsell composable",
                    candidates = NewXHomeNavUpsellComposableFingerprint.scopedMatchAll(),
                )
            composeMatch.method.apply {
                // The fingerprint guarantees this register holds the nullable home-nav state.
                val stateIndex =
                    homeNavStateParameterIndex(parameterDescriptors())
                        ?: throw PatchException("NewX home-nav upsell composable lost its state parameter")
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
