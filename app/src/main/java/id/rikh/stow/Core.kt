package id.rikh.stow

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

// Pure logic: no Android types here, so everything in this file runs in JVM unit tests.

enum class DocType(val label: String, val key: String, val words: List<String>) {
    PASSPORT("Passport", "passport", listOf("passport", "paspor", "passeport", "reisepass", "pasaporte", "passaporto")),
    ID_CARD("ID card", "id_card", listOf("identity", "ktp", "nik", "kependudukan", "kewarganegaraan", "personalausweis", "dni", "nric", "mykad", "aadhaar", "identification", "residence", "удостоверение", "身份证", "居留证")),
    DRIVING("Driving licence", "driving_licence", listOf("driver", "driving", "driver's", "permis", "conduire", "führerschein", "fuhrerschein", "licencia", "conducir", "patente", "rijbewijs", "sim")),
    TICKET("Ticket", "ticket", listOf("ticket", "tiket", "flight", "boarding", "train", "bus", "seat", "gate")),
    BOOKING("Booking", "booking", listOf("booking", "hotel", "reservation", "reservasi", "check-in", "checkin")),
    INSURANCE("Insurance", "insurance", listOf("insurance", "asuransi", "policy", "polis", "bpjs")),
    RECEIPT("Receipt", "receipt", listOf("receipt", "struk", "invoice", "nota", "bill", "paid", "purchase")),
    WARRANTY("Warranty", "warranty", listOf("warranty", "garansi", "serial")),
    VEHICLE("Vehicle", "vehicle", listOf("vehicle", "car", "motor", "stnk", "bpkb", "plate", "registration", "chassis", "engine")),
    MEDICAL("Medical", "medical", listOf("medical", "prescription", "resep", "vaccine", "vaksin", "doctor", "clinic")),
    BANK("Bank", "bank", listOf("bank", "account", "rekening", "card", "iban")),
    OTHER("Other", "other", emptyList());

    companion object {
        fun fromKey(raw: String): DocType {
            val s = raw.lowercase().trim().replace(' ', '_').replace('-', '_')
            if (s.startsWith("driv") || "licen" in s) return DRIVING
            return entries.firstOrNull { s.startsWith(it.key) } ?: entries.firstOrNull { s.contains(it.key) } ?: OTHER
        }
    }
}

/** One detail of a document. [verified] means the value was found, character for character, in the text read from the photo. */
data class Fact(val label: String, val value: String, val verified: Boolean)

data class Doc(
    val id: String,
    val createdAt: Long,
    val title: String,
    val type: DocType,
    val facts: List<Fact>,
    /** ISO date (yyyy-MM-dd) or empty. */
    val expires: String,
    val expiresVerified: Boolean,
    /** Text read from the document on the phone. */
    val text: String,
    val photoPath: String,
    val thumbPath: String,
    /** "on-device", "cloud" or "" when no model organised it. */
    val engine: String,
    /** The space it belongs to; blank means the default space. */
    val space: String = "",
    /** "photo" when it came from a picture, "file" from a PDF, Word or text file. */
    val kind: String = "photo",
    /** Who it first belonged to, as stamped when it was first sent; blank for the owner's own documents. */
    val owner: String = "",
    val ownerKey: String = "",
    /** Who sent it to this phone, when, and whether the sender's signature matched. */
    val sender: String = "",
    val senderKey: String = "",
    val received: Long = 0,
    val signed: Boolean = false,
    /** The folder's name when it was added (DISASTER-13022026-ACEH); drawn on copies that leave the phone. */
    val stamp: String = "",
) {
    val isReceived get() = senderKey.isNotBlank() || sender.isNotBlank()

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("createdAt", createdAt); put("title", title); put("type", type.key)
        put("facts", JSONArray().apply { facts.forEach { put(JSONObject().put("l", it.label).put("v", it.value).put("ok", it.verified)) } })
        put("expires", expires); put("expiresVerified", expiresVerified); put("text", text)
        put("photoPath", photoPath); put("thumbPath", thumbPath); put("engine", engine)
        put("space", space); put("kind", kind)
        put("owner", owner); put("ownerKey", ownerKey); put("sender", sender); put("senderKey", senderKey)
        put("received", received); put("signed", signed); put("stamp", stamp)
    }

    companion object {
        fun fromJson(o: JSONObject): Doc {
            val arr = o.optJSONArray("facts") ?: JSONArray()
            val facts = (0 until arr.length()).map { arr.getJSONObject(it).let { f -> Fact(f.optString("l"), f.optString("v"), f.optBoolean("ok")) } }
            return Doc(
                id = o.getString("id"), createdAt = o.optLong("createdAt"), title = o.optString("title"),
                type = DocType.fromKey(o.optString("type")), facts = facts, expires = o.optString("expires"),
                expiresVerified = o.optBoolean("expiresVerified"), text = o.optString("text"),
                photoPath = o.optString("photoPath"), thumbPath = o.optString("thumbPath"), engine = o.optString("engine"),
                space = o.optString("space"), kind = o.optString("kind", "photo"),
                owner = o.optString("owner"), ownerKey = o.optString("ownerKey"), sender = o.optString("sender"),
                senderKey = o.optString("senderKey"), received = o.optLong("received"), signed = o.optBoolean("signed"),
                stamp = o.optString("stamp"),
            )
        }
    }
}

// ---------- Checking values against the document text ----------

/** Letters and digits only, upper case: "AB 12-34" and "ab1234" compare equal. */
fun norm(s: String): String = buildString { s.forEach { if (it.isLetterOrDigit()) append(it.uppercaseChar()) } }

/**
 * True when [value] occurs in [text], ignoring case, spacing and punctuation. A value of several words
 * (a name printed as "DOE / JANE MARIE") also passes when every word of three or more characters occurs.
 * Codes and numbers therefore need an exact match; one wrong character fails.
 */
fun appearsIn(value: String, text: String): Boolean = appearsInNorm(value, norm(text))

/** Same as [appearsIn], for a text that was already passed through [norm] (saves work while typing). */
fun appearsInNorm(value: String, t: String): Boolean {
    val n = norm(value)
    if (n.length >= 2 && t.contains(n)) return true
    // a name put together from separate fields (surname, given names) may pass word by word;
    // anything with digits (dates, numbers, codes) must appear exactly as written
    val parts = value.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    return parts.size >= 2 && parts.all { p -> p.length >= 3 && p.all { it.isLetter() } && t.contains(norm(p)) }
}

private val MONTHS = mapOf(
    "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "mei" to 5, "jun" to 6, "jul" to 7,
    "aug" to 8, "agu" to 8, "agt" to 8, "sep" to 9, "oct" to 10, "okt" to 10, "nov" to 11, "nop" to 11,
    "dec" to 12, "des" to 12,
)

private fun month(word: String): Int? = if (word.length < 3) null else MONTHS[word.lowercase().take(3)]

private fun date(y: Int, m: Int, d: Int): LocalDate? =
    if (y !in 1900..2100) null else runCatching { LocalDate.of(y, m, d) }.getOrNull()

private fun year2(y: Int): Int = if (y < 100) (if (y < 80) 2000 + y else 1900 + y) else y

private val ISO = Regex("""(?<!\d)(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})(?!\d)""")
private val NUMERIC = Regex("""(?<!\d)(\d{1,2})[-/.](\d{1,2})[-/.](\d{4})(?!\d)""")
private val DAY_MONTH = Regex("""(?<!\d)(\d{1,2})[\s\-/.]{0,2}([A-Za-z]{3,9})\.?[\s\-/.,]{0,2}(\d{4}|\d{2})(?!\d)""")
private val MONTH_DAY = Regex("""([A-Za-z]{3,9})\.?\s+(\d{1,2}),?\s+(\d{4})(?!\d)""")

/**
 * Every calendar date written in [text], found by code (no model). A numeric date such as 03/04/2027
 * can mean two days; both readings are returned, so a date is only ever confirmed, never guessed.
 */
