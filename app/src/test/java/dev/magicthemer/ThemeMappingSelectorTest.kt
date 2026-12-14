package dev.magicthemer

import dev.magicthemer.icons.IconMapping
import org.junit.Assert.*
import org.junit.Test

class ThemeMappingSelectorTest {
    private fun icon(pkg: String, activity: String, drawable: String) =
        IconMapping("ComponentInfo{$pkg/$activity}", pkg, activity, drawable)

    @Test fun launcherActivityWinsOverOtherPackEntriesForSamePackage() {
        val mappings = listOf(icon("com.example", "com.example.Hidden", "wrong"), icon("com.example", "com.example.Main", "correct"))
        val selected = ThemeMappingSelector.select(mappings, listOf(ApplicationTarget("com.example", "App", listOf("com.example.Main"))), false)
        assertEquals(listOf("correct"), selected.map { it.drawableName })
    }

    @Test fun honorCanOnlyThemeBuildsWhoseResourcesUseTheInstalledPackage() {
        assertTrue(ApplicationTarget("com.example", "App", emptyList()).honorThemeable)
        assertTrue(ApplicationTarget("com.example", "App", emptyList(), "com.example").honorThemeable)
        // DroidDeck's AnTuTu variant: only the manifest package was renamed after compilation.
        assertFalse(ApplicationTarget("com.antutu.benchmark.full", "DroidDeck", emptyList(), "com.droiddeck.launcher").honorThemeable)
        // HwThemeManagerImpl.updateIconCache skips any package/activity containing "shortcut" or ".cts"
        // except the framework's explicit allowlist.
        assertFalse(ApplicationTarget("de.kaiserdragon.weathershortcut", "Weather", emptyList(), "de.kaiserdragon.weathershortcut").honorThemeable)
        assertTrue(ApplicationTarget("de.kaiserdragon.weathershortcut", "Weather", emptyList()).isShortcutOrCtsExcluded)
        assertFalse(ApplicationTarget("android.cts.verifier", "CTS", emptyList()).honorThemeable)
        assertFalse(ApplicationTarget("com.example.app", "App", listOf("com.example.app.ShortcutActivity")).honorThemeable)
        assertTrue(ApplicationTarget("com.ctsi.cloudmeeting.mobile", "CloudMeeting", listOf("com.ctsi.cloudmeeting.mobile.ui.SplashActivity")).honorThemeable)
        assertFalse(ApplicationTarget("com.ctsi.cloudmeeting.mobile", "CloudMeeting", listOf("com.ctsi.cloudmeeting.mobile.ui.ShortcutActivity")).honorThemeable)
        assertTrue(ApplicationTarget("com.google.android.apps.wearables.maestro.companion", "Pixel Buds", listOf("com.google.android.apps.wearables.maestro.companion.ui.ShortcutActivity")).honorThemeable)
        assertTrue(ApplicationTarget("com.hihonor.vassistant.shortcut", "Assistant", emptyList()).honorThemeable)
    }

    @Test fun installedOnlyAndAllModesProduceDifferentCoverage() {
        val mappings = listOf(icon("com.present", "com.present.Main", "present"), icon("com.absent", "com.absent.Main", "absent"))
        val apps = listOf(ApplicationTarget("com.present", "Present", listOf("com.present.Main")))
        assertEquals(1, ThemeMappingSelector.select(mappings, apps, false).size)
        assertEquals(2, ThemeMappingSelector.select(mappings, apps, true).size)
    }

    @Test fun manualAssignmentAddsUnmappedInstalledAppAndKeepsSingleIconPerPackage() {
        val app = ApplicationTarget("com.custom", "Custom", listOf("com.custom.Main"))
        val custom = icon(app.packageName, app.activities.first(), "chosen")
        assertEquals(listOf(custom), ThemeMappingSelector.select(emptyList(), listOf(app), false, mapOf(app.packageName to custom)))
        assertEquals(listOf(custom), ThemeMappingSelector.select(listOf(custom, custom.copy(drawableName = "other")), listOf(app), true, mapOf(app.packageName to custom)))
    }
}
