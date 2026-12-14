package dev.magicthemer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceReportFormatterTest {
    @Test fun formatsStructuredPlainTextAndPrefilledGithubUrl() {
        val report = DeviceReportFormatter.Report(
            outcome = DeviceReportFormatter.Outcome.WORKED,
            manufacturer = "HONOR",
            model = "MBH-N49",
            buildDisplay = "MBH-N49 11.0.0.136(C430E5R2P1)",
            androidRelease = "17",
            sdkInt = 37,
            appVersion = "0.9.0",
            packLabel = "Enix",
            exportedIcons = 5000,
            installedApps = 125,
            themedApps = 124,
            unthemeableApps = 1,
            notes = "Cover and inner displays both themed after reboot.",
        )
        val text = DeviceReportFormatter.formatPlainText(report)
        assertTrue(text.contains("Worked without force stop"))
        assertTrue(text.contains("HONOR MBH-N49"))
        assertTrue(text.contains("Android 17 (API 37)"))
        assertTrue(text.contains("5000 exported"))
        assertTrue(text.contains("124/125 installed mapped"))
        assertTrue(text.contains("1 unthemeable by HONOR"))
        assertTrue(text.contains("Cover and inner displays both themed after reboot."))

        val url = DeviceReportFormatter.githubIssueUrl(report)
        assertTrue(url.startsWith("${DeviceReportFormatter.REPO_ISSUES_URL}?labels=device-report&title="))
        assertTrue(url.contains("MBH-N49"))
        assertTrue(url.contains("%20"))
        assertFalse(url.contains("\n"))
        assertFalse(url.contains(" "))
    }

    @Test fun urlEncodesReservedAndNonAsciiCharactersSafely() {
        val report = DeviceReportFormatter.Report(
            outcome = DeviceReportFormatter.Outcome.MISSING_ICONS,
            manufacturer = "HONOR",
            model = "V5 & Pro #1",
            buildDisplay = "11.0.0",
            androidRelease = "17",
            sdkInt = 37,
            appVersion = "0.8.0",
            notes = "Café & A#B = 100%",
        )
        val url = DeviceReportFormatter.githubIssueUrl(report)
        assertTrue(url.contains("%26"))
        assertTrue(url.contains("%23"))
        assertTrue(url.contains("Caf%C3%A9"))
        assertFalse(url.contains(" "))
    }

    @Test fun omitsOptionalSectionsWhenAbsent() {
        val report = DeviceReportFormatter.Report(
            outcome = DeviceReportFormatter.Outcome.FAILED,
            manufacturer = "HONOR",
            model = "BVL-N49",
            buildDisplay = "10.0.0.120",
            androidRelease = "16",
            sdkInt = 36,
            appVersion = "0.9.0",
        )
        val text = DeviceReportFormatter.formatPlainText(report)
        assertFalse(text.contains("Icon pack:"))
        assertFalse(text.contains("Icons:"))
        assertFalse(text.contains("### Notes"))
    }
}
