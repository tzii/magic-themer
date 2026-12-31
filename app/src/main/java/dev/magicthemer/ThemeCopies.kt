package dev.magicthemer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dev.magicthemer.theme.SavedTheme
import dev.magicthemer.theme.SavedThemeLibrary
import dev.magicthemer.theme.ThemeExportHistory
import dev.magicthemer.theme.ThemeFileInfo
import dev.magicthemer.theme.ThemeIdentity
import dev.magicthemer.theme.ThemeMetadata
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.Locale

/**
 * Finds files holding a theme HONOR Themes would treat as the one being saved:
 * it tells local themes apart by name and designer only, not by file name.
 *
 * A file counts as this app's own, and may be replaced, only when its exact
 * bytes are ones Magic Themer exported. Anything else is reported, never touched.
 */
internal class ThemeCopies(
    context: Context,
    private val savedThemes: SavedThemeLibrary,
    private val history: ThemeExportHistory,
    private val saveFolder: SaveFolder,
) {
    /** A file Magic Themer wrote, as it was when the user agreed to replace it. */
    data class Copy(val uri: String, val sha256: String, val label: String) {
        /** In the only folder HONOR Themes looks in. */
        val isInThemesFolder: Boolean get() = label.startsWith("HONOR/Themes/", ignoreCase = true)
    }

    data class Found(
        /** Files that can be replaced, most recently saved first. */
        val own: List<Copy>,
        /** The same theme in files this app can't confirm it made, or can't write. */
        val others: List<String>,
        /** Earlier saves this app lost access to, which may or may not still exist. */
        val unreachable: List<String>,
        /** The highest version among them, which the next save must beat. */
        val newestVersion: String?,
        /** Names already used by saved themes and by themes in the save folder. */
        val titles: Set<String>,
    )

    private class Read(val identity: ThemeIdentity?, val bytes: Long)

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    fun find(title: String, designer: String, openedUri: String?): Found {
        val saved = savedThemes.all()
        val savedByKey = saved.groupBy { documentKey(it.documentUri) }
        val folderFiles = saveFolder.tree?.let { tree -> runCatching { saveFolder.files(tree) }.getOrNull() }.orEmpty()
            .filter { (_, name) -> THEME_NAME.containsMatchIn(name) }.associate { (uri, _) -> documentKey(uri.toString()) to uri.toString() }
        val candidates = linkedMapOf<String, String>()
        // The folder's own URI wins for the same file: its grant also allows deleting and renaming.
        fun offer(uri: String) { documentKey(uri).let { key -> candidates.putIfAbsent(key, folderFiles[key] ?: uri) } }
        saved.filter { it.documentUri.isNotEmpty() && it.title.trim() == title.trim() && (it.designer.isEmpty() || it.designer.trim() == designer.trim()) }
            .forEach { offer(it.documentUri) }
        openedUri?.takeIf { it.isNotEmpty() }?.let(::offer)
        folderFiles.values.forEach(::offer)

        val own = mutableListOf<Copy>(); val others = mutableListOf<String>(); val unreachable = mutableListOf<String>()
        val versions = mutableListOf<String>()
        val titles = saved.mapTo(linkedSetOf()) { it.title }
        candidates.forEach { (key, uri) ->
            val read = try { read(uri) } catch (_: SecurityException) {
                savedByKey[key]?.firstOrNull()?.let { unreachable += it.fileName.ifBlank { it.title } }
                return@forEach
            } catch (_: Exception) { return@forEach } // Moved, deleted or unreadable: nothing to replace.
            val identity = read.identity ?: return@forEach
            titles += identity.title
            if (!identity.isSameTheme(title, designer)) return@forEach
            versions += identity.version
            val hash = runCatching { hash(uri) }.getOrNull()
            val label = label(uri)
            if (hash != null && isWritable(uri) && isOwn(hash, read.bytes, savedByKey[key].orEmpty(), saved)) own += Copy(uri, hash, label) else others += label
        }
        return Found(own, others, unreachable, ThemeMetadata.newestVersion(versions), titles)
    }

    private fun isOwn(hash: String, bytes: Long, records: List<SavedTheme>, saved: List<SavedTheme>): Boolean =
        saved.any { it.sha256.equals(hash, ignoreCase = true) } || history.hasArchive(hash) ||
            // 0.8.0 kept only the verified file's location and length.
            records.any { it.sha256.isEmpty() && it.bytes == bytes }

    /** True while [copy] still holds the bytes the user agreed to replace. */
    fun isUnchanged(copy: Copy): Boolean = runCatching { hash(copy.uri) }.getOrNull() == copy.sha256

    /** Deletes [copy] unless something else has been written there since. */
    fun delete(copy: Copy): Boolean =
        isUnchanged(copy) && runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(copy.uri)) }.getOrDefault(false)

    /** False once [copy] is gone or turned out to be the file just saved with [savedSha256], reached through another path. */
    fun isLeftover(copy: Copy, savedSha256: String): Boolean =
        runCatching { hash(copy.uri) }.getOrNull()?.let { !it.equals(savedSha256, ignoreCase = true) } == true

    fun identity(uri: Uri): ThemeIdentity? = runCatching { read(uri.toString()).identity }.getOrNull()

    fun replacementHash(uri: Uri): String = hash(uri.toString())

    private fun read(uri: String): Read =
        (resolver.openFileDescriptor(Uri.parse(uri), "r") ?: throw FileNotFoundException(uri)).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { Read(ThemeFileInfo.read(it.channel), descriptor.statSize) }
        }

    private fun hash(uri: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        (resolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val count = input.read(buffer); if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return ThemeExportHistory.hex(digest.digest())
    }

    private fun isWritable(uri: String): Boolean =
        appContext.checkCallingOrSelfUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** `HONOR/Themes/Name.hnt` on device storage, otherwise just the file name. */
    private fun label(uri: String): String {
        val parsed = Uri.parse(uri)
        if (parsed.authority == STORAGE) runCatching { DocumentsContract.getDocumentId(parsed) }.getOrNull()
            ?.substringAfter(':')?.takeIf { it.isNotBlank() }?.let { return it }
        return displayName(uri) ?: parsed.lastPathSegment.orEmpty()
    }

    fun displayName(uri: String): String? = runCatching {
        resolver.query(Uri.parse(uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    companion object {
        private const val STORAGE = "com.android.externalstorage.documents"
        private val THEME_NAME = Regex("""\.(hnt|hwt)$""", RegexOption.IGNORE_CASE)

        /**
         * One key for a document, whether it was reached through the picker or a folder grant. Shared storage
         * ignores case and its IDs are paths: the same folder comes back as both `Honor/Themes` and `HONOR/Themes`.
         */
        fun documentKey(uri: String): String {
            val parsed = Uri.parse(uri)
            return runCatching { DocumentsContract.getDocumentId(parsed) }.getOrNull()
                ?.let { id -> "${parsed.authority}|${if (parsed.authority == STORAGE) id.lowercase(Locale.ROOT) else id}" } ?: uri
        }

        fun isInFolder(uri: String, tree: Uri): Boolean {
            val parsed = Uri.parse(uri)
            return parsed.authority == tree.authority && runCatching {
                DocumentsContract.getTreeDocumentId(parsed).equals(DocumentsContract.getTreeDocumentId(tree), ignoreCase = tree.authority == STORAGE)
            }.getOrDefault(false)
        }
    }
}
