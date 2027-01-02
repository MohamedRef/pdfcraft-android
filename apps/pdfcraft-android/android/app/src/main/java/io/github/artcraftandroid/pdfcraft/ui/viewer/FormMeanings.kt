package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.core.WidgetInfo
import io.github.artcraftandroid.pdfcraft.engine.ArabicForms
import io.github.artcraftandroid.pdfcraft.ui.Detail
import io.github.artcraftandroid.pdfcraft.ui.shortPhone
import java.text.Normalizer

/** Which part of a name a field asks for; [Plain] says only "Name". */
internal enum class NamePart { Plain, Full, First, Middle, Last }

/** What a form field asks for, as far as its words tell (#1423). */
internal sealed interface FieldMeaning {
    /** One of the reader's own details. */
    data class Of(val detail: Detail, val part: NamePart = NamePart.Full) : FieldMeaning

    /** Something else, or somebody else's: an employer's name, a second phone number. */
    data object Other : FieldMeaning
}

private val STEPS = Regex("(?<=\\p{Ll})(?=\\p{Lu})|(?<=\\p{L})(?=\\p{Nd})|(?<=\\p{Nd})(?=\\p{L})")
private val MARKS = Regex("\\p{M}+")
private val BETWEEN = Regex("[^\\p{L}\\p{Nd}]+")