fun findDates(text: String): Set<LocalDate> {
    val out = LinkedHashSet<LocalDate>()
    ISO.findAll(text).forEach { m -> date(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let(out::add) }
    NUMERIC.findAll(text).forEach { m ->
        val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt(); val y = m.groupValues[3].toInt()
        date(y, b, a)?.let(out::add)
        date(y, a, b)?.let(out::add)
    }
    DAY_MONTH.findAll(text).forEach { m ->
        val mo = month(m.groupValues[2]) ?: return@forEach
        date(year2(m.groupValues[3].toInt()), mo, m.groupValues[1].toInt())?.let(out::add)
    }
    MONTH_DAY.findAll(text).forEach { m ->
        val mo = month(m.groupValues[1]) ?: return@forEach
        date(m.groupValues[3].toInt(), mo, m.groupValues[2].toInt())?.let(out::add)
    }
    return out
}

/** How a document writes numeric dates: day first (most of the world) or month first (United States and a few others). */
enum class DateOrder { DAY_FIRST, MONTH_FIRST }

private val MONTH_FIRST_HINTS = listOf("usa", "u.s.a", "united states", "philippines", "republic of the philippines")

/**
 * Decided from the document itself: a date like 25/12/2026 can only be day first and 12/25/2026 only month first;
 * when every date is ambiguous, the issuing country printed on it decides; otherwise day first.
 */
fun dateOrder(text: String): DateOrder {
    var day = 0; var month = 0
    NUMERIC.findAll(text).forEach { m ->
        val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
        if (a > 12 && b <= 12) day++ else if (b > 12 && a <= 12) month++
    }
    if (day != month) return if (month > day) DateOrder.MONTH_FIRST else DateOrder.DAY_FIRST
    val l = text.lowercase()
    return if (MONTH_FIRST_HINTS.any { it in l }) DateOrder.MONTH_FIRST else DateOrder.DAY_FIRST
}

/** The reading of a written date that fits the document's own order. */
fun readDate(written: String, order: DateOrder): LocalDate? {
    NUMERIC.find(written)?.let { m ->
        val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt(); val y = m.groupValues[3].toInt()
        return if (order == DateOrder.MONTH_FIRST) date(y, a, b) ?: date(y, b, a) else date(y, b, a) ?: date(y, a, b)
    }
    return findDates(written).firstOrNull()
}

/** Labels printed on cards that a reader often glues to the value before them ("K12-34-5678 4a ISS"). */
private val CARD_LABELS = setOf("ISS", "EXP", "DOB", "SEX", "HGT", "WGT", "EYES", "HAIR", "CLASS", "END", "REST", "DD", "LIC", "NO", "DONOR", "VETERAN")
private val FIELD_NUMBER = Regex("^\\d{1,2}[A-Da-d]?$")
private val TO_LETTER = mapOf('1' to 'I', '0' to 'O', '5' to 'S', '8' to 'B', '2' to 'Z', '6' to 'G')

/** Drops a card label (and its field number) that the reader joined to the end of a value. */
fun trimTrailingLabel(value: String): String {
    val t = value.trim().split(Regex("\\s+")).toMutableList()
    var dropped = false
    while (t.size > 1 && t.last().map { TO_LETTER[it] ?: it }.joinToString("").uppercase().trim('.', ':') in CARD_LABELS) { t.removeAt(t.lastIndex); dropped = true }
    if (dropped && t.size > 1 && FIELD_NUMBER.matches(t.last())) t.removeAt(t.lastIndex)
    return t.joinToString(" ")
}

/** A value that is only a word for the kind of document ("LICENSE", "IDENTITY CARD") is not a detail. */
private fun isDocWord(value: String): Boolean {
    val w = value.lowercase().split(Regex("[^\\p{L}']+")).filter { it.isNotBlank() }
    return w.isNotEmpty() && w.all { it in setOf("license", "licence", "card", "identity", "id", "passport", "driver's", "driver", "driving", "permit", "certificate") }
}

fun daysUntil(expires: String, today: LocalDate): Long? =
    runCatching { ChronoUnit.DAYS.between(today, LocalDate.parse(expires)) }.getOrNull()

// ---------- Organising a new document ----------

const val EXTRACT_TEXT_CAP = 2500

fun extractPrompt(ocrTextAll: String): String = """
You organise a personal document for its owner. Below is the text read from a photo of the document. It may contain small reading errors.
Reply with exactly these lines and nothing else:
TYPE: passport | id_card | driving_licence | ticket | booking | insurance | receipt | warranty | vehicle | medical | bank | other
TITLE: a short name for this document, 2 to 6 words
EXPIRES: the expiry or end date exactly as it is written in the text, or none
FACT: label = value
FACT: label = value
Give up to 8 FACT lines for the details the owner is most likely to look up later: numbers, codes, names, dates, amounts, places.
Write each label in plain English, 1 to 3 words, for example: Full name, Date of birth, ID number, Booking code.
Each value is one detail only. Do not join a place and a date into one value.
Copy every value exactly as it is written in the text. Do not add anything that is not in the text.
The document can be from any country. Small numbers or codes printed before a label (such as 4d or 15) are field numbers, not part of a value.

TEXT:
${ocrTextAll.replace(PAGE_BREAK, '\n').take(EXTRACT_TEXT_CAP)}
""".trim()

/** For Gemini in the cloud, which reads the photo itself instead of the phone's text. */
fun photoPrompt(): String = """
You organise a personal document for its owner. The image is a photo of the document.
Read the printed text carefully. Reply with exactly these lines and nothing else:
TYPE: passport | id_card | driving_licence | ticket | booking | insurance | receipt | warranty | vehicle | medical | bank | other
TITLE: a short name for this document, 2 to 6 words
EXPIRES: the expiry or end date exactly as printed, or none
FACT: label = value
FACT: label = value
Give up to 12 FACT lines, one for each labelled field printed on the document, in the order printed.
Use the label as printed on the document. Copy every value exactly as printed, letter for letter and digit for digit.
Do not translate, correct or complete anything. If part of a value cannot be read, write ? for that part.
""".trim()

data class Extraction(
    val ok: Boolean,
    val type: DocType,
    val title: String,
    val expires: String,
    val expiresVerified: Boolean,
    val facts: List<Fact>,
)

private fun clean(s: String) = s.trim().trim('*', '`', '"', ' ').trim()
private fun isNone(s: String) = s.isBlank() || s.lowercase().trim('.', ' ') in setOf("none", "n/a", "na", "-", "unknown", "not found")

fun fallbackTitle(ocrText: String): String =
    ocrText.lineSequence().map { it.trim() }.firstOrNull { it.length >= 3 }?.take(40) ?: "Untitled document"

/** Reads the model's reply. The model proposes; this code checks each value against the text and marks it. */
fun parseExtraction(reply: String, ocrText: String, readFromText: Boolean = true): Extraction {
    var type: DocType? = null
    var title = ""
    var expRaw = ""
    val facts = ArrayList<Fact>()
    reply.lines().forEach { raw ->
        val line = raw.trim().trimStart('-', '*', ' ')
        val i = line.indexOf(':')
        if (i <= 0) return@forEach
        val key = clean(line.substring(0, i)).uppercase()
        val rest = clean(line.substring(i + 1))
        when {
            key == "TYPE" -> type = DocType.fromKey(rest)
            key == "TITLE" -> title = rest.take(60)
            key.startsWith("EXPIR") -> expRaw = rest
            key.startsWith("FACT") -> {
                val j = rest.indexOf('=').takeIf { it > 0 } ?: rest.indexOf(':')
                if (j > 0) {
                    val label = tidyLabel(clean(rest.substring(0, j)))
                    val value = trimTrailingLabel(clean(rest.substring(j + 1)).take(120))
                    if (label.isNotBlank() && !isNone(value) && facts.none { norm(it.value) == norm(value) }) {
                        facts.add(Fact(label, value, appearsIn(value, ocrText)))
                    }
                }
            }
        }
    }
    val inText = findDates(ocrText)
    // a numeric date is read in the document's own order (01/11/2023 on a US licence is 11 January)
    val expiry = if (isNone(expRaw)) null else readDate(expRaw, dateOrder(ocrText + "\n" + expRaw))
    val ok = type != null || title.isNotBlank() || facts.isNotEmpty()
    val finalType = checkType(type ?: DocType.OTHER, ocrText)
    // details printed as "Label : value" are taken from the text by code; the model's extras follow
    // cards and forms print "Label : value"; long documents (rules, reports) only use colons in running text
    val mrz = parseMrz(ocrText)
    val short = ocrText.length < 3000 && PAGE_BREAK !in ocrText
    val printed = (if (readFromText && short) labelledFields(ocrText) else emptyList()) + (if (short) stackedFields(ocrText) else emptyList())
    // the checked machine-readable zone is the most reliable reading there is; the rest only fills gaps
    if (mrz != null) {
        val mf = mrz.facts(ocrText)
        val extra = printed.filter { p -> p.value.any { it.isDigit() } && mf.none { labelKey(it.label) == labelKey(p.label) } && !isNoise(p) }
        val exp = if (mrz.expiryOk) mrz.expiry ?: expiry else expiry ?: mrz.expiry
        val mt = if (type == DocType.PASSPORT || type == null || type == DocType.OTHER) mrz.kind else checkType(type!!, ocrText)
        return Extraction(
            ok = true, type = if (mrz.kind == DocType.PASSPORT) DocType.PASSPORT else mt,
            title = listOf(mrz.kind.label, mrz.country, "·", mrz.given.split(' ').firstOrNull().orEmpty(), mrz.surname).filter { it.isNotBlank() }.joinToString(" "),
            expires = exp?.toString() ?: "", expiresVerified = (mrz.expiry != null && mrz.expiryOk) || (exp != null && exp in inText),
            facts = (mf + extra).take(12),
        )
    }
    val printedKeys = printed.map { labelKey(it.label) }.toSet()
    val modelFacts = facts.map { it.copy(label = tidyLabel(it.label)) }.filter { labelKey(it.label) !in printedKeys }
    val merged = (printed.filter { !isDocWord(it.value) && !isNoise(it) }.distinctBy { labelKey(it.label) } + modelFacts.filter { !isDocWord(it.value) && !isNoise(it) }.filter { f -> printed.none { norm(it.value).contains(norm(f.value)) || norm(f.value).contains(norm(it.value)) } }).take(10)
    return Extraction(
        ok = ok,
        type = finalType,
        title = checkTitle(title, finalType, merged, ocrText),
        expires = expiry?.toString() ?: "",
        expiresVerified = expiry != null && expiry in inText,
        facts = merged,
    )
}

fun tidyLabel(raw: String): String {
    // a bilingual label keeps its Latin part: "证件号码 / ID No." -> "ID No."
    val after = raw.substringAfterLast('/', "").trim()
    val before = raw.substringBeforeLast('/', "")
    val foreign = before.any { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }
    val known = after.trimEnd('.', ':').lowercase() in setOf("name", "sex", "gender", "nationality", "date of birth", "id no", "period of validity", "address")
    val base = if ((foreign || known) && after.count { it in 'A'..'Z' || it in 'a'..'z' } >= 2) after else raw
    val t = base.replace('_', ' ').replace(Regex("\\s+"), " ").trim().take(40)
    if (t.isEmpty()) return t
    val lower = if (t == t.uppercase() && t.length > 3) t.lowercase() else t
    return lower.replaceFirstChar { it.uppercaseChar() }
}

private fun wordsOf(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()

/** How many of a type's keywords appear as whole words in the text. A passport's machine-readable zone counts too. */
fun typeScore(t: DocType, text: String, words: Set<String> = wordsOf(text)): Int {
    var n = t.words.count { it in words }
    if (t == DocType.PASSPORT && Regex("(?m)^P[A-Z<][A-Z]{3}[A-Z0-9<]{8,}<<").containsMatchIn(text.replace(" ", ""))) n += 2
    return n
}

/** Keeps the model's type unless the text plainly says otherwise (none of its keywords, another type's present). */
fun checkType(proposed: DocType, text: String): DocType {
    val words = wordsOf(text)
    val scores = DocType.entries.filter { it != DocType.OTHER }.associateWith { typeScore(it, text, words) }
    if ((scores[proposed] ?: 0) > 0) return proposed
    val best = scores.maxByOrNull { it.value } ?: return proposed
    val tie = scores.count { it.value == best.value } > 1
    return if (best.value > 0 && !tie) best.key else proposed
}

private val NAME_LABELS = setOf("name", "nama", "full name", "holder", "surname", "given names", "passenger", "guest", "insured", "nama lengkap")

/** A usable name for the document; a single field label such as "NIK" is not one. */
fun checkTitle(proposed: String, type: DocType, facts: List<Fact>, text: String): String {
    val p = proposed.trim()
    val looksLikeLabel = facts.any { norm(it.label) == norm(p) } || labelledFields(text).any { norm(it.label) == norm(p) }
    if (p.split(' ').count { it.isNotBlank() } >= 2 && !looksLikeLabel) return p
    val holder = facts.firstOrNull { it.label.lowercase() in NAME_LABELS }?.value
    return when {
        type != DocType.OTHER && holder != null -> "${type.label} · ${holder.split(' ').take(3).joinToString(" ")}"
        type != DocType.OTHER -> type.label
        p.isNotBlank() && !looksLikeLabel -> p
        else -> fallbackTitle(text)
    }
}

private val LABELLED = Regex("^\\s*([\\p{L}][\\p{L} ./()\\-]{0,28}?)\\s*[:：]\\s*(\\S.{0,118})$")

/** Details printed on the document as "Label : value", taken from the text with no model involved. */
fun labelledFields(text: String): List<Fact> {
    val out = ArrayList<Fact>()
    text.lineSequence().forEach { line ->
        val m = LABELLED.find(line) ?: return@forEach
        val label = tidyLabel(m.groupValues[1])
        val value = trimTrailingLabel(m.groupValues[2].trim().trimStart(':', '：', ' ').trim())
        if (label.length < 2 || value.length < 2 || norm(value).isEmpty() || value.startsWith("//")) return@forEach
        if (out.any { norm(it.label) == norm(label) }) return@forEach
        out.add(Fact(label, value, true))
    }
    return out
}

// ---------- Text layout ----------

/** One line found by the text recogniser, with its box in image pixels. */
data class OcrLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val angle: Float = 0f) {
    val cx get() = (left + right) / 2.0
    val cy get() = (top + bottom) / 2.0
    val h get() = (bottom - top).coerceAtLeast(1)
}

private val LOOKALIKE = mapOf('O' to '0', 'o' to '0', 'D' to '0', 'I' to '1', 'l' to '1', 'i' to '1', '|' to '1', 'S' to '5', 's' to '5', 'B' to '8', 'Z' to '2', 'z' to '2', 'G' to '6')

/** In a piece that is plainly a number (an ID or account number), letters that look like digits are read as digits. */
fun fixDigits(piece: String): String {
    val core = piece.trim().trimStart(':', '：', ' ', '.')
    val compact = core.filter { !it.isWhitespace() }
    if (compact.length < 6) return piece
    val digits = compact.count { it.isDigit() }
    if (digits * 10 < compact.length * 8 || compact.any { !it.isDigit() && it !in LOOKALIKE }) return piece
    return piece.map { if (!it.isDigit() && it in LOOKALIKE) LOOKALIKE.getValue(it) else it }.joinToString("")
}

private val LABEL_SHAPE = Regex("^[\\p{L}][\\p{L} ./()\\-]{0,30}$|^[\\p{L}][\\p{L} ./()\\-]{0,12}/[\\p{L} .()\\-]{1,24}$")
private val LEAD_PUNCT = Regex("^[\\s:：;.|,'`\\-]+")

/**
 * Puts lines that sit side by side on one row, left to right. Cards print labels and values in separate
 * columns and the recogniser returns them as separate pieces, often without the thin ":" between them.
 * A row that starts with a short label followed, after a gap, by a value is written as "Label : value";
 * pieces far to the right (a caption under a photo, a second field) go on their own line.
 */
fun layoutRows(lines: List<OcrLine>): String {
    if (lines.isEmpty()) return ""
    val medianH = lines.map { it.h }.sorted()[lines.size / 2]
    // a card photographed slightly turned: measure height along the text direction, not straight down
    val tilt = Math.tan(Math.toRadians(lines.map { it.angle.toDouble() }.sorted()[lines.size / 2]))
    fun level(l: OcrLine) = l.cy - l.cx * tilt
    val rows = ArrayList<MutableList<OcrLine>>()
    for (l in lines.sortedBy { level(it) }) {
        val row = rows.lastOrNull()
        if (row != null && kotlin.math.abs(level(l) - row.map { level(it) }.average()) <= medianH * 0.55) row.add(l) else rows.add(mutableListOf(l))
    }
    val out = ArrayList<String>()
    for (r in rows) {
        val parts = r.sortedBy { it.left }.map { it.copy(text = fixDigits(it.text)) }
        val first = parts[0].text.trim()
        val labelText = first.trimEnd(':', '：', ' ', '.')
        val split = parts.size >= 2 && labelText.length >= 2 && LABEL_SHAPE.matches(labelText) &&
            labelText.split(' ').size <= 4 && parts[1].left - parts[0].right > medianH * 0.8
        if (!split) { out.add(parts.joinToString(" ") { it.text.trim() }); continue }
        val value = StringBuilder(parts[1].text.trim().replace(LEAD_PUNCT, ""))
        var i = 2
        while (i < parts.size && parts[i].left - parts[i - 1].right <= medianH * 2.5) { value.append(' ').append(parts[i].text.trim()); i++ }
        out.add(if (value.isBlank()) labelText else "$labelText : $value")
        if (i < parts.size) out.add(parts.drop(i).joinToString(" ") { it.text.trim() })
    }
    return out.joinToString("\n")
}

// ---------- Asking ----------

private val STOP = setOf(
    "the", "a", "an", "is", "are", "was", "my", "me", "i", "of", "for", "to", "in", "on", "at", "do", "does", "what", "when", "where",
    "which", "who", "how", "and", "or", "it", "this", "that", "with", "from", "have", "has", "will", "be", "did", "can", "much", "many",
    "apa", "kapan", "dimana", "mana", "berapa", "siapa", "saya", "aku", "ku", "yang", "di", "ke", "dari", "dan", "atau", "itu", "ini",
    "untuk", "dengan", "ada", "adalah", "nya",
)

fun tokens(q: String): List<String> =
    q.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 && it !in STOP }.distinct()

