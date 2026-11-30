package id.rikh.stow

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import java.io.File

/** What was sent to and received from each person, kept on this phone only. */
object History {
    val events = mutableStateListOf<Event>()
    @Volatile private var loaded = false

    private fun file(c: Context) = File(c.filesDir, "history.json")

    @Synchronized fun load(c: Context) {
        if (loaded) return
        runCatching {
            val f = file(c)
            if (f.exists()) JSONArray(f.readText()).let { a -> events.addAll((0 until a.length()).map { Event.fromJson(a.getJSONObject(it)) }) }
        }
        loaded = true
    }

    @Synchronized private fun save(c: Context) {
        runCatching { file(c).writeText(JSONArray().apply { events.forEach { put(it.toJson()) } }.toString()) }
    }

    @Synchronized fun add(c: Context, e: Event) {
        load(c)
        events.removeAll { it.id == e.id }
        events.add(e)
        save(c)
    }

    /** Changes the status of one file's event with one person. */
    @Synchronized fun mark(c: Context, fileId: String, email: String, status: String) {
        load(c)
        val i = events.indexOfFirst { it.fileId == fileId && it.email == email.lowercase() }
        if (i >= 0) { events[i] = events[i].copy(status = status, time = maxOf(events[i].time, System.currentTimeMillis())); save(c) }
    }

    fun thread(email: String): List<Event> = events.filter { it.email == email.lowercase() }.sortedBy { it.time }
}
