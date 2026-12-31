package dev.magicthemer

import dev.magicthemer.theme.PackUpdate
import dev.magicthemer.theme.SavedTheme
import dev.magicthemer.theme.ThemeDocument
import dev.magicthemer.theme.ThemeEditor
import dev.magicthemer.theme.ThemeExportRecord
import java.io.File

/** Null file means the private working copy of the opened theme is the baseline. */
internal data class ReviewSource(val file: ThemeCopies.Copy?, val saved: SavedTheme?)

internal data class ReviewRequest(
    val prompt: MainViewModel.NamePrompt,
    val source: ReviewSource,
    val keepPicks: Boolean,
)

/** Nothing here is a pending save until the user accepts the preview. */
internal data class StagedExport(
    val output: File,
    val record: SavedTheme,
    val history: ThemeExportRecord?,
    val version: String,
    val filename: String,
    val fingerprint: String,
    val report: String,
    val thumbnail: ByteArray?,
    val packLabel: String,
    val replacing: List<ThemeCopies.Copy>,
    val unreachable: List<String>,
)

internal class PackReview(
    val request: ReviewRequest,
    val export: StagedExport,
    val before: ThemeDocument,
    val after: ThemeDocument,
    val rows: List<PackUpdate.Row>,
    val canToggle: Boolean,
) {
    fun close(accepted: Boolean = false) {
        if (request.source.file != null) {
            ThemeEditor.close(before)
            before.sourceFile.delete()
        }
        ThemeEditor.close(after)
        if (!accepted) export.output.delete()
    }
}
