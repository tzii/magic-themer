package dev.magicthemer

import dev.magicthemer.theme.ThemeDynamicAssets
import dev.magicthemer.theme.ThemeEditor
import dev.magicthemer.theme.ThemeExportHistory
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

/** Private, per-save originals. Only complete copies are published, before changing the provider. */
internal class OverwriteRecovery(private val directory: File) {
    data class Copy(val file: File, val sha256: String, val name: String)

    fun pending(): List<Copy> = directory.listFiles().orEmpty().mapNotNull { file ->
        val match = COMPLETE.matchEntire(file.name) ?: return@mapNotNull null
        if (file.isFile) Copy(file, match.groupValues[1], match.groupValues[2]) else null
    }.sortedByDescending { it.file.lastModified() }

    /** Run on the serial save worker at startup. An unfinished copy never authorized a write. */
    fun cleanIncomplete() {
        directory.listFiles().orEmpty().filter { it.name.startsWith("saving-") && it.name.endsWith(".part") }.forEach { it.delete() }
    }

    /** A fallback picker can return a different existing file. Only a reviewed hash authorizes replacing it. */
    fun prepareDestination(name: String?, size: Long?, knownHash: String?, open: () -> InputStream?): Copy? {
        if (knownHash != null) return backup(name, size, knownHash, open)
        requireEmpty(size, open)
        return null
    }

    /** Null means we read an empty new document. A missing stream never counts as empty. */
    fun backup(name: String?, size: Long?, knownHash: String?, open: () -> InputStream?): Copy? {
        if (size == 0L) {
            check(knownHash == null)
            requireEmpty(size, open)
            return null
        }
        check(size == null || size in 1..ThemeEditor.MAX_ARCHIVE_BYTES)
        check(directory.isDirectory || directory.mkdirs())
        val partial = File.createTempFile("saving-", ".part", directory)
        try {
            val hash = partial.outputStream().use { output ->
                val value = transfer(open(), size, output)
                output.fd.sync()
                value
            }
            val length = partial.length()
            check(knownHash == null || (length > 0 && hash == knownHash))
            // Some document providers do not publish SIZE. Confirm a second independent read
            // before trusting an unknown length, including an apparent empty file.
            if (size == null && knownHash == null) check(transfer(open(), length) == hash)
            if (length == 0L) return null
            check(transfer(partial.inputStream(), length) == hash)
            val stem = ThemeDynamicAssets.sanitizeHonorFilenameStem(name.orEmpty().substringBeforeLast('.'), 44)
            val extension = name?.substringAfterLast('.', "")?.takeIf { it.matches(EXTENSION) } ?: "hnt"
            val label = "$stem.$extension"
            val ready = File(directory, "$hash-${UUID.randomUUID()}-$label")
            check(partial.renameTo(ready))
            return Copy(ready, hash, label)
        } finally {
            partial.delete()
        }
    }

    /** Recovery must never create a second overwrite, even if the picker returns an existing URI. */
    fun requireEmpty(size: Long?, open: () -> InputStream?) {
        check(size == null || size == 0L)
        transfer(open(), 0L)
        if (size == null) transfer(open(), 0L)
    }

    /** Verify the private copy before truncation, then reopen the provider after close to check it. */
    fun restore(copy: Copy, output: () -> OutputStream?, readBack: () -> InputStream?): Boolean = try {
        val length = copy.file.length()
        check(length > 0 && transfer(copy.file.inputStream(), length) == copy.sha256)
        checkNotNull(output()).use { check(transfer(copy.file.inputStream(), length, it) == copy.sha256) }
        check(transfer(readBack(), length) == copy.sha256)
        copy.file.delete()
        true
    } catch (_: Exception) {
        false // Retain the original for another recovery attempt, including after process death.
    }

    private fun transfer(input: InputStream?, expected: Long?, output: OutputStream? = null): String =
        checkNotNull(input).use { stream ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                check(count > 0 && total <= (expected ?: ThemeEditor.MAX_ARCHIVE_BYTES))
                digest.update(buffer, 0, count)
                output?.write(buffer, 0, count)
            }
            check(expected == null || total == expected)
            ThemeExportHistory.hex(digest.digest())
        }

    private companion object {
        val COMPLETE = Regex("""([0-9a-f]{64})-[0-9a-f-]{36}-(.+)""")
        val EXTENSION = Regex("[a-zA-Z0-9]{1,10}")
    }
}
