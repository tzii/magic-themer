package dev.magicthemer

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract

/**
 * A folder the user granted once with ACTION_OPEN_DOCUMENT_TREE, usually
 * `HONOR/Themes`, so finished themes are saved there without the file picker.
 * Android keeps the grant across restarts until the user revokes it.
 */
class SaveFolder(context: Context, private val preferences: SharedPreferences) {
    private val resolver = context.applicationContext.contentResolver

    /** The granted folder, or null when saves should ask each time or the grant was lost. */
    val tree: Uri? get() = preferences.getString(KEY, null)?.let(Uri::parse)?.takeIf(::isGranted)

    private fun isGranted(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }

    /** Keep the grant for [uri] and release the previous folder's. */
    fun set(uri: Uri) {
        resolver.takePersistableUriPermission(uri, FLAGS)
        val previous = preferences.getString(KEY, null)?.let(Uri::parse)
        if (previous != null && previous != uri) runCatching { resolver.releasePersistableUriPermission(previous, FLAGS) }
        preferences.edit().putString(KEY, uri.toString()).apply()
    }

    fun clear() {
        preferences.getString(KEY, null)?.let(Uri::parse)?.let { runCatching { resolver.releasePersistableUriPermission(it, FLAGS) } }
        preferences.edit().remove(KEY).apply()
    }

    fun displayName(tree: Uri): String? = runCatching {
        resolver.query(folderDocument(tree), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    /**
     * The folder's file named [name], ignoring case as storage does; null when there is none.
     * A subfolder with that name never counts: deleting it to "replace" it would remove its contents.
     */
    fun find(tree: Uri, name: String): Uri? =
        uniqueFolderFile(files(tree), name)

    /** Delete `.partial` files an interrupted save left behind; only Magic Themer's own staging names match. */
    fun removeStalePartials(tree: Uri) {
        files(tree).filter { STALE_PARTIAL.matches(it.second) }
            .forEach { runCatching { DocumentsContract.deleteDocument(resolver, it.first) } }
    }

    /** The folder's files with their names; subfolders are left out. */
    fun files(tree: Uri): List<Pair<Uri, String>> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE)
        return resolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    add(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)) to name)
                }
            }
        } ?: error("Cannot list the selected folder.")
    }

    /** A new empty document; the provider adds " (1)" when [name] is taken. */
    fun create(tree: Uri, name: String): Uri? =
        DocumentsContract.createDocument(resolver, folderDocument(tree), MIME_TYPE, name)

    private fun folderDocument(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    companion object {
        private const val KEY = "saveFolder"
        /** `Name.hnt.export-123.partial`, as saveExport stages a file before verifying it. */
        private val STALE_PARTIAL = Regex("""^.+\.(hnt|hwt)\.export-[^./\\]+\.partial$""", RegexOption.IGNORE_CASE)
        const val MIME_TYPE = "application/octet-stream"
        const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Opens the folder picker at `HONOR/Themes` on shared storage, where HONOR Themes looks. */
        fun pickerIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:HONOR/Themes"))
            addFlags(FLAGS or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
    }
}

internal fun <T> uniqueFolderFile(files: List<Pair<T, String>>, name: String): T? {
    val matches = files.filter { it.second.equals(name, ignoreCase = true) }
    check(matches.size <= 1) { "Several documents have that name. Choose a different name." }
    return matches.singleOrNull()?.first
}
