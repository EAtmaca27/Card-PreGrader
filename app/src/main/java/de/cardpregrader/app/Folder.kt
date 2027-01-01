package de.cardpregrader.app

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File

class Entry(val name: String, val uri: Uri, val modified: Long, val isFolder: Boolean)

/** Ordner im App-Speicher oder in einem vom Nutzer freigegebenen Verzeichnis. */
interface Folder {
    val label: String
    fun list(): List<Entry>
    fun createFile(name: String, mime: String): Uri

    /** Unterordner, wird bei Bedarf angelegt. */
    fun child(name: String): Folder
    fun delete(e: Entry)
}

class FileFolder(private val dir: File, override val label: String) : Folder {
    init {
        check(dir.isDirectory || dir.mkdirs()) { "Ordner nicht beschreibbar" }
    }

    override fun list() = dir.listFiles().orEmpty().map { Entry(it.name, Uri.fromFile(it), it.lastModified(), it.isDirectory) }

    override fun createFile(name: String, mime: String): Uri {
        val f = File(dir, name)
        check(f.createNewFile()) { "$name gibt es schon" }
        return Uri.fromFile(f)
    }

    override fun child(name: String) = FileFolder(File(dir, name), "$label/$name")

    override fun delete(e: Entry) = check(File(dir, e.name).delete()) { "${e.name} nicht gelöscht" }
}

class TreeFolder private constructor(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val id: String,
) : Folder {
    constructor(resolver: ContentResolver, tree: Uri) : this(resolver, tree, DocumentsContract.getTreeDocumentId(tree))

    override val label get() = id.substringAfter(':').ifEmpty { "Gerätespeicher" }

    override fun list(): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_MIME_TYPE)
        val c = resolver.query(uri, cols, null, null, null) ?: error("Ordner nicht lesbar")
        return c.use {
            buildList {
                while (it.moveToNext()) {
                    add(Entry(it.getString(1), DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)), it.getLong(2), it.getString(3) == Document.MIME_TYPE_DIR))
                }
            }
        }
    }

    override fun createFile(name: String, mime: String): Uri =
        DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id), mime, name)
            ?: error("$name nicht angelegt")

    override fun child(name: String): Folder {
        val uri = list().firstOrNull { it.isFolder && it.name.equals(name, ignoreCase = true) }?.uri
            ?: createFile(name, Document.MIME_TYPE_DIR)
        return TreeFolder(resolver, tree, DocumentsContract.getDocumentId(uri))
    }

    override fun delete(e: Entry) = check(DocumentsContract.deleteDocument(resolver, e.uri)) { "${e.name} nicht gelöscht" }
}
