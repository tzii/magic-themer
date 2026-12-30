package dev.magicthemer

import dev.magicthemer.icons.AppCategory
import dev.magicthemer.icons.IconMapping

data class ApplicationTarget(
    val packageName: String,
    val label: String,
    val activities: List<String>,
    /** Package named by the launcher icon's resource table; null when unknown. */
    val resourcePackage: String? = null,
    /** Kinds Android reports for the app: declared category, games, media players. */
    val categories: Set<AppCategory> = emptySet(),
    /** Preinstalled with the phone, updated since or not. */
    val systemApp: Boolean = false,
) {
    /**
     * HONOR's `HwThemeManagerImpl.updateIconCache()` skips two classes of apps:
     * 1. Builds renamed after compilation whose `resources.arsc` package differs from
     *    their installed package (e.g. DroidDeck's AnTuTu variant).
     * 2. Any package or launcher activity whose lowercased name contains `"shortcut"`
     *    or `".cts"` (hard-coded framework exclusion), except for the framework's
     *    explicit allowlist (`vassistant`, Maestro's `ui.shortcutactivity`, and
     *    `com.ctsi.cloudmeeting.mobile`).
     *
     * Uses `all` across launcher activities: an app is flagged only when every
     * launcher entry point is excluded so apps with a normal primary entry stay themeable.
     */
    val isShortcutOrCtsExcluded: Boolean
        get() {
            val targets = if (activities.isNotEmpty()) activities else listOf(packageName)
            return targets.all { name ->
                val lower = name.lowercase()
                !isFrameworkAllowlisted(lower) && ("shortcut" in lower || ".cts" in lower)
            }
        }

    val honorThemeable: Boolean
        get() = (resourcePackage == null || resourcePackage == packageName) && !isShortcutOrCtsExcluded

    companion object {
        // Mirrors HwThemeManagerImpl.updateIconCache(): substring check for "vassistant",
        // exact lowercased equality for Pixel Buds and CloudMeeting.
        private const val PIXEL_BUDS_ACTIVITY = "com.google.android.apps.wearables.maestro.companion.ui.shortcutactivity"
        private const val CLOUD_MEETING_ACTIVITY = "com.ctsi.cloudmeeting.mobile.ui.splashactivity"

        private fun isFrameworkAllowlisted(lowerName: String): Boolean =
            "vassistant" in lowerName ||
                lowerName == PIXEL_BUDS_ACTIVITY ||
                lowerName == CLOUD_MEETING_ACTIVITY
    }
}

/** HONOR's package-level icon filenames can represent one launcher icon per package. */
object ThemeMappingSelector {
    fun select(
        mappings: List<IconMapping>,
        apps: List<ApplicationTarget>,
        includeAll: Boolean,
        overrides: Map<String, IconMapping> = emptyMap(),
    ): List<IconMapping> {
        val appByPackage = apps.associateBy { it.packageName }
        val groups = mappings.groupBy { it.packageName }
        val packages = if (includeAll) groups.keys + overrides.keys else appByPackage.keys
        return packages.sorted().mapNotNull { packageName ->
            overrides[packageName] ?: groups[packageName]?.let { options ->
                val activities = appByPackage[packageName]?.activities.orEmpty()
                options.firstOrNull { it.activityName in activities } ?: options.firstOrNull()
            }
        }
    }
}
