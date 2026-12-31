package dev.magicthemer

import dev.magicthemer.theme.ThemeEditor
import dev.magicthemer.theme.ThemeExportHistory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OverwriteRecoveryTest {
    @get:Rule val folder = TemporaryFolder()
    private val directory get() = File(folder.root, "overwrite-recovery")
    private val recovery get() = OverwriteRecovery(directory)
    private val original = ByteArray(72_345) { (it % 239).toByte() }
    private val length = original.size.toLong()
    private val hash = ThemeExportHistory.hex(MessageDigest.getInstance("SHA-256").digest(original))

    private fun backup(name: String = "Theme.hnt") =
        checkNotNull(recovery.backup(name, length, hash) { original.inputStream() })

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("A missing or inconsistent read must stop the overwrite")
        } catch (_: IllegalStateException) {
        }
    }

    @Test fun onlyConfirmedEmptyDocumentsMaySkipBackup() {
        val empty = byteArrayOf()
        assertNull(recovery.backup(null, 0, null) { empty.inputStream() })
        assertNull(recovery.backup(null, null, null) { empty.inputStream() })
        for (size in listOf(0L, null, length)) rejected { recovery.backup(null, size, null) { null } }
        rejected { recovery.backup(null, 0, null) { original.inputStream() } }
        rejected { recovery.backup(null, 0, hash) { empty.inputStream() } }
        rejected { recovery.backup(null, null, hash) { empty.inputStream() } }
        rejected { recovery.backup(null, length, null) { empty.inputStream() } }
        rejected { recovery.backup(null, length - 1, null) { original.inputStream() } }
        rejected { recovery.backup(null, length + 1, null) { original.inputStream() } }
        rejected { recovery.backup(null, ThemeEditor.MAX_ARCHIVE_BYTES + 1, null) { fail("Unexpected read"); null } }
        rejected { recovery.backup(null, length, hash) { original.reversedArray().inputStream() } }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test fun pickerFallbackCannotOverwriteAnUnreviewedFile() {
        for (size in listOf(length, null, 0L)) {
            rejected { recovery.prepareDestination("Other.hnt", size, null) { original.inputStream() } }
        }
        assertTrue(recovery.pending().isEmpty())
        assertNull(recovery.prepareDestination("New.hwt", null, null) { byteArrayOf().inputStream() })
        val reviewed = recovery.prepareDestination("Theme.hnt", length, hash) { original.inputStream() }
        assertEquals(hash, reviewed?.sha256)
    }

    @Test fun replacementRequiresOneMatchingNameAndTheConfirmedBytes() {
        val a = "doc1" to "my.hnt"
        assertEquals("doc1", uniqueFolderFile(listOf(a), "MY.HNT"))
        rejected { uniqueFolderFile(listOf(a, "doc2" to "My.hnt"), "my.hnt") }
        rejected { recovery.backup("my.hnt", length, hash) { original.reversedArray().inputStream() } }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test fun secondReadChecksUnknownSizeAndCleansUpFailures() {
        var reads = 0
        rejected {
            recovery.backup("Old.hnt", null, null) {
                if (++reads == 1) original.copyOf(100).inputStream() else original.inputStream()
            }
        }
        assertEquals(2, reads)
        try {
            recovery.backup(null, null, null) { object : InputStream() {
                override fun read(): Int = throw IOException("provider disconnected")
            } }
            fail("The interrupted read should fail")
        } catch (_: IOException) {
        }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
        val copy = checkNotNull(recovery.backup("Old.hnt", null, null) { original.inputStream() })
        assertEquals(hash, copy.sha256)
        assertArrayEquals(original, copy.file.readBytes())
    }

    @Test fun interruptedAndConcurrentOriginalsSurviveRestartAndExpireIndividually() {
        val first = backup("../../Unsafe/Theme.hwt")
        val second = backup("../../Unsafe/Theme.hwt")
        assertEquals(directory, first.file.parentFile)
        assertEquals("Unsafe Theme.hwt", first.name)
        assertFalse(first.file == second.file)
        File(directory, "saving-interrupted.part").writeBytes(byteArrayOf(1))
        val restarted = OverwriteRecovery(directory)
        restarted.cleanIncomplete()
        assertEquals(2, directory.listFiles()!!.size)
        assertEquals(setOf(first, second), restarted.pending().toSet())
        val destination = ByteArrayOutputStream()
        assertTrue(restarted.restore(first, { destination }, { destination.toByteArray().inputStream() }))
        assertArrayEquals(original, destination.toByteArray())
        assertEquals(listOf(second), recovery.pending())
    }

    @Test fun failedOrUnverifiedRestoresRetainTheOriginal() {
        val copy = backup()
        assertFalse(recovery.restore(copy, { null }, { original.inputStream() }))
        assertFalse(recovery.restore(copy, { object : OutputStream() {
            override fun write(b: Int) = throw IOException("no space")
        } }, { original.inputStream() }))
        assertFalse(recovery.restore(copy, { ByteArrayOutputStream() }, { null }))
        for (bytes in listOf(original.copyOf(17), original + 1.toByte(), original.reversedArray())) {
            assertFalse(recovery.restore(copy, { ByteArrayOutputStream() }, { bytes.inputStream() }))
        }
        assertEquals(listOf(copy), recovery.pending())
        assertArrayEquals(original, copy.file.readBytes())
    }

    @Test fun recoveryRefusesNonemptyDestinationsAndDamagedPrivateCopiesBeforeWriting() {
        rejected { recovery.requireEmpty(length) { byteArrayOf().inputStream() } }
        rejected { recovery.requireEmpty(null) { original.inputStream() } }
        rejected { recovery.requireEmpty(0) { original.inputStream() } }
        rejected { recovery.requireEmpty(0) { null } }
        val copy = backup()
        copy.file.writeBytes(original.reversedArray())
        assertFalse(recovery.restore(copy, { fail("Must not open the target"); null }, { null }))
        assertTrue(copy.file.exists())
    }
}
