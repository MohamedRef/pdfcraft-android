package io.github.artcraftandroid.pdfcraft

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The language choice in Settings (#1020). */
class AppLanguageTest {
    @Test
    fun theChoicesAreTheLanguagesTheAppShips() {
        // English is res/values; every other language is a values-xx folder with strings, so adding
        // a translation folder adds the language to Settings without a code change
        val folders = File("src/main/res").listFiles { f ->
            f.isDirectory && Regex("values-[a-z]{2,3}(-r[A-Z]{2})?").matches(f.name) &&
                f.listFiles { s -> s.name.startsWith("strings") }.orEmpty().isNotEmpty()
        }.orEmpty().map { it.name.removePrefix("values-").substringBefore("-r") }.distinct().sorted()
        assertEquals(listOf("en") + folders, AppLanguage.shipped)
    }

    @Test
    fun aLanguageTheAppDoesNotShipMeansThePhones() {
        assertEquals("ar", AppLanguage.normalize("ar"))
        assertEquals("ar", AppLanguage.normalize("ar-EG"))
        assertEquals("en", AppLanguage.normalize("en-US"))
        assertEquals(AppLanguage.PHONE, AppLanguage.normalize("zz"))
        assertEquals(AppLanguage.PHONE, AppLanguage.normalize(""))
        assertEquals(AppLanguage.PHONE, AppLanguage.normalize(null))
    }
}
