package dev.magicthemer.theme

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeFileInfoTest {
    @get:Rule val folder = TemporaryFolder()

    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aL1sAAAAASUVORK5CYII="
    )

    private fun description(title: String, version: String = "12.0.1") =
        "<HwTheme><title>$title</title><designer>Ann</designer><version>$version</version></HwTheme>".toByteArray()

    private fun zip(name: String, comment: String? = null, write: ZipOutputStream.() -> Unit): File =
        File(folder.root, name).also { file -> ZipOutputStream(file.outputStream()).use { out -> comment?.let(out::setComment); out.write() } }

    @Test fun readsAnExportedTheme() {
        val bytes = ByteArrayOutputStream()
        ThemeArchive.write(bytes, "Tom & <Jerry>", "Pack", listOf(ThemeIcon("com.example.app", png)), "hnt", designer = "Ann", version = "12.0.7")
        val file = folder.newFile("theme.hnt").apply { writeBytes(bytes.toByteArray()) }
        assertEquals(ThemeIdentity("Tom & <Jerry>", "Ann", "12.0.7"), ThemeFileInfo.read(file))
    }

    @Test fun readsStoredCompressedAndCommentedArchivesPastOtherMembers() {
        val xml = description("Stored")
        val stored = zip("stored.hnt", comment = "PK".repeat(500)) {
            putNextEntry(ZipEntry("icons")); write(ByteArray(300_000) { (it * 31).toByte() }); closeEntry()
            putNextEntry(ZipEntry("nested/description.xml")); write(description("Wrong")); closeEntry()
            putNextEntry(ZipEntry("description.xml").apply {
                method = ZipEntry.STORED; size = xml.size.toLong(); compressedSize = size; crc = CRC32().apply { update(xml) }.value
            }); write(xml); closeEntry()
        }
        assertEquals("Stored", ThemeFileInfo.read(stored)?.title)
        val deflated = zip("deflated.hnt") { putNextEntry(ZipEntry("description.xml")); write(description("Deflated")); closeEntry() }
        assertEquals(ThemeIdentity("Deflated", "Ann", "12.0.1"), ThemeFileInfo.read(deflated))
    }

    @Test fun rejectsOtherFilesWithoutFailing() {
        val noTheme = zip("other.hnt") { putNextEntry(ZipEntry("readme.txt")); write(1); closeEntry() }
        assertNull(ThemeFileInfo.read(noTheme))
        val whole = zip("whole.hnt") { putNextEntry(ZipEntry("description.xml")); write(description("Whole")); closeEntry() }.readBytes()
        listOf(ByteArray(0), ByteArray(22), "not a zip at all, just some text".toByteArray(), whole.copyOf(whole.size - 30), whole.drop(20).toByteArray()).forEachIndexed { index, bytes ->
            assertNull("case $index", ThemeFileInfo.read(folder.newFile("bad$index.hnt").apply { writeBytes(bytes) }))
        }
        val dtd = zip("dtd.hnt") { putNextEntry(ZipEntry("description.xml")); write("<!DOCTYPE HwTheme><HwTheme><title>x</title></HwTheme>".toByteArray()); closeEntry() }
        assertNull(ThemeFileInfo.read(dtd))
    }

    @Test fun sameThemeNeedsNameAndDesigner() {
        val theme = ThemeIdentity("Verticons", "Honor", "12")
        assertTrue(theme.isSameTheme(" Verticons ", "Honor"))
        assertFalse(theme.isSameTheme("Verticons 2", "Honor"))
        assertFalse(theme.isSameTheme("Verticons", "Ann"))
        assertFalse(theme.isSameTheme("verticons", "Honor"))
    }

    @Test fun onlyAnotherVersionOfTheSameThemeNeedsANewFile() {
        val old = ThemeIdentity("Verticons", "Honor", "12.0.1")
        assertTrue(old.needsNewFileFor(ThemeIdentity("Verticons ", "Honor", "12.0.2")))
        assertTrue(old.needsNewFileFor(ThemeIdentity("Verticons", "Honor", "12.0.0")))
        assertFalse(old.needsNewFileFor(old))
        assertFalse(old.needsNewFileFor(ThemeIdentity("Verticons 2", "Honor", "12.0.2")))
        assertFalse(old.needsNewFileFor(ThemeIdentity("Verticons", "Ann", "12.0.2")))
        assertFalse(old.needsNewFileFor(null))
    }

    @Test fun historyKnowsOnlyArchivesItExported() {
        val history = ThemeExportHistory(File(folder.root, "history.tsv"))
        assertFalse(history.hasArchive("aa"))
        history.record(ThemeExportRecord("AA", "bb", "Verticons", null, emptySet()))
        assertTrue(history.hasArchive("aa"))
        assertFalse(history.hasArchive("bb"))
    }
}
