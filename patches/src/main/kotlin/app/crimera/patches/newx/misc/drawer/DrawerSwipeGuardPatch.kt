/*
 * Adapted from DrawerSwipeGuardPatch in richomeless/x-swipe-patch
 * (https://github.com/richomeless/x-swipe-patch), GPL-3.0.
 * Modified for Piko on 2026-12-27: covers both side menus and does not change which one X uses.
 */
package app.crimera.patches.newx.misc.drawer

import app.crimera.bytecode.insertHook
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch

private const val GUARD = "Lapp/morphe/extension/newx/navigation/DrawerSwipeGuard;"
private const val UNDERLAY_STATE = "Lcom/x/ui/common/drawer/p;"
private const val DRAGGABLE_STATE = "Landroidx/compose/foundation/gestures/d0;"
private const val DRAGGABLE_NODE = "Landroidx/compose/foundation/gestures/x;"
private const val VALUE_STATE = "Landroidx/compose/runtime/a2;"
private const val CONTINUATION = "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"

@Suppress("unused")
val drawerSwipeGuardPatch = patch(
    name = "Ignore diagonal side menu swipes",
    description = "Only a nearly flat swipe or your profile picture opens the side menu.",
    default = true,
) {
    category("Experimental")
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(
        name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM, appIconColor = 0x000000,
        targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 32)),
    ))
    newXToggle(
        id = "newx.navigation.block_diagonal_drawer_swipes", category = Categories.NAVIGATION,
        strings = settingStrings("piko_newx_block_diagonal_drawer_swipes"), order = 90, defaultValue = true,
    )

    execute {
        fun match(label: String, type: String, method: String, returns: String, vararg parameters: String) =
            requireExactlyOne(label, Fingerprint(
                definingClass = type, name = method, returnType = returns, parameters = parameters.toList(),
            ).scopedMatchAll())

        val application = match("NewX application start", "Lcom/x/android/XApplication;", "onCreate", "V")
        val settle = match("newer side menu settle", UNDERLAY_STATE, "a", "V", "F")
        val drag = match("newer side menu drag", UNDERLAY_STATE, "b", "V", "F")
        val fling = match("newer side menu fling", UNDERLAY_STATE, "q", "Ljava/lang/Object;",
            "F", "Lcom/x/ui/common/drawer/j;", CONTINUATION)
        val delta = match("classic side menu drag", DRAGGABLE_STATE, "f", "F", "F")
        val release = match("classic side menu release", DRAGGABLE_NODE, "Y1", "Ljava/lang/Object;", "F", CONTINUATION)

        val batch = DetachedNewXMethodBatch()
        batch.draft(application.classDef, application.method).addInstructions(
            0, "invoke-static/range {p0 .. p0}, $GUARD->install(Landroid/app/Application;)V",
        )
        // k is the newer menu's open progress, 0 when closed.
        val progress = """
            iget-object v0, p0, $UNDERLAY_STATE->k:Landroidx/compose/runtime/w1;
            invoke-virtual {v0}, Landroidx/compose/runtime/w1;->j()F
            move-result v0
        """
        listOf(settle, drag).forEach {
            batch.draft(it.classDef, it.method).addInstructions(0, progress + """
                invoke-static {v0, p1}, $GUARD->filterUnderlay(FF)F
                move-result p1
            """)
        }
        batch.draft(fling.classDef, fling.method).addInstructions(0, progress + """
            invoke-static {v0, p1, p2}, $GUARD->filterUnderlayFling(FFLjava/lang/Object;)F
            move-result p1
        """)
        // The classic menu is a material drawer on the shared anchored-draggable state.
        batch.draft(delta.classDef, delta.method).addInstructions(0, """
            iget-object v0, p0, $DRAGGABLE_STATE->g:$VALUE_STATE
            invoke-virtual {v0}, $VALUE_STATE->getValue()Ljava/lang/Object;
            move-result-object v0
            invoke-static {v0, p1}, $GUARD->filterClassic(Ljava/lang/Object;F)F
            move-result p1
        """)
        batch.draft(release.classDef, release.method).addInstructions(0, """
            iget-object v0, p0, $DRAGGABLE_NODE->L:$DRAGGABLE_STATE
            iget-object v0, v0, $DRAGGABLE_STATE->g:$VALUE_STATE
            invoke-virtual {v0}, $VALUE_STATE->getValue()Ljava/lang/Object;
            move-result-object v0
            invoke-static {v0, p1}, $GUARD->filterClassic(Ljava/lang/Object;F)F
            move-result p1
        """)
        batch.commit()
    }
}
