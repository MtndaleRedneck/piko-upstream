package app.crimera.patches.settings

/** Preserve the retained NewX call sites' pre-dev.4 resource-name semantics. */
internal fun settingStrings(baseName: String): SettingStrings = settingStrings(baseName, summary = true)

internal fun settingStrings(baseName: String, summary: Boolean): SettingStrings =
    SettingStrings("${baseName}_title", if (summary) "${baseName}_summary" else null)
