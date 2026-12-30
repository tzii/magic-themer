package dev.magicthemer.theme

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavedThemeLibraryTest {
    @get:Rule val folder = TemporaryFolder()

    private fun theme(id: String, uri: String = "content://docs/$id", recipe: SavedRecipe? = null) = SavedTheme(
        id, 1_700_000_000_000L, "Title $id", "$id.hnt", uri, 1234L, 56, "hnt", "com.example.pack", "Example Pack", 42L, recipe,
    )

    @Test fun roundTripsRecipesWithAwkwardText() {
        val recipe = SavedRecipe(
            designer = "Ann\tLee, 100% = ok; yes", briefInfo = "Line one\nLine two\r\nthree",
            wholePack = true, styleUnmatched = false, liveCalendar = true,
            choices = listOf(SavedChoice("com.example.app", "com.example.pack", "icon_1"), SavedChoice("org.other", "com.second.pack", "alt")),
            removed = linkedSetOf("com.removed.one", "com.removed.two"), wallpaperFile = "abc123.jpg", wallpaperLabel = "Pack · Wall 3",
        )
        val library = SavedThemeLibrary(File(folder.root, "saved.tsv"))
        val saved = theme("a", "content://x/tree/primary%3AHONOR%2FThemes/document/a,b=c", recipe).copy(title = "Tab\there, comma, %")
        library.add(saved)
        assertEquals(listOf(saved), library.all())
        assertEquals(setOf("abc123.jpg"), library.referencedWallpapers())
    }

    @Test fun copiesWithoutRecipeAndMissingPackRoundTrip() {
        val library = SavedThemeLibrary(File(folder.root, "saved.tsv"))
        val copy = theme("b").copy(packPackage = null, packLabel = null, packVersion = null)
        library.add(copy)
        assertEquals(copy, library.all().single())
        assertNull(library.all().single().recipe)
        assertTrue(library.referencedWallpapers().isEmpty())
    }

    @Test fun newestFirstReplacesTheSameDocumentAndCaps() {
        val library = SavedThemeLibrary(File(folder.root, "saved.tsv"), maxRecords = 3)
        listOf("1", "2", "3", "4").forEach { library.add(theme(it)) }
        assertEquals(listOf("4", "3", "2"), library.all().map { it.id })
        library.add(theme("5", uri = "content://docs/3"))
        assertEquals(listOf("5", "4", "2"), library.all().map { it.id })
        library.remove("4")
        assertEquals(listOf("5", "2"), library.all().map { it.id })
        library.remove("missing")
        assertEquals(listOf("5", "2"), library.all().map { it.id })
    }

    @Test fun reportsDocumentsNoEntryNeedsAnyMore() {
        val library = SavedThemeLibrary(File(folder.root, "saved.tsv"), maxRecords = 2)
        assertEquals(emptyList<String>(), library.add(theme("1")))
        assertEquals(emptyList<String>(), library.add(theme("2")))
        // Saving to the same document again keeps it in use.
        assertEquals(emptyList<String>(), library.add(theme("3", uri = "content://docs/2")))
        // Eviction and removal both free their document.
        assertEquals(listOf("content://docs/1"), library.add(theme("4")))
        assertEquals(listOf("content://docs/2"), library.remove("3"))
        assertEquals(emptyList<String>(), library.remove("missing"))
        assertEquals(emptyList<String>(), library.add(theme("5", uri = "")))
    }

    @Test fun addDropsTheEntriesItReplaces() {
        val library = SavedThemeLibrary(File(folder.root, "saved.tsv"))
        listOf("1", "2", "3").forEach { library.add(theme(it)) }
        val freed = library.add(theme("4")) { it.id == "1" || it.id == "3" }
        assertEquals(listOf("4", "2"), library.all().map { it.id })
        assertEquals(setOf("content://docs/1", "content://docs/3"), freed.toSet())
    }

    @Test fun keepsDesignerAndHashAndReadsEntriesFrom080() {
        val file = File(folder.root, "saved.tsv")
        val library = SavedThemeLibrary(file)
        val recipe = SavedRecipe("Ann", "", wholePack = true, styleUnmatched = false, liveCalendar = false)
        val saved = theme("a", recipe = recipe).copy(designer = "Bob, Jr", sha256 = "ab".repeat(32))
        library.add(saved)
        assertEquals(saved, library.all().single())
        // 0.8.0 stopped after the wallpaper label.
        file.writeText(file.readLines().joinToString("\n") { it.split('\t').take(21).joinToString("\t") })
        val old = library.all().single()
        assertEquals("Ann", old.designer)
        assertEquals("", old.sha256)
        assertEquals(recipe, old.recipe)
    }

    @Test fun keepsIconShapeAndSystemIconsAndReadsEntriesFrom091() {
        val file = File(folder.root, "saved.tsv")
        val library = SavedThemeLibrary(file)
        val recipe = SavedRecipe(
            "Ann", "", wholePack = false, styleUnmatched = true, liveCalendar = true,
            iconShape = IconShapeStyle(IconShapeStyle.Shape.ROUNDED, 31, adjustable = true), systemIcons = SystemIconStyle.DARK,
        )
        library.add(theme("a", recipe = recipe).copy(designer = "Bob", sha256 = "ab".repeat(32)))
        assertEquals(recipe, library.all().single().recipe)
        // 0.9.1 stopped after the designer and hash.
        file.writeText(file.readLines().joinToString("\n") { it.split('\t').take(23).joinToString("\t") })
        val old = library.all().single()
        assertEquals("Bob", old.designer)
        assertEquals(recipe.copy(iconShape = IconShapeStyle(), systemIcons = SystemIconStyle.PACK), old.recipe)
    }

    @Test fun ignoresUnknownFilesAndDamagedLines() {
        val file = File(folder.root, "saved.tsv")
        file.writeText("something else\nx\ty\n")
        assertTrue(SavedThemeLibrary(file).all().isEmpty())
        val library = SavedThemeLibrary(file)
        library.add(theme("ok"))
        file.appendText("broken\tline\n")
        assertEquals(listOf("ok"), library.all().map { it.id })
    }

    @Test fun escapingIsReversible() {
        listOf("", "plain", "%", "%%41", "a\tb\nc\rd,e=f;g", "100%").forEach { value ->
            assertEquals(value, SavedThemeLibrary.unescape(SavedThemeLibrary.escape(value)))
        }
        assertEquals("%4", SavedThemeLibrary.unescape("%4"))
    }

    @Test fun customImageChoiceRoundTripsAndTracksReferences() {
        val custom = SavedChoice.customImage("com.example.bank", "0123456789abcdef01234567.png")
        assertTrue(custom.isCustomImage)
        val packChoice = SavedChoice("com.example.mail", "com.example.pack", "ic_mail")
        assertEquals(false, packChoice.isCustomImage)
        val recipe = SavedRecipe(
            designer = "Ann", briefInfo = "",
            wholePack = false, styleUnmatched = false, liveCalendar = false,
            choices = listOf(custom, packChoice),
        )
        val library = SavedThemeLibrary(File(folder.root, "saved.tsv"))
        val saved = theme("c", recipe = recipe).copy(packPackage = null, packLabel = null, packVersion = null)
        library.add(saved)
        val loaded = library.all().single()
        assertEquals(saved, loaded)
        assertTrue(loaded.recipe!!.choices.first().isCustomImage)
        assertEquals(setOf("0123456789abcdef01234567.png"), library.referencedCustomIcons())
        // Null-recipe entries must be ignored safely.
        library.add(theme("copy-no-recipe", uri = "content://docs/copy", recipe = null))
        assertEquals(setOf("0123456789abcdef01234567.png"), library.referencedCustomIcons())
    }
}
