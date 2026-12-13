package io.github.artcraftandroid.pdfcraft.engine

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboCursor

/** Exercise both scan paths with the backup preference enabled and no all-files grant. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BackupVisibilityTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun backup(authority: String, id: String) {
        val tree = DocumentsContract.buildTreeDocumentUri(authority, id)
        app.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("backupTree", tree.toString()).apply()
    }

    @Test
    fun aDifferentProviderCanListAFileWithTheBackupId() {
        backup("backup.documents", "7")
        val tree = DocumentsContract.buildTreeDocumentUri("other.documents", "root")
        app.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, "root")
        shadowOf(app.contentResolver).setCursor(children, RoboCursor().apply {
            setResults(arrayOf(arrayOf<Any>("7", "paper.pdf", "application/pdf", 100L, 20L)))
        })

        assertEquals(listOf("paper.pdf"), LocalFiles.scan(app).map { it.name })
    }

    @Test
    fun onlyTheConfiguredVolumeHidesItsArchive() {
        // Robolectric routes media queries to its SQLite-backed provider before setCursor.
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        fun insert(name: String, volume: String) {
            val values = ContentValues().apply {
                put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
                put(MediaStore.Files.FileColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/Archive/page/")
                put(MediaStore.Files.FileColumns.VOLUME_NAME, volume)
            }
            checkNotNull(app.contentResolver.insert(collection, values))
        }
        insert("backup.pdf", MediaStore.VOLUME_EXTERNAL_PRIMARY)
        insert("card.pdf", "1a2b-3c4d")
        assertEquals(listOf("backup.pdf", "card.pdf"), LocalFiles.scan(app).map { it.name }.sorted())

        backup("com.android.externalstorage.documents", "primary:Documents/Archive")
        assertEquals(listOf("card.pdf"), LocalFiles.scan(app).map { it.name })
        backup("com.android.externalstorage.documents", "1A2B-3C4D:Documents/Archive")
        assertEquals(listOf("backup.pdf"), LocalFiles.scan(app).map { it.name })
    }
}