/**
 * English words people ask with, and the Indonesian words documents use for them (and back).
 * Lets an English question find a Kartu Keluarga, and checks an answer's claim in either language.
 */
private val GLOSSARY: Map<String, List<String>> = mapOf(
    "relationship" to listOf("hubungan"), "relation" to listOf("hubungan"), "related" to listOf("hubungan"),
    "wife" to listOf("istri", "isteri"), "husband" to listOf("suami"), "spouse" to listOf("istri", "suami"),
    "father" to listOf("ayah", "bapak"), "mother" to listOf("ibu"), "parent" to listOf("orang tua", "ayah", "ibu"), "parents" to listOf("orang tua", "ayah", "ibu"),
    "child" to listOf("anak"), "children" to listOf("anak"), "son" to listOf("anak"), "daughter" to listOf("anak"),
    "grandchild" to listOf("cucu"), "sibling" to listOf("saudara"), "brother" to listOf("saudara"), "sister" to listOf("saudara"),
    "family" to listOf("keluarga"), "head" to listOf("kepala"), "household" to listOf("keluarga"),
    "born" to listOf("lahir"), "birth" to listOf("lahir"), "birthday" to listOf("lahir"), "birthplace" to listOf("tempat lahir"),
    "address" to listOf("alamat"), "religion" to listOf("agama"), "occupation" to listOf("pekerjaan"), "job" to listOf("pekerjaan"),
    "married" to listOf("kawin", "perkawinan"), "marital" to listOf("perkawinan", "kawin"), "single" to listOf("belum kawin"),
    "gender" to listOf("kelamin"), "sex" to listOf("kelamin"), "male" to listOf("laki"), "female" to listOf("perempuan"),
    "citizenship" to listOf("kewarganegaraan"), "nationality" to listOf("kewarganegaraan"), "education" to listOf("pendidikan"),
    "blood" to listOf("darah"), "valid" to listOf("berlaku"), "expiry" to listOf("berlaku"), "expires" to listOf("berlaku"), "until" to listOf("hingga", "sampai"),
    "issued" to listOf("dikeluarkan", "diterbitkan"), "city" to listOf("kota"), "province" to listOf("provinsi"), "district" to listOf("kecamatan"),
    "village" to listOf("kelurahan", "desa"), "age" to listOf("umur", "usia"), "name" to listOf("nama"), "number" to listOf("nomor"),
    "tax" to listOf("pajak", "npwp"), "insurance" to listOf("asuransi", "bpjs"), "doctor" to listOf("dokter"), "diagnosis" to listOf("diagnosa"),
    "medicine" to listOf("obat"), "drug" to listOf("obat"), "dose" to listOf("dosis"), "patient" to listOf("pasien"), "hospital" to listOf("rumah sakit"),
    "surgery" to listOf("bedah", "operasi"), "procedure" to listOf("prosedur"), "price" to listOf("harga"), "cost" to listOf("biaya", "harga"),
    "fee" to listOf("biaya"), "invoice" to listOf("faktur", "tagihan"), "payment" to listOf("pembayaran"), "paid" to listOf("dibayar", "bayar"),
    "date" to listOf("tanggal"), "salary" to listOf("gaji", "upah"), "wage" to listOf("upah"), "leave" to listOf("cuti"), "holiday" to listOf("libur"),
    "employee" to listOf("pekerja", "karyawan"), "worker" to listOf("pekerja", "buruh"), "employer" to listOf("pengusaha"),
    "contract" to listOf("kontrak", "perjanjian"), "agreement" to listOf("perjanjian"), "regulation" to listOf("peraturan"), "minister" to listOf("menteri"),
)
private val GLOSSARY_BACK: Map<String, List<String>> = GLOSSARY.flatMap { (en, ids) -> ids.map { it to en } }.groupBy({ it.first }, { it.second })

