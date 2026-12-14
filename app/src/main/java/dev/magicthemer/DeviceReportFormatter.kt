package dev.magicthemer

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Formats a user-initiated plain-text compatibility report (no telemetry, no network calls).
 * The user reviews every field before choosing to copy, share, or open a prefilled GitHub issue.
 */
object DeviceReportFormatter {
    const val REPO_ISSUES_URL = "https://github.com/tzii/magic-themer/issues/new"

    enum class Outcome(val label: String) {
        WORKED("Worked without force stop"),
        NEEDED_FORCE_STOP("Worked after force-stopping Themes"),
        MISSING_ICONS("Applied, but some mapped icons were ignored"),
        FAILED("Did not list or apply"),
    }

    data class Report(
        val outcome: Outcome,
        val manufacturer: String,
        val model: String,
        val buildDisplay: String,
        val androidRelease: String,
        val sdkInt: Int,
        val appVersion: String,
        val packLabel: String? = null,
        val exportedIcons: Int = 0,
        val installedApps: Int = 0,
        val themedApps: Int = 0,
        val unthemeableApps: Int = 0,
        val notes: String = "",
    )

    fun formatPlainText(report: Report): String = buildString {
        appendLine("## Magic Themer Device Report")
        appendLine("- **Result:** ${report.outcome.label}")
        appendLine("- **Device:** ${clean(report.manufacturer)} ${clean(report.model)}".trim())
        appendLine("- **OS / Build:** Android ${clean(report.androidRelease)} (API ${report.sdkInt}) · ${clean(report.buildDisplay)}")
        appendLine("- **Magic Themer:** ${clean(report.appVersion)}")
        if (!report.packLabel.isNullOrBlank()) {
            appendLine("- **Icon pack:** ${clean(report.packLabel)}")
        }
        if (report.exportedIcons > 0 || report.installedApps > 0) {
            val parts = buildList {
                if (report.exportedIcons > 0) add("${report.exportedIcons} exported")
                if (report.installedApps > 0) add("${report.themedApps}/${report.installedApps} installed mapped")
                if (report.unthemeableApps > 0) add("${report.unthemeableApps} unthemeable by HONOR")
            }
            appendLine("- **Icons:** ${parts.joinToString(" · ")}")
        }
        val noteText = report.notes.trim()
        if (noteText.isNotEmpty()) {
            appendLine()
            appendLine("### Notes")
            appendLine(noteText)
        }
    }.trimEnd()

    fun githubIssueUrl(report: Report): String {
        val title = "[Device Report] ${clean(report.manufacturer)} ${clean(report.model)} — ${report.outcome.label}".trim()
        val body = formatPlainText(report)
        return "$REPO_ISSUES_URL?labels=device-report&title=${encode(title)}&body=${encode(body)}"
    }

    private val LINE_BREAKS = Regex("[\\r\\n]+")

    private fun clean(value: String): String = value.replace(LINE_BREAKS, " ").trim()

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}
