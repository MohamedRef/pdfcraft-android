package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Drafts and PDFs kept under the names older versions used are found under the current ones. */
@RunWith(RobolectricTestRunner::class)
class StoredNamesTest {
    @Test
    fun aPdfSavedBeforeTheRenameStillNamesItsDraft() {
        assertEquals("draft-42", ScanArchive.link(42))
        assertEquals(42L, ScanArchive.linkedDraft(" draft-42 "))
        assertEquals(42L, ScanArchive.linkedDraft(StoredNames.OLD_LINK_PREFIX + "42"))
        assertTrue(Regex(ScanArchive.LINK_PATTERN).matches(StoredNames.OLD_LINK_PREFIX + "42"))
        assertTrue(Regex(ScanArchive.LINK_PATTERN).matches(ScanArchive.link(7)))
        assertEquals(0L, ScanArchive.linkedDraft("draft-"))
        assertEquals(0L, ScanArchive.linkedDraft("draft-0"))
        assertEquals(0L, ScanArchive.linkedDraft("scan-1731571200000-4242"))
    }

    @Test
    fun theOldDatabaseAndItsHighestIdMoveOnce() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val old = context.getDatabasePath(StoredNames.OLD_DATABASE)
        old.parentFile!!.mkdirs()
        old.writeText("drafts")
        java.io.File(old.path + "-wal").writeText("recent")
        context.getSharedPreferences(StoredNames.OLD_IDS, Context.MODE_PRIVATE).edit().putLong(Store.LAST_DOC_ID, 9).commit()

        assertEquals(StoredNames.DATABASE, StoredNames.moveOld(context))
        val now = context.getDatabasePath(StoredNames.DATABASE)
        assertEquals("drafts", now.readText())
        assertEquals("recent", java.io.File(now.path + "-wal").readText())
        assertFalse(old.exists())
        assertEquals(9L, context.getSharedPreferences(StoredNames.IDS, Context.MODE_PRIVATE).getLong(Store.LAST_DOC_ID, 0))
        assertTrue(context.getSharedPreferences(StoredNames.OLD_IDS, Context.MODE_PRIVATE).all.isEmpty())
        // a second start finds nothing to move and keeps what was moved
        assertEquals(StoredNames.DATABASE, StoredNames.moveOld(context))
        assertEquals("drafts", now.readText())
    }

    @Test
    fun aPagesLookChoicesMoveToTheirNewColumn() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val file = context.getDatabasePath(StoredNames.DATABASE)
        file.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE pages(id INTEGER PRIMARY KEY, ${StoredNames.OLD_LOOK_COLUMN} INTEGER NOT NULL DEFAULT 7)")
            db.execSQL("INSERT INTO pages(id, ${StoredNames.OLD_LOOK_COLUMN}) VALUES (1, 3), (2, 7)")
            db.version = 9
        }
        Store(context).use { store ->
            store.readableDatabase.rawQuery("SELECT look_options FROM pages ORDER BY id", null).use { rows ->
                val values = generateSequence { if (rows.moveToNext()) rows.getInt(0) else null }.toList()
                assertEquals(listOf(3, 7), values)
            }
            assertEquals(10, store.readableDatabase.version)
        }
    }
}