/** A word and what it is called in the other language. */
fun alternatives(t: String): List<String> = (listOf(t) + GLOSSARY[t].orEmpty() + GLOSSARY_BACK[t].orEmpty() +
    GLOSSARY_BACK[t].orEmpty().flatMap { GLOSSARY[it].orEmpty() }).distinct()

/** Corpus used both to rank a document and to confirm an answer against it. */
fun corpus(d: Doc): String = buildString {
    append(d.title).append('\n').append(d.type.label).append('\n')
    d.facts.forEach { append(it.label).append(": ").append(it.value).append('\n') }
    if (d.expires.isNotBlank()) append(d.expires).append('\n')
    append(d.text)
}

fun score(d: Doc, toks: List<String>): Int {
    val title = d.title.lowercase()
    val factText = d.facts.joinToString(" ") { it.label + " " + it.value }.lowercase()
    val text = d.text.lowercase()
    var s = 0
    for (t in toks) {
        if (t in d.type.words || t == d.type.key || t == d.type.label.lowercase()) s += 5
        if (title.contains(t)) s += 3
        if (factText.contains(t)) s += 2
        if (text.contains(t)) s += 1
        if ((t.startsWith("expir") || t.startsWith("valid") || t.startsWith("kedaluwarsa") || t.startsWith("berlaku") || t.startsWith("habis")) && d.expires.isNotBlank()) s += 2
    }
    return s
}

/** Most relevant documents first; when nothing matches, the newest ones. */
fun rank(question: String, docs: List<Doc>): List<Doc> {
    val toks = tokens(question)
    val scored = docs.map { it to score(it, toks) }
    val hits = scored.filter { it.second > 0 }.sortedWith(
        compareByDescending<Pair<Doc, Int>> { it.second }.thenBy { it.first.isLibrary }.thenByDescending { it.first.createdAt }
    )
    return if (hits.isNotEmpty()) hits.map { it.first } else docs.filter { !it.isLibrary }.sortedByDescending { it.createdAt }
}

// ---------- Passages: long documents are searched piece by piece ----------

/** Separates pages in a document's text. */
const val PAGE_BREAK = '\u000C'
const val PASSAGE_SIZE = 700

fun pagesOf(text: String): List<String> = text.split(PAGE_BREAK)

/** A piece of a document small enough to hand to a model. [page] is 0 when the document has no page numbers. */
data class Passage(val doc: Doc, val page: Int, val text: String, val header: Boolean) {
    val where: String get() = if (page > 0) "${doc.title}, page $page" else doc.title
}

/** Cuts text at line ends into pieces of about [size] characters; a very long line is cut at spaces. */
fun chunk(text: String, size: Int = PASSAGE_SIZE): List<String> {
    val out = ArrayList<String>()
    val buf = StringBuilder()
    fun flush() { if (buf.isNotBlank()) out.add(buf.toString().trim()); buf.clear() }
    for (raw in text.lines()) {
        var line = raw.trim()
        if (line.isEmpty()) { if (buf.length > size / 2) flush(); continue }
        while (line.length > size) {
            val cut = line.lastIndexOf(' ', size).let { if (it < size / 2) size else it }
            if (buf.isNotEmpty()) flush()
            out.add(line.substring(0, cut).trim())
            line = line.substring(cut).trim()
        }
        if (buf.length + line.length + 1 > size) flush()
        if (buf.isNotEmpty()) buf.append('\n')
        buf.append(line)
    }
    flush()
    return out
}

private fun headerText(d: Doc): String = buildString {
    append(d.title).append(" (").append(d.type.label).append(')')
    if (d.expires.isNotBlank()) append(", valid until ").append(d.expires)
    d.facts.forEach { append('\n').append(it.label).append(": ").append(it.value) }
}

fun passages(d: Doc): List<Passage> {
    val out = ArrayList<Passage>()
    if (!d.isLibrary) out.add(Passage(d, 0, headerText(d), true))
    val pages = pagesOf(d.text)
    val numbered = pages.size > 1
    pages.forEachIndexed { i, p -> chunk(p).forEach { out.add(Passage(d, if (numbered) i + 1 else 0, it, false)) } }
    return out
}

private object PassageCache {
    private val map = HashMap<String, Pair<Int, List<Passage>>>()
    @Synchronized fun of(d: Doc): List<Passage> {
        val key = d.hashCode()
        map[d.id]?.let { if (it.first == key) return it.second }
        return passages(d).also { map[d.id] = key to it }
    }
}

private fun count(hay: String, needle: String, cap: Int): Int {
    var n = 0
    var i = hay.indexOf(needle)
    while (i >= 0 && n < cap) { n++; i = hay.indexOf(needle, i + needle.length) }
    return n
}

private val EXPIRY_WORDS = listOf("expir", "valid", "kedaluwarsa", "berlaku", "habis")

/**
 * The passages most likely to hold the answer, best first, at most [perDoc] from one document.
 * Rare words count more than common ones; a document's type and title lift all of its passages.
 * When nothing matches, the newest saved documents' headers, never random photos.
 */
