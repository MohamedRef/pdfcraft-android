package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentPropertiesTest {
    @Test fun onlyChangedEntriesAreWritten() {
        val before = mapOf("Title" to "Report", "Author" to null, "Subject" to "x", "Keywords" to "a", "Project" to "Old")
        val after = mapOf("Title" to "Report ", "Author" to "Mo", "Subject" to "", "Keywords" to "a", "Project" to "New", "Client" to "ACME")
        assertEquals(
            listOf(
                mapOf("key" to "Author", "value" to "Mo"),
                mapOf("key" to "Subject", "value" to ""),
                mapOf("key" to "Client", "value" to "ACME"),
                mapOf("key" to "Project", "value" to "New"),
            ),
            metadataChanges(before, after),
        )
        assertEquals(emptyList<Map<String, Any?>>(), metadataChanges(before, mapOf("Title" to "Report")))
    }

    @Test fun customNamesFollowTheEngineRules() {
        assertTrue(customKeyValid("ProjectCode"))
        assertTrue(customKeyValid("Kunde-Nr."))
        assertFalse(customKeyValid("Project code"))
        assertFalse(customKeyValid("a/b"))
        assertFalse(customKeyValid("a#b"))
        assertFalse(customKeyValid("Title"))
        assertFalse(customKeyValid(""))
        assertFalse(customKeyValid("x".repeat(128)))
    }

    @Test fun initialViewRepliesMapBack() {
        assertEquals(OpenLayout.TwoUpCover, OpenLayout.fromReply("TwoUpCoverPage"))
        assertEquals(OpenLayout.Default, OpenLayout.fromReply("Unknown"))
        assertEquals(OpenZoom.FitWidth, OpenZoom.fromReply("FitWidth"))
        assertNull(OpenZoom.fromReply("Percent(150.0)"))
        assertEquals(150.0, percentFromReply("Percent(150.0)")!!, 0.0)
        assertNull(percentFromReply("FitPage"))
        assertEquals(OpenPanel.Bookmarks, OpenPanel.fromReply("Bookmarks"))
    }

    // #912: a file whose Title, Author, Subject and Keywords are only in its XMP shows them in Edit properties
    @Test fun xmpValuesFillWhatTheInfoDictionaryLacks() {
        val xmp = """<x:xmpmeta><rdf:RDF><rdf:Description pdf:Keywords="exam, plan &amp; notes">
            <dc:title><rdf:Alt><rdf:li xml:lang="x-default">Turing &lt;deck&gt;</rdf:li></rdf:Alt></dc:title>
            <dc:creator><rdf:Seq><rdf:li>Mo Refaat</rdf:li><rdf:li>Other</rdf:li></rdf:Seq></dc:creator>
            <dc:description><rdf:Alt><rdf:li xml:lang="x-default">&#1605;&#x0631;</rdf:li></rdf:Alt></dc:description>
            </rdf:Description></rdf:RDF></x:xmpmeta>"""
        assertEquals("Turing <deck>", xmpInfoValue(xmp, "Title"))
        assertEquals("Mo Refaat", xmpInfoValue(xmp, "Author"))
        assertEquals("مر", xmpInfoValue(xmp, "Subject"))
        assertEquals("exam, plan & notes", xmpInfoValue(xmp, "Keywords"))
        assertNull(xmpInfoValue(xmp, "Creator"))
        assertNull(xmpInfoValue(null, "Title"))
        assertEquals("<pdf:Keywords>a b</pdf:Keywords>".let { xmpInfoValue(it, "Keywords") }, "a b")
        // the Info dictionary's own value wins; a blank one falls back
        assertEquals("Info title", infoValue("Info title", xmp, "Title"))
        assertEquals("Turing <deck>", infoValue("  ", xmp, "Title"))
        assertNull(infoValue(null, "<x:xmpmeta/>", "Title"))
    }
}
