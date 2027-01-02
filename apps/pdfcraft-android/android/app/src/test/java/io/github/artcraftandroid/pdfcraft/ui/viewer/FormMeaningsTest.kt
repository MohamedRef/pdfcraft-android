package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.core.WidgetInfo
import io.github.artcraftandroid.pdfcraft.ui.Detail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which saved detail each field of a form gets (#1423). */
class FormMeaningsTest {
    private val saved = mapOf(Detail.Name to "Sara Mahmoud Ali", Detail.Phone to "+20 100 555 0142", Detail.Email to "sara@example.com", Detail.Address to "12 Nile Street, Giza")
    private fun of(detail: Detail, part: NamePart = NamePart.Full) = FieldMeaning.Of(detail, part)

    private fun field(name: String, y: Float = 0f, value: String? = null, max: UInt? = null, x: Float = 100f, page: UInt = 0u, kind: String = "text", password: Boolean = false, readOnly: Boolean = false) = WidgetInfo(
        field = name, kind = kind, page = page, rect = listOf(x, y, x + 100f, y + 18f), export = null, on = false, value = value, values = emptyList(), options = emptyList(),
        readOnly = readOnly, multiline = false, password = password, maxLength = max, editable = false, multiSelect = false,
    )

    private fun plan(vararg fields: WidgetInfo, saved: Map<Detail, String> = this.saved, except: String? = null) =
        fillPlan(fields.toList(), fields.mapNotNull { w -> fieldMeaning(null, w.field, null)?.let { w.field to it } }.toMap(), saved, except)

    @Test fun commonLabels() {
        for (l in listOf("Name", "Name:", "NAME (print)", "1. Name", "ApplicantName", "الاسم", "الإسم", "Nombre", "Nom", "Name of applicant"))
            assertEquals(l, Detail.Name, (meaningOf(l) as? FieldMeaning.Of)?.detail)
        for (l in listOf("Phone", "Phone No.", "Telephone number", "Mobile", "Cell phone", "رقم الهاتف", "الموبايل", "تليفون", "رقم الجوال", "Teléfono", "Téléphone")) assertEquals(l, of(Detail.Phone), meaningOf(l))
        for (l in listOf("Email", "E-mail", "Email address", "البريد الإلكتروني", "الإيميل", "Correo electrónico", "عنوان البريد الإلكتروني")) assertEquals(l, of(Detail.Email), meaningOf(l))
        for (l in listOf("Address", "Home address", "العنوان", "عنوان السكن", "Dirección", "Address (street, city, state, zip)", "Address line 1", "Mailing address")) assertEquals(l, of(Detail.Address), meaningOf(l))
    }

    @Test fun partsOfAName() {
        for ((l, part) in listOf(
            "First name" to NamePart.First, "FirstName" to NamePart.First, "Given name" to NamePart.First, "الاسم الأول" to NamePart.First, "Prénom" to NamePart.First,
            "Last name" to NamePart.Last, "Surname" to NamePart.Last, "اسم العائلة" to NamePart.Last, "اللقب" to NamePart.Last, "Apellidos" to NamePart.Last,
            "Middle name" to NamePart.Middle, "Full name" to NamePart.Full, "الاسم الكامل" to NamePart.Full, "الاسم رباعي" to NamePart.Full, "First and last name" to NamePart.Full,
            "Nombre y apellidos" to NamePart.Full, "Name" to NamePart.Plain,
        )) assertEquals(l, of(Detail.Name, part), meaningOf(l))
    }

    @Test fun someoneElses() {
        for (l in listOf(
            "Father's name", "Mother’s maiden name", "Employer name", "Company", "Emergency contact phone", "Name and address of your bank", "User name", "Username", "Fax",
            "Phone 2", "Name2", "City", "اسم الأب", "اسم الأم", "هاتف العمل", "عنوان المشروع", "جهة العمل", "اسم المستخدم", "Spouse's phone", "Address: city", "Name and phone",
            "Name of a person to call in an emergency while you are away",
        )) assertEquals(l, if (l == "City") null else FieldMeaning.Other, meaningOf(l))
    }

    @Test fun otherWordsSayNothing() {
        for (l in listOf(null, "", "Text1", "undefined", "Date", "Amount", "I agree that you may call me on my phone", "التاريخ", "Comments")) assertNull("$l", meaningOf(l))
    }

    @Test fun theDescriptionThenThePrintedWordsThenTheName() {
        assertEquals(of(Detail.Phone), fieldMeaning("Phone", "Text1", null))
        assertEquals(of(Detail.Email), fieldMeaning("Enter your answer", "Text1", of(Detail.Email)))
        assertEquals(of(Detail.Phone), fieldMeaning(null, "form1[0].#subform[0].Phone[0]", null))
        assertEquals("the page says whose it is", FieldMeaning.Other, fieldMeaning(null, "Name", FieldMeaning.Other))
        assertEquals("so does the name", FieldMeaning.Other, fieldMeaning(null, "employer.phone", of(Detail.Phone)))
        assertEquals("what is printed is what the reader sees", of(Detail.Email), fieldMeaning(null, "Phone", of(Detail.Email)))
    }

    @Test fun wordsBesideAField() {
        assertEquals(of(Detail.Phone), besideMeaning("Phone:", "", "Email"))
        assertEquals("above, when nothing stands beside", of(Detail.Email), besideMeaning("", "", "Email"))
        assertEquals("Arabic leads from the right; on the left is the next field's", of(Detail.Name, NamePart.Plain), besideMeaning("الهاتف", "الاسم", ""))
        assertEquals("in both languages", of(Detail.Name, NamePart.Plain), besideMeaning("Name", "الاسم", ""))
    }

    @Test fun aLabelEndsAtTheNextField() {
        val name = field("a", x = 100f)
        val phone = field("b", x = 300f)
        val (left, right, _) = labelRects(phone, listOf(name, phone))
        assertEquals(200f, left[0]); assertEquals(301f, left[2])
        assertEquals(399f, right[0])
        assertEquals("up to the field to the right", 300f, labelRects(name, listOf(name, phone))[1][2])
    }

    @Test fun fillAllFillsTheReadersOwnFields() {
        assertEquals(
            mapOf("Name" to "Sara Mahmoud Ali", "Phone" to "+20 100 555 0142", "Email" to "sara@example.com", "Address" to "12 Nile Street, Giza"),
            plan(field("Name"), field("Phone", 20f), field("Email", 40f), field("Address", 60f), field("Date", 80f), field("Employer name", 100f)),
        )
    }

    @Test fun onlyTheFirstOfEachAndOnlyBlank() {
        assertEquals("the second name is another person's", mapOf("a.Name" to "Sara Mahmoud Ali"), plan(field("b.Name", 50f), field("a.Name", 10f)))
        assertEquals("nor once the first has one", emptyMap<String, String>(), plan(field("a.Name", 10f, value = "Omar"), field("b.Name", 50f)))
        assertEquals("nor while it is typed in", emptyMap<String, String>(), plan(field("a.Name", 10f), field("b.Name", 50f), except = "a.Name"))
        assertEquals(emptyMap<String, String>(), plan(field("Name", readOnly = true), field("Email", password = true), field("Phone", kind = "signature")))
        assertEquals("nothing saved", emptyMap<String, String>(), plan(field("Name"), saved = emptyMap()))
    }

    @Test fun anotherPersonsPartOfTheFormIsLeft() {
        assertEquals(
            "an emergency contact's name and phone", mapOf("Full name" to "Sara Mahmoud Ali", "Email" to "sara@example.com"),
            plan(field("Full name"), field("Email", 20f), field("b.Name", 40f), field("b.Phone", 60f)),
        )
        assertEquals(mapOf("Name" to "Sara Mahmoud Ali"), plan(field("Name"), field("First name", 20f), field("Email", 40f)))
    }

    @Test fun namesInParts() {
        assertEquals(mapOf("First name" to "Sara", "Last name" to "Mahmoud Ali"), plan(field("First name"), field("Last name", 20f)))
        assertEquals(mapOf("First name" to "Sara", "Middle name" to "Mahmoud", "Last name" to "Ali"), plan(field("First name"), field("Middle name", 20f), field("Last name", 40f)))
        assertEquals("Name beside Surname", mapOf("Name" to "Sara", "Surname" to "Mahmoud Ali"), plan(field("Name"), field("Surname", 20f)))
        assertEquals("عبد الرحمن", namePart("عبد الرحمن محمود علي", NamePart.First, false))
        assertEquals("the family's name", "علي", namePart("سارة محمود علي", NamePart.Last, false))
        assertNull("one word has no last name", namePart("Sara", NamePart.Last, false))
    }

    @Test fun nothingIsCutShort() {
        assertEquals("+201005550142", fitted(Detail.Phone, "+20 100 555 0142", 13))
        assertNull(fitted(Detail.Phone, "+20 100 555 0142", 5))
        assertNull(fitted(Detail.Name, "Sara Mahmoud Ali", 10))
        assertEquals(emptyMap<String, String>(), plan(field("Name", max = 5u)))
    }

    @Test fun offersForOneField() {
        val phone = field("Phone")
        val known = mapOf<String, FieldMeaning>("Phone" to of(Detail.Phone))
        assertEquals("what it asks for first", listOf("+20 100 555 0142", "Sara Mahmoud Ali", "sara@example.com", "12 Nile Street, Giza"), detailOffers(phone, "", known, saved))
        assertEquals("what goes on from the typed letters", listOf("Sara Mahmoud Ali", "sara@example.com"), detailOffers(phone, "sa", known, saved))
        assertEquals(emptyList<String>(), detailOffers(phone, "x", known, saved))
        assertEquals(emptyList<String>(), detailOffers(field("p", password = true), "", known, saved))
    }
}