fun rankPassages(question: String, docs: List<Doc>, limit: Int, perDoc: Int = 3): List<Passage> {
    val toks = tokens(question)
    val all = docs.flatMap { PassageCache.of(it) }
    val lower = all.map { it.text.lowercase() }
    val n = all.size.coerceAtLeast(1)
    val groups = toks.associateWith { alternatives(it) }
    val idf = groups.values.flatten().distinct().associateWith { t -> val df = lower.count { it.contains(t) }; kotlin.math.ln(1.0 + n / (1.0 + df)) }
    val expiryQ = toks.any { t -> EXPIRY_WORDS.any { t.startsWith(it) } }
    val scored = all.indices.mapNotNull { i ->
        val p = all[i]
        var s = 0.0
        var matched = 0
        for (t in toks) {
            // a word or its translation, counted once at its best
            val c = groups.getValue(t).maxOf { a -> count(lower[i], a, 3) * idf.getValue(a) }
            if (c > 0) { s += c; matched++ }
            val typeHit = t in p.doc.type.words || t == p.doc.type.key || t == p.doc.type.label.lowercase()
            val titleHit = p.doc.title.lowercase().contains(t)
            if (typeHit) s += if (p.header) 5.0 else 1.5
            if (titleHit) s += if (p.header) 3.0 else 1.0
        }
        if (expiryQ && p.header && p.doc.expires.isNotBlank()) s += 2.0
        s += matched * matched * 0.5
        if (s > 0 && (matched > 0 || p.header)) Triple(p, s, i) else null
    }
    if (scored.isEmpty()) return docs.filter { !it.isLibrary }.sortedByDescending { it.createdAt }.take(limit).map { PassageCache.of(it).first() }
    val perDocCount = HashMap<String, Int>()
    return scored.sortedWith(
        compareByDescending<Triple<Passage, Double, Int>> { it.second }.thenBy { it.first.doc.isLibrary }.thenByDescending { it.first.doc.createdAt }.thenBy { it.third }
    ).map { it.first }.filter { p ->
        val c = perDocCount.getOrDefault(p.doc.id, 0)
        if (c >= perDoc) false else { perDocCount[p.doc.id] = c + 1; true }
    }.take(limit)
}

/** Fills the prompt with passages, best first, until [budget] characters. */
fun askPrompt(question: String, ps: List<Passage>, today: LocalDate, budget: Int): String = buildString {
    append("You answer a question using ONLY the passages below from the owner's documents. Today is ").append(today).append(".\n")
    append("Reply with exactly these three lines and nothing else:\n")
    append("ANSWER: one or two short sentences that answer the question\n")
    append("VALUE: the exact words or number copied from the passage that give the answer, or NONE\n")
    append("SOURCE: the number of the passage you used, or NONE\n")
    append("Write ANSWER in the language of the QUESTION. Passages may be in another language.\n")
    append("State only what a passage says in words. Never guess a family tie, role or relationship from names, ages or the order of rows.\n")
    append("A table read from a form may be split in parts; rows with the same row number belong to the same person.\n")
    append("If the passages do not contain the answer, reply ANSWER: Not found in your documents.\n\n")
    append("PASSAGES:\n")
    var used = 0
    ps.forEachIndexed { i, p ->
        val head = if (p.header) "[${i + 1}] " else "[${i + 1}] ${p.doc.title} (${p.doc.type.label})${if (p.page > 0) ", page ${p.page}" else ""}\n"
        val room = budget - used - head.length
        if (room < 80 && i > 0) return@forEachIndexed
        val body = p.text.take(room.coerceAtLeast(80))
        append(head).append(body).append("\n\n")
        used += head.length + body.length
    }
    append("QUESTION: ").append(question.trim())
}

data class Answer(
    val readable: Boolean,
    val found: Boolean,
    val text: String,
    val value: String,
    val source: Passage?,
    /** The value was found by code in the source passage or its document. */
    val verified: Boolean,
    /** Words around the value, taken by code from the source, not written by the model. */
    val quote: String = "",
    /** Words of the answer that its source document does not contain; when not empty the answer is not confirmed. */
    val unsupported: List<String> = emptyList(),
)

private fun confirmsIn(value: String, text: String): Boolean {
    if (appearsIn(value, text)) return true
    val wanted = findDates(value)
    if (wanted.isEmpty() || wanted.none { it in findDates(text) }) return false
    // a date written another way passes, but only if nothing else in the value is missing from the text
    val t = norm(text)
    val rest = value.replace(Regex("\\d{1,4}\\s*[-/.]\\s*\\d{1,2}\\s*[-/.]\\s*\\d{1,4}"), " ")
        .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 && MONTHS.keys.none { m -> it.lowercase().startsWith(m) } }
    return rest.all { t.contains(norm(it)) }
}

private val ANSWER_FILLER = setOf(
    "not", "found", "your", "documents", "document", "between", "both", "their", "his", "her", "they", "there", "also", "yes",
    "tidak", "dalam", "sebagai", "juga", "merupakan", "tersebut", "keduanya", "mereka", "according", "menurut", "listed", "tercatat", "shows", "states",
)

/** Enough of a word to match its other forms: expires / expiry, perempuan / perempuannya. */
private fun stem(w: String): String = norm(if (w.length >= 6) w.take(5) else w)

/**
 * Words of the answer that are a claim, not asked about and not filler, that the document does not back.
 * Names and numbers must be in the cited passage. Words with a translation (wife, istri, father, ayah…)
 * name a role or a relationship, so they must be on the same line as the value: a family card has
 * "Nama Ayah" in a header, which says nothing about who is whose father.
 */
fun unsupportedWords(answer: String, question: String, passage: String, value: String = ""): List<String> {
    // the value itself was already confirmed (a date may be written another way)
    val asked = (tokens(question).flatMap { alternatives(it) } + tokens(value)).toSet()
    val all = norm(passage)
    val near = norm(passage.lines().filter { value.isNotBlank() && confirmsIn(value, it) }.joinToString(" ").ifBlank { excerpt(passage, value, 160) })
    return tokens(answer).filter { it.length >= 3 && it !in asked && it !in ANSWER_FILLER }.filter { w ->
        val alt = alternatives(w)
        val where = if (alt.size > 1) near else all
        alt.none { where.contains(stem(it)) }
    }
}

/** The sentence or line in [text] that holds [value], cut to about [max] characters. */
fun excerpt(text: String, value: String, max: Int = 260): String {
    val flat = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
    if (value.isBlank()) return ""
    var at = flat.lowercase().indexOf(value.lowercase().trim())
    if (at < 0) {
        val first = value.split(Regex("\\s+")).firstOrNull { it.length >= 3 } ?: return ""
        at = flat.lowercase().indexOf(first.lowercase())
        if (at < 0) return ""
    }
    var a = maxOf(0, at - max / 2)
    var b = minOf(flat.length, a + max)
    a = maxOf(0, b - max)
    val sentenceStart = flat.lastIndexOf(". ", at).let { if (it >= a) it + 2 else -1 }
    if (sentenceStart > 0) { a = sentenceStart; b = minOf(flat.length, a + max) }
    return (if (a > 0) "…" else "") + flat.substring(a, b).trim() + (if (b < flat.length) "…" else "")
}

/** Reads the model's answer, then checks its VALUE against the passages it was given, then their whole documents. */
fun parseAnswer(reply: String, ps: List<Passage>, question: String = ""): Answer {
    var answer = ""
    var value = ""
    var src = ""
    reply.lines().forEach { raw ->
        val line = raw.trim().trimStart('-', '*', ' ')
        val i = line.indexOf(':')
        if (i <= 0) return@forEach
        val rest = clean(line.substring(i + 1))
        when (clean(line.substring(0, i)).uppercase()) {
            "ANSWER" -> answer = rest
            "VALUE" -> value = rest
            "SOURCE" -> src = rest
        }
    }
    if (answer.isBlank()) return Answer(false, false, reply.trim().take(300), "", null, false)
    if (isNone(value)) value = ""
    val found = !answer.lowercase().contains("not found")
    var source = Regex("\\d+").find(src)?.value?.toIntOrNull()?.let { ps.getOrNull(it - 1) }
    var verified = false
    if (found && value.isNotBlank()) {
        val s0 = source
        if (s0 != null && confirmsIn(value, s0.text)) verified = true
        else {
            val other = ps.firstOrNull { confirmsIn(value, it.text) }
            if (other != null) { source = other; verified = true }
            else ps.map { it.doc }.distinctBy { it.id }.firstOrNull { confirmsIn(value, corpus(it)) }?.let { d ->
                // in the document, outside the passages shown: point at the page that holds it
                source = PassageCache.of(d).firstOrNull { confirmsIn(value, it.text) } ?: PassageCache.of(d).first()
                verified = true
            }
        }
    }
    val s = if (found) source else null
    val quote = if (s != null && verified && !s.header) excerpt(s.text, value) else ""
    // the claim is checked against the passage it cites, not the whole document: a family card says "Ayah" in a header
    val missing = if (s != null && verified) unsupportedWords(answer, question, s.text, value) else emptyList()
    return Answer(true, found, answer, value, s, verified && missing.isEmpty(), quote, missing)
}

private val QUESTION_WORDS = setOf(
    "what", "when", "where", "which", "who", "whom", "whose", "how", "why", "is", "are", "does", "do", "did", "can", "should", "will",
    "apa", "apakah", "kapan", "dimana", "di mana", "mana", "berapa", "siapa", "bagaimana", "gimana", "mengapa", "kenapa", "bisakah", "boleh",
)

