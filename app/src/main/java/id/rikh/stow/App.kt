package id.rikh.stow

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.time.LocalDate
import java.util.UUID

enum class Tab { HOME, DOCS, ASK, PEOPLE, SETTINGS }
enum class Net { OFFLINE, WIFI, CELLULAR }

sealed class Route {
    data object Tabs : Route()
    data object Capture : Route()
    data object Review : Route()
    data class Detail(val id: String, val page: Int = 0) : Route()
    data class LibraryItem(val uri: String, val page: Int = 0) : Route()
    data class Person(val email: String) : Route()
    data class Folder(val id: String) : Route()
}

class Store(dir: File) {
    private val file = File(dir, "documents.json")
    val docs = mutableStateListOf<Doc>()

    init {
        runCatching {
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) docs.add(Doc.fromJson(arr.getJSONObject(i)))
            }
        }
    }

    private val spaceFile = File(dir, "spaces.json")
    val spaces = mutableStateListOf<Space>()

    init {
        runCatching {
            if (spaceFile.exists()) {
                val arr = JSONArray(spaceFile.readText())
                for (i in 0 until arr.length()) spaces.add(Space.fromJson(arr.getJSONObject(i)))
            }
        }
        if (spaces.none { it.id == DEFAULT_SPACE }) spaces.add(0, Space(DEFAULT_SPACE, "Personal", 0))
    }

    fun space(id: String): Space = spaces.firstOrNull { it.id == id } ?: spaces.first()

    fun addSpace(name: String): Space {
        val clean = name.trim().take(48)
        spaces.firstOrNull { tagOf(it.name) == tagOf(clean) }?.let { return it }
        val s = Space(UUID.randomUUID().toString(), clean, spaces.size % SPACE_COLORS)
        spaces.add(s)
        saveSpaces()
        return s
    }

    /** A new folder named CATEGORY-DDMMYYYY-LOCATION; the same name twice opens the existing one. */
    fun addFolder(code: String, date: LocalDate, location: String): Space {
        val name = folderName(code, date, location)
        spaces.firstOrNull { tagOf(it.name) == tagOf(name) }?.let { return it }
        val cat = Category.of(code)
        val s = Space(UUID.randomUUID().toString(), name, cat?.color ?: (spaces.size % SPACE_COLORS), code, date.toString(), location.trim().take(40))
        spaces.add(s)
        saveSpaces()
        return s
    }

    /** Removes a space; its documents move to the default space. */
    fun removeSpace(id: String) {
        if (id == DEFAULT_SPACE) return
        spaces.removeAll { it.id == id }
        for (i in docs.indices) if (docs[i].space == id) docs[i] = docs[i].copy(space = DEFAULT_SPACE)
        saveSpaces(); save()
    }

    fun move(docId: String, spaceId: String) {
        val i = docs.indexOfFirst { it.id == docId }
        if (i >= 0) { docs[i] = docs[i].copy(space = spaceId); save() }
    }

    private fun saveSpaces() {
        runCatching { spaceFile.writeText(JSONArray().apply { spaces.forEach { put(it.toJson()) } }.toString()) }
    }

    fun add(d: Doc) { docs.add(0, d); save() }

    fun addAll(list: List<Doc>) { if (list.isNotEmpty()) { docs.addAll(0, list); save() } }

    fun addSpaceExact(s: Space) { if (spaces.none { it.id == s.id }) { spaces.add(s); saveSpaces() } }

    fun remove(id: String) {
        val d = docs.firstOrNull { it.id == id } ?: return
        docs.remove(d)
        runCatching { if (d.photoPath.isNotBlank()) File(d.photoPath).delete(); if (d.thumbPath.isNotBlank()) File(d.thumbPath).delete() }
        save()
    }

    /** Deletes several documents and their pictures in one save. */
    fun removeAll(ids: Collection<String>) {
        val gone = docs.filter { it.id in ids }
        docs.removeAll(gone)
        gone.forEach { d -> runCatching { if (d.photoPath.isNotBlank()) File(d.photoPath).delete(); if (d.thumbPath.isNotBlank()) File(d.thumbPath).delete() } }
        save()
    }

    private fun save() {
        runCatching { file.writeText(JSONArray().apply { docs.forEach { put(it.toJson()) } }.toString()) }
    }
}