/** [text] in small letters without accents, and its Arabic without hamzas, ta marbuta or alif maqsura, which are often left out. */
private fun plainLetters(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase(java.util.Locale.ROOT).replace('ة', 'ه').replace('ى', 'ي')

private fun words(s: String) = plainLetters(s).split(' ').toSet()

// Whole words in English, Arabic (without its "the"), Spanish, French and German.
private val EMAIL = words("email emails emailaddress courriel correo ايميل بريد")
private val PHONE = words("phone phoneno phonenumber telephone tel mobile mobileno cell cellphone cellular whatsapp telefono tlf movil celular telefon telefonnummer handy portable هاتف هاتفك تليفون تلفون موبايل محمول جوال واتساب")
private val ADDRESS = words("address homeaddress streetaddress direccion domicilio adresse anschrift عنوان عنوانك اقامه")
private val NAME = words("name names fullname firstname lastname middlename surname forename fname lname nombre nombres apellido apellidos nom prenom vorname nachname اسم اسمك لقب")
private val FIRST = words("first given forename firstname fname prenom vorname اول")
private val MIDDLE = words("middle middlename اوسط")
private val LAST = words("last family surname lastname lname apellido apellidos nachname famille عائله لقب")
private val FULL = words("full complete fullname completo complet كامل رباعي ثلاثي")

/** Words that say the field is about somebody or something else. */
private val OTHERS = words(
    "company employer employers business organization organisation school university college bank branch office work " +
        "father fathers mother mothers maiden spouse spouses husband husbands wife wifes child childs children parent parents guardian guardians " +
        "emergency kin relative reference referee witness doctor physician dentist beneficiary nominee dependent landlord tenant seller buyer vendor " +
        "supervisor manager agent attorney username login file document project product course department event pet fax ext extension ip website url signature " +
        "empresa empleador padre madre conyuge esposo esposa hijo hija banco escuela universidad testigo emergencia usuario firma " +
        "employeur entreprise societe pere mere banque ecole urgence temoin arbeitgeber firma vater mutter schule notfall unterschrift " +
        "اب ام والد والده زوج زوجه ابن ابنه ولي وصي شركه جهه عمل موسسه مدرسه جامعه كليه بنك مصرف فرع طوارئ شاهد طبيب مستخدم ملف مستند مشروع منتج " +
        "كتاب بحث رساله موضوع ماده توقيع فاكس موقع كفيل ضامن مستفيد وكيل بايع مشتري",
)

/** Parts of an address asked for on their own. */
private val ADDRESS_PARTS = words("city town state province country county zip zipcode postcode postal code apt apartment unit suite ciudad pais provincia ville pays stadt land plz مدينه محافظه دوله بلد رمز بريدي شقه")

/** The words of a field's name or label, made alike: "ApplicantName_2" is applicant, name, 2. */
internal fun labelWords(label: String): List<String> {
    val letters = ArabicForms.toLetters(label).replace("'s", "s").replace("’s", "s").replace("\u0640", "")
    return plainLetters(letters.replace(STEPS, " ")).split(BETWEEN).filter { it.isNotEmpty() }
        .map { if (it.length > 3 && it.startsWith("ال")) it.drop(2) else it }
}

/**
 * What a field called [label] asks for; null when its words don't say. Only a short label names a
 * detail: a sentence that mentions a phone is not a phone number's field. Whoever else it names
 * counts at any length.
 */
internal fun meaningOf(label: String?): FieldMeaning? {
    if (label.isNullOrBlank()) return null
    val w = labelWords(label)
    if (w.any { it in OTHERS }) return FieldMeaning.Other
    if (w.zipWithNext().any { it == "user" to "name" || it == "mothers" to "name" }) return FieldMeaning.Other
    if (w.size > MAX_LABEL_WORDS) return null
    val email = w.any { it in EMAIL } || w.zipWithNext().any { it == "e" to "mail" }
    val phone = w.any { it in PHONE }
    val name = w.any { it in NAME }
    val address = w.any { it in ADDRESS } && !email
    val kinds = listOf(email, phone, name, address).count { it }
    if (kinds == 0) return null
    // "Name and address" is neither alone, and "Phone 2" is for a second one
    if (kinds > 1) return FieldMeaning.Other
    val at = w.indexOfFirst { it in EMAIL || it == "mail" || it in PHONE || it in NAME || it in ADDRESS }
    if (w.drop(at + 1).any { n -> n.length <= 2 && n.toIntOrNull()?.let { it >= 2 } == true }) return FieldMeaning.Other
    if (address) {
        // "Address (street, city, postcode)" is all of it; "Address: city" is not
        val parts = w.count { it in ADDRESS_PARTS }
        return if (parts == 0 || parts > 2) FieldMeaning.Of(Detail.Address) else FieldMeaning.Other
    }
    if (email) return FieldMeaning.Of(Detail.Email)
    if (phone) return FieldMeaning.Of(Detail.Phone)
    val first = w.any { it in FIRST } || "nombre" in w || "nombres" in w
    val last = w.any { it in LAST }
    return FieldMeaning.Of(
        Detail.Name,
        when {
            w.any { it in FULL } || (first && last) -> NamePart.Full
            last -> NamePart.Last
            w.any { it in MIDDLE } -> NamePart.Middle
            w.any { it in FIRST } -> NamePart.First
            else -> NamePart.Plain
        },
    )
}

private const val MAX_LABEL_WORDS = 7

/** Field name [name] as words to read: an XFA form's `form1[0].#subform[0].Name[0]` loses its counts. */
internal fun plainFieldName(name: String): String = name.replace(Regex("\\[\\d+]"), "")

/**
 * What a field asks for, from what it is called and what is printed by it. The form's own
 * description ([tooltip]) decides; else the words printed beside it, which are what the reader goes
 * by, then its name. Either of those two saying it is somebody else's is enough.
 */
internal fun fieldMeaning(tooltip: String?, name: String, beside: FieldMeaning?): FieldMeaning? {
    meaningOf(tooltip)?.let { return it }
    val path = plainFieldName(name)
    // who it is about may be said anywhere in the name ("employer.phone"), what it is at its end
    val own = if (meaningOf(path) == FieldMeaning.Other && labelWords(path).any { it in OTHERS }) FieldMeaning.Other else meaningOf(path.substringAfterLast('.'))
    if (own == FieldMeaning.Other || beside == FieldMeaning.Other) return FieldMeaning.Other
    return beside ?: own
}

/** Where the label of field [w] is looked for, in points: to its left, to its right and above it, up to the next field. */
internal fun labelRects(w: WidgetInfo, all: List<WidgetInfo>): List<List<Float>> {
    val (x0, y0, x1, y1) = w.rect
    // a tall box has its label by its first line
    val bottom = minOf(y1, y0 + 24f)
    val row = all.filter { it !== w && it.page == w.page && it.rect.size == 4 && it.rect[1] < bottom && it.rect[3] > y0 }
    val left = row.filter { it.rect[2] <= x0 + 1f }.maxOfOrNull { it.rect[2] } ?: 0f
    val right = row.filter { it.rect[0] >= x1 - 1f }.minOfOrNull { it.rect[0] } ?: Float.MAX_VALUE
    return listOf(
        listOf(maxOf(left, x0 - LABEL_REACH), y0 - 2f, x0 + 1f, bottom + 2f),
        listOf(x1 - 1f, y0 - 2f, minOf(right, x1 + LABEL_REACH), bottom + 2f),
        listOf(x0 - 2f, y0 - 16f, x1 + 2f, y0),
    )
}

private const val LABEL_REACH = 240f

/** What the words printed to the [left], to the [right] and [above] a field say. Words lead to the field: Arabic stands right of it, others left. */
internal fun besideMeaning(left: String, right: String, above: String): FieldMeaning? =
    (if (hasArabic(left)) null else meaningOf(left)) ?: (if (hasArabic(right)) meaningOf(right) else null) ?: meaningOf(above)

// ---- What goes in -----------------------------------------------------------------------------

/** First names of two words. */
private val JOINED = setOf("عبد", "أبو", "ابو", "abd", "abdel", "abdul", "abu")

/** The words of [full] that [part] asks for, or null when it has none; a [middle] field takes what is between the first and the last. */
internal fun namePart(full: String, part: NamePart, middle: Boolean): String? {
    val w = full.trim().split(Regex("\\s+"))
    if (part == NamePart.Plain || part == NamePart.Full) return full.trim().ifEmpty { null }
    val first = if (w.size > 2 && w[0].lowercase() in JOINED) 2 else 1
    val rest = w.drop(first)
    // an Arabic name ends in the family's; before it come the father's and the grandfather's
    val last = if (rest.size > 1 && (middle || hasArabic(full))) (if (rest.size > 2 && rest[rest.size - 2].lowercase() in JOINED) 2 else 1) else rest.size
    return when (part) {
        NamePart.First -> w.take(first)
        NamePart.Middle -> rest.dropLast(last)
        else -> rest.takeLast(last)
    }.joinToString(" ").ifEmpty { null }
}

/** [value] if it fits in [max] characters, a phone number without its spaces if only that does; never cut short. */
internal fun fitted(detail: Detail, value: String, max: Int?): String? = when {
    max == null || value.length <= max -> value
    detail == Detail.Phone -> shortPhone(value).takeIf { it.length <= max }
    else -> null
}

/** What [meaning] puts in a field that takes [max] characters, from the details [saved]. [all]: what the form's other fields ask for. */
internal fun detailFor(meaning: FieldMeaning?, saved: Map<Detail, String>, all: Collection<FieldMeaning>, max: Int?): String? {
    val of = meaning as? FieldMeaning.Of ?: return null
    val value = saved[of.detail] ?: return null
    if (of.detail != Detail.Name) return fitted(of.detail, value, max)
    return namePart(value, partAmong(of.part, all), FieldMeaning.Of(Detail.Name, NamePart.Middle) in all)?.let { fitted(Detail.Name, it, max) }
}

/** What a name field that asks for [part] wants in a form asking for [all]: "Name" is the full name, but beside a "Surname" the first. */
private fun partAmong(part: NamePart, all: Collection<FieldMeaning>): NamePart {
    fun asks(part: NamePart) = FieldMeaning.Of(Detail.Name, part) in all
    return if (part != NamePart.Plain) part else if (asks(NamePart.Last) && !asks(NamePart.First)) NamePart.First else NamePart.Full
}

/** Whether saved details go in field [w]: one to type words in, that the form lets be filled in. */
internal fun takesDetails(w: WidgetInfo): Boolean = w.kind == "text" && !w.readOnly && !w.password && w.rect.size == 4

/**
 * What "Fill all" puts in, by field. Each detail goes in the first field that asks for it, and only
 * while that one is blank. From a second name on, a form is about another person (an emergency
 * contact, a next guest), whose phone isn't the reader's. [except] is a field being typed in.
 */
internal fun fillPlan(widgets: List<WidgetInfo>, meanings: Map<String, FieldMeaning>, saved: Map<Detail, String>, except: String? = null): Map<String, String> {
    val all = meanings.values
    val seen = HashSet<FieldMeaning.Of>()
    val plan = LinkedHashMap<String, String>()
    for (w in widgets.filter(::takesDetails).distinctBy { it.field }.sortedWith(compareBy({ it.page }, { it.rect[1] }))) {
        val of = meanings[w.field] as? FieldMeaning.Of ?: continue
        val asked = if (of.detail == Detail.Name) of.copy(part = partAmong(of.part, all)) else of
        // a full name after its parts, or parts after the full one, is a second name too
        val again = asked in seen || of.detail == Detail.Name && seen.any { it.detail == Detail.Name && (it.part == NamePart.Full) != (asked.part == NamePart.Full) }
        if (again && of.detail == Detail.Name) break
        if (again) continue
        seen += asked
        if (w.value.isNullOrBlank() && w.field != except) detailFor(of, saved, all, w.maxLength?.toInt())?.let { plan[w.field] = it }
    }
    return plan
}

/**
 * The details to offer for field [w] with [typed] in it: what it asks for first, then the others,
 * for a field whose words don't say. Once something is typed, those that go on from it.
 */
internal fun detailOffers(w: WidgetInfo, typed: String, meanings: Map<String, FieldMeaning>, saved: Map<Detail, String>): List<String> {
    if (!takesDetails(w)) return emptyList()
    val max = w.maxLength?.toInt()
    val asked = detailFor(meanings[w.field], saved, meanings.values, max)
    return (listOfNotNull(asked) + Detail.entries.mapNotNull { d -> saved[d]?.let { fitted(d, it, max) } }).distinct()
        .filter { it.startsWith(typed, ignoreCase = true) && !it.equals(typed, ignoreCase = true) }
}
