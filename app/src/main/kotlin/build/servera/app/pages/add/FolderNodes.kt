package build.servera.app.pages.add

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import build.servera.core.folder.FolderNode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** What the phone's chooser offers as an archive of a folder, or a page: not every app knows the kinds of its files. */
val archives = arrayOf("application/zip", "application/x-zip-compressed", "application/gzip", "application/x-gzip", "application/x-compressed-tar", "application/x-tgz", "application/octet-stream", "text/html")

/** A document of a chosen tree. Its kind, size and time are read with the folder it is in, so that a large one asks once for each folder. */
private class TreeNode(
    private val context: Context, private val tree: Uri, private val id: String, override val name: String, override val isFolder: Boolean, private val told: Long?, override val modified: Long,
) : FolderNode {
    private val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    override val size: Long by lazy { told ?: context.measured(uri) }

    override fun inside(): List<FolderNode> = asked {
        context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)?.use { rows -> buildList { while (rows.moveToNext()) add(node(context, tree, rows)) } }
    }
    override fun open(): InputStream = asked { context.contentResolver.openInputStream(uri) }

    companion object {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        fun node(context: Context, tree: Uri, row: Cursor) = TreeNode(
            context, tree, row.getString(0), row.getString(1).orEmpty(), row.getString(2) == Document.MIME_TYPE_DIR, if (row.isNull(3)) null else row.getLong(3), if (row.isNull(4)) 0 else row.getLong(4) / 1000,
        )
    }
}

/** A file that was chosen by itself. */
private class FileNode(private val context: Context, private val uri: Uri, override val name: String, private val told: Long?) : FolderNode {
    override val isFolder get() = false
    override val modified get() = System.currentTimeMillis() / 1000
    override val size: Long by lazy { told ?: context.measured(uri) }
    override fun inside(): List<FolderNode> = emptyList()
    override fun open(): InputStream = asked { context.contentResolver.openInputStream(uri) }
}

/** What another app answers with is not this app's to trust: whatever goes wrong there means that it cannot be read. */
private fun <T : Any> asked(question: () -> T?): T = try { question() } catch (e: IOException) { throw e } catch (e: RuntimeException) { throw IOException(e) } ?: throw IOException("No answer")

/** The size of what does not say it: it is read once for that. */
private fun Context.measured(uri: Uri): Long = asked {
    contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }?.takeIf { it >= 0 } ?: contentResolver.openInputStream(uri)?.use { from ->
        val piece = ByteArray(1 shl 16)
        var all = 0L
        while (true) { val n = from.read(piece); if (n < 0) break; all += n }
        all
    }
}

/** What was chosen, read where it lies. */
fun Context.folderNode(uri: Uri, tree: Boolean): FolderNode = asked {
    if (tree) contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)), TreeNode.columns, null, null, null)?.use { if (it.moveToFirst()) TreeNode.node(this, uri, it) else null }
    else contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) FileNode(this, uri, it.getString(0).orEmpty(), if (it.isNull(1)) null else it.getLong(1)) else null
    }
}

/** The text of a small file; null when it is none, or larger than the 256 KiB a Compose file may have. */
fun Context.smallText(uri: Uri): String? = try {
    asked { contentResolver.openInputStream(uri) }.use { from ->
        val out = ByteArrayOutputStream()
        val piece = ByteArray(1 shl 13)
        while (out.size() <= SMALL) { val n = from.read(piece); if (n < 0) break; out.write(piece, 0, n) }
        if (out.size() > SMALL) null else out.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }
} catch (_: IOException) { null }
private const val SMALL = 256 * 1024
