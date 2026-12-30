package dev.czcompanion.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.czcompanion.ssh.LocalDir
import dev.czcompanion.ssh.LocalFile
import dev.czcompanion.ssh.LocalNode
import java.io.OutputStream

/** Reads a folder the user picked, so it can be uploaded. */
fun readTree(context: Context, tree: Uri): LocalDir {
    var count = 0
    fun walk(id: String, name: String, depth: Int): LocalDir {
        check(depth < 20) { "Folders are nested too deeply" }
        val children = mutableListOf<LocalNode>()
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)?.use {
            while (it.moveToNext()) {
                check(++count <= 5000) { "That folder has more than 5000 items" }
                val child = it.getString(0)
                val childName = it.getString(1)
                children += if (it.getString(2) == Document.MIME_TYPE_DIR) walk(child, childName, depth + 1)
                else LocalFile(childName, it.getLong(3)) {
                    context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, child))
                        ?: error("Can't read $childName")
                }
            }
        }
        return LocalDir(name, children)
    }
    val root = DocumentsContract.getTreeDocumentId(tree)
    val name = context.contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, root), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: error("Can't read that folder")
    return walk(root, name, 0)
}

/** Makes a new folder [name] inside the picked one and returns a writer for paths inside it. */
fun treeWriter(context: Context, tree: Uri, name: String): (String) -> OutputStream {
    val resolver = context.contentResolver
    val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    fun create(parent: Uri, mime: String, child: String) =
        DocumentsContract.createDocument(resolver, parent, mime, child) ?: error("Can't create $child")
    val folders = mutableMapOf("" to create(root, Document.MIME_TYPE_DIR, name))
    fun folder(path: String): Uri = folders[path] ?: create(folder(path.substringBeforeLast('/', "")), Document.MIME_TYPE_DIR, path.substringAfterLast('/'))
        .also { folders[path] = it }
    return { path ->
        val file = create(folder(path.substringBeforeLast('/', "")), "application/octet-stream", path.substringAfterLast('/'))
        resolver.openOutputStream(file, "wt") ?: error("Can't write $path")
    }
}