class FactDraft(label: String, value: String) {
    var label by mutableStateOf(label)
    var value by mutableStateOf(value)
}

/** A document being added: read, organised, then checked by the owner before it is saved. */
class DocDraft {
    var photoPath by mutableStateOf("")
    var text by mutableStateOf("")
    var working by mutableStateOf(true)
    var stage by mutableStateOf("Reading the text on this phone…")
    var startedAt by mutableStateOf(0L)
    var note by mutableStateOf("")
    var title by mutableStateOf("")
    var type by mutableStateOf(DocType.OTHER)
    var expires by mutableStateOf("")
    var engine by mutableStateOf("")
    var modelReply by mutableStateOf("")
    var space by mutableStateOf(DEFAULT_SPACE)
    var kind by mutableStateOf("photo")
    val facts = mutableStateListOf<FactDraft>()
}

/** One question and its answer on the Ask tab. */
class QA(val question: String) {
    val id: String = UUID.randomUUID().toString()
    var running by mutableStateOf(true)
    var answer by mutableStateOf("")
    var value by mutableStateOf("")
    var sourceId by mutableStateOf<String?>(null)
    var sourceTitle by mutableStateOf("")
    var verified by mutableStateOf(false)
    var unsupported by mutableStateOf(emptyList<String>())
    var found by mutableStateOf(false)
    var engine by mutableStateOf("")
    var millis by mutableStateOf(0L)
    var note by mutableStateOf("")
    var page by mutableStateOf(0)
    var quote by mutableStateOf("")
    var spaces by mutableStateOf<List<String>>(emptyList())
    var lines by mutableStateOf<List<Pair<Passage, String>>>(emptyList())
    /** Every document that holds the words, whatever the model answered. */
    var results by mutableStateOf<List<Pair<Passage, String>>>(emptyList())
    var search by mutableStateOf(false)
    var cloudAsked by mutableStateOf(false)
    /** Asked about one received file: only its documents, and only on this phone. */
    var about by mutableStateOf<AskAbout?>(null)
}

/** "Ask about this file": the documents a person sent, kept on this phone. */
class AskAbout(val docIds: Set<String>, val label: String)

const val LOCAL_PASSAGES = 5
const val LOCAL_BUDGET = 2600
const val CLOUD_PASSAGES = 12
const val CLOUD_BUDGET = 12000
const val PDF_MAX_PAGES = 80
const val SPACE_COLORS = 6

/** Full camera resolution for reading text: small print on cards needs every pixel. */
const val OCR_MAX_SIDE = 4096

/** File types the in-app picker offers. */
val PICK_TYPES = arrayOf(
    "image/*", "application/pdf", "text/plain",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
)

class AppState(private val context: Context) {
    private val filesDir: File = context.filesDir
    private val prefs = context.getSharedPreferences("stow", Context.MODE_PRIVATE)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val store = Store(filesDir)
    val backStack = mutableStateListOf<Route>(Route.Tabs)
    var tab by mutableStateOf(Tab.HOME)
    var network by mutableStateOf(Net.OFFLINE)
    var modelStatus by mutableStateOf("Checking…")
    var modelReady by mutableStateOf(false)
    var draft by mutableStateOf(DocDraft())
    var saving by mutableStateOf(false)
    val qas = mutableStateListOf<QA>()

    /** Off by default. When on, the owner allows document text to be sent to Gemini in the cloud. */
    var cloudAssist by mutableStateOf(prefs.getBoolean("cloudAssist", false))
        private set

    init {
        scope.launch { Library.load(context) }
        scope.launch(Dispatchers.IO) { History.load(context) }
        scope.launch { syncPeople() }
        People.refresh()
        if (People.email.isNotBlank()) Checker.schedule(context)
    }

