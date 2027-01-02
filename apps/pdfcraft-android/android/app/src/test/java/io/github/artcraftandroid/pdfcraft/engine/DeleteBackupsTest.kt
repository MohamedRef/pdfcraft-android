package io.github.artcraftandroid.pdfcraft.engine

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A picked folder as a storage app serves it: a document's id is its path. Deleting a folder takes all in it. */
class TreeProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): MatrixCursor? {
        val id = DocumentsContract.getDocumentId(uri)
        if (id == unlisted) return null
        val cursor = MatrixCursor(projection!!)
        if (id == loading) cursor.extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
        for (f in File(id).listFiles().orEmpty()) cursor.addRow(projection.map {
            when (it) {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID -> f.path
                DocumentsContract.Document.COLUMN_DISPLAY_NAME -> f.name
                DocumentsContract.Document.COLUMN_MIME_TYPE -> if (f.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"
                else -> f.length()
            }
        })
        return cursor
    }
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        check(method == "android:deleteDocument")
        @Suppress("DEPRECATION") val uri = extras!!.getParcelable<Uri>("uri")!!
        File(DocumentsContract.getDocumentId(uri)).deleteRecursively()
        return Bundle()
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object { var unlisted: String? = null; var loading: String? = null }
}

/** Delete all backups takes the app's own copies and nothing else the user keeps in that folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeleteBackupsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val root = File(context.cacheDir, "tree")
    private val backups = BackupFolder(context.contentResolver, DocumentsContract.buildTreeDocumentUri("tree.test", root.path))

    private fun file(path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("x") }
    private fun left() = root.walk().filter { it.isFile }.map { it.relativeTo(root).path }.toSortedSet().toList()

    @Before fun setUp() {
        root.deleteRecursively()
        TreeProvider.unlisted = null
        TreeProvider.loading = null
        Robolectric.buildContentProvider(TreeProvider::class.java).create("tree.test")
        file("Notes/Notes 2026-11-11 17.40.12.pdf")
        file("Notes/Notes 2026-11-11 17.40.12.xfdf")
        file("Book (2)/Book (2) 2026-11-12 08.00.00.pdf")
        file("PdfCraft app data/app-data.json")
    }

    @Test fun onlyBackupsGo() {
        file("mine.pdf")
        file("Notes 2026-11-11 17.40.12.pdf")
        file("Photos/trip.jpg")
        file("Book (2)/my own.pdf")
        file("Book (2)/Other 2026-11-12 08.00.00.pdf")
        File(root, "Empty").mkdirs()
        assertEquals(4 to 0, backups.deleteBackups())
        assertEquals(listOf("Book (2)/Other 2026-11-12 08.00.00.pdf", "Book (2)/my own.pdf", "Notes 2026-11-11 17.40.12.pdf", "Photos/trip.jpg", "mine.pdf"), left())
        // a folder left empty goes; one that was the user's stays
        assertEquals(setOf("Book (2)", "Photos", "Empty"), root.listFiles()!!.filter { it.isDirectory }.map { it.name }.toSet())
    }

    @Test fun aFolderThatCannotBeListedIsLeftAlone() {
        val before = left()
        TreeProvider.unlisted = root.path
        assertThrows(IllegalStateException::class.java) { backups.deleteBackups() }
        assertEquals(before, left())
        TreeProvider.unlisted = null
        TreeProvider.loading = File(root, "Notes").path
        assertEquals(2 to 1, backups.deleteBackups())
        assertEquals(listOf("Notes/Notes 2026-11-11 17.40.12.pdf", "Notes/Notes 2026-11-11 17.40.12.xfdf"), left())
    }
}