/** A few words with no question in them ("milla", "invoice avicenna") is a search, not a question for the model. */
fun isSearch(q: String): Boolean {
    val words = q.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    return '?' !in q && words.size <= 3 && words.none { it in QUESTION_WORDS }
}

/** Every document that contains the words, best first, with the line that matched. Searches all of [docs], not a top few. */
fun findDocs(question: String, docs: List<Doc>, limit: Int = 50): List<Pair<Passage, String>> {
    val toks = tokens(question)
    if (toks.isEmpty()) return emptyList()
    val hits = docs.filter { d -> val c = (d.title + "\n" + corpus(d)).lowercase(); toks.any { c.contains(it) } }
    if (hits.isEmpty()) return emptyList()
    return rankPassages(question, hits, limit, perDoc = 1).map { p ->
        val low = p.text.lowercase()
        val t = toks.firstOrNull { low.contains(it) }
        val line = if (t != null) excerpt(p.text, t, 110) else p.text.lineSequence().firstOrNull { it.isNotBlank() }?.take(110) ?: ""
        p to line
    }
}

/** Without a model: the lines of the best passages that share words with the question. */
fun matchingLines(question: String, ps: List<Passage>, limit: Int = 6): List<Pair<Passage, String>> {
    val toks = tokens(question)
    if (toks.isEmpty()) return emptyList()
    val out = ArrayList<Pair<Passage, String>>()
    for (p in ps) {
        for (l in p.text.lines()) {
            val low = l.lowercase()
            if (l.isNotBlank() && toks.any { low.contains(it) } && out.none { it.second == l.trim() }) {
                out.add(p to l.trim().take(160))
                if (out.size >= limit) return out
            }
        }
    }
    return out
}


// ---------- Files ----------

enum class FileKind { IMAGE, PDF, DOCX, TEXT, UNSUPPORTED }

/** What a picked or shared file is, from its MIME type first and its name second. */
fun fileKind(mime: String?, name: String?): FileKind {
    val m = (mime ?: "").lowercase()
    val n = (name ?: "").lowercase()
    fun ext(vararg e: String) = e.any { n.endsWith(".$it") }
    return when {
        m.startsWith("image/") -> FileKind.IMAGE
        m == "application/pdf" || ext("pdf") -> FileKind.PDF
        m.contains("wordprocessingml") || ext("docx") -> FileKind.DOCX
        m.startsWith("text/") || ext("txt", "md", "csv") -> FileKind.TEXT
        ext("jpg", "jpeg", "png", "webp", "heic") -> FileKind.IMAGE
        else -> FileKind.UNSUPPORTED
    }
}

private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024

fun readCapped(input: java.io.InputStream, cap: Int = MAX_ENTRY_BYTES): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < cap) {
        val n = input.read(buf, 0, minOf(buf.size, cap - out.size()))
        if (n <= 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** Plain text of a Word .docx file (a zip whose body is word/document.xml). Empty when it is not one. */
fun docxText(input: java.io.InputStream): String {
    java.util.zip.ZipInputStream(input).use { zip ->
        while (true) {
            val e = zip.nextEntry ?: break
            if (e.name == "word/document.xml") return wordXmlToText(readCapped(zip).toString(Charsets.UTF_8))
        }
    }
    return ""
}

fun wordXmlToText(xml: String): String = xml
    .replace(Regex("</w:p>|<w:br\\s*/?>|</w:tr>"), "\n")
    .replace(Regex("<w:tab\\s*/?>|</w:tc>"), " ")
    .replace(Regex("<[^>]+>"), "")
    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")


// ---------- Library: photos and files read in the background ----------

const val LIB_PREFIX = "lib:"
const val LIB_TEXT_CAP = 60000

val Doc.isLibrary get() = id.startsWith(LIB_PREFIX)

/** A photo from the gallery or a file from a chosen folder, with the text the phone read from it. */
data class Indexed(
    val uri: String, val kind: String, val name: String, val date: Long, val modified: Long, val text: String,
    /** The album id or folder it came from, and the space that album or folder is linked to (blank: none). */
    val src: String = "", val space: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("u", uri).put("k", kind).put("n", name).put("d", date).put("m", modified).put("t", text)
        .put("s", src).put("sp", space)

    companion object {
        const val PHOTO = "photo"
        const val FILE = "file"
        fun fromJson(o: JSONObject) = Indexed(
            o.optString("u"), o.optString("k"), o.optString("n"), o.optLong("d"), o.optLong("m"), o.optString("t"), o.optString("s"), o.optString("sp"),
        )
    }
}

fun libraryTitle(e: Indexed, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    if (e.kind == Indexed.FILE) return e.name.ifBlank { "File" }
    val day = java.time.Instant.ofEpochMilli(e.date).atZone(zone).toLocalDate()
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))
    val what = if (e.name.lowercase().startsWith("screenshot")) "Screenshot" else "Photo"
    return "$what · $day"
}

/** A library item in the shape the search and answer code already use. Never saved as a document. */
fun Indexed.asDoc(): Doc {
    val t = text.take(LIB_TEXT_CAP)
    return Doc(LIB_PREFIX + uri, date, libraryTitle(this), checkType(DocType.OTHER, t), emptyList(), "", false, t, "", "", "library", space = space, kind = kind)
}


// ---------- Spaces: one per area of life or work, each with its own #tag ----------

const val DEFAULT_SPACE = "personal"

/**
 * A folder of work. A folder made with a category is named CATEGORY-DDMMYYYY-LOCATION (DISASTER-13022026-ACEH);
 * older spaces have only a name. [date] is ISO yyyy-MM-dd.
 */
data class Space(
    val id: String, val name: String, val color: Int,
    val category: String = "", val date: String = "", val location: String = "",
) {
    val tag get() = "#" + tagOf(name)
    val isFolder get() = category.isNotBlank()
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("color", color)
        .put("category", category).put("date", date).put("location", location)
    companion object {
        fun fromJson(o: JSONObject) = Space(
            o.optString("id"), o.optString("name"), o.optInt("color"),
            o.optString("category"), o.optString("date"), o.optString("location"),
        )
    }
}

/** What a folder is for. [code] goes into the folder's name; [color] indexes the space palette. */
enum class Category(val code: String, val label: String, val local: String, val color: Int) {
    DISASTER("DISASTER", "Disaster", "Bencana", 1),
    MEDICAL("MEDICAL", "Medical", "Medis", 3),
    JOURNALIST("JOURNALIST", "Journalist", "Jurnalis", 5),
    TRAINING("TRAINING", "Training", "Pelatihan", 4),
    EDUCATION("EDUCATION", "Education", "Pendidikan", 2),
    OFFICE("OFFICE", "Office work", "Tugas kantor", 7),
    EXPLORATION("EXPLORATION", "Exploration", "Penjelajahan", 0),
    OTHER("OTHER", "Other", "Lain-lain", 6);

    companion object {
        fun of(code: String): Category? = entries.firstOrNull { it.code == code }
    }
}

/** Letters and digits only, upper case: "Gunung Lawu" -> "GUNUNGLAWU". */
fun folderWord(s: String, max: Int = 24): String = s.uppercase().filter { it.isLetterOrDigit() }.take(max)

/** DISASTER-13022026-ACEH. A custom word replaces OTHER when the owner gives one. */
fun folderName(code: String, date: LocalDate, location: String): String =
    listOf(folderWord(code, 16).ifBlank { "OTHER" }, "%02d%02d%04d".format(date.dayOfMonth, date.monthValue, date.year), folderWord(location))
        .filter { it.isNotBlank() }.joinToString("-")

