package dev.magicthemer.theme

import java.io.File
import java.io.InputStream

/** Static package icons only. Compare the artwork, never pack labels, resource IDs or ZIP timestamps. */
internal object PackUpdate {
    enum class Change { ADDED, CHANGED, REMOVED, UNCHANGED, UNCOVERED }

    data class Row(
        val packageName: String,
        val change: Change,
        val custom: Boolean,
        val missingSource: Boolean,
        val kept: Boolean,
        val installedSinceSave: Boolean,
    ) {
        val hasBefore get() = change != Change.ADDED && change != Change.UNCOVERED
        val hasAfter get() = change != Change.REMOVED && change != Change.UNCOVERED
        val atRisk get() = custom && (change == Change.CHANGED || change == Change.REMOVED)
    }

    /** Called on demand for visible launcher packages. An app update does not reset firstInstallTime. */
    fun sinceSaved(packages: Collection<String>, savedAt: Long, firstInstall: (String) -> Long?): Set<String> =
        if (savedAt <= 0) emptySet() else packages.filterTo(sortedSetOf()) { (firstInstall(it) ?: 0L) > savedAt }

    /** Include off-device picks too, but never expand a whole pack's uninstalled catalogue into UI rows. */
    fun compare(
        installed: Set<String>,
        custom: Set<String>,
        missing: Set<String>,
        kept: Set<String>,
        recent: Set<String>,
        before: (String) -> ByteArray?,
        after: (String) -> ByteArray?,
    ): List<Row> = (installed + custom + missing).sorted().mapNotNull { pkg ->
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val old = before(pkg)
        val new = after(pkg)
        val change = when {
            old == null && new == null -> if (pkg in recent || pkg in missing) Change.UNCOVERED else return@mapNotNull null
            old == null -> Change.ADDED
            new == null -> Change.REMOVED
            old.contentEquals(new) -> Change.UNCHANGED
            else -> Change.CHANGED
        }
        Row(pkg, change, pkg in custom, pkg in missing, pkg in kept, pkg in recent)
    }

    /** A deliberate new assignment or "Use original" in this edit takes precedence over a previous pick. */
    class Picks(
        history: Set<String>,
        saved: List<SavedChoice>,
        current: List<SavedChoice>,
        removed: Set<String>,
        available: Set<String>,
        reset: Set<String> = emptySet(),
    ) {
        private val previous = saved.associateBy { it.packageName }
        private val assignments = current.associateBy { it.packageName }
        // Reset inherits the current theme or pack. Use original removes the
        // theme icon. Neither action asks us to recover a missing assignment.
        private val excluded = removed + reset
        val custom = (history + previous.keys).intersect(available)
        val missing = mutableSetOf<String>()
        val kept = mutableSetOf<String>()
        val previousOnly = previous.filterKeys { it !in assignments && it !in excluded }.values

        fun protectedPackages(): Set<String> = custom.filterTo(sortedSetOf()) { pkg ->
            pkg !in excluded && (pkg !in assignments || assignments[pkg] == previous[pkg] || pkg in missing)
        }

        /** Carry the original recipe forward even if only its rendered pixels are still available. */
        fun choicesForSave(): List<SavedChoice> =
            ((assignments - missing) + previous.filterKeys { it in kept }).toSortedMap().values.toList()
    }

    /** Check file size before allocating. A valid signature alone cannot establish that the pixels decode. */
    fun readPrivatePng(file: File, decodes: (ByteArray) -> Boolean): ByteArray? {
        if (!file.isFile || file.length() !in 1..ThemeArchive.MAX_ICON_BYTES.toLong()) return null
        val png = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (png.size < signature.size || !signature.indices.all { png[it] == signature[it] }) return null
        return png.takeIf(decodes)
    }

    private val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Stage a read-only SAF snapshot, checked against the exact file identified before the build. */
    fun openVerified(directory: File, expectedHash: String, open: () -> InputStream?): ThemeDocument {
        require(expectedHash.isNotBlank())
        val copy = File.createTempFile("imported-", ".hnt", directory)
        try {
            checkNotNull(open()).use { input ->
                copy.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val size = input.read(buffer)
                        if (size < 0) break
                        total += size
                        require(size > 0 && total <= ThemeEditor.MAX_ARCHIVE_BYTES)
                        output.write(buffer, 0, size)
                    }
                }
            }
            val document = ThemeEditor.open(copy)
            if (document.sourceSha256.equals(expectedHash, ignoreCase = true)) return document
            ThemeEditor.close(document)
            error("Saved theme changed")
        } catch (failure: Throwable) {
            copy.delete()
            throw failure
        }
    }
}