    /** Adds what was just opened to the sender's thread. */
    fun recordImport(fileId: String) {
        val i = Transfer.lastImport ?: return
        if (i.senderEmail.isBlank()) return
        if (fileId.isNotBlank()) History.events.firstOrNull { it.fileId == fileId && it.email == i.senderEmail }?.let { History.add(context, it.copy(status = Status.OPENED)) }
        History.add(context, Event((fileId.ifBlank { System.nanoTime().toString() }) + "_" + i.senderEmail, i.senderEmail, i.senderName, false,
            System.currentTimeMillis(), "${i.count} document${if (i.count == 1) "" else "s"}", i.tags, i.count, i.note, Status.OPENED, fileId, i.docIds))
        Transfer.lastImport = null
    }

    /** Checks for approval requests (as sender) and for keys that arrived (as recipient). */
    suspend fun syncPeople() {
        if (!online) return
        val n = People.sync(context) { f, key -> Transfer.lastImport = null; Transfer.openWithKey(context, store, f, key).also { recordImport(f.nameWithoutExtension) } }
        if (n.isNotBlank()) People.syncNote = n
    }

    val appContext: Context get() = context

    /** The space new documents go to; the last one used. */
    var currentSpace by mutableStateOf(prefs.getString("space", DEFAULT_SPACE) ?: DEFAULT_SPACE)
        private set

    fun chooseSpace(id: String) {
        currentSpace = id
        prefs.edit().putString("space", id).apply()
        draft.space = id
    }

    /** Spaces picked on the Ask tab; empty means everything. */
    val askSpaces = androidx.compose.runtime.mutableStateListOf<String>()

    /** Everything a question can search: saved documents first, then photos and files read in the background. */
    private fun searchable(): List<Doc> = store.docs.toList() + Library.docs

    /** Opens a search result, whether it is a saved document or a photo or file from the library. */
    fun open(id: String, page: Int = 0) {
        if (id.startsWith(LIB_PREFIX)) go(Route.LibraryItem(id.removePrefix(LIB_PREFIX), page)) else go(Route.Detail(id, page))
    }

    fun changeCloudAssist(on: Boolean) {
        cloudAssist = on
        prefs.edit().putBoolean("cloudAssist", on).apply()
    }

    private val online get() = network != Net.OFFLINE
    private fun localMode() = if (cloudAssist && online) Mode.LOCAL_THEN_CLOUD else Mode.LOCAL

    // ---------- navigation ----------

