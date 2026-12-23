package app.crimera.patches.newx.timeline

import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXAction
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.patch.patch

internal const val DEVICE_DIAG = "Lapp/morphe/extension/newx/timeline/PatchPathDiagnostics;"

/** One recorder/action regardless of how many of the Classic patches are selected. */
internal val classicDeviceDiagnosticsPatch = patch(default = false) {
    newXAction(id = "newx.experimental.device_path_diagnostics", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_device_path_diagnostics"), order = 70,
        handlerClassDescriptor = DEVICE_DIAG)
}
