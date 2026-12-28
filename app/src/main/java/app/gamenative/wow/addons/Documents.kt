package app.gamenative.wow.addons

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The folder picker's view of another app's files. Every failure is an [IOException]. */
interface Documents {
    data class Doc(val id: String, val name: String, val isDir: Boolean)

    fun get(id: String): Doc
    fun children(id: String): List<Doc>
    fun create(parentId: String, name: String, dir: Boolean): String

    /** Returns the document's id after the rename, which may differ. */
    fun rename(id: String, name: String): String

    /** Deletes the document, with everything in it when it's a folder. The app that owns the files does the work. */
    fun delete(id: String)
    fun read(id: String): InputStream
    fun write(id: String): OutputStream
}

/** The folder the player picked, [tree], with the access Android granted for it. */
class DocumentTree(private val resolver: ContentResolver, private val tree: Uri) : Documents {
    val rootId: String = DocumentsContract.getTreeDocumentId(tree)

    override fun get(id: String): Documents.Doc = query(uri(id)).firstOrNull() ?: throw IOException("$id not found")

    override fun children(id: String) = query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id))

    override fun create(parentId: String, name: String, dir: Boolean): String = io("create $name") {
        DocumentsContract.createDocument(resolver, uri(parentId), if (dir) Document.MIME_TYPE_DIR else "application/octet-stream", name)
            ?.let(DocumentsContract::getDocumentId)
    }

    override fun rename(id: String, name: String): String = io("rename to $name") {
        DocumentsContract.renameDocument(resolver, uri(id), name)?.let(DocumentsContract::getDocumentId)
    }

    override fun delete(id: String) {
        io("delete $id") { DocumentsContract.deleteDocument(resolver, uri(id)).takeIf { it } }
    }

    override fun read(id: String): InputStream = io("read $id") { resolver.openInputStream(uri(id)) }

    override fun write(id: String): OutputStream = io("write $id") { resolver.openOutputStream(uri(id), "w") }

    private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun query(uri: Uri): List<Documents.Doc> = io("open ${DocumentsContract.getDocumentId(uri)}") {
        resolver.query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) add(Documents.Doc(c.getString(0), c.getString(1).orEmpty(), c.getString(2) == Document.MIME_TYPE_DIR))
            }
        }
    }

    /** The other app's provider answers a failure with null or almost any exception; a revoked grant is a SecurityException. */
    private fun <T : Any> io(what: String, block: () -> T?): T = try {
        block() ?: throw IOException("couldn't $what")
    } catch (e: RuntimeException) {
        throw IOException("couldn't $what: ${e.message}", e)
    }
}