    fun go(r: Route) { backStack.add(r) }

    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else tab = Tab.HOME
    }

    fun toTabs(t: Tab) {
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        tab = t
    }

    /** Deletes a folder: its saved files go too, or move to Personal; linked albums and phone folders are unlinked. */
    fun deleteFolder(id: String, keepFiles: Boolean) {
        if (id == DEFAULT_SPACE) return
        if (!keepFiles) store.removeAll(store.docs.filter { it.spaceId() == id }.map { it.id })
        val c = context
        scope.launch {
            val albums = Library.albums(c).filter { Library.linked(c, it) == id }
            if (albums.isNotEmpty()) Library.setAlbums(c, Library.albums(c) - albums.toSet())
            albums.forEach { Library.link(c, it, "") }
            Library.folders(c).filter { Library.linked(c, it) == id }.forEach { Library.removeFolder(c, it) }
        }
        store.removeSpace(id)
        if (currentSpace == id) chooseSpace(DEFAULT_SPACE)
        askSpaces.remove(id)
        toTabs(Tab.HOME)
    }

    /** Home, then the folder's working page; new photos and files go into it. */
    fun openFolder(id: String) {
        toTabs(Tab.HOME)
        if (store.spaces.any { it.id == id }) { chooseSpace(id); go(Route.Folder(id)) }
    }

    /** Progress of adding several files at once; blank when idle. */
    var adding by mutableStateOf("")
    var addNote by mutableStateOf("")

    /**
     * Several photos or files into one folder at once. One file goes through the usual review; more are saved
     * straight away with the text read on this phone, named after the file, and stamped with the folder.
     */
    fun addFiles(uris: List<Uri>, spaceId: String) {
        if (uris.isEmpty()) return
        chooseSpace(spaceId)
        if (uris.size == 1) { importUri(uris.first(), ""); return }
        val sp = store.space(spaceId)
        scope.launch {
            var saved = 0
            for ((i, uri) in uris.withIndex()) {
                adding = "Adding ${i + 1} of ${uris.size}…"
                val name = displayName(uri) ?: "File ${i + 1}"
                val mime = context.contentResolver.getType(uri) ?: ""
                val kind = fileKind(mime, name)
                val id = UUID.randomUUID().toString()
                val doc = runCatching {
                    when (kind) {
                        FileKind.IMAGE -> {
                            val dest = newFile("jpg")
                            if (!withContext(Dispatchers.IO) { copyUriToFile(context, uri, dest) }) null
                            else {
                                val bmp = withContext(Dispatchers.IO) { loadUpright(dest.absolutePath, OCR_MAX_SIDE) }
                                val text = bmp?.let { runCatching { readText(it) }.getOrDefault("") } ?: ""
                                Triple(text, dest.absolutePath, "photo")
                            }
                        }
                        FileKind.PDF -> {
                            val pdf = newFile("pdf")
                            if (!withContext(Dispatchers.IO) { copyUriToFile(context, uri, pdf) }) null
                            else {
                                val first = File(pdf.absolutePath.removeSuffix(".pdf") + "_p1.jpg")
                                val pages = readPdfPages(pdf, PDF_MAX_PAGES, first, null) { p, n -> adding = "Adding ${i + 1} of ${uris.size}: page $p of $n…" }
                                withContext(Dispatchers.IO) { pdf.delete() }
                                Triple(pages.joinToString(PAGE_BREAK.toString()).trim(), if (first.exists()) first.absolutePath else "", "file")
                            }
                        }
                        FileKind.DOCX, FileKind.TEXT -> withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(uri)?.use { if (kind == FileKind.DOCX) docxText(it) else readCapped(it, 200_000).toString(Charsets.UTF_8) }
                        }?.let { Triple(it, "", "file") }
                        else -> null
                    }
                }.getOrNull() ?: continue
                val (text, photo, k) = doc
                val thumb = if (photo.isBlank()) "" else withContext(Dispatchers.IO) { makeThumb(photo, File(filesDir, "docs/thumb_$id.jpg")) }
                store.add(
                    Doc(
                        id = id, createdAt = System.currentTimeMillis(), title = name.substringBeforeLast('.').ifBlank { name },
                        type = DocType.OTHER, facts = emptyList(), expires = "", expiresVerified = false,
                        text = text, photoPath = photo, thumbPath = thumb, engine = "", space = spaceId, kind = k,
                        stamp = if (sp.isFolder) sp.name else "",
                    )
                )
                saved++
            }
            adding = ""
            addNote = "Added $saved of ${uris.size} to ${sp.name}." + if (saved < uris.size) " Some files could not be read." else ""
        }
    }

    fun refreshModel(download: Boolean) {
        scope.launch {
            val (text, ready) = Brain.status(download)
            modelStatus = text
            modelReady = ready
        }
    }

    // ---------- adding a document ----------

    private fun newFile(ext: String): File {
        val dir = File(filesDir, "docs").apply { mkdirs() }
        return File(dir, "doc_${System.currentTimeMillis()}.$ext")
    }

    fun newPhotoFile(): File = newFile("jpg")

    // ---------- sending to another phone ----------

    /** The name stamped on documents this phone sends. */
    var ownerName by mutableStateOf(prefs.getString("ownerName", "") ?: "")
        private set

    fun changeOwnerName(n: String) {
        ownerName = n.take(40)
        prefs.edit().putString("ownerName", ownerName.trim()).apply()
    }

    var transferBusy by mutableStateOf(false)
    var transferNote by mutableStateOf("")

    /** A received file waiting for its passphrase. */
    var pendingPack by mutableStateOf<Uri?>(null)
    var passphraseError by mutableStateOf("")

    /** Builds an encrypted .stow file of [spaceIds] (null: everything) and hands it to an e-mail app or the share sheet. */
    fun sendPack(spaceIds: Set<String>?, passphrase: CharArray?, people: List<People.Found> = emptyList(), byEmail: Boolean = false, note: String = "") {
        if (transferBusy) return
        if (ownerName.isBlank()) { transferNote = "Could not send: type your name first, so the other phone sees who sent it."; return }
        transferBusy = true
        transferNote = "Packing…"
        scope.launch {
            runCatching { Transfer.build(
                    context, store, spaceIds, ownerName.trim(), passphrase, people.flatMap { it.keys }, { transferNote = it },
                    waiting = if (People.email.isNotBlank()) people.filter { it.keys.isEmpty() }.map { it.email } else emptyList(),
                    note = note.trim(),
                ) }
                .onSuccess { built ->
                    val f = built.file
                    people.forEach { People.pin(context, it) }
                    val now = System.currentTimeMillis()
                    people.forEach { p ->
                        val st = if (p.keys.isEmpty() && passphrase == null) Status.WAITING else Status.SENT
                        History.add(context, Event("${built.fileId}_${p.email}", p.email, "", true, now, f.name, built.tags, built.count, note.trim(), st, built.fileId))
                    }
                    val who = people.filter { it.keys.isNotEmpty() }.joinToString(", ") { it.email }
                    val later = if (People.email.isNotBlank()) people.filter { it.keys.isEmpty() }.joinToString(", ") { it.email } else ""
                    transferNote = "Ready: ${f.name} (${f.length() / 1024} KB)" + (if (who.isNotBlank()) ". Locked for $who" else "") +
                        (if (passphrase != null) ", and with your passphrase." else ".") +
                        (if (later.isNotBlank()) " $later can open it after joining Stow and your approval here." else "")
                    if (byEmail) Transfer.email(context, f, people.map { it.email }) else Transfer.share(context, f)
                }
                .onFailure { transferNote = "Could not make the file: ${it.message ?: "unknown error"}" }
            transferBusy = false
        }
    }

    /** Opens a .stow file from another phone; an encrypted one first asks for its passphrase. */
    fun openPack(uri: Uri, passphrase: CharArray? = null) {
        if (transferBusy) return
        transferBusy = true
        transferNote = if (passphrase != null) "Decrypting…" else "Opening the Stow file…"
        toTabs(Tab.PEOPLE)
        scope.launch {
            try {
                Transfer.lastImport = null
                transferNote = Transfer.open(context, store, uri, passphrase)
                recordImport("")
                pendingPack = null
                passphraseError = ""
            } catch (e: Transfer.Waiting) {
                pendingPack = null
                History.add(context, Event("${e.fileId}_${e.sender}", e.sender, "", false, System.currentTimeMillis(), "A file sent before you joined", "", 0, "", Status.ASKED, e.fileId))
                transferNote = "Not open yet: this file was sent before you joined Stow. ${e.sender} has been asked to let this phone in; it opens by itself once they approve and both phones are online."
                PeopleSync.after(this@AppState)
            } catch (e: Transfer.NeedPassphrase) {
                if (e.hasPassphrase) {
                    pendingPack = uri
                    transferNote = if (e.forPeople > 0) "This file was locked for ${e.forPeople} other ${if (e.forPeople == 1) "phone" else "phones"}, not this one. It also has a passphrase: type it below."
                    else "This file is encrypted. Type the passphrase the sender gave you."
                } else {
                    pendingPack = null
                    val from = if (e.sender.isNotBlank()) " from ${e.sender}" else ""
                    val keys = if (e.forKeys.isNotEmpty()) " (key ${e.forKeys.joinToString(", ")})" else ""
                    transferNote = "Could not open it: this file$from is for someone else's phone$keys" +
                        (if (People.email.isBlank()) ". " + (if (e.hasWaiting) "If it was sent to your e-mail, sign in with Google and open it again." else "Sign in with Google, then ask the sender to send it to you.")
                        else ", not ${People.email} (key ${Me.agreeFingerprint()}). Check you opened the right file, or ask the sender to send it to you.")
                }
            } catch (e: Sealed.WrongPassphrase) {
                pendingPack = uri
                passphraseError = "Wrong passphrase, or the file was changed or damaged."
                transferNote = ""
            } catch (e: Throwable) {
                pendingPack = null
                transferNote = "Could not open it: ${e.message ?: "unknown error"}"
            }
            transferBusy = false
        }
    }

    /** A file picked in the app or shared into it from another app. */
    fun importUri(uri: Uri, mimeHint: String) {
        val mime = context.contentResolver.getType(uri) ?: mimeHint
        if (isPackName(displayName(uri), mime)) { openPack(uri); return }
        val kind = fileKind(context.contentResolver.getType(uri) ?: mimeHint, displayName(uri))
        fun fail(why: String) {
            startDraft().apply { working = false; note = why; title = "Untitled document" }
        }
        when (kind) {
            FileKind.UNSUPPORTED -> fail("Stow cannot read this kind of file yet. Use a photo, a PDF, a Word .docx or a text file.")
            FileKind.DOCX, FileKind.TEXT -> scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use {
                            if (kind == FileKind.DOCX) docxText(it) else readCapped(it, 200_000).toString(Charsets.UTF_8)
                        }
                    }.getOrNull()
                }
                if (text == null) fail("That file could not be opened.") else ingestText(text)
            }
            FileKind.IMAGE, FileKind.PDF -> {
                val pdf = kind == FileKind.PDF
                val dest = newFile(if (pdf) "pdf" else "jpg")
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { copyUriToFile(context, uri, dest) }
                    if (!ok) fail("That file could not be opened.")
                    else if (pdf) ingestPdf(dest) else ingestImage(dest.absolutePath)
                }
            }
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun startDraft(): DocDraft {
        val d = DocDraft()
        d.space = store.spaces.firstOrNull { it.id == currentSpace }?.id ?: DEFAULT_SPACE
        draft = d
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        go(Route.Review)
        return d
    }

    fun ingestImage(path: String) {
        val d = startDraft()
        d.photoPath = path
        scope.launch {
            val text = runCatching {
                val bmp = withContext(Dispatchers.IO) { loadUpright(path, OCR_MAX_SIDE) } ?: error("The photo could not be read")
                readText(bmp)
            }.getOrElse { d.note = "Text could not be read: ${it.message ?: "unknown error"}"; "" }
            organise(d, text)
        }
    }

    private fun ingestPdf(pdf: File) {
        val d = startDraft()
        d.kind = "file"
        scope.launch {
            val text = runCatching {
                val first = File(pdf.absolutePath.removeSuffix(".pdf") + "_p1.jpg")
                val pages = readPdfPages(pdf, PDF_MAX_PAGES, first, null) { i, n -> d.stage = "Reading page $i of $n on this phone…" }
                if (pages.isEmpty()) error("The PDF has no pages")
                if (first.exists()) d.photoPath = first.absolutePath
                withContext(Dispatchers.IO) { pdf.delete() }
                pages.joinToString(PAGE_BREAK.toString()).trim()
            }.getOrElse { d.note = "The PDF could not be read: ${it.message ?: "unknown error"}"; "" }
            organise(d, text)
        }
    }

    /** Text shared from another app (an e-mail, a chat message). */
    fun ingestText(shared: String) {
        val d = startDraft()
        d.kind = "file"
        scope.launch { organise(d, shared.trim().take(200_000)) }
    }

    private suspend fun organise(d: DocDraft, text: String) {
        d.text = text
        if (text.isBlank()) {
            if (d.note.isBlank()) d.note = "No text was found. You can still name the document and add details yourself."
            d.title = "Untitled document"
            d.working = false
            return
        }
        d.stage = "Organising the details…"
        val gen = Brain.generate(extractPrompt(text), localMode())
        d.modelReply = if (gen.ok) gen.text else (gen.error ?: "")
        if (gen.ok) {
            val e = parseExtraction(gen.text, text)
            d.title = e.title
            d.type = e.type
            d.expires = e.expires
            d.facts.clear()
            e.facts.forEach { d.facts.add(FactDraft(it.label, it.value)) }
            d.engine = gen.source
            if (!e.ok) d.note = "The model's reply could not be read. Fill in the details yourself."
        } else {
            d.title = fallbackTitle(text)
            d.note = "The model could not organise this document (${gen.error}) The text was still read and can be searched."
        }
        if (draft === d) d.working = false
    }

    private var cloudJob: kotlinx.coroutines.Job? = null

    /** Stops a cloud read that takes too long; what the phone read stays. */
    fun cancelCloudRead() {
        cloudJob?.cancel()
        cloudJob = null
        draft.working = false
        draft.note = "Stopped. The details read on this phone are kept."
    }

    /** The owner asked for it on this one document: the photo goes to Gemini in the cloud, which reads it itself. */
    fun readWithCloud() {
        val d = draft
        if (d.working || d.photoPath.isBlank()) return
        if (!online) { d.note = "Reading with Gemini needs a connection."; return }
        d.working = true
        d.note = ""
        d.stage = "Sending the photo to Gemini in the cloud…"
        d.startedAt = System.currentTimeMillis()
        cloudJob = scope.launch {
            val bmp = withContext(Dispatchers.IO) { loadUpright(d.photoPath, 3072) }
            val gen = if (bmp == null) Gen(false, error = "The photo could not be read.") else Brain.generate(photoPrompt(), Mode.CLOUD, bmp)
            d.modelReply = if (gen.ok) gen.text else gen.error
            if (gen.ok) {
                val e = parseExtraction(gen.text, d.text, readFromText = false)
                if (e.facts.isNotEmpty() || e.title.isNotBlank()) {
                    d.title = e.title
                    d.type = e.type
                    if (e.expires.isNotBlank()) d.expires = e.expires
                    d.facts.clear()
                    e.facts.forEach { d.facts.add(FactDraft(it.label, it.value)) }
                    d.engine = "cloud"
                } else d.note = "Gemini's reply could not be read. The details from the phone are kept."
            } else d.note = "Gemini could not read the photo: ${gen.error}"
            if (draft === d) d.working = false
        }
    }

    fun saveDraft() {
        val d = draft
        if (saving || d.working) return
        saving = true
        scope.launch {
            val id = UUID.randomUUID().toString()
            val thumb = if (d.photoPath.isBlank()) "" else withContext(Dispatchers.IO) { makeThumb(d.photoPath, File(filesDir, "docs/thumb_$id.jpg")) }
            val inText = findDates(d.text)
            val expiry = findDates(d.expires).let { c -> c.firstOrNull { it in inText } ?: c.firstOrNull() }
            store.add(
                Doc(
                    id = id, createdAt = System.currentTimeMillis(), title = d.title.trim().ifBlank { "Untitled document" }, type = d.type,
                    facts = d.facts.filter { it.label.isNotBlank() && it.value.isNotBlank() }
                        .map { Fact(it.label.trim(), it.value.trim(), appearsIn(it.value, d.text)) },
                    expires = expiry?.toString() ?: "", expiresVerified = expiry != null && expiry in inText,
                    text = d.text, photoPath = d.photoPath, thumbPath = thumb, engine = d.engine,
                    space = d.space, kind = d.kind, stamp = store.space(d.space).let { if (it.isFolder) it.name else "" },
                )
            )
            chooseSpace(d.space)
            saving = false
            draft = DocDraft()
            openFolder(d.space)
            go(Route.Detail(id))
        }
    }

    fun discardDraft() {
        val d = draft
        runCatching { if (d.photoPath.isNotBlank()) File(d.photoPath).delete() }
        draft = DocDraft()
        toTabs(tab)
    }

    // ---------- asking ----------

    /** What a question searches: the chosen spaces' documents, or everything (documents first, then photos and files). */
    private fun scopeFor(spaceIds: Collection<String>): List<Doc> =
        if (spaceIds.isEmpty()) searchable()
        else store.docs.filter { it.spaceId() in spaceIds } + Library.docs.filter { it.space in spaceIds }

    /** Set by "Ask about this file"; the next questions use only those documents, on this phone. */
    var askAbout by mutableStateOf<AskAbout?>(null)

    fun askAboutFile(e: Event) {
        val ids = e.docs.filter { id -> store.docs.any { it.id == id } }.toSet()
        askAbout = AskAbout(ids, "${e.count} document${if (e.count == 1) "" else "s"} from ${e.name.ifBlank { e.email }}${if (e.tags.isNotBlank()) " · ${e.tags}" else ""}")
        toTabs(Tab.ASK)
    }

    fun ask(question: String) {
        val (q, tagged) = splitTags(question.trim(), store.spaces)
        if (q.isEmpty()) return
        val qa = QA(q)
        val about = askAbout
        qa.about = about
        qa.spaces = if (about != null) emptyList() else (tagged + askSpaces).distinct()
        qas.add(0, qa)
        val docs = if (about != null) store.docs.filter { it.id in about.docIds } else scopeFor(qa.spaces)
        if (docs.isEmpty()) {
            qa.answer = if (qa.spaces.isEmpty()) "There is nothing to search yet. Add a document with the + button, or let Stow read your photos (Home)."
            else "There are no documents in ${qa.spaces.joinToString(", ") { store.space(it).tag }} yet."
            qa.running = false
            return
        }
        scope.launch {
            qa.results = withContext(Dispatchers.Default) { findDocs(q, docs) }
            if (isSearch(q)) {
                // a name or a few words: list where they appear, no model needed
                qa.search = true
                qa.running = false
                return@launch
            }
            val picked = withContext(Dispatchers.Default) { rankPassages(q, docs, LOCAL_PASSAGES) }
            if (picked.isEmpty()) { qa.running = false; return@launch }
            // someone else's documents stay on this phone: no cloud fallback
            val gen = Brain.generate(askPrompt(q, picked, LocalDate.now(), LOCAL_BUDGET), if (about != null) Mode.LOCAL else localMode())
            fill(qa, gen, picked, q)
        }
    }

    /** The owner asks the cloud model for a second, deeper look. Sends up to [CLOUD_PASSAGES] passages. */
    fun askCloud(qa: QA) {
        if (qa.running || !cloudAssist || !online || qa.about != null) return
        val docs = scopeFor(qa.spaces)
        qa.running = true
        qa.cloudAsked = true
        scope.launch {
            val picked = withContext(Dispatchers.Default) { rankPassages(qa.question, docs, CLOUD_PASSAGES) }
            val gen = Brain.generate(askPrompt(qa.question, picked, LocalDate.now(), CLOUD_BUDGET), Mode.CLOUD)
            if (gen.ok) fill(qa, gen, picked, qa.question) else { qa.note = gen.error; qa.running = false }
        }
    }

    private fun fill(qa: QA, gen: Gen, picked: List<Passage>, q: String) {
        if (gen.ok) {
            val a = parseAnswer(gen.text, picked, q)
            qa.answer = if (a.readable) a.text else "The model's reply could not be read."
            qa.found = a.readable && a.found
            qa.value = a.value
            qa.verified = a.verified
            qa.unsupported = a.unsupported
            qa.sourceId = a.source?.doc?.id
            qa.sourceTitle = a.source?.doc?.title ?: ""
            qa.page = a.source?.page ?: 0
            qa.quote = a.quote
            qa.engine = gen.source
            qa.millis = gen.millis
            qa.note = ""
            qa.lines = if (qa.found) emptyList() else matchingLines(q, picked)
        } else {
            // no model: show what plain search finds, and say so
            qa.answer = ""
            qa.found = false
            qa.engine = ""
            qa.note = gen.error
            qa.lines = matchingLines(q, picked)
        }
        qa.running = false
    }

    fun onNetwork(n: Net) { network = n }
}


/** Small helper so a failed open can trigger a later check without blocking the UI. */
object PeopleSync {
    fun after(app: AppState) { app.scope.launch { kotlinx.coroutines.delay(1500); app.syncPeople() } }
}
