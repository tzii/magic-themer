package dev.magicthemer.theme

import dev.magicthemer.NoticeException
import dev.magicthemer.theme.PackUpdate.Change
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackUpdateTest {
    @get:Rule val folder = TemporaryFolder()
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aL1sAAAAASUVORK5CYII="
    )
    private val different = png + 42.toByte()

    @Test fun comparesContentInStablePackageOrderAndDistinguishesCustomLosses() {
        val old = mapOf("lost" to png, "changed" to png, "pick" to png, "same" to png, "uninstalled" to png)
        val new = mapOf("added" to png, "changed" to different, "pick" to different, "same" to png.clone())
        val installed = linkedSetOf("same", "lost", "changed", "added", "pick", "never")
        fun diff(packages: Set<String>) = PackUpdate.compare(packages, setOf("pick", "lost"), setOf("lost"),
            emptySet(), setOf("added"), old::get, new::get)
        val rows = diff(installed)
        assertEquals(rows, diff(installed.reversed().toSet()))
        assertEquals(listOf("added", "changed", "lost", "pick", "same"), rows.map { it.packageName })
        assertEquals(listOf(Change.ADDED, Change.CHANGED, Change.REMOVED, Change.CHANGED, Change.UNCHANGED), rows.map { it.change })
        assertEquals(listOf("lost", "pick"), rows.filter { it.atRisk }.map { it.packageName })
        assertTrue(rows.first().installedSinceSave)
        assertFalse(rows.first().hasBefore)
        assertFalse(rows[2].hasAfter)
        assertTrue(rows[2].missingSource)
        assertFalse(rows[1].custom)
    }

    @Test fun emptyThemeNewInstallAndUncoveredAreDifferentFromAnIconAlreadyInTheWholePack() {
        val recent = setOf("covered", "new", "stock")
        val rows = PackUpdate.compare(recent, emptySet(), emptySet(), emptySet(), recent,
            { if (it == "covered") png else null }, { if (it == "stock") null else png })
        assertEquals(listOf(Change.UNCHANGED, Change.ADDED, Change.UNCOVERED), rows.map { it.change })
        assertTrue(rows.all { it.installedSinceSave })
        assertFalse(rows.last().hasBefore || rows.last().hasAfter)
        val first = PackUpdate.compare(setOf("new"), emptySet(), emptySet(), emptySet(), emptySet(), { null }, { png })
        assertEquals(Change.ADDED, first.single().change)
    }

    @Test fun firstInstallMustBeStrictlyAfterSaveAndVisibleWithAKnownTimestamp() {
        val installs = mapOf("updated" to 10L, "same" to 20L, "new" to 21L, "hidden" to 99L, "unknown" to 0L)
        val visible = listOf("updated", "same", "new", "new", "unknown", "unavailable")
        assertEquals(setOf("new"), PackUpdate.sinceSaved(visible, 20L, installs::get))
        assertTrue(PackUpdate.sinceSaved(visible, 0L) { error("Unknown save time") }.isEmpty())
    }

    @Test fun explicitResetDoesNotRecoverTheLastSavedPickOrLoseTheOtherOne() {
        val saved = listOf(SavedChoice("a", "pack", "first"), SavedChoice("b", "pack", "second"))
        val packages = setOf("a", "b")
        val reset = setOf("a")
        // An opened theme has only export history. A saved recipe also has its original choices.
        for (recipe in listOf(emptyList(), saved)) {
            val plan = PackUpdate.Picks(packages, recipe, listOf(saved.last()), emptySet(), packages, reset)
            assertTrue(plan.previousOnly.isEmpty())
            assertFalse("a" in plan.protectedPackages())
            plan.kept += plan.protectedPackages()
            assertEquals(listOf(saved.last()), plan.choicesForSave())
            val missing = PackUpdate.Picks(packages, recipe, emptyList(), emptySet(), packages, reset)
            assertEquals(setOf("b"), missing.protectedPackages())
        }
    }

    @Test fun missingDrawableAndPrivateImageSurviveWithoutTheirSourcesWhileNewEditsWin() {
        val saved = listOf(SavedChoice("a", "old.pack", "removed"), SavedChoice.customImage("b", "local.png"),
            SavedChoice("c", "old.pack", "original"), SavedChoice("d", "old.pack", "deleted"))
        val replacement = SavedChoice.customImage("c", "replacement.png")
        val plan = PackUpdate.Picks(setOf("e"), saved, listOf(saved.first(), replacement), setOf("d"), setOf("a", "b", "c", "d", "e"))
        assertEquals(listOf(saved[1]), plan.previousOnly.toList())
        plan.missing += setOf("a", "b")
        assertEquals(setOf("a", "b", "e"), plan.protectedPackages())
        plan.kept += plan.protectedPackages()
        assertEquals(setOf("a", "b"), plan.missing)
        assertEquals(listOf(saved[0], saved[1], replacement), plan.choicesForSave())
        val rows = PackUpdate.compare(emptySet(), plan.custom, plan.missing, plan.kept, emptySet(),
            { png }, { if (it in plan.kept) png else null })
        assertEquals(listOf("a", "b"), rows.filter { it.missingSource && it.kept && it.change == Change.UNCHANGED }.map { it.packageName })
        assertFalse(rows.first().atRisk)
    }

    @Test fun verifiedArchiveAndStreamedRebuildIgnorePackRenameAndKeepOriginalBytes() {
        val original = folder.newFile()
        val staged = folder.newFile()
        val custom = "org.example.custom"
        val same = "org.example.same"
        ThemeArchive.write(original.outputStream(), "Night", "Old pack",
            listOf(ThemeIcon(custom, png), ThemeIcon(same, png)), "hnt", modifiedMillis = 0)
        val hash = ThemeExportHistory.hashExport(original).first
        val before = PackUpdate.openVerified(folder.root, hash, original::inputStream)
        try {
            val plan = PackUpdate.Picks(setOf(custom), emptyList(), emptyList(), emptySet(), before.iconEntries.keys)
            ThemeArchive.StreamingIcons(folder.root, 0).use { stream ->
                for (pkg in plan.protectedPackages()) stream.addIcon(pkg, checkNotNull(ThemeEditor.readIcon(before, pkg)))
                stream.addIcon(same, png)
                ThemeArchive.writeStreamed(staged.outputStream(), "Night", "Renamed pack", stream, "hnt",
                    tempDirectory = folder.root, modifiedMillis = 0, version = ThemeMetadata.bumpVersion(ThemeArchive.SCHEMA_VERSION))
            }
            val after = ThemeEditor.open(staged)
            try {
                val rows = PackUpdate.compare(setOf(custom, same), plan.custom, emptySet(), plan.protectedPackages(), emptySet(),
                    { ThemeEditor.readIcon(before, it) }, { ThemeEditor.readIcon(after, it) })
                assertTrue(rows.all { it.change == Change.UNCHANGED })
                assertArrayEquals(png, ThemeEditor.readIcon(after, custom))
                assertEquals(hash, ThemeExportHistory.hashExport(original).first)
                assertTrue(ThemeFileInfo.read(original)!!.needsNewFileFor(ThemeFileInfo.read(staged)))
            } finally { ThemeEditor.close(after) }
        } finally { ThemeEditor.close(before); before.sourceFile.delete() }
        assertEquals(setOf(original, staged), folder.root.listFiles()!!.toSet())
    }

    @Test fun rejectsMissingChangedOrCorruptBaselineAndCleansUpEveryPrivateFile() {
        val bytes = ByteArrayOutputStream().also {
            ThemeArchive.write(it, "Theme", "Pack", listOf(ThemeIcon("org.app", png)), "hnt", tempDirectory = folder.root)
        }.toByteArray()
        assertThrows(IllegalStateException::class.java) { PackUpdate.openVerified(folder.root, "hash") { null } }
        assertThrows(IllegalStateException::class.java) { PackUpdate.openVerified(folder.root, "wrong") { bytes.inputStream() } }
        assertThrows(NoticeException::class.java) { PackUpdate.openVerified(folder.root, "hash") { png.inputStream() } }
        assertThrows(IllegalArgumentException::class.java) { PackUpdate.openVerified(folder.root, "") { error("No verified hash") } }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun largePackOnlyReadsVisibleAppsAndPicksAndDoesNotExceedReservedBudgets() {
        val catalogue = (1..ThemeArchive.MAX_ICON_COUNT).associate { "org.app$it" to png }
        val read = mutableListOf<String>()
        val rows = PackUpdate.compare(setOf("org.app2"), setOf("org.app1"), emptySet(), emptySet(), emptySet(),
            { null }, { read += it; catalogue[it] })
        assertEquals(listOf("org.app1", "org.app2"), read)
        assertEquals(2, rows.size)
        ThemeArchive.StreamingIcons(folder.root, 0).use { stream ->
            stream.addIcon("org.app1", png)
            assertFalse(stream.canAccept(png.size, reserveCount = ThemeArchive.MAX_ICON_COUNT - 1))
            assertFalse(stream.canAccept(png.size, reserveBytes = ThemeArchive.MAX_TOTAL_ICON_BYTES - png.size))
        }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun privateImageRequiresReadablePixelsAndAFileWithinTheExportBudget() {
        val file = File(folder.root, "custom.png")
        assertNull(PackUpdate.readPrivatePng(file) { true })
        file.writeBytes(png)
        assertArrayEquals(png, PackUpdate.readPrivatePng(file) { it.contentEquals(png) })
        file.writeBytes(png.take(12).toByteArray())
        assertNull(PackUpdate.readPrivatePng(file) { false })
        file.writeBytes(png.copyOf(ThemeArchive.MAX_ICON_BYTES + 1))
        assertNull(PackUpdate.readPrivatePng(file) { error("Must check length before decode") })
        file.writeText("broken image")
        assertNull(PackUpdate.readPrivatePng(file) { true })
    }

    @Test fun oversizedIconInVerifiedInputIsRejectedBeforeComparison() {
        fun zip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip -> entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
            } }
        }.toByteArray()
        val bytes = zip("description.xml" to "<HwTheme><title>Theme</title></HwTheme>".toByteArray(),
            "icons" to zip("org.app.png" to png.copyOf(ThemeEditor.MAX_ICON_BYTES + 1)))
        assertThrows(NoticeException::class.java) { PackUpdate.openVerified(folder.root, "hash") { bytes.inputStream() } }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun reviewStringsAreTranslatedAndHaveMatchingFormatArguments() {
        fun strings(locale: String): Map<String, String> {
            val xml = File("src/main/res/values$locale/strings.xml")
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml).getElementsByTagName("string")
            return (0 until nodes.length).associate { index ->
                val node = nodes.item(index)
                node.attributes.getNamedItem("name").nodeValue to node.textContent
            }.filterKeys { it.startsWith("review_") }
        }
        val en = strings("")
        val it = strings("-it")
        assertEquals("Keep my picks", en["review_keep"])
        assertEquals("Mantieni le mie scelte", it["review_keep"])
        assertEquals(en.keys, it.keys)
        fun arguments(value: String) = Regex("""%[0-9]+[$][ds]""").findAll(value).map { it.value }.sorted().toList()
        en.forEach { (name, value) ->
            assertTrue(name, it.getValue(name).isNotBlank())
            assertEquals(name, arguments(value), arguments(it.getValue(name)))
        }
    }
}
