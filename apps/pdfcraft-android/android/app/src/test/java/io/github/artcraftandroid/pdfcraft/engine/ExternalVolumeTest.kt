package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalVolumeTest {
    @Test fun cardsAndDrivesAreExternal() {
        // as document ids and as MediaStore write them
        for (v in listOf("1A2B-3C4D", "1a2b-3c4d", "01D5C2F4A8B0E3F0")) assertTrue(v, isExternalVolume(v))
    }

    @Test fun thePhonesOwnStorageIsNot() {
        for (v in listOf("primary", "external_primary", "external", "home", "", null)) assertFalse("$v", isExternalVolume(v))
    }
}
