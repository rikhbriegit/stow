package id.rikh.stow

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

/**
 * Who is who, for files locked to a person.
 *
 * Signing in with Google proves an e-mail address to Firebase. This phone then publishes the public half of its
 * Keystore key under that address. Senders look the address up and lock the file for that key, so only this phone
 * can open it. Firebase stores public keys only: no files, no private keys, nothing it could open a file with.
 *
 * Because the directory could in principle be changed by whoever runs it, Stow remembers the first key it sees for
 * each address and warns when it changes (as Signal does). Comparing fingerprints once, in person, removes the doubt.
 */
object People {
    var email by mutableStateOf("")
        private set
    var published by mutableStateOf(false)
        private set
    var status by mutableStateOf("")

    val configured get() = FirebaseConfig.WEB_CLIENT_ID.isNotBlank()

    fun refresh() {
        email = runCatching { FirebaseAuth.getInstance().currentUser?.email ?: "" }.getOrDefault("")
    }

    private fun norm(e: String) = e.trim().lowercase()
    private fun keyId(fp: String) = fp.replace(" ", "")

    suspend fun signIn(activity: Activity) {
        if (!configured) { status = "Google sign-in is not set up for this app yet."; return }
        status = "Signing in…"
        runCatching {
            val option = GetGoogleIdOption.Builder().setFilterByAuthorizedAccounts(false).setServerClientId(FirebaseConfig.WEB_CLIENT_ID).build()
            val result = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
            val cred = result.credential
            require(cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) { "Unexpected sign-in result" }
            val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
            FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
            refresh()
            publish()
            Checker.schedule(activity)
        }.onFailure { status = "Sign-in failed: ${it.message ?: it.javaClass.simpleName}" }
    }

    fun signOut(c: Context? = null) {
        c?.let { Checker.cancel(it) }
        runCatching { FirebaseAuth.getInstance().signOut() }
        email = ""; published = false; status = ""
    }

    /** Puts this phone's public key under the signed-in address. */
    suspend fun publish() {
        val e = norm(email)
        if (e.isBlank()) return
        if (!Me.canReceiveLocked) { status = "This phone runs Android older than 12, so files cannot be locked for it. Use a passphrase."; return }
        runCatching {
            val fp = Me.agreeFingerprint()
            FirebaseFirestore.getInstance().collection("people").document(e).collection("keys").document(keyId(fp)).set(
                mapOf(
                    "publicKey" to java.util.Base64.getEncoder().encodeToString(Me.agreePublicKey()),
                    "fingerprint" to fp,
                    "device" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                    "updated" to System.currentTimeMillis(),
                )
            ).await()
            published = true
            status = "Others can now lock files for $e. Your key: $fp"
        }.onFailure { status = "Could not publish your key: ${it.message ?: it.javaClass.simpleName}" }
    }

    enum class Trust { KNOWN, NEW, CHANGED }

    /** [fromContacts]: the keys came from this phone's own list because the directory could not be reached. */
    class Found(val email: String, val keys: List<Sealed.Recipient>, val trust: Trust, val error: String = "", val fromContacts: Boolean = false)

    /**
     * Looks up every key published under [address] and compares it with the keys this phone saved for that person.
     * Offline, or when the directory cannot be reached, the saved keys are used, so known people can still be sent to.
     */
    suspend fun lookUp(c: Context, address: String): Found {
        val e = norm(address)
        val saved = contactKeys(c, e)
        val seen = saved.map { it.fingerprint }.toSet() + oldPins(c, e)
        fun offline(why: String) =
            if (saved.isNotEmpty()) Found(e, saved, Trust.KNOWN, fromContacts = true) else Found(e, emptyList(), Trust.NEW, why)
        if (FirebaseAuth.getInstance().currentUser == null) return offline("Sign in first to look up new people")
        return runCatching {
            val snap = FirebaseFirestore.getInstance().collection("people").document(e).collection("keys")
                .get(com.google.firebase.firestore.Source.SERVER).await()
            val keys = snap.documents.mapNotNull { d ->
                val pub = runCatching { java.util.Base64.getDecoder().decode(d.getString("publicKey") ?: "") }.getOrNull() ?: return@mapNotNull null
                // the fingerprint is recomputed here, never taken from the directory
                Sealed.Recipient(fingerprint(pub), pub)
            }
            val trust = when {
                seen.isEmpty() -> Trust.NEW
                keys.all { it.fingerprint in seen } -> Trust.KNOWN
                else -> Trust.CHANGED
            }
            Found(e, keys, trust, if (keys.isEmpty()) "Not on Stow yet" else "")
        }.getOrElse { offline("No connection, and not sent to before") }
    }

    // ---------- this phone's own list of people and their keys ----------

