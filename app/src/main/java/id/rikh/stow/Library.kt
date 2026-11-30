package id.rikh.stow

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Reads the text in the phone's photos and in files from folders the owner chose, once, on the phone.
 * Only the text, the date and a link to the original are kept; no picture is copied.
 * Questions then search this text like the saved documents.
 */
object Library {
    private const val FILE_NAME = "library.json"
    private const val PREFS = "stow"
    private const val PHOTO_SIDE = 2048
    private const val MIN_SIDE = 320
    private const val MAX_FILE_BYTES = 30L * 1024 * 1024
    private const val LIB_PDF_PAGES = 40

    private val mutex = Mutex()
    private val entries = LinkedHashMap<String, Indexed>()
    @Volatile private var loaded = false

    /** What search uses: items with text, in document shape. Replaced as a whole, so readers never see it half built. */
    @Volatile var docs: List<Doc> = emptyList()
        private set

    var running by mutableStateOf(false)
    var total by mutableIntStateOf(0)
    var withText by mutableIntStateOf(0)
    var left by mutableIntStateOf(0)
    var lastRun by mutableLongStateOf(0L)
    var message by mutableStateOf("")
    var version by mutableIntStateOf(0)

    private suspend fun ui(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("library", false)
    fun folders(c: Context): List<String> = prefs(c).getStringSet("folders", emptySet())!!.sorted()

    fun get(uri: String): Indexed? = synchronized(entries) { entries[uri] }

    /** Gallery albums the owner chose; only photos in these are read. */
    fun albums(c: Context): Set<String> = prefs(c).getStringSet("albums", emptySet())!!.toSet()

    fun setAlbums(c: Context, ids: Set<String>) {
        prefs(c).edit().putStringSet("albums", ids).apply()
        if (ids.isNotEmpty()) enable(c) else runNow(c)
    }

    data class Album(val id: String, val name: String, val count: Int)

    /** The gallery's albums with how many photos each holds, largest first. */
    fun listAlbums(c: Context): List<Album> {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        runCatching {
            c.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME), null, null, null,
            )?.use { q ->
                while (q.moveToNext()) {
                    val id = q.getString(0) ?: continue
                    val name = q.getString(1) ?: "Unnamed"
                    counts[id] = name to ((counts[id]?.second ?: 0) + 1)
                }
            }
        }
        return counts.map { (id, v) -> Album(id, v.first, v.second) }.sortedByDescending { it.count }
    }

    // ---------- links: an album or folder can belong to a space ----------

    private fun links(c: Context): org.json.JSONObject = runCatching { org.json.JSONObject(prefs(c).getString("links", "{}")!!) }.getOrDefault(org.json.JSONObject())

    /** The space an album id or folder is linked to; blank when none. */
    fun linked(c: Context, src: String): String = links(c).optString(src, "")

    /** Links an album or folder to a space (blank to unlink) and moves what was already read from it. */
    suspend fun link(c: Context, src: String, spaceId: String) {
        val l = links(c)
        if (spaceId.isBlank()) l.remove(src) else l.put(src, spaceId)
        prefs(c).edit().putString("links", l.toString()).apply()
        synchronized(entries) {
            for ((k, e) in entries.entries.toList()) if (e.src == src && e.space != spaceId) entries[k] = e.copy(space = spaceId)
        }
        withContext(Dispatchers.IO) { saveLocked(c) }
        publish()
    }

    /** Everything read from albums and folders linked to any space, newest first. */
    fun itemsLinked(): List<Indexed> = synchronized(entries) { entries.values.filter { it.space.isNotBlank() } }.sortedByDescending { it.date }

    /** Everything read from albums and folders linked to [spaceId], newest first. */
    fun itemsIn(spaceId: String): List<Indexed> = synchronized(entries) { entries.values.filter { it.space == spaceId } }.sortedByDescending { it.date }

    /** Set by "stop and forget"; a running read checks it after every item. */
    @Volatile private var stopRequested = false

    // ---------- permission and switches ----------

    fun photoPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun hasPhotoAccess(c: Context) = photoPermissions().any { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }

    /** Turns reading on and starts it now; afterwards new photos are read while the phone charges. */
    fun enable(c: Context) {
        prefs(c).edit().putBoolean("library", true).apply()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(
            "library-charging", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ScanWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build()).build(),
        )
        runNow(c)
    }

    fun runNow(c: Context) {
        WorkManager.getInstance(c).enqueueUniqueWork("library", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ScanWorker>().build())
    }

    internal fun continueLater(c: Context) {
        WorkManager.getInstance(c).enqueueUniqueWork("library", ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<ScanWorker>().build())
    }

    fun addFolder(c: Context, tree: Uri, spaceId: String) {
        runCatching { c.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs(c).edit().putStringSet("folders", (folders(c) + tree.toString()).toSet()).apply()
        val l = links(c)
        if (spaceId.isBlank()) l.remove(tree.toString()) else l.put(tree.toString(), spaceId)
        prefs(c).edit().putString("links", l.toString()).apply()
        enable(c)
    }

    /** Items removed from Stow by the owner; the files stay where they are and are not read again. */
    fun hidden(c: Context): Set<String> = prefs(c).getStringSet("hidden", emptySet())!!.toSet()

    suspend fun hide(c: Context, uris: Collection<String>) {
        if (uris.isEmpty()) return
        prefs(c).edit().putStringSet("hidden", hidden(c) + uris).apply()
        mutex.withLock {
            synchronized(entries) { uris.forEach { entries.remove(it) } }
            saveLocked(c)
            publish()
        }
    }

    /** Lets Stow read removed items again on the next scan. */
    fun showHidden(c: Context) {
        prefs(c).edit().remove("hidden").apply()
        runNow(c)
    }

    fun removeFolder(c: Context, tree: String) {
        prefs(c).edit().putStringSet("folders", (folders(c) - tree).toSet()).apply()
        runCatching { c.contentResolver.releasePersistableUriPermission(Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        runNow(c)
    }

    /** Stops reading and deletes everything that was read. Photos and files themselves are untouched. */
    suspend fun forget(c: Context) {
        stopRequested = true
        WorkManager.getInstance(c).cancelUniqueWork("library")
        WorkManager.getInstance(c).cancelUniqueWork("library-charging")
        folders(c).forEach { runCatching { c.contentResolver.releasePersistableUriPermission(Uri.parse(it), Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        prefs(c).edit().putBoolean("library", false).remove("folders").remove("albums").remove("links").apply()
        mutex.withLock {
            synchronized(entries) { entries.clear() }
            File(c.filesDir, FILE_NAME).delete()
            publish()
            stopRequested = false
        }
        ui { lastRun = 0L; left = 0; message = "" }
    }

    // ---------- storage ----------

    suspend fun load(c: Context) = mutex.withLock { loadLocked(c) }

    private suspend fun loadLocked(c: Context) {
        if (loaded) return
        withContext(Dispatchers.IO) {
            runCatching {
                val f = File(c.filesDir, FILE_NAME)
                if (f.exists()) {
                    val arr = JSONArray(f.readText())
                    synchronized(entries) {
                        for (i in 0 until arr.length()) Indexed.fromJson(arr.getJSONObject(i)).let { entries[it.uri] = it }
                    }
                }
            }
        }
        loaded = true
        ui { lastRun = prefs(c).getLong("libraryLastRun", 0L) }
        publish()
    }

    private fun saveLocked(c: Context) {
        runCatching {
            val arr = JSONArray()
            synchronized(entries) { entries.values.forEach { arr.put(it.toJson()) } }
            val tmp = File(c.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(File(c.filesDir, FILE_NAME))
        }
    }

    private suspend fun publish() {
        val list = synchronized(entries) { entries.values.toList() }
        docs = list.filter { it.text.isNotBlank() }.map { it.asDoc() }
        ui {
            total = list.size
            withText = docs.size
            version++
        }
    }

    // ---------- reading ----------

    private data class Item(val uri: String, val kind: String, val name: String, val date: Long, val modified: Long, val mime: String, val rotation: Int, val src: String)

    /** Reads what is new or changed, for at most [budgetMs]. True when nothing is left. */
    suspend fun scan(c: Context, budgetMs: Long): Boolean = mutex.withLock {
        loadLocked(c)
        if (stopRequested || !enabled(c)) return@withLock true
        val t0 = System.currentTimeMillis()
        ui { running = true; message = "" }
        try {
            val todo = withContext(Dispatchers.IO) { listWork(c) }
            ui { left = todo.size }
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                var unsaved = 0
                for (item in todo) {
                    if (stopRequested) return@withLock true
                    if (System.currentTimeMillis() - t0 > budgetMs) {
                        withContext(Dispatchers.IO) { saveLocked(c) }
                        publish()
                        return@withLock false
                    }
                    val text = runCatching { read(c, item, recognizer) }.getOrDefault("").take(LIB_TEXT_CAP)
                    synchronized(entries) { entries[item.uri] = Indexed(item.uri, item.kind, item.name, item.date, item.modified, text, item.src, linked(c, item.src)) }
                    ui { left-- }
                    if (++unsaved >= 25) {
                        withContext(Dispatchers.IO) { saveLocked(c) }
                        publish()
                        unsaved = 0
                    }
                }
            } finally {
                recognizer.close()
            }
            withContext(Dispatchers.IO) { saveLocked(c) }
            publish()
            val now = System.currentTimeMillis()
            prefs(c).edit().putLong("libraryLastRun", now).apply()
            ui { lastRun = now; left = 0 }
            true
        } catch (e: Throwable) {
            ui { message = "Reading stopped: ${e.message ?: e.javaClass.simpleName}" }
            withContext(Dispatchers.IO) { saveLocked(c) }
            publish()
            true
        } finally {
            ui { running = false }
        }
    }

    /** New or changed items, files first (fewer and usually more useful), then photos newest first. Drops items that are gone. */
    private fun listWork(c: Context): List<Item> {
        val chosen = albums(c)
        val skip = hidden(c)
        val photos = if (!hasPhotoAccess(c)) null else if (chosen.isEmpty()) emptyList() else listPhotos(c, chosen).filter { it.uri !in skip }
        val all = ArrayList<Item>()
        var filesComplete = true
        for (f in folders(c)) if (!walk(c, Uri.parse(f), all)) filesComplete = false
        val files = all.filter { it.uri !in skip }
        synchronized(entries) {
            if (photos != null) {
                val present = photos.mapTo(HashSet()) { it.uri }
                entries.values.removeAll { it.kind == Indexed.PHOTO && it.uri !in present }
            }
            if (filesComplete) {
                val present = files.mapTo(HashSet()) { it.uri }
                entries.values.removeAll { it.kind == Indexed.FILE && it.uri !in present }
            }
            for (i in files + (photos ?: emptyList())) {
                val e = entries[i.uri] ?: continue
                val sp = linked(c, i.src)
                if (e.src != i.src || e.space != sp) entries[i.uri] = e.copy(src = i.src, space = sp)
            }
            fun isNew(i: Item) = entries[i.uri]?.let { it.modified != i.modified } ?: true
            return files.filter(::isNew) + (photos ?: emptyList()).filter(::isNew)
        }
    }

    private fun listPhotos(c: Context, albums: Set<String>): List<Item> {
        val out = ArrayList<Item>()
        val cols = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.ORIENTATION,
            MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.BUCKET_ID,
        )
        c.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { q ->
            while (q.moveToNext()) {
                val id = q.getLong(0)
                val taken = q.getLong(2)
                val added = q.getLong(3) * 1000
                val mime = q.getString(6) ?: ""
                if (mime == "image/gif" || q.getString(7) !in albums) continue
                out.add(Item(
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id).toString(), Indexed.PHOTO,
                    q.getString(1) ?: "", if (taken > 0) taken else added, q.getLong(4), mime, q.getInt(5), q.getString(7) ?: "",
                ))
            }
        }
        return out
    }

    /** Lists readable files under a chosen folder, four levels deep. False when the folder can no longer be opened. */
    private fun walk(c: Context, tree: Uri, out: MutableList<Item>): Boolean = runCatching {
        fun visit(docId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE,
            )
            c.contentResolver.query(children, cols, null, null, null)?.use { q ->
                while (q.moveToNext()) {
                    val id = q.getString(0)
                    val name = q.getString(1) ?: ""
                    val mime = q.getString(2) ?: ""
                    val modified = q.getLong(3)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { if (depth < 4) visit(id, depth + 1); continue }
                    val kind = fileKind(mime, name)
                    if (kind == FileKind.UNSUPPORTED || kind == FileKind.IMAGE || q.getLong(4) > MAX_FILE_BYTES) continue
                    out.add(Item(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), Indexed.FILE, name, modified, modified, mime, 0, tree.toString()))
                }
            }
        }
        visit(DocumentsContract.getTreeDocumentId(tree), 0)
        true
    }.getOrDefault(false)

    private suspend fun read(c: Context, item: Item, recognizer: com.google.mlkit.vision.text.TextRecognizer): String {
        val uri = Uri.parse(item.uri)
        if (item.kind == Indexed.PHOTO) {
            val bmp = withContext(Dispatchers.IO) { decodeUri(c, uri, PHOTO_SIDE, MIN_SIDE) } ?: return ""
            return readText(bmp, item.rotation.let { if (it in setOf(0, 90, 180, 270)) it else 0 }, recognizer)
        }
        return when (fileKind(item.mime, item.name)) {
            FileKind.DOCX -> withContext(Dispatchers.IO) { c.contentResolver.openInputStream(uri)?.use { docxText(it) } ?: "" }
            FileKind.TEXT -> withContext(Dispatchers.IO) { c.contentResolver.openInputStream(uri)?.use { readCapped(it, 200_000).toString(Charsets.UTF_8) } ?: "" }
            FileKind.PDF -> {
                val tmp = File(c.cacheDir, "lib_${System.nanoTime()}.pdf")
                try {
                    if (!withContext(Dispatchers.IO) { copyUriToFile(c, uri, tmp) }) return ""
                    readPdfPages(tmp, LIB_PDF_PAGES, null, recognizer).joinToString(PAGE_BREAK.toString())
                } finally {
                    tmp.delete()
                }
            }
            else -> ""
        }
    }
}

/** Runs the reading in the background, in slices that stay within the system's time limit. */
class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (!Library.enabled(c)) return Result.success()
        val finished = Library.scan(c, 8 * 60_000L)
        if (!finished) Library.continueLater(c)
        return Result.success()
    }
}