fun tagOf(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

fun Doc.spaceId(): String = space.ifBlank { DEFAULT_SPACE }

/**
 * Takes the #tags out of a question. A tag names a space by its tag or by the start of its name
 * (#medis finds "Medis"); unknown tags are kept as plain words.
 */
fun splitTags(question: String, spaces: List<Space>): Pair<String, Set<String>> {
    val ids = LinkedHashSet<String>()
    val rest = Regex("#([\\p{L}\\p{N}_]+)").replace(question) { m ->
        val t = tagOf(m.groupValues[1])
        val hit = spaces.firstOrNull { tagOf(it.name) == t } ?: spaces.firstOrNull { t.length >= 3 && tagOf(it.name).startsWith(t) }
        if (hit != null) { ids.add(hit.id); "" } else m.groupValues[1]
    }
    return rest.replace(Regex("\\s+"), " ").trim() to ids
}


// ---------- Packs: a space, or everything, in one file for another phone ----------

const val PACK_FORMAT = "stow-pack"
const val NOTE_MAX = 500
const val PACK_EXT = ".stow"
private const val PACK_MAX_ENTRY = 40L * 1024 * 1024
private const val PACK_MAX_TOTAL = 800L * 1024 * 1024
private val PACK_FILE = Regex("^files/[A-Za-z0-9._-]{1,120}$")

/** What a pack holds. Pictures are keyed "files/<name>" and documents point at them through photoPath. */
data class Pack(
    val created: Long, val spaces: List<Space>, val docs: List<Doc>, val files: Map<String, ByteArray>,
    /** The sender's name as they typed it, and their key's fingerprint. */
    val sender: String = "", val senderKey: String = "",
    /** True when the sender's signature covers the manifest and every picture. */
    val signed: Boolean = false,
    /** A short message from the sender, carried inside the locked file. */
    val note: String = "",
    val senderEmail: String = "",
)

/** Who is sending: a name the owner typed and the public half of a key kept on their phone. */
class Identity(val name: String, val publicKey: ByteArray, val email: String = "") {
    val fingerprint: String get() = fingerprint(publicKey)
}

private fun sha256(b: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(b)
private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

/** Short, readable fingerprint of a public key, e.g. "A3F9 12C4 7B01". */
fun fingerprint(publicKey: ByteArray): String = hex(sha256(publicKey).copyOf(6)).chunked(4).joinToString(" ")

fun verifySignature(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean = runCatching {
    val key = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(publicKey))
    java.security.Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(data); verify(signature) }
}.getOrDefault(false)

fun isPackName(name: String?, mime: String?): Boolean =
    (name ?: "").lowercase().endsWith(PACK_EXT) || mime == "application/zip" || mime == "application/x-stow"

/** Writes a pack: manifest.json first, then one picture per document that has one. */
fun writePack(
    out: java.io.OutputStream, spaces: List<Space>, docs: List<Doc>, picture: (Doc) -> ByteArray?, now: Long = System.currentTimeMillis(),
    sender: Identity? = null, sign: ((ByteArray) -> ByteArray)? = null, note: String = "",
) {
    java.util.zip.ZipOutputStream(out).use { zip ->
        val packed = ArrayList<Doc>()
        val pics = LinkedHashMap<String, ByteArray>()
        for (d in docs) {
            val bytes = runCatching { picture(d) }.getOrNull()
            val name = if (bytes != null && bytes.isNotEmpty()) "files/" + d.id.filter { it.isLetterOrDigit() || it == '-' }.take(80) + ".jpg" else ""
            if (name.isNotEmpty()) pics[name] = bytes!!
            // the first owner's stamp stays as it is; a document of the sender's own gets the sender's stamp
            val stamped = if (d.owner.isBlank() && sender != null) d.copy(owner = sender.name, ownerKey = sender.fingerprint) else d
            packed.add(stamped.copy(photoPath = name, thumbPath = "", sender = "", senderKey = "", received = 0, signed = false))
        }
        val manifest = JSONObject().put("format", PACK_FORMAT).put("version", 2).put("created", now)
            .put("spaces", JSONArray().apply { spaces.forEach { put(it.toJson()) } })
            .put("docs", JSONArray().apply { packed.forEach { put(it.toJson()) } })
            .put("files", JSONObject().apply { pics.forEach { (n, b) -> put(n, hex(sha256(b))) } })
        if (sender != null) manifest.put("sender", JSONObject().put("name", sender.name).put("key", sender.fingerprint).put("email", sender.email))
        if (note.isNotBlank()) manifest.put("note", note.take(NOTE_MAX))
        val manifestBytes = manifest.toString().toByteArray(Charsets.UTF_8)
        zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
        zip.write(manifestBytes)
        zip.closeEntry()
        if (sender != null && sign != null) {
            val sig = JSONObject().put("alg", "SHA256withECDSA")
                .put("publicKey", java.util.Base64.getEncoder().encodeToString(sender.publicKey))
                .put("signature", java.util.Base64.getEncoder().encodeToString(sign(manifestBytes)))
            zip.putNextEntry(java.util.zip.ZipEntry("signature.json"))
            zip.write(sig.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        for ((name, bytes) in pics) {
            zip.putNextEntry(java.util.zip.ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
}

/** Reads a pack. Unknown or oddly named entries are ignored; sizes are capped. Throws when it is not a Stow pack. */
fun readPack(input: java.io.InputStream): Pack {
    var manifestBytes: ByteArray? = null
    var signature: JSONObject? = null
    val files = HashMap<String, ByteArray>()
    var total = 0L
    java.util.zip.ZipInputStream(input).use { zip ->
        while (true) {
            val e = zip.nextEntry ?: break
            if (e.isDirectory) continue
            val bytes = readCapped(zip, PACK_MAX_ENTRY.toInt())
            total += bytes.size
            if (total > PACK_MAX_TOTAL) error("The file is too large")
            when {
                e.name == "manifest.json" -> manifestBytes = bytes
                e.name == "signature.json" -> signature = runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrNull()
                PACK_FILE.matches(e.name) -> files[e.name] = bytes
            }
        }
    }
    val mb = manifestBytes ?: error("This is not a Stow file")
    val m = runCatching { JSONObject(mb.toString(Charsets.UTF_8)) }.getOrNull() ?: error("This is not a Stow file")
    if (m.optString("format") != PACK_FORMAT) error("This is not a Stow file")
    val senderObj = m.optJSONObject("sender")
    var signed = false
    var senderKey = senderObj?.optString("key") ?: ""
    val sig = signature
    if (sig != null) {
        val pub = runCatching { java.util.Base64.getDecoder().decode(sig.optString("publicKey")) }.getOrNull() ?: error("The sender's signature is damaged")
        val ok = verifySignature(pub, mb, runCatching { java.util.Base64.getDecoder().decode(sig.optString("signature")) }.getOrDefault(ByteArray(0)))
        if (!ok) error("The file was changed after it was signed")
        senderKey = fingerprint(pub)
        // every picture must be the one the sender signed for
        val hashes = m.optJSONObject("files") ?: JSONObject()
        for ((n, b) in files) if (hashes.optString(n) != hex(sha256(b))) error("A picture in the file was changed after it was signed")
        for (n in hashes.keys()) if (n !in files) error("A picture is missing from the file")
        signed = true
    }
    val sp = m.optJSONArray("spaces") ?: JSONArray()
    val ds = m.optJSONArray("docs") ?: JSONArray()
    return Pack(
        m.optLong("created"),
        (0 until sp.length()).map { Space.fromJson(sp.getJSONObject(it)) },
        (0 until ds.length()).map { Doc.fromJson(ds.getJSONObject(it)) },
        files,
        sender = senderObj?.optString("name") ?: "",
        senderKey = senderKey,
        signed = signed,
        note = m.optString("note").take(NOTE_MAX),
        senderEmail = senderObj?.optString("email")?.trim()?.lowercase() ?: "",
    )
}

/** How a pack joins this phone's documents: spaces matched by name, documents already here skipped. */
data class ImportPlan(val newSpaces: List<Space>, val docs: List<Doc>, val skipped: Int, val spaceIds: Set<String>)

fun planImport(pack: Pack, have: List<Space>, haveIds: Set<String>, now: Long = System.currentTimeMillis()): ImportPlan {
    val newSpaces = ArrayList<Space>()
    val map = HashMap<String, String>()
    for (s in pack.spaces) {
        val same = (have + newSpaces).firstOrNull { tagOf(it.name) == tagOf(s.name) || it.id == s.id && s.id == DEFAULT_SPACE }
        if (same != null) map[s.id] = same.id
        else {
            val id = if ((have + newSpaces).any { it.id == s.id }) java.util.UUID.randomUUID().toString() else s.id
            val ns = Space(id, s.name, (have.size + newSpaces.size) % 6)
            newSpaces.add(ns); map[s.id] = id
        }
    }
    val docs = pack.docs.filter { it.id !in haveIds }.map {
        it.copy(space = map[it.spaceId()] ?: DEFAULT_SPACE, sender = pack.sender, senderKey = pack.senderKey, received = now, signed = pack.signed)
    }
    return ImportPlan(newSpaces, docs, pack.docs.size - docs.size, docs.map { it.spaceId() }.toSet())
}


// ---------- History: what was sent to and received from each person ----------

object Status {
    const val SENT = "sent"            // locked to their phone, or with a passphrase
    const val WAITING = "waiting"      // sent before they joined; they can open it after approval
    const val APPROVED = "approved"    // the owner let them in
    const val OPENED = "opened"        // received and added here
    const val ASKED = "asked"          // received before this phone joined; waiting for the sender
}

/** One file sent to, or received from, one person. Shown as a bubble in that person's thread. */
data class Event(
    val id: String, val email: String, val name: String, val outgoing: Boolean, val time: Long,
    val title: String, val tags: String, val count: Int, val note: String, val status: String, val fileId: String,
    /** Received files: the documents they added, so the owner can ask about just these. */
    val docs: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("email", email).put("name", name).put("out", outgoing).put("time", time)
        .put("title", title).put("tags", tags).put("count", count).put("note", note).put("status", status).put("fileId", fileId)
        .put("docs", org.json.JSONArray(docs))

    companion object {
        fun fromJson(o: JSONObject) = Event(
            o.optString("id"), o.optString("email"), o.optString("name"), o.optBoolean("out"), o.optLong("time"), o.optString("title"),
            o.optString("tags"), o.optInt("count"), o.optString("note"), o.optString("status"), o.optString("fileId"),
            o.optJSONArray("docs")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
        )
    }
}

/** A person in the list: the latest thing that happened with them comes first. */
data class Contact(val email: String, val name: String, val last: Event?, val waitingApproval: Int)

fun contactsFrom(events: List<Event>, emails: Collection<String>, asks: Map<String, Int>): List<Contact> {
    val all = (events.map { it.email } + emails + asks.keys).map { it.trim().lowercase() }.filter { it.contains('@') }.toSet()
    return all.map { e ->
        val mine = events.filter { it.email == e }
        val name = mine.filter { !it.outgoing && it.name.isNotBlank() }.maxByOrNull { it.time }?.name ?: e.substringBefore('@')
        Contact(e, name, mine.maxByOrNull { it.time }, asks[e] ?: 0)
    }.sortedWith(compareByDescending<Contact> { it.waitingApproval }.thenByDescending { it.last?.time ?: 0L }.thenBy { it.email })
}

// ---------- Machine-readable zone (ICAO 9303): passports and ID cards from any country ----------

/** What the machine-readable lines at the bottom of a passport or ID card say, checked by their check digits. */
data class Mrz(
    val kind: DocType, val country: String, val number: String, val surname: String, val given: String,
    val nationality: String, val birth: LocalDate?, val sex: String, val expiry: LocalDate?,
    /** Which of the number, birth date and expiry passed their check digit. */
    val numberOk: Boolean = true, val birthOk: Boolean = true, val expiryOk: Boolean = true,
) {
    /** Names are read from the zone by code; numbers and dates are confirmed only by their check digit or the printed text. */
    fun facts(text: String = ""): List<Fact> {
        val printed = findDates(text)
        return listOfNotNull(
            Fact("Surname", surname, true).takeIf { surname.isNotBlank() },
            Fact("Given names", given, true).takeIf { given.isNotBlank() },
            Fact("Document number", number, numberOk).takeIf { number.isNotBlank() },
            Fact("Nationality", nationality, true).takeIf { nationality.isNotBlank() },
            birth?.let { Fact("Date of birth", it.toString(), birthOk || it in printed) },
            Fact("Sex", sex, true).takeIf { sex == "F" || sex == "M" },
            expiry?.let { Fact("Expiry date", it.toString(), expiryOk || it in printed) },
            Fact("Issuing country", country, true).takeIf { country.isNotBlank() && country != nationality },
        )
    }
}

/** A zone whose check digits fail can still be well formed (sample cards, a misread digit): its dates and codes make sense. */
private fun wellFormed(birth: LocalDate?, sex: Char, nat: String) = birth != null && sex in "MF<" && nat.trim('<').length == 3 && nat.all { it in 'A'..'Z' || it == '<' }

private fun mrzValue(c: Char): Int = when (c) { in '0'..'9' -> c - '0'; in 'A'..'Z' -> c - 'A' + 10; else -> 0 }

/** ICAO check digit: weights 7, 3, 1. */
fun mrzCheck(field: String): Int = field.mapIndexed { i, c -> mrzValue(c) * intArrayOf(7, 3, 1)[i % 3] }.sum() % 10

private fun ok(field: String, check: Char) = check.isDigit() && mrzCheck(field) == check - '0'

private fun mrzDate(yymmdd: String, past: Boolean): LocalDate? {
    if (yymmdd.length != 6 || !yymmdd.all { it.isDigit() }) return null
    val yy = yymmdd.take(2).toInt()
    val now = LocalDate.now().year % 100
    val year = if (past) (if (yy > now) 1900 + yy else 2000 + yy) else 2000 + yy
    return runCatching { LocalDate.of(year, yymmdd.substring(2, 4).toInt(), yymmdd.substring(4, 6).toInt()) }.getOrNull()
}

private fun mrzNames(s: String): Pair<String, String> {
    val parts = s.trim('<').split("<<", limit = 2)
    val clean = { x: String -> x.replace('<', ' ').trim().replace(Regex("\\s+"), " ") }
    return clean(parts[0]) to clean(parts.getOrElse(1) { "" })
}

/**
 * Finds and reads the machine-readable zone in [text]. Two of its three check digits (document number,
 * birth date, expiry date) must agree, so a misread zone is ignored instead of trusted.
 */
fun parseMrz(text: String): Mrz? {
    val lines = text.lines().map { l -> l.uppercase().replace('«', '<').replace(" ", "").filter { it in 'A'..'Z' || it in '0'..'9' || it == '<' } }
        .filter { it.length >= 28 && it.count { c -> c == '<' } >= 2 }
    for (i in lines.indices) {
        val a = lines[i]; val b = lines.getOrNull(i + 1) ?: continue
        // passport (two lines of 44) or a two-line card (two lines of 36)
        if (a.length >= 34 && b.length >= 34 && a[0] in "PIACV") {
            val w = if (a.length >= 42) 44 else 36
            val l1 = a.padEnd(w, '<').take(w); val l2 = b.padEnd(w, '<').take(w)
            val checks = listOf(ok(l2.substring(0, 9), l2[9]), ok(l2.substring(13, 19), l2[19]), ok(l2.substring(21, 27), l2[27]))
            if (checks.count { it } >= 2 || wellFormed(mrzDate(l2.substring(13, 19), true), l2[20], l2.substring(10, 13))) {
                val (sur, given) = mrzNames(l1.substring(5))
                return Mrz(
                    if (l1[0] == 'P') DocType.PASSPORT else DocType.ID_CARD, l1.substring(2, 5).trim('<'), l2.substring(0, 9).trim('<'),
                    sur, given, l2.substring(10, 13).trim('<'), mrzDate(l2.substring(13, 19), true), l2[20].toString(), mrzDate(l2.substring(21, 27), false),
                    checks[0], checks[1], checks[2],
                )
            }
        }
        // ID card: three lines of 30
        val c = lines.getOrNull(i + 2) ?: continue
        if (a[0] in "IAC" && b.length >= 28) {
            val l1 = a.padEnd(30, '<').take(30); val l2 = b.padEnd(30, '<').take(30); val l3 = c.padEnd(30, '<').take(30)
            val checks = listOf(ok(l1.substring(5, 14), l1[14]), ok(l2.substring(0, 6), l2[6]), ok(l2.substring(8, 14), l2[14]))
            if (checks.count { it } >= 2 || wellFormed(mrzDate(l2.substring(0, 6), true), l2[7], l2.substring(15, 18))) {
                val (sur, given) = mrzNames(l3)
                return Mrz(
                    DocType.ID_CARD, l1.substring(2, 5).trim('<'), l1.substring(5, 14).trim('<'), sur, given,
                    l2.substring(15, 18).trim('<'), mrzDate(l2.substring(0, 6), true), l2[7].toString(), mrzDate(l2.substring(8, 14), false),
                    checks[0], checks[1], checks[2],
                )
            }
        }
    }
    return null
}

// ---------- Labels printed above their values (bilingual cards) ----------

private val STACKED_LABELS = setOf(
    "name", "full name", "surname", "given names", "given name", "sex", "gender", "date of birth", "birth date", "place of birth",
    "nationality", "period of validity", "valid until", "date of expiry", "expiry date", "date of issue", "issue date",
    "id no", "id number", "document no", "document number", "card no", "address", "authority", "issuing authority",
)

/** The Latin part of a bilingual label ("姓名 / Name" -> "Name"), lower case and without end dots. */
private fun latinLabel(line: String): String =
    line.substringAfterLast('/').trim().trimEnd('.', ':', '：').lowercase().replace(Regex("\\s+"), " ")

/** "Name" on one line and the name on the next, as many cards print it. */
fun stackedFields(text: String): List<Fact> {
    val ls = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val out = ArrayList<Fact>()
    for (i in ls.indices) {
        val head = ls[i].substringBefore(" : ")
        val l = latinLabel(head)
        if (l !in STACKED_LABELS) continue
        // a value on the same row ("ID No. : 9111…") or on the next line
        val value = if (" : " in ls[i]) ls[i].substringAfter(" : ").trim() else ls.getOrNull(i + 1)?.takeIf { latinLabel(it) !in STACKED_LABELS } ?: continue
        if (value.isBlank()) continue
        val label = tidyLabel(head.substringAfterLast('/').trim().trimEnd(':', '：'))
        if (out.none { norm(it.label) == norm(label) }) out.add(Fact(label, value, true))
    }
    return out
}

/** One key for labels that mean the same: "ID No.", "ID number", "El/Sex" -> "sex". */
fun labelKey(label: String): String =
    tidyLabel(label).lowercase().replace("number", "no").filter { it.isLetterOrDigit() }

/** A detail that is only noise: its value repeats its label, or its label is one or two letters. */
fun isNoise(f: Fact): Boolean {
    val l = labelKey(f.label)
    return norm(f.label) == norm(f.value) || l == labelKey(f.value) || (l.length <= 2 && l !in setOf("id", "no"))
}
