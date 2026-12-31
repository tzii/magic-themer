package dev.magicthemer

import dev.magicthemer.theme.PackUpdate
import dev.magicthemer.theme.SavedTheme
import dev.magicthemer.theme.ThemeDocument
import dev.magicthemer.theme.ThemeEditor
import dev.magicthemer.theme.ThemeExportRecord
import java.io.File

/** Null file means the private working copy of the opened theme is the baseline. */
internal data class ReviewSource(val file: ThemeCopies.Copy?, val saved: SavedTheme?) {
    companion object {
        fun find(
            own: List<ThemeCopies.Copy>, saved: List<SavedTheme>, recipeId: String?,
            title: String, designer: String, openedHash: String?, hasPack: Boolean,
        ): ReviewSource? {
            // A plain edit of an opened file already retains its icons. A recipe rebuild
            // starts from scratch, even when it contains only private images.
            if (openedHash != null && !hasPack) return null
            val recipe = saved.firstOrNull { it.id == recipeId }
            val earlier = own.firstOrNull { it.sha256 == (openedHash ?: recipe?.sha256) } ?: own.firstOrNull()
            if (earlier != null) return ReviewSource(earlier, saved.firstOrNull { it.sha256 == earlier.sha256 })
            if (openedHash != null) return ReviewSource(null, saved.firstOrNull { it.sha256 == openedHash })
            val record = recipe ?: saved.firstOrNull {
                it.title.trim() == title && it.designer.trim() == designer.trim()
            } ?: return null
            return ReviewSource(ThemeCopies.Copy(record.documentUri, record.sha256, record.fileName), record)
        }
    }
}

internal data class ReviewRequest(
    val prompt: MainViewModel.NamePrompt,
    val source: ReviewSource,
    val keepPicks: Boolean,
) {
    // One comparison cannot authorize deleting another version with different picks.
    private val targets = listOfNotNull(prompt.renaming) + prompt.found.own
    val divergent = targets.any { it.sha256 != source.file?.sha256 }
    val replacing = if (divergent) emptyList() else targets
}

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
