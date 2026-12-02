package com.uzaktanbildirim.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

/**
 * One saved SAF download folder, independent of account/device preferences.
 * All operations that contact a provider are blocking: call select/clear/write on a worker thread.
 * The caller owns the ACTION_OPEN_DOCUMENT_TREE picker and must request persistable READ + WRITE.
 * No selection (or a revoked selection) throws; this helper never chooses a fallback folder.
 */
class DownloadDestination(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val preferences = appContext.getSharedPreferences("download-destination", Context.MODE_PRIVATE)

    val selectedUri: Uri?
        get() = preferences.getString("uri", null)?.let(Uri::parse)

    /** A configured selection, even if its grant has since been revoked. Writes revalidate it. */
    val hasSelection: Boolean get() = selectedUri != null

    /** Provider display name, for UI only; never interpreted as a filesystem path. */
    val label: String
        get() = preferences.getString("label", null) ?: "No folder selected"

    enum class Error { NO_SELECTION, INVALID_TREE, PERMISSION_DENIED, NOT_WRITABLE, STORAGE, WRITE_FAILED }

    class DestinationException(val error: Error, message: String, cause: Throwable? = null) :
        IOException(message, cause)

    /** Replaces the saved folder only after the persistent grant and writable directory validate. */
    fun select(uri: Uri) = synchronized(lock) {
        val tree = try {
            require(uri.scheme == "content" && !uri.authority.isNullOrBlank() && DocumentsContract.isTreeUri(uri))
            DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri))
        } catch (failure: Exception) {
            throw DestinationException(Error.INVALID_TREE, "Choose a document tree from the system folder picker.", failure)
        }
        val previous = selectedUri
        val alreadyGranted = hasPersistentGrant(tree)
        try {
            resolver.takePersistableUriPermission(tree, permissionFlags)
            val directory = checkedDirectory(tree)
            if (!preferences.edit().putString("uri", tree.toString()).putString("label", directory.second).commit()) {
                throw DestinationException(Error.STORAGE, "Could not save the selected download folder.")
            }
        } catch (failure: Exception) {
            if (!alreadyGranted && tree != previous) releaseQuietly(tree)
            throw asDestinationException(failure, "Could not select the download folder.")
        }
        // Only release this helper's previous selection, never unrelated persisted grants.
        if (previous != null && previous != tree) releaseQuietly(previous)
    }

    /** Removes this helper's selection and releases its grant (already revoked grants are harmless). */
    fun clear() = synchronized(lock) {
        val previous = selectedUri
        if (!preferences.edit().clear().commit()) {
            throw DestinationException(Error.STORAGE, "Could not clear the selected download folder.")
        }
        if (previous != null) releaseQuietly(previous)
    }

    fun writeBytes(name: String, mime: String, bytes: ByteArray): Uri =
        write(name, mime) { output -> output.write(bytes) }

    /** Streams the source without loading it into memory; never deletes or changes the source. */
    fun writeFile(name: String, mime: String, file: File): Uri =
        write(name, mime) { output -> file.inputStream().use { it.copyTo(output) } }

    private fun write(name: String, mime: String, copy: (OutputStream) -> Unit): Uri = synchronized(lock) {
        val tree = selectedUri ?: throw DestinationException(
            Error.NO_SELECTION, "Choose a download folder before saving a file.",
        )
        var partial: Uri? = null
        try {
            require(mime.isNotBlank() && mime != Document.MIME_TYPE_DIR) { "A file MIME type is required." }
            val parent = checkedDirectory(tree).first
            val names = mutableSetOf<String>()
            val existingIds = mutableSetOf<String>()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val cursor = resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?: throw IOException("The provider could not list the download folder.")
            cursor.use {
                var count = 0
                while (it.moveToNext()) {
                    if (++count > MAX_CHILDREN) throw IOException("The download folder is too large to check names safely.")
                    names.add(it.getString(0) ?: throw IOException("The provider returned an unnamed document."))
                    existingIds.add(it.getString(1) ?: throw IOException("The provider returned a document without an ID."))
                }
                if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING, false)) {
                    throw IOException("The provider is still loading the download folder; try again.")
                }
                it.extras.getString(DocumentsContract.EXTRA_ERROR)?.let { error ->
                    throw IOException("The provider could not list the download folder: $error")
                }
            }
            val displayName = DownloadDestinationNames.unique(DownloadDestinationNames.sanitize(name), names)
            val created = DocumentsContract.createDocument(resolver, parent, mime, displayName)
                ?: throw IOException("The provider did not create the download file.")
            // Do not open or delete an existing file if a provider returns an old document URI.
            if (created.authority != tree.authority || DocumentsContract.getDocumentId(created) in existingIds || created == parent) {
                throw IOException("The provider did not return a new document in the selected folder.")
            }
            partial = created
            val output = resolver.openOutputStream(created, "w")
                ?: throw IOException("The provider could not open the new download file.")
            output.use { copy(it) }
            created
        } catch (failure: Exception) {
            val error = asDestinationException(failure, "Could not save '${DownloadDestinationNames.sanitize(name)}' in the selected folder.")
            partial?.let {
                try {
                    if (!DocumentsContract.deleteDocument(resolver, it)) throw IOException("The provider refused to delete the incomplete file.")
                } catch (cleanup: Exception) {
                    error.addSuppressed(IOException("Could not delete incomplete download: $it", cleanup))
                }
            }
            throw error
        }
    }

    private fun hasPersistentGrant(tree: Uri): Boolean = resolver.persistedUriPermissions.any {
        it.uri == tree && it.isReadPermission && it.isWritePermission
    }

    private fun checkedDirectory(tree: Uri): Pair<Uri, String> {
        if (!hasPersistentGrant(tree)) {
            throw DestinationException(Error.PERMISSION_DENIED, "Download folder access was lost. Select the folder again.")
        }
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cursor = resolver.query(parent, arrayOf(Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?: throw IOException("The selected download folder is unavailable.")
        return cursor.use {
            if (!it.moveToFirst()) throw IOException("The selected download folder no longer exists.")
            if (it.getString(0) != Document.MIME_TYPE_DIR || it.getInt(1) and Document.FLAG_DIR_SUPPORTS_CREATE == 0) {
                throw DestinationException(Error.NOT_WRITABLE, "The selected download folder does not allow new files.")
            }
            parent to (it.getString(2)?.takeIf(String::isNotBlank) ?: "Selected folder")
        }
    }

    private fun releaseQuietly(tree: Uri) {
        try {
            resolver.releasePersistableUriPermission(tree, permissionFlags)
        } catch (_: Exception) {
            // A removed provider/revoked grant must not undo a committed selection or clear.
        }
    }

    private fun asDestinationException(failure: Exception, message: String): DestinationException =
        when (failure) {
            is DestinationException -> failure
            is SecurityException -> DestinationException(Error.PERMISSION_DENIED, "$message Select the folder again to restore access.", failure)
            else -> DestinationException(Error.WRITE_FAILED, "$message ${failure.message ?: "Provider operation failed."}", failure)
        }

    private companion object {
        // Serializes queries/creation and selection changes across all helper instances in this process.
        val lock = Any()
        const val permissionFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        const val MAX_CHILDREN = 100_000
    }
}

/** Pure naming policy, kept here so the helper requires no additional production files. */
internal object DownloadDestinationNames {
    fun sanitize(name: String): String {
        val basename = name.replace('\\', '/').substringAfterLast('/')
        return basename.map { if (it.isISOControl() || it in ":*?\"<>|") '_' else it }
            .joinToString("").trim().trimEnd('.').takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "download"
    }

    fun unique(name: String, existing: Set<String>): String {
        val occupied = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        val dot = name.lastIndexOf('.').takeIf { it > 0 && it < name.lastIndex } ?: name.length
        val stem = name.substring(0, dot)
        val extension = name.substring(dot)
        for (number in 0 until 10_000) {
            val candidate = if (number == 0) name else "$stem ($number)$extension"
            if (candidate.lowercase(Locale.ROOT) !in occupied) return candidate
        }
        throw IOException("Too many files with the same download name; use another name or folder.")
    }
}