    private fun prefs(c: Context) = c.getSharedPreferences("stow", Context.MODE_PRIVATE)
    private fun contacts(c: Context) = runCatching { JSONObject(prefs(c).getString("contacts", "{}")!!) }.getOrDefault(JSONObject())
    private fun oldPins(c: Context, e: String): Set<String> = runCatching {
        JSONObject(prefs(c).getString("pins", "{}")!!).optJSONArray(e)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
    }.getOrNull() ?: emptySet()

    private fun contactKeys(c: Context, e: String): List<Sealed.Recipient> {
        val a = contacts(c).optJSONArray(e) ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val pub = runCatching { java.util.Base64.getDecoder().decode(a.getString(i)) }.getOrNull() ?: return@mapNotNull null
            Sealed.Recipient(fingerprint(pub), pub)
        }
    }

    /** People this phone has sent locked files to, for quick picking (also offline). */
    fun knownPeople(c: Context): List<String> = contacts(c).keys().asSequence().toList().sorted()

    /** Saves the keys used for an address, so it works offline next time and a later change is noticed. */
    fun pin(c: Context, f: Found) {
        if (f.keys.isEmpty() || f.fromContacts) return
        val all = contacts(c)
        all.put(f.email, org.json.JSONArray(f.keys.map { java.util.Base64.getEncoder().encodeToString(it.publicKey) }))
        prefs(c).edit().putString("contacts", all.toString()).apply()
    }

    // ---------- people who were sent a file before they joined Stow ----------
    //
    // Sender: keeps the file key, locked in the Keystore. When the recipient joins and opens the file, their phone
    // leaves a request (their public key) in Firestore. The sender sees it in Settings, approves, and their phone
    // wraps the file key for that public key and leaves it as a "slip". Firestore never holds a usable key.

    private fun pendingFile(c: Context) = java.io.File(c.filesDir, "pending.json")

    private fun pending(c: Context): org.json.JSONArray = runCatching { org.json.JSONArray(pendingFile(c).readText()) }.getOrDefault(org.json.JSONArray())

    fun keepForLater(c: Context, fileId: String, title: String, emails: List<String>, fileKey: ByteArray) {
        val all = pending(c)
        val blob = java.util.Base64.getEncoder().encodeToString(Me.seal(fileKey))
        for (e in emails) all.put(JSONObject().put("fileId", fileId).put("email", norm(e)).put("title", title).put("key", blob).put("created", System.currentTimeMillis()))
        pendingFile(c).writeText(all.toString())
    }

    private fun takePending(c: Context, fileId: String, email: String): Pair<String, ByteArray>? {
        val all = pending(c)
        for (i in 0 until all.length()) {
            val o = all.getJSONObject(i)
            if (o.optString("fileId") == fileId && o.optString("email") == norm(email)) {
                val key = runCatching { Me.open(java.util.Base64.getDecoder().decode(o.optString("key"))) }.getOrNull() ?: return null
                return o.optString("title") to key
            }
        }
        return null
    }

    private fun dropPending(c: Context, fileId: String, email: String) {
        val all = pending(c)
        val keep = org.json.JSONArray()
        for (i in 0 until all.length()) all.getJSONObject(i).let { if (!(it.optString("fileId") == fileId && it.optString("email") == norm(email))) keep.put(it) }
        pendingFile(c).writeText(keep.toString())
    }

    fun waitingFile(c: Context, fileId: String) = java.io.File(java.io.File(c.filesDir, "waiting").apply { mkdirs() }, "$fileId.stow")

    /** People sent files before they joined, still waiting. */
    fun pendingEmails(c: Context): Set<String> = pending(c).let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("email") }.toSet() }

    fun waitingCount(c: Context) = java.io.File(c.filesDir, "waiting").listFiles()?.size ?: 0

    /** Recipient: asks the sender to let this phone in. */
    suspend fun askSender(fileId: String, sender: String) {
        val me = norm(email)
        FirebaseFirestore.getInstance().collection("requests").document("${fileId}_$me").set(
            mapOf(
                "fileId" to fileId, "from" to me, "to" to norm(sender),
                "publicKey" to java.util.Base64.getEncoder().encodeToString(Me.agreePublicKey()),
                "fingerprint" to Me.agreeFingerprint(), "created" to System.currentTimeMillis(),
            )
        ).await()
    }

    /** [title] is blank when this phone has no key for the file (sent from another phone, or the key was already used). */
    class Ask(val docId: String, val fileId: String, val from: String, val fingerprint: String, val publicKey: ByteArray, val title: String) {
        val canApprove get() = title.isNotBlank()
    }

    /** Requests waiting for this phone's owner to approve. */
    val asks = mutableStateListOf<Ask>()
    var waiting by mutableIntStateOf(0)
    var syncNote by mutableStateOf("")

    /**
     * Sender side: collects requests for files this phone keeps keys for.
     * Recipient side: opens waiting files whose key has arrived. Returns what was opened.
     */
    suspend fun sync(c: Context, open: suspend (java.io.File, ByteArray) -> String): String {
        refresh()
        waiting = waitingCount(c)
        val me = norm(email)
        if (me.isBlank()) return ""
        val db = FirebaseFirestore.getInstance()
        val notes = ArrayList<String>()
        runCatching {
            val reqs = db.collection("requests").whereEqualTo("to", me).get(com.google.firebase.firestore.Source.SERVER).await()
            val found = reqs.documents.mapNotNull { d ->
                val fileId = d.getString("fileId") ?: return@mapNotNull null
                val from = d.getString("from") ?: return@mapNotNull null
                val pub = runCatching { java.util.Base64.getDecoder().decode(d.getString("publicKey") ?: "") }.getOrNull() ?: return@mapNotNull null
                // shown even without a key here, so the sender learns someone is waiting and can send it again
                val title = pending(c).let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("fileId") == fileId && it.optString("email") == from }?.optString("title") }
                    ?: ""
                Ask(d.id, fileId, from, fingerprint(pub), pub, title)
            }
            asks.clear(); asks.addAll(found)
        }.onFailure { notes.add(problem("Could not check requests", it)) }
        runCatching {
            val slips = db.collection("slips").whereEqualTo("to", me).get(com.google.firebase.firestore.Source.SERVER).await()
            for (d in slips.documents) {
                val fileId = d.getString("fileId") ?: continue
                val f = waitingFile(c, fileId)
                if (!f.exists()) { d.reference.delete(); continue }
                val b64 = java.util.Base64.getDecoder()
                val stanza = Sealed.Stanza.To(d.getString("fingerprint") ?: "", b64.decode(d.getString("ephemeral") ?: ""), b64.decode(d.getString("nonce") ?: ""), b64.decode(d.getString("wrapped") ?: ""))
                val key = runCatching { Sealed.unwrap(stanza, Me.agreePublicKey(), Me::agree) }.getOrNull()
                if (key == null) { notes.add("A key from ${d.getString("from")} did not fit this phone."); continue }
                notes.add(open(f, key))
                f.delete()
                d.reference.delete()
            }
        }.onFailure { if (notes.none { n -> n.startsWith("Offline") }) notes.add(problem("Could not check for keys", it)) }
        waiting = waitingCount(c)
        return notes.joinToString(" ")
    }

    /**
     * Sender: lets a person in. Their key in the request must match the key published under their e-mail, so a
     * request cannot carry someone else's key. The file key is wrapped for that key; Firestore only sees the wrap.
     */
    suspend fun approve(c: Context, a: Ask): String {
        if (!a.canApprove) return "This phone has no key for that file. Send it to them again."
        val listed = lookUp(c, a.from)
        if (listed.fromContacts || listed.keys.none { it.fingerprint == a.fingerprint }) return "Not approved: ${a.from}'s key could not be confirmed in the directory."
        val (_, fileKey) = takePending(c, a.fileId, a.from) ?: return "This phone no longer has the key for that file."
        return runCatching {
            val st = Sealed.wrapFor(Sealed.Recipient(a.fingerprint, a.publicKey), fileKey)
            val b64 = java.util.Base64.getEncoder()
            FirebaseFirestore.getInstance().collection("slips").document("${a.fileId}_${a.from}").set(
                mapOf(
                    "fileId" to a.fileId, "from" to norm(email), "to" to a.from, "fingerprint" to st.fingerprint,
                    "ephemeral" to b64.encodeToString(st.ephemeral), "nonce" to b64.encodeToString(st.nonce), "wrapped" to b64.encodeToString(st.wrapped),
                    "created" to System.currentTimeMillis(),
                )
            ).await()
            FirebaseFirestore.getInstance().collection("requests").document(a.docId).delete().await()
            dropPending(c, a.fileId, a.from)
            History.mark(c, a.fileId, a.from, Status.APPROVED)
            pin(c, Found(a.from, listOf(Sealed.Recipient(a.fingerprint, a.publicKey)), Trust.KNOWN))
            asks.remove(a)
            "Approved. ${a.from} can open the file the next time their Stow is online."
        }.getOrElse { "Could not approve: ${it.message ?: it.javaClass.simpleName}" }.also { fileKey.fill(0) }
    }

    /** Short words for a failed check; Firestore's own message is a paragraph. */
    private fun problem(what: String, e: Throwable): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            m.contains("from server", true) || m.contains("UNAVAILABLE") || m.contains("offline", true) -> "Offline: could not reach Stow's directory. It checks again by itself."
            m.contains("PERMISSION_DENIED") || m.contains("insufficient permissions", true) -> "$what: the directory refused (check the Firestore rules or App Check)."
            else -> "$what: ${m.take(120)}"
        }
    }

    suspend fun decline(c: Context, a: Ask): String = runCatching {
        FirebaseFirestore.getInstance().collection("requests").document(a.docId).delete().await()
        asks.remove(a)
        "Declined."
    }.getOrElse { "Could not decline: ${it.message ?: it.javaClass.simpleName}" }
}
