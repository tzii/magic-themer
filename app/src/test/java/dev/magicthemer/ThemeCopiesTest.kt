package dev.magicthemer

import dev.magicthemer.theme.PackUpdate
import dev.magicthemer.theme.SavedChoice
import dev.magicthemer.theme.SavedRecipe
import dev.magicthemer.theme.SavedTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeCopiesTest {
    private val first = ThemeCopies.Copy("content://first", "aa", "One.hnt")
    private val other = ThemeCopies.Copy("content://other", "bb", "Other.hnt")
    private val image = SavedChoice.customImage("org.app", "gone.png")
    private val saved = SavedTheme("id", 1, "One", first.label, first.uri, 512, 2, "hnt", null, null, null,
        SavedRecipe("Me", "", false, false, false, listOf(image)), sha256 = first.sha256)

    @Test fun imageOnlyRecipeStillProtectsAMissingPrivatePng() {
        val source = checkNotNull(ReviewSource.find(listOf(first), listOf(saved), saved.id, "One", "Me",
            openedHash = null, hasPack = false))
        assertEquals(first, source.file)
        val picks = PackUpdate.Picks(emptySet(), source.saved!!.recipe!!.choices, emptyList(), emptySet(), setOf("org.app"))
        assertEquals(setOf("org.app"), picks.protectedPackages())
        assertNull(ReviewSource.find(emptyList(), emptyList(), null, "New", "Me", null, false))
    }

    @Test fun aReviewCanOnlyReplaceFilesWithTheReviewedContents() {
        val source = checkNotNull(ReviewSource.find(listOf(other, first), listOf(saved), saved.id,
            "One", "Me", openedHash = null, hasPack = true))
        assertEquals(first, source.file)
        fun request(vararg files: ThemeCopies.Copy): ReviewRequest {
            val found = ThemeCopies.Found(files.toList(), emptyList(), emptyList(), null, setOf("One"))
            return ReviewRequest(MainViewModel.NamePrompt("One", found, null), source, true)
        }
        val mixed = request(other, first)
        assertTrue(mixed.divergent)
        assertTrue(mixed.replacing.isEmpty())
        val identical = request(first, other.copy(sha256 = first.sha256))
        assertFalse(identical.divergent)
        assertEquals(2, identical.replacing.size)
        assertTrue(request().replacing.isEmpty())
    }

    @Test fun anOpenedThemeCannotOverwriteAnotherVersionEvenWithoutAPack() {
        fun find(files: List<ThemeCopies.Copy>, pack: Boolean = false) =
            ReviewSource.find(files, listOf(saved), null, "One", "Me", first.sha256, pack)
        assertNull(find(listOf(first, first.copy(uri = "content://duplicate"))))
        for (pack in listOf(false, true)) {
            for (files in listOf(listOf(first, other), listOf(other))) {
                val source = checkNotNull(find(files, pack))
                val found = ThemeCopies.Found(files, emptyList(), emptyList(), null, setOf("One"))
                val review = ReviewRequest(MainViewModel.NamePrompt("One", found, null), source, true)
                assertTrue(review.divergent)
                assertTrue(review.replacing.isEmpty())
                assertEquals(saved, source.saved)
            }
        }
    }

    @Test fun aMissingRecipeArchiveCannotSilentlySwitchToADifferentVersion() {
        val source = checkNotNull(ReviewSource.find(listOf(other), listOf(saved), saved.id,
            "One", "Me", openedHash = null, hasPack = true))
        assertEquals(first, source.file)
        assertEquals(saved, source.saved)
    }

    @Test fun aLaterDescriptionEditMustRecoverPicksFromTheLastSaveEvenWithoutAPack() {
        val current = saved.copy(id = "new", sha256 = other.sha256, documentUri = other.uri, recipe = null)
        val files = listOf(other)
        fun find(pack: Boolean) = ReviewSource.find(files, listOf(current, saved), current.id, "One", "Me", first.sha256, pack)
        assertEquals(ReviewSource(other, current), find(false))
        assertEquals(ReviewSource(other, current), find(true))
        val picks = PackUpdate.Picks(setOf("org.app"), emptyList(), emptyList(), emptySet(), setOf("org.app"))
        assertEquals(setOf("org.app"), picks.protectedPackages())
    }

    @Test fun missingPrivateImagesDoNotDisableReviewOfTheSavedArchive() {
        assertTrue(canStartSave(false, false, false, saved.id))
        assertFalse(canStartSave(false, false, false, null))
        assertEquals(first, ReviewSource.find(listOf(first), listOf(saved), saved.id,
            "One", "Me", null, false)?.file)
    }

    @Test fun reviewCleanupRunsOnTheWorkerBeforeTheNextExport() {
        val queued = mutableListOf<Runnable>()
        val events = mutableListOf<String>()
        val worker = java.util.concurrent.Executor { queued.add(it) }
        ReviewCleanup { events.add("close") }.enqueue(worker)
        worker.execute { events.add("export") }
        assertTrue(events.isEmpty())
        queued.forEach { it.run() }
        assertEquals(listOf("close", "export"), events)
    }

    @Test fun knowsTheFolderHonorThemesReads() {
        fun copy(label: String) = ThemeCopies.Copy("content://file", "aa", label)
        assertTrue(copy("HONOR/Themes/Verticons.hnt").isInThemesFolder)
        assertTrue(copy("Honor/Themes/Verticons.hnt").isInThemesFolder)
        assertFalse(copy("Download/Verticons.hnt").isInThemesFolder)
        assertFalse(copy("Verticons.hnt").isInThemesFolder)
    }
}
