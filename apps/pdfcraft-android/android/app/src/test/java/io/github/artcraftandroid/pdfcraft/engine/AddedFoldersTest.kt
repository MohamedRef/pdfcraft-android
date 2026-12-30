package io.github.artcraftandroid.pdfcraft.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A folder used for backups or scan sync keeps its access when the user added it to On this device too (#1324). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AddedFoldersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ABooks")
    private val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    private fun grant() = context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    @Test fun aFolderTheUserAddedIsRemembered() {
        LocalFiles.addFolder(context, tree)
        assertTrue(LocalFiles.isAdded(context, tree))
        LocalFiles.removeFolder(context, tree)
        assertFalse(LocalFiles.isAdded(context, tree))
    }

    @Test fun aFolderListedBeforeItIsPickedForBackupsIsTheUsers() {
        grant()
        LocalFiles.keepIfListed(context, tree)
        assertTrue(LocalFiles.isAdded(context, tree))
    }

    @Test fun aFolderOnlyBackupsOrScansUseIsNot() {
        LocalFiles.keepIfListed(context, tree)
        assertFalse(LocalFiles.isAdded(context, tree))
        grant()
        prefs.edit().putString("scanSyncTree", tree.toString()).commit()
        LocalFiles.keepIfListed(context, tree)
        assertFalse(LocalFiles.isAdded(context, tree))
        prefs.edit().remove("scanSyncTree").putString("backupTree", tree.toString()).commit()
        LocalFiles.keepIfListed(context, tree)
        assertFalse(LocalFiles.isAdded(context, tree))
    }
}
