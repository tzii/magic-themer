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

    @Test fun knowsTheFolderHonorThemesReads() {
        fun copy(label: String) = ThemeCopies.Copy("content://file", "aa", label)
        assertTrue(copy("HONOR/Themes/Verticons.hnt").isInThemesFolder)
        assertTrue(copy("Honor/Themes/Verticons.hnt").isInThemesFolder)
        assertFalse(copy("Download/Verticons.hnt").isInThemesFolder)
        assertFalse(copy("Verticons.hnt").isInThemesFolder)
    }
}
