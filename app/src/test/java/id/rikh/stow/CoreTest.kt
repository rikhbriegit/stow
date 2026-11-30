package id.rikh.stow

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CoreTest {
    private val passportText = """
        REPUBLIC OF EXAMPLE
        PASSPORT
        Surname DOE
        Given names JANE MARIE
        Passport No. X1234567
        Date of birth 14 MAR 1990
        Date of issue 02 JUN 2021
        Date of expiry 01 JUN 2031
    """.trimIndent()

    private val hotelText = """
        Harbour View Hotel
        Booking confirmation
        Confirmation code: HV-88213-QZ
        Guest: Jane Doe
        Check-in 2026-12-18  Check-out 2026-12-21
        Total paid EUR 412.50
    """.trimIndent()

    private fun doc(id: String, title: String, type: DocType, text: String, facts: List<Fact> = emptyList(), expires: String = "", at: Long = 0) =
        Doc(id, at, title, type, facts, expires, expires.isNotBlank(), text, "", "", "on-device")

    @Test fun normalisingAndMatching() {
        assertTrue(appearsIn("hv 88213 qz", hotelText))
        assertTrue(appearsIn("X1234567", passportText))
        assertFalse(appearsIn("X1234568", passportText))   // one digit off must not pass
        assertFalse(appearsIn("7", passportText))          // too short to mean anything
        assertFalse(appearsIn("HV-88213-QX", hotelText))   // a code never passes word by word
    }

    @Test fun datesFoundByCode() {
        val d = findDates(passportText)
        assertTrue(LocalDate.of(2031, 6, 1) in d)
        assertTrue(LocalDate.of(1990, 3, 14) in d)
        assertTrue(LocalDate.of(2026, 12, 18) in findDates(hotelText))
        assertEquals(setOf(LocalDate.of(2027, 4, 3), LocalDate.of(2027, 3, 4)), findDates("valid to 03/04/2027"))
        assertEquals(setOf(LocalDate.of(2027, 12, 25)), findDates("exp 25/12/2027"))   // only one valid reading
        assertEquals(setOf(LocalDate.of(2028, 8, 17)), findDates("Berlaku s/d 17 Agustus 2028"))
        assertEquals(setOf(LocalDate.of(2029, 1, 5)), findDates("January 5, 2029"))
        assertEquals(setOf(LocalDate.of(2030, 11, 12)), findDates("12NOV30"))
        assertTrue(findDates("room 12 pages 2020, tel 021-555-0199").isEmpty())
    }

    @Test fun extractionIsCheckedAgainstTheText() {
        val reply = """
            TYPE: passport
            TITLE: Jane Doe passport
            EXPIRES: 01 JUN 2031
            FACT: Passport number = X1234567
            FACT: Name = JANE MARIE DOE
            FACT: Issuing office = Springfield
            FACT: Date of birth = 14 MAR 1990
        """.trimIndent()
        val e = parseExtraction(reply, passportText)
        assertTrue(e.ok)
        assertEquals(DocType.PASSPORT, e.type)
        assertEquals("2031-06-01", e.expires)
        assertTrue(e.expiresVerified)
        assertTrue(e.facts.first { it.label == "Passport number" }.verified)
        assertTrue(e.facts.first { it.label == "Name" }.verified)             // every word is in the document, in another order
        assertFalse(e.facts.first { it.label == "Issuing office" }.verified)  // not in the document at all
    }

    @Test fun inventedExpiryIsNotVerified() {
        val e = parseExtraction("TYPE: passport\nTITLE: Passport\nEXPIRES: 01 JUN 2032", passportText)
        assertEquals("2032-06-01", e.expires)
        assertFalse(e.expiresVerified)
        val none = parseExtraction("**TYPE:** receipt\n**TITLE:** Shop receipt\nEXPIRES: none", "Shop 12.50")
        assertEquals(DocType.RECEIPT, none.type)
        assertEquals("", none.expires)
        assertFalse(parseExtraction("Sorry, I cannot help with that.", passportText).ok)
        assertEquals("Passport", parseExtraction("nothing useful", passportText).title)   // the word PASSPORT in the text sets the type
    }

    private val docs = listOf(
        doc("p", "Jane Doe passport", DocType.PASSPORT, passportText, listOf(Fact("Passport number", "X1234567", true)), "2031-06-01", 1),
        doc("h", "Harbour View booking", DocType.BOOKING, hotelText, listOf(Fact("Confirmation code", "HV-88213-QZ", true)), "", 2),
        doc("r", "Laptop receipt", DocType.RECEIPT, "TechStore\nLaptop 14 inch\nTotal 899.00\nSerial SN-55X-0091", emptyList(), "", 3),
    )

    @Test fun rankingPicksTheRightDocument() {
        assertEquals("h", rank("What is my hotel confirmation code?", docs).first().id)
        assertEquals("p", rank("when does my passport expire", docs).first().id)
        assertEquals("p", rank("kapan paspor saya habis berlaku", docs).first().id)
        assertEquals("r", rank("laptop serial number", docs).first().id)
        assertEquals("r", rank("zzzz", docs).first().id)   // nothing matches: newest first
    }

    // one whole-document passage per document, in order, so SOURCE numbers match the documents
    private val whole get() = docs.map { Passage(it, 0, corpus(it), true) }

    @Test fun answersAreConfirmedByCode() {
        val good = parseAnswer("ANSWER: Your confirmation code is HV-88213-QZ.\nVALUE: HV-88213-QZ\nSOURCE: 2", whole)
        assertTrue(good.found); assertTrue(good.verified); assertEquals("h", good.source?.doc?.id)

        val wrong = parseAnswer("ANSWER: Your confirmation code is HV-88213-QX.\nVALUE: HV-88213-QX\nSOURCE: 2", whole)
        assertTrue(wrong.found); assertFalse(wrong.verified)

        // right value, wrong source number: code finds the document that really holds it
        val fixed = parseAnswer("ANSWER: The code is HV-88213-QZ\nVALUE: HV-88213-QZ\nSOURCE: 3", whole)
        assertTrue(fixed.verified); assertEquals("h", fixed.source?.doc?.id)

        // a date the model rewrote in another format still confirms
        val date = parseAnswer("ANSWER: It expires on 1 June 2031.\nVALUE: 1 June 2031\nSOURCE: 1", docs.map { it.copy(expires = "") }.map { Passage(it, 0, corpus(it), true) })
        assertTrue(date.verified); assertEquals("p", date.source?.doc?.id)

        val none = parseAnswer("ANSWER: Not found in your documents.\nVALUE: NONE\nSOURCE: NONE", whole)
        assertTrue(none.readable); assertFalse(none.found); assertNull(none.source)
        assertFalse(parseAnswer("I think it might be something.", whole).readable)
    }

    @Test fun passagesRankAndPrompt() {
        assertEquals("h", rankPassages("What is my hotel confirmation code?", docs, 5).first().doc.id)
        assertEquals("p", rankPassages("when does my passport expire", docs, 5).first().doc.id)
        assertEquals("p", rankPassages("kapan paspor saya habis berlaku", docs, 5).first().doc.id)
        assertEquals("r", rankPassages("laptop serial number", docs, 5).first().doc.id)
        assertEquals("r", rankPassages("zzzz", docs, 5).first().doc.id)   // nothing matches: newest document first
        val ps = rankPassages("When does my passport expire?", docs, 5)
        val p = askPrompt("When does my passport expire?", ps, LocalDate.of(2026, 11, 24), 2600)
        assertTrue(p.contains("Today is 2026-11-24"))
        assertTrue(p.contains("[1] Jane Doe passport (Passport), valid until 2031-06-01"))
        assertTrue(p.trimEnd().endsWith("QUESTION: When does my passport expire?"))
        assertTrue(askPrompt("x", rankPassages("total", docs, 12), LocalDate.of(2026, 1, 1), 300).length < 1200)
        assertTrue(extractPrompt("x".repeat(9000)).length < EXTRACT_TEXT_CAP + 1200)
    }

    @Test fun fallbackLinesWithoutAModel() {
        val lines = matchingLines("confirmation code", rankPassages("confirmation code", docs, 5))
        assertTrue(lines.any { it.first.doc.id == "h" && it.second.contains("HV-88213-QZ") })
        assertTrue(matchingLines("the of my", rankPassages("the of my", docs, 5)).isEmpty())
    }

    @Test fun longDocumentsAnswerWithPageAndQuote() {
        // a 30-page manual: the answer sits on page 17, deep past anything a small model could read whole
        val pages = (1..30).map { n ->
            if (n == 17) "Appendectomy: preparation\nGive cefazolin 2 g IV within 60 minutes before the incision.\nMark the site with the patient awake."
            else "Section $n general ward guidance. " + "Keep records complete and legible. ".repeat(40)
        }
        val manual = Doc("m", 5, "Clinic surgical manual", DocType.MEDICAL, emptyList(), "", false, pages.joinToString(PAGE_BREAK.toString()), "", "", "on-device", space = "med", kind = "file")
        val ps = rankPassages("antibiotic before appendectomy incision", docs + manual, 5)
        assertEquals("m", ps.first().doc.id)
        assertEquals(17, ps.first().page)
        val prompt = askPrompt("antibiotic before appendectomy incision", ps, LocalDate.of(2026, 11, 24), 2600)
        assertTrue(prompt.contains("Clinic surgical manual (Medical), page 17"))
        assertTrue(prompt.length < 2600 + 900)
        val a = parseAnswer("ANSWER: Cefazolin 2 g IV within 60 minutes before the incision.\nVALUE: cefazolin 2 g IV\nSOURCE: 1", ps)
        assertTrue(a.verified)
        assertEquals(17, a.source?.page)
        assertTrue(a.quote.contains("within 60 minutes before the incision"))
        // the value is in the document but outside the passages shown: still found, on its real page
        val other = parseAnswer("ANSWER: Mark the site.\nVALUE: Mark the site with the patient awake\nSOURCE: 2", listOf(Passage(manual, 3, pagesOf(manual.text)[2], false)))
        assertTrue(other.verified); assertEquals(17, other.source?.page)
        assertTrue(chunk("word ".repeat(2000)).all { it.length <= PASSAGE_SIZE })
    }

    @Test fun spacesAndTags() {
        val spaces = listOf(Space(DEFAULT_SPACE, "Personal", 0), Space("med", "Medis", 1), Space("dis", "Penanganan Bencana", 2))
        assertEquals("#penangananbencana", spaces[2].tag)
        assertEquals("prosedur bedah" to setOf("med"), splitTags("#medis prosedur bedah", spaces))
        assertEquals("posko terdekat" to setOf("med", "dis"), splitTags("#Medis #penanganan posko terdekat", spaces))
        assertEquals("#unknown stays" .removePrefix("#") to emptySet<String>(), splitTags("#unknown stays", spaces))
        val d = doc("x", "X", DocType.OTHER, "")
        assertEquals(DEFAULT_SPACE, d.spaceId())
        val moved = Doc.fromJson(d.copy(space = "med", kind = "file").toJson())
        assertEquals("med", moved.space); assertEquals("file", moved.kind)
        assertEquals("photo", Doc.fromJson(org.json.JSONObject(d.toJson().toString()).apply { remove("kind") }).kind)
    }

    @Test fun expiryCountdown() {
        assertEquals(7L, daysUntil("2026-12-01", LocalDate.of(2026, 11, 24)))
        assertEquals(-1L, daysUntil("2026-11-23", LocalDate.of(2026, 11, 24)))
        assertNull(daysUntil("", LocalDate.of(2026, 11, 24)))
    }

    @Test fun jsonRoundTrip() {
        val d = docs[0].copy(photoPath = "/p.jpg", thumbPath = "/t.jpg")
        assertEquals(d, Doc.fromJson(org.json.JSONObject(d.toJson().toString())))
        val bare = doc("x", "Note", DocType.OTHER, "")
        assertEquals(bare, Doc.fromJson(org.json.JSONObject(bare.toJson().toString())))
    }

    @Test fun fileKinds() {
        assertEquals(FileKind.IMAGE, fileKind("image/jpeg", "a.bin"))
        assertEquals(FileKind.PDF, fileKind("application/octet-stream", "Ticket.PDF"))
        assertEquals(FileKind.DOCX, fileKind("application/vnd.openxmlformats-officedocument.wordprocessingml.document", null))
        assertEquals(FileKind.DOCX, fileKind(null, "lease.docx"))
        assertEquals(FileKind.TEXT, fileKind("text/plain", null))
        assertEquals(FileKind.IMAGE, fileKind("", "scan.heic"))
        assertEquals(FileKind.UNSUPPORTED, fileKind("application/msword", "old.doc"))
        assertEquals(FileKind.UNSUPPORTED, fileKind(null, null))
    }

    @Test fun wordFileText() {
        val xml = "<?xml version=\"1.0\"?><w:document><w:body>" +
            "<w:p><w:r><w:t>Tenancy agreement</w:t></w:r></w:p>" +
            "<w:p><w:r><w:t xml:space=\"preserve\">Tenant: Jane </w:t></w:r><w:r><w:t>Doe &amp; Co</w:t></w:r></w:p>" +
            "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Rent</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>1,200</w:t></w:r></w:p></w:tc></w:tr></w:tbl>" +
            "<w:p><w:r><w:t>Ends 30 June 2027</w:t></w:r></w:p></w:body></w:document>"
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("[Content_Types].xml")); z.write("<Types/>".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("word/document.xml")); z.write(xml.toByteArray()); z.closeEntry()
        }
        val text = docxText(bytes.toByteArray().inputStream())
        assertEquals(listOf("Tenancy agreement", "Tenant: Jane Doe & Co", "Rent", "1,200", "Ends 30 June 2027"), text.lines())
        assertTrue(findDates(text).contains(LocalDate.of(2027, 6, 30)))
        assertEquals("", docxText("not a zip".toByteArray().inputStream()))
    }

    // A fictional ID card as the recogniser returns it: label column and value column as separate blocks.
    private val cardLines = listOf(
        OcrLine("PROVINSI CONTOH", 300, 20, 700, 60),
        OcrLine("NIK", 40, 90, 120, 130), OcrLine(": 1234567890123456", 200, 88, 760, 132),
        OcrLine("Nama", 40, 150, 120, 180), OcrLine("Tempat/Tgl Lahir", 40, 190, 230, 220), OcrLine("Status Perkawinan", 40, 230, 250, 260),
        OcrLine(": BUDI SANTOSO", 260, 152, 560, 182), OcrLine(": SURAKARTA, 15-08-1990", 260, 191, 600, 221), OcrLine(": BELUM KAWIN", 260, 229, 520, 259),
        OcrLine("Kewarganegaraan", 40, 270, 240, 300), OcrLine(": WNI", 260, 270, 340, 300),
    )

    @Test fun columnsJoinIntoRows() {
        val text = layoutRows(cardLines)
        assertEquals(
            listOf("PROVINSI CONTOH", "NIK : 1234567890123456", "Nama : BUDI SANTOSO", "Tempat/Tgl Lahir : SURAKARTA, 15-08-1990",
                "Status Perkawinan : BELUM KAWIN", "Kewarganegaraan : WNI"),
            text.lines(),
        )
        val f = labelledFields(text)
        assertEquals("1234567890123456", f.first { it.label == "NIK" }.value)
        assertEquals("BUDI SANTOSO", f.first { it.label == "Nama" }.value)
        assertEquals("SURAKARTA, 15-08-1990", f.first { it.label == "Tempat/Tgl Lahir" }.value)
        assertTrue(labelledFields("Departs 10:30\nhttps://example.com").isEmpty())
    }

    @Test fun codeCorrectsTypeTitleAndLooseValues() {
        val text = layoutRows(cardLines)
        // what the small model produced on a real card: wrong type, a field label as the title, a mangled value
        val reply = "TYPE: passport\nTITLE: NIK\nEXPIRES: none\nFACT: DATE_OF_BIRTH = SURAKARTA 5 08 1990\nFACT: Full name = BUDI SANTOSO"
        val e = parseExtraction(reply, text)
        assertEquals(DocType.ID_CARD, e.type)
        assertEquals("ID card · BUDI SANTOSO", e.title)
        assertEquals("NIK", e.facts[0].label)
        assertTrue(e.facts.all { it.label != "Full name" })                 // already read from the card, not repeated
        val dob = e.facts.first { it.label == "Date of birth" }
        assertFalse(dob.verified)                                           // "5" is not "15": must not get a green mark
        assertTrue(e.facts.filter { it.label != "Date of birth" }.all { it.verified })
        // a correct type is left alone, and a real passport is not turned into an ID card
        assertEquals(DocType.PASSPORT, checkType(DocType.PASSPORT, passportText))
        assertEquals(DocType.PASSPORT, checkType(DocType.OTHER, "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<"))
    }

    @Test fun columnsWithoutColons() {
        // the recogniser often drops the thin ":"; a caption under the photo shares a row with a field
        val lines = listOf(
            OcrLine("NIK", 40, 90, 120, 130), OcrLine("1234567890123456", 210, 88, 760, 132),
            OcrLine("Nama", 40, 150, 110, 180), OcrLine("BUDI SANTOSO", 260, 152, 520, 182),
            OcrLine("Jenis kelamin", 40, 190, 200, 220), OcrLine("LAKI-LAKI", 260, 191, 400, 221),
            OcrLine("Gol. Darah", 560, 190, 680, 220), OcrLine("O", 720, 190, 740, 220),
            OcrLine("Agama", 40, 230, 120, 260), OcrLine(".ISLAM", 260, 231, 380, 261), OcrLine("KOTA CONTOH", 820, 232, 1000, 262),
            OcrLine("KARTU TANDA PENDUDUK", 300, 400, 800, 440),
        )
        val text = layoutRows(lines)
        val f = labelledFields(text)
        assertEquals("1234567890123456", f.first { it.label == "NIK" }.value)
        assertEquals("BUDI SANTOSO", f.first { it.label == "Nama" }.value)
        assertEquals("LAKI-LAKI", f.first { it.label == "Jenis kelamin" }.value)
        assertEquals("ISLAM", f.first { it.label == "Agama" }.value)
        assertTrue(text.lines().contains("KOTA CONTOH"))
        assertTrue(text.lines().contains("KARTU TANDA PENDUDUK"))
    }

    @Test fun turnedCardAndLookalikeDigits() {
        // the card is turned 4 degrees: values on the right sit lower than their labels
        val t = Math.tan(Math.toRadians(4.0))
        fun at(text: String, x: Int, y: Int, w: Int) = ((y + (x + w / 2.0) * t).toInt()).let { top -> OcrLine(text, x, top, x + w, top + 30, 4f) }
        val lines = listOf(
            at("NIK", 40, 100, 80), at(": 12345678901234S", 300, 100, 600),
            at("Nama", 40, 145, 80), at("BUDI SANTOSO", 300, 145, 300),
            at("Alamat", 40, 190, 100), at("JL. CONTOH NO. 5", 300, 190, 300),
        )
        val f = labelledFields(layoutRows(lines))
        assertEquals("123456789012345", f.first { it.label == "NIK" }.value.take(15))
        assertEquals("123456789012345", f.first { it.label == "NIK" }.value)
        assertEquals("BUDI SANTOSO", f.first { it.label == "Nama" }.value)
        assertEquals("JL. CONTOH NO. 5", f.first { it.label == "Alamat" }.value)
        assertEquals("KAWIN", fixDigits("KAWIN"))
        assertEquals("HV-88213-QZ", fixDigits("HV-88213-QZ"))
    }

    @Test fun cloudReadingIsComparedWithThePhone() {
        val phoneText = "NIK : 1234S67890\nNama : BUDI SANTOSO\nAgama : ISL AM"
        val reply = "TYPE: id_card\nTITLE: Identity card\nEXPIRES: none\nFACT: NIK = 1234567890\nFACT: Nama = BUDI SANTOSO\nFACT: Agama = ISLAM"
        val e = parseExtraction(reply, phoneText, readFromText = false)
        assertEquals(listOf("NIK", "Nama", "Agama"), e.facts.map { it.label })   // the cloud's reading, not the phone's
        assertEquals("1234567890", e.facts[0].value)
        assertFalse(e.facts[0].verified)   // the phone read it differently
        assertTrue(e.facts[1].verified)    // both read the same
        assertTrue(e.facts[2].verified)    // spaces aside, the same letters
        assertTrue(photoPrompt().contains("letter for letter"))
    }

    @Test fun photosAreSearchedAfterSavedDocuments() {
        val utc = java.time.ZoneId.of("UTC")
        val march = java.time.LocalDate.of(2026, 3, 12).atStartOfDay(utc).toInstant().toEpochMilli()
        val receipt = Indexed("content://media/1", Indexed.PHOTO, "IMG_0001.jpg", march, 1, "KOPI SENJA\nLatte 2x 56.000\nTOTAL 56.000\nTerima kasih")
        val shot = Indexed("content://media/2", Indexed.PHOTO, "Screenshot_2026.png", march, 1, "Boarding pass\nFlight GA 404\nSeat 12A")
        val file = Indexed("content://docs/3", Indexed.FILE, "lease.pdf", march, 1, "Tenancy agreement")
        assertEquals("Photo · 12 Mar 2026", libraryTitle(receipt, utc))
        assertEquals("Screenshot · 12 Mar 2026", libraryTitle(shot, utc))
        assertEquals("lease.pdf", libraryTitle(file, utc))
        val lib = listOf(receipt, shot, file).map { it.asDoc() }
        assertTrue(lib.all { it.isLibrary })
        assertEquals(Indexed.fromJson(receipt.toJson()), receipt)

        val all = docs + lib
        assertEquals("$LIB_PREFIX${receipt.uri}", rank("berapa total kopi kemarin", all).first().id)
        assertEquals("$LIB_PREFIX${shot.uri}", rank("which seat is my flight", all).first().id)
        // a question that only matches nothing falls back to saved documents, never to thousands of photos
        assertTrue(rank("zzz", all).none { it.isLibrary })
        // on equal score a saved document comes before a photo
        val savedTicket = doc("t", "Train ticket", DocType.TICKET, "Seat 12A coach 3")
        assertEquals("t", rank("seat 12A", listOf(lib[1], savedTicket)).first().id)
        // the answer code confirms values in a photo's text too
        val a = parseAnswer("ANSWER: The total was 56.000.\nVALUE: 56.000\nSOURCE: 1", passages(lib[0]))
        assertTrue(a.verified)
        assertTrue(a.source!!.doc.isLibrary)
    }

    @Test fun linkedFolderItemsBelongToTheirSpace() {
        val e = Indexed("content://docs/9", Indexed.FILE, "Obat.pdf", 1, 1, "Paracetamol 500 mg\u000CAmoxicillin 500 mg tiga kali sehari", "tree://Apotek", "apotek")
        assertEquals(e, Indexed.fromJson(e.toJson()))
        val d = e.asDoc()
        assertEquals("apotek", d.space); assertEquals("file", d.kind)
        val ps = rankPassages("amoxicillin berapa kali", listOf(d), 5)
        assertEquals(2, ps.first().page)
        // entries saved by the previous version still load, with no space
        assertEquals("", Indexed.fromJson(org.json.JSONObject().put("u", "x").put("t", "y")).space)
    }

    @Test fun aNameFindsEveryDocumentItIsIn() {
        fun f(n: String, text: String) = Indexed("u/$n", Indexed.FILE, n, 1, 1, text, "tree", "apotek").asDoc()
        val lib = listOf(
            f("milla-invoice.pdf", "Nomor Pesanan 5MKL41-4373\nUntuk: Millatul Maziyah"),
            f("milla-diagnosa.pdf", "Dr. Fitrah Afdhal\nPasien: Millatul Maziyah"),
            f("milla-biaya-dokter.pdf", "8J7RDX-8486\nUntuk: Millatul Maziyah NPWP"),
            f("avicenna-diagnosa.pdf", "Dr. Eda Mirinda\nPasien: Avicenna"),
            f("CamScanner.PDF", "APOTEK HANKAM\nresep"),
        )
        assertTrue(isSearch("milla"))
        assertTrue(isSearch("invoice avicenna"))
        assertFalse(isSearch("berapa total biaya dokter milla"))
        assertFalse(isSearch("milla?"))
        val r = findDocs("milla", lib)
        assertEquals(3, r.size)
        assertTrue(r.all { it.first.doc.title.startsWith("milla") })
        assertTrue(r.first().second.isNotBlank())
        assertTrue(findDocs("zzz", lib).isEmpty())
    }

    @Test fun packsCarryASpaceToAnotherPhone() {
        val spaces = listOf(Space(DEFAULT_SPACE, "Personal", 0), Space("s1", "Posko Bencana", 1))
        val a = doc("a", "Evacuation map", DocType.OTHER, "Jalur evakuasi\u000CTitik kumpul lapangan").copy(space = "s1", kind = "file", photoPath = "/x/a.jpg")
        val b = doc("b", "Volunteer list", DocType.OTHER, "Relawan 12 orang").copy(space = "s1")
        val out = java.io.ByteArrayOutputStream()
        writePack(out, spaces.drop(1), listOf(a, b), picture = { d -> if (d.id == "a") byteArrayOf(1, 2, 3) else null }, now = 42)
        val pack = readPack(out.toByteArray().inputStream())
        assertEquals(42L, pack.created)
        assertEquals(listOf("a", "b"), pack.docs.map { it.id })
        assertEquals("files/a.jpg", pack.docs[0].photoPath)
        assertArrayEquals(byteArrayOf(1, 2, 3), pack.files["files/a.jpg"])
        assertEquals("", pack.docs[1].photoPath)
        assertEquals(2, pagesOf(pack.docs[0].text).size)

        // the other phone has a space with the same name under another id, and already holds "b"
        val there = listOf(Space(DEFAULT_SPACE, "Personal", 0), Space("zz", "posko bencana", 3))
        val plan = planImport(pack, there, setOf("b"))
        assertTrue(plan.newSpaces.isEmpty())
        assertEquals(listOf("a"), plan.docs.map { it.id })
        assertEquals("zz", plan.docs[0].space)
        assertEquals(1, plan.skipped)
        // a phone without that space gets it created
        val fresh = planImport(pack, listOf(Space(DEFAULT_SPACE, "Personal", 0)), emptySet())
        assertEquals(listOf("Posko Bencana"), fresh.newSpaces.map { it.name })
        assertEquals(fresh.newSpaces[0].id, fresh.docs[0].space)

        assertTrue(isPackName("Stow-Apotek-2026-11-24.stow", "application/octet-stream"))
        assertFalse(isPackName("resep.pdf", "application/pdf"))
        assertThrows(IllegalStateException::class.java) { readPack("not a zip".toByteArray().inputStream()) }
        // a zip that is not a Stow pack, with a path that tries to escape, is refused
        val bad = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bad).use { z -> z.putNextEntry(java.util.zip.ZipEntry("../evil.txt")); z.write(1); z.closeEntry() }
        assertThrows(IllegalStateException::class.java) { readPack(bad.toByteArray().inputStream()) }
    }

    @Test fun sentDocumentsCarryOwnerAndSignedSender() {
        val kp = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val sign = { data: ByteArray -> java.security.Signature.getInstance("SHA256withECDSA").run { initSign(kp.private); update(data); sign() } }
        val rikh = Identity("Rikh", kp.public.encoded)
        val mine = doc("m", "Resep", DocType.MEDICAL, "Amoxicillin").copy(space = "s1")
        val fromBudi = doc("f", "Peta posko", DocType.OTHER, "Titik kumpul").copy(space = "s1", owner = "Budi", ownerKey = "AAAA BBBB CCCC", sender = "Budi", senderKey = "AAAA BBBB CCCC", signed = true)
        val out = java.io.ByteArrayOutputStream()
        writePack(out, listOf(Space("s1", "Posko", 1)), listOf(mine, fromBudi), picture = { if (it.id == "m") byteArrayOf(9, 9) else null }, now = 7, sender = rikh, sign = sign)
        val bytes = out.toByteArray()
        val pack = readPack(bytes.inputStream())
        assertTrue(pack.signed)
        assertEquals("Rikh", pack.sender)
        assertEquals(rikh.fingerprint, pack.senderKey)
        assertEquals(14, rikh.fingerprint.length)
        // own document gets the sender's stamp; a forwarded one keeps its first owner
        assertEquals("Rikh", pack.docs[0].owner); assertEquals(rikh.fingerprint, pack.docs[0].ownerKey)
        assertEquals("Budi", pack.docs[1].owner)
        val plan = planImport(pack, listOf(Space(DEFAULT_SPACE, "Personal", 0)), emptySet(), now = 99)
        assertTrue(plan.docs.all { it.sender == "Rikh" && it.senderKey == rikh.fingerprint && it.signed && it.received == 99L })
        assertEquals("Budi", plan.docs[1].owner)
        assertTrue(Doc.fromJson(plan.docs[1].toJson()).isReceived)

        // change one byte of the picture: the import is refused
        val tampered = repack(bytes) { name, b -> if (name.startsWith("files/")) byteArrayOf(9, 8) else b }
        assertThrows(IllegalStateException::class.java) { readPack(tampered.inputStream()) }
        // change the manifest (claim another owner): refused
        val forged = repack(bytes) { name, b -> if (name == "manifest.json") b.toString(Charsets.UTF_8).replace("\"Rikh\"", "\"Mallory\"").toByteArray() else b }
        assertThrows(IllegalStateException::class.java) { readPack(forged.inputStream()) }
        // an unsigned file still opens, marked unsigned
        val plain = java.io.ByteArrayOutputStream().also { writePack(it, emptyList(), listOf(mine), picture = { null }) }
        assertFalse(readPack(plain.toByteArray().inputStream()).signed)
    }

    private fun repack(zip: ByteArray, change: (String, ByteArray) -> ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipInputStream(zip.inputStream()).use { zin ->
            java.util.zip.ZipOutputStream(out).use { zout ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val b = zin.readBytes()
                    zout.putNextEntry(java.util.zip.ZipEntry(e.name)); zout.write(change(e.name, b)); zout.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }

    @Test fun sharedFilesAreEncrypted() {
        val cost = Sealed.Cost(memoryKiB = 8192, passes = 1, lanes = 1)   // light for tests; real files use 64 MiB, 3 passes
        val rnd = java.util.Random(1)
        fun seal(data: ByteArray, pass: String) = java.io.ByteArrayOutputStream().also { Sealed.seal(data.inputStream(), it, pass.toCharArray(), cost = cost) }.toByteArray()
        fun open(data: ByteArray, pass: String) = java.io.ByteArrayOutputStream().also { Sealed.open(data.inputStream(), it, pass.toCharArray()) }.toByteArray()
        for (size in listOf(0, 10, (1 shl 20), (1 shl 20) * 2 + 12345)) {
            val plain = ByteArray(size).also { rnd.nextBytes(it) }
            val sealed = seal(plain, "kx7p-m2qa-9vtn")
            assertTrue(Sealed.isSealed(sealed))
            assertArrayEquals("size $size", plain, open(sealed, "kx7p-m2qa-9vtn"))
        }
        val plain = ByteArray((1 shl 20) * 2 + 99).also { rnd.nextBytes(it) }
        val sealed = seal(plain, "correct horse battery")
        // the passphrase and the content are not visible in the file
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("correct horse"))
        assertThrows(Sealed.WrongPassphrase::class.java) { open(sealed, "wrong horse battery") }
        // one flipped bit anywhere after the header fails
        val flipped = sealed.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        assertThrows(Sealed.WrongPassphrase::class.java) { open(flipped, "correct horse battery") }
        // cutting off the last segment fails, even though every remaining segment is intact
        val firstTwo = run {
            val headerLen = Sealed.readHeader(java.io.DataInputStream(sealed.inputStream())).bytes.size
            var pos = headerLen
            repeat(2) { val len = java.nio.ByteBuffer.wrap(sealed, pos, 4).int; pos += 4 + len }
            sealed.copyOf(pos)
        }
        assertThrows(Sealed.WrongPassphrase::class.java) { open(firstTwo, "correct horse battery") }
        // a different salt each time: the same file sealed twice looks different
        assertFalse(seal(plain.copyOf(100), "p").contentEquals(seal(plain.copyOf(100), "p")))
        val suggestion = Sealed.suggestPassphrase()
        assertEquals(29, suggestion.length)
        assertTrue(suggestion.none { it in "01lio" })
    }

    @Test fun filesLockedForPeopleOpenOnlyWithTheirKey() {
        val cost = Sealed.Cost(memoryKiB = 8192, passes = 1, lanes = 1)
        fun pair() = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val asep = pair(); val budi = pair(); val stranger = pair()
        fun recipient(k: java.security.KeyPair) = Sealed.Recipient(fingerprint(k.public.encoded), k.public.encoded)
        fun agreeWith(k: java.security.KeyPair) = { eph: ByteArray ->
            val peer = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(eph))
            javax.crypto.KeyAgreement.getInstance("ECDH").run { init(k.private); doPhase(peer, true); generateSecret() }
        }
        val plain = ByteArray((1 shl 20) + 777).also { java.util.Random(3).nextBytes(it) }
        val sealed = java.io.ByteArrayOutputStream().also { Sealed.seal(plain.inputStream(), it, null, listOf(recipient(asep), recipient(budi)), cost) }.toByteArray()

        fun openAs(k: java.security.KeyPair): ByteArray {
            val inp = java.io.DataInputStream(sealed.inputStream().buffered())
            val h = Sealed.readHeader(inp)
            val key = Sealed.unlockWithKey(h, fingerprint(k.public.encoded), k.public.encoded, agreeWith(k))
            return java.io.ByteArrayOutputStream().also { Sealed.decryptBody(h, inp, it, key) }.toByteArray()
        }
        assertArrayEquals(plain, openAs(asep))
        assertArrayEquals(plain, openAs(budi))
        assertThrows(Sealed.NotForThisPhone::class.java) { openAs(stranger) }
        // the header says who it is for, and that no passphrase opens it
        val h = Sealed.readHeader(java.io.DataInputStream(sealed.inputStream()))
        assertEquals(setOf(fingerprint(asep.public.encoded), fingerprint(budi.public.encoded)), h.recipients.toSet())
        assertFalse(h.hasPassphrase)
        assertThrows(Sealed.WrongPassphrase::class.java) { Sealed.unlockWithPassphrase(h, "anything".toCharArray()) }
        // a stranger who knows Asep's fingerprint cannot pose as him: the key agreement differs
        assertThrows(Sealed.NotForThisPhone::class.java) {
            val inp = java.io.DataInputStream(sealed.inputStream().buffered())
            val hh = Sealed.readHeader(inp)
            Sealed.unlockWithKey(hh, fingerprint(asep.public.encoded), asep.public.encoded, agreeWith(stranger))
        }
        // locked for a person and with a passphrase: either opens it
        val both = java.io.ByteArrayOutputStream().also { Sealed.seal(plain.inputStream(), it, "fallback pass".toCharArray(), listOf(recipient(asep)), cost) }.toByteArray()
        assertArrayEquals(plain, java.io.ByteArrayOutputStream().also { Sealed.open(both.inputStream(), it, "fallback pass".toCharArray()) }.toByteArray())
        // swapping a recipient's wrapped key in the header breaks every segment
        val bad = sealed.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) {
            val inp = java.io.DataInputStream(bad.inputStream().buffered())
            val hh = Sealed.readHeader(inp)
            val key = Sealed.unlockWithKey(hh, fingerprint(budi.public.encoded), budi.public.encoded, agreeWith(budi))
            Sealed.decryptBody(hh, inp, java.io.ByteArrayOutputStream(), key)
        }
    }

    @Test fun aFileSentBeforeTheRecipientJoinedOpensAfterApproval() {
        val cost = Sealed.Cost(memoryKiB = 8192, passes = 1, lanes = 1)
        fun pair() = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        fun agreeWith(k: java.security.KeyPair) = { eph: ByteArray ->
            val peer = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(eph))
            javax.crypto.KeyAgreement.getInstance("ECDH").run { init(k.private); doPhase(peer, true); generateSecret() }
        }
        val rikh = pair()
        val plain = "Stow pack".repeat(1000).toByteArray()
        val out = java.io.ByteArrayOutputStream()
        val sealed = Sealed.seal(plain.inputStream(), out, null, listOf(Sealed.Recipient(fingerprint(rikh.public.encoded), rikh.public.encoded)), cost,
            waiting = listOf("Vicen.Haidar@gmail.com"), senderEmail = "rikh.brie@gmail.com")
        val file = out.toByteArray()

        // the recipient's phone sees the file is for them and whom to ask, but cannot open it yet
        val h = Sealed.readHeader(java.io.DataInputStream(file.inputStream()))
        assertEquals(sealed.fileId, h.fileId)
        val w = h.waitingFor("vicen.haidar@gmail.com")!!
        assertEquals("rikh.brie@gmail.com", w.senderEmail)
        assertNull(h.waitingFor("someone.else@gmail.com"))
        assertFalse(h.hasPassphrase)

        // later Vicen joins (new key); Rikh's phone wraps the kept file key for that key
        val vicen = pair()
        val slip = Sealed.wrapFor(Sealed.Recipient(fingerprint(vicen.public.encoded), vicen.public.encoded), sealed.fileKey)
        val key = Sealed.unwrap(slip, vicen.public.encoded, agreeWith(vicen))
        val inp = java.io.DataInputStream(file.inputStream().buffered())
        val hh = Sealed.readHeader(inp)
        assertArrayEquals(plain, java.io.ByteArrayOutputStream().also { Sealed.decryptBody(hh, inp, it, key) }.toByteArray())
        // the slip is useless to anyone else
        val other = pair()
        assertThrows(Sealed.NotForThisPhone::class.java) { Sealed.unwrap(slip, other.public.encoded, agreeWith(other)) }
    }

    // fictional family card, read row by row; the relationship sits in a second table under the same row number
    private val familyCard = doc("kk", "Family card", DocType.OTHER,
        "KARTU KELUARGA No. 3201010101010001\nNama Kepala Keluarga ANDI PRATAMA\n" +
        "No Nama Lengkap | Jenis Kelamin | Tempat Lahir | Tanggal Lahir\n1 ANDI PRATAMA | LAKI-LAKI | BANDUNG | 02-03-1980\n" +
        "2 SITI RAHAYU | PEREMPUAN | BOGOR | 19-04-1983\n" +
        "No Status Perkawinan | Status Hubungan Dalam Keluarga | Kewarganegaraan | Nama Ayah | Nama Ibu\n" +
        "1 KAWIN | KEPALA KELUARGA | WNI | HADI | SARI\n2 KAWIN | ISTRI | WNI | DARMA | WATI")
    private val clinic = doc("cl", "siti-diagnosa.pdf", DocType.MEDICAL, "Name : Siti Rahayu Gender : Female DOB : 19/04/1983 (42 years) Doctor notes")

    @Test fun englishQuestionsFindIndonesianWords() {
        assertEquals("kk", rankPassages("What is the relationship between Andi and Siti?", listOf(clinic, familyCard), 3).first().doc.id)
        assertEquals("kk", rankPassages("who is the wife", listOf(clinic, familyCard), 3).first().doc.id)
    }

    @Test fun answerMustNotSayMoreThanItsPassage() {
        val ps = listOf(clinic, familyCard).map { Passage(it, 0, corpus(it), false) }
        // the value is real, but nothing there says "father": not confirmed
        val guess = parseAnswer("ANSWER: Andi is the father of Siti Rahayu.\nVALUE: 2 SITI RAHAYU | PEREMPUAN | BOGOR | 19-04-1983\nSOURCE: 1", ps,
            "What is the relationship between Andi and Siti?")
        assertFalse(guess.verified)
        assertEquals("kk", guess.source?.doc?.id)   // not the clinic note, which only shares the date
        // a claim the passage states, in the other language, is confirmed
        val wife = parseAnswer("ANSWER: Siti Rahayu is the wife.\nVALUE: ISTRI\nSOURCE: 2", ps, "What is the relationship between Andi and Siti?")
        assertTrue(wife.verified)
        assertTrue(wife.unsupported.isEmpty())
    }

    @Test fun contactsComeFromHistoryKeysAndAsks() {
        val ev = listOf(
            Event("1", "a@x.id", "Ana", true, 10, "Med", "#med", 2, "", Status.SENT, "f1"),
            Event("2", "a@x.id", "Ana", false, 30, "", "#kerja", 1, "for you", Status.OPENED, "f2", listOf("d1", "d2")),
        )
        val list = contactsFrom(ev, listOf("b@x.id"), mapOf("c@x.id" to 1))
        assertEquals(listOf("c@x.id", "a@x.id", "b@x.id"), list.map { it.email })
        assertEquals(30L, list.first { it.email == "a@x.id" }.last?.time)
        assertEquals(1, list.first().waitingApproval)
        assertEquals(ev[1], Event.fromJson(ev[1].toJson()))
    }

    @Test fun folderNamesComeFromCategoryDateAndPlace() {
        assertEquals("DISASTER-13022026-ACEH", folderName("DISASTER", java.time.LocalDate.of(2026, 2, 13), "Aceh"))
        assertEquals("EXPLORATION-25122025-GUNUNGLAWU", folderName("EXPLORATION", java.time.LocalDate.of(2025, 12, 25), " Gunung Lawu! "))
        val sp = Space("x", "MEDICAL-01012026-BOGOR", 3, "MEDICAL", "2026-01-01", "Bogor")
        assertEquals(sp, Space.fromJson(sp.toJson()))
        assertTrue(sp.isFolder)
        assertFalse(Space.fromJson(org.json.JSONObject().put("id", "p").put("name", "Personal")).isFolder)
    }

    // the state's own published sample licence, not a real person
    private val usLicence = "KANSAS DRIVER'S LICENSE USA KS\n4d LIC. NO. K12-34-5678 4a ISS 01/11/2017\n3 DOB 01/11/1966 4b EXP 01/11/2023\n1 SAMPLE\n2 CARON ELIZABETH\n8 123 NORTH STREET"

    @Test fun licencesFromAnyCountry() {
        val reply = "TYPE: vehicle\nTITLE: Driver's License\nEXPIRES: 01/11/2023\nFACT: Kansas = LICENSE\nFACT: License number = K12-34-5678 4 1sS\nFACT: Date of birth = 01/11/1966"
        val x = parseExtraction(reply, usLicence, readFromText = false)
        assertEquals(DocType.DRIVING, x.type)
        assertEquals("2023-01-11", x.expires)      // month first on a US card
        assertTrue(x.expiresVerified)
        assertEquals("K12-34-5678", x.facts.first { it.label == "License number" }.value)
        assertTrue(x.facts.none { it.value == "LICENSE" })
        // day first where the document shows it, and by default
        assertEquals(DateOrder.DAY_FIRST, dateOrder("Berlaku hingga 25-12-2030"))
        assertEquals(DateOrder.DAY_FIRST, dateOrder("Expiry 01/11/2023"))
        assertEquals(DateOrder.MONTH_FIRST, dateOrder("DOB 12/25/1990"))
        assertEquals("Jl. Mawar No 4", trimTrailingLabel("Jl. Mawar No 4"))
    }

    @Test fun passportZoneIsReadAndChecked() {
        // ICAO 9303 specimen
        val text = "PASSPORT\nP<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<\nL898902C36UTO7408122F1204159ZE184226B<<<<<10"
        val m = parseMrz(text)!!
        assertEquals(DocType.PASSPORT, m.kind)
        assertEquals("ERIKSSON", m.surname); assertEquals("ANNA MARIA", m.given)
        assertEquals("L898902C3", m.number); assertEquals("1974-08-12", m.birth.toString()); assertEquals("2012-04-15", m.expiry.toString())
        assertTrue(m.numberOk && m.birthOk && m.expiryOk)
        val x = parseExtraction("TYPE: other\nTITLE: x", text)
        assertEquals("2012-04-15", x.expires); assertTrue(x.expiresVerified)
        assertTrue(x.facts.all { it.verified })
    }

    @Test fun idCardZoneWithFailedChecksIsAmber() {
        // a specimen card whose zone does not pass its check digits
        val text = "02.03.1987\nIPRUS2414567891<<<<<<<<<<<<<<<\n8703021F2208138RUS<<<<<<<<<<<5\nALEKSANDROVA<<ALEKSANDRA<<<<<<"
        val x = parseExtraction("TYPE: passport\nTITLE: Identification", text)
        assertEquals(DocType.ID_CARD, x.type)
        assertEquals("ALEKSANDROVA", x.facts.first { it.label == "Surname" }.value)
        assertFalse(x.facts.first { it.label == "Document number" }.verified)
        assertTrue(x.facts.first { it.label == "Date of birth" }.verified)   // printed on the card as 02.03.1987
    }

    @Test fun bilingualLabelsAboveValues() {
        val text = "姓名 / Name\nZHENGJIAN, YANGBEN\n性别 / Sex\n女 / F\n国籍 / Nationality\n加拿大 / CAN\n有效期限 / Period of Validity\n2023.09.15 - 2033.09.14\n证件号码 / ID No. : 911124198108030024\nCHINA"
        val reply = "TYPE: passport\nTITLE: Chinese Identification Document\nEXPIRES: 2033.09.14\nFACT: China = CHINA\nFACT: El/Sex = 1981.08.03\nFACT: NA = CE\nFACT: ID number = ME34"
        val x = parseExtraction(reply, text)
        val f = x.facts.associate { it.label to it.value }
        assertEquals("ZHENGJIAN, YANGBEN", f["Name"])
        assertEquals(f.toString(), "911124198108030024", f["ID No."])
        assertEquals("女 / F", f["Sex"])
        assertTrue(x.facts.none { it.value == "CHINA" || it.value == "CE" || it.value == "ME34" || it.value == "1981.08.03" && it.label == "Sex" })
        assertEquals("2033-09-14", x.expires)
    }
}
