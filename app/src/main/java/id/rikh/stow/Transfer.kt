package id.rikh.stow

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate

/** This phone's signing key, kept in the Android Keystore; the private half never leaves it. */
object Me {
    private const val ALIAS = "stow-owner"

    private fun store() = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun ensure() {
        if (store().containsAlias(ALIAS)) return
        val gen = java.security.KeyPairGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        gen.initialize(
            android.security.keystore.KeyGenParameterSpec.Builder(ALIAS, android.security.keystore.KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256).build()
        )
        gen.generateKeyPair()
    }

    fun publicKey(): ByteArray { ensure(); return store().getCertificate(ALIAS).publicKey.encoded }

    fun sign(data: ByteArray): ByteArray {
        ensure()
        val key = store().getKey(ALIAS, null) as java.security.PrivateKey
        return java.security.Signature.getInstance("SHA256withECDSA").run { initSign(key); update(data); sign() }
    }

    fun fingerprint(): String = runCatching { fingerprint(publicKey()) }.getOrDefault("")

    // ---------- an AES key in the Keystore, to keep file keys for people who have not joined yet ----------

    private const val VAULT = "stow-pending"

    private fun vaultKey(): javax.crypto.SecretKey {
        val ks = store()
        if (!ks.containsAlias(VAULT)) {
            val gen = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                android.security.keystore.KeyGenParameterSpec.Builder(VAULT, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
            )
            gen.generateKey()
        }
        return ks.getKey(VAULT, null) as javax.crypto.SecretKey
    }

    /** Returns iv + ciphertext. */
    fun seal(data: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, vaultKey()) }
        return c.iv + c.doFinal(data)
    }

    fun open(blob: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, vaultKey(), javax.crypto.spec.GCMParameterSpec(128, blob.copyOf(12)))
        return c.doFinal(blob, 12, blob.size - 12)
    }

    // ---------- the key others lock files for (ECDH), separate from the signing key ----------

    private const val AGREE = "stow-agree"

    /** Locking files for a person needs key agreement inside the Keystore: Android 12 and later. */
    val canReceiveLocked: Boolean get() = android.os.Build.VERSION.SDK_INT >= 31

    private fun ensureAgree() {
        if (store().containsAlias(AGREE)) return
        val gen = java.security.KeyPairGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        gen.initialize(
            android.security.keystore.KeyGenParameterSpec.Builder(AGREE, android.security.keystore.KeyProperties.PURPOSE_AGREE_KEY)
                .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1")).build()
        )
        gen.generateKeyPair()
    }

    fun agreePublicKey(): ByteArray { ensureAgree(); return store().getCertificate(AGREE).publicKey.encoded }

    fun agreeFingerprint(): String = runCatching { if (canReceiveLocked) fingerprint(agreePublicKey()) else "" }.getOrDefault("")

    /** ECDH with a sender's one-time public key; the private key never leaves the Keystore. */
    fun agree(ephemeral: ByteArray): ByteArray {
        ensureAgree()
        val key = store().getKey(AGREE, null) as java.security.PrivateKey
        val peer = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(ephemeral))
        return javax.crypto.KeyAgreement.getInstance("ECDH", "AndroidKeyStore").run { init(key); doPhase(peer, true); generateSecret() }
    }
}

/** Sending a space, or everything, to another phone as one .stow file, and opening such a file. */
object Transfer {

    private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()

    /** A linked photo or file in document shape, with a stable id so sending it twice does not duplicate it. */
    private fun linkedDoc(e: Indexed): Doc = e.asDoc().copy(id = "lib-" + Integer.toHexString(e.uri.hashCode()) + "-" + Integer.toHexString(e.name.hashCode()), engine = "")

    private suspend fun linkedPicture(c: Context, e: Indexed): ByteArray? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(e.uri)
        runCatching {
            when {
                e.kind == Indexed.PHOTO -> decodeUri(c, uri, 2048)?.let(::jpeg)
                fileKind(null, e.name) == FileKind.PDF -> {
                    val tmp = File(c.cacheDir, "pack_${System.nanoTime()}.pdf")
                    try {
                        if (!copyUriToFile(c, uri, tmp)) null
                        else renderPdf(tmp, 1, tmp.absolutePath.removeSuffix(".pdf")).firstOrNull()?.let { p -> File(p).readBytes().also { File(p).delete() } }
                    } finally { tmp.delete() }
                }
                else -> null
            }
        }.getOrNull()
    }

    /** Builds the file for [spaceIds] (null: everything). Saved documents and linked albums and folders both go in. */
    /** The file is locked, and not for this phone's key. [forPeople]: how many people it is locked for. */
    class NeedPassphrase(val forPeople: Int, val hasPassphrase: Boolean, val hasWaiting: Boolean = false, val sender: String = "", val forKeys: List<String> = emptyList()) : Exception("This file is encrypted")

    /** True when the file at [uri] starts like an encrypted Stow file. */
    fun isSealed(c: Context, uri: Uri): Boolean = runCatching {
        c.contentResolver.openInputStream(uri)?.use { s -> ByteArray(8).also { var n = 0; while (n < 8) { val r = s.read(it, n, 8 - n); if (r < 0) break; n += r } } }
            ?.let { Sealed.isSealed(it) } ?: false
    }.getOrDefault(false)

    /** A file ready to send: its id, how many documents it holds and which spaces. */
    class Built(val file: File, val fileId: String, val count: Int, val tags: String)

    /** What the last opened file held, for the history of the person who sent it. */
    class Imported(val senderEmail: String, val senderName: String, val count: Int, val tags: String, val note: String, val docIds: List<String> = emptyList())
    @Volatile var lastImport: Imported? = null

    suspend fun build(
        c: Context, store: Store, spaceIds: Set<String>?, ownerName: String, passphrase: CharArray?,
        recipients: List<Sealed.Recipient>, progress: (String) -> Unit, waiting: List<String> = emptyList(), note: String = "",
    ): Built {
        val saved = store.docs.toList().filter { spaceIds == null || it.spaceId() in spaceIds }
        val linked = (if (spaceIds == null) Library.itemsLinked() else spaceIds.flatMap { Library.itemsIn(it) })
        val pictures = HashMap<String, ByteArray>()
        val linkedDocs = linked.mapIndexed { i, e ->
            progress("Packing ${i + 1} of ${linked.size} linked items…")
            val d = linkedDoc(e)
            linkedPicture(c, e)?.let { pictures[d.id] = it }
            d
        }
        val docs = saved + linkedDocs
        val usedSpaces = docs.map { it.spaceId() }.toSet()
        val spaces = store.spaces.filter { spaceIds == null || it.id in spaceIds || it.id in usedSpaces }
        val dir = File(c.cacheDir, "exports").apply { deleteRecursively(); mkdirs() }
        val label = if (spaceIds?.size == 1) store.space(spaceIds.first()).name.filter { it.isLetterOrDigit() || it == '-' } else "All"
        val out = File(dir, "Stow-$label-${LocalDate.now()}$PACK_EXT")
        progress("Writing ${docs.size} documents…")
        val plain = File(dir, "plain.zip")
        withContext(Dispatchers.IO) {
            plain.outputStream().buffered().use { os ->
                writePack(os, spaces, docs, picture = { d ->
                    // a folder's stamp is drawn on the copy that leaves; the original here stays clean
                    pictures[d.id] ?: d.photoPath.takeIf { it.isNotBlank() && File(it).exists() }?.let { p ->
                        (if (d.stamp.isNotBlank()) stampedJpeg(p, d.stamp) else null) ?: File(p).readBytes()
                    }
                }, sender = Identity(ownerName, Me.publicKey(), People.email), sign = Me::sign, note = note)
            }
        }
        progress("Encrypting…")
        var fileId = ""
        withContext(Dispatchers.Default) {
            try {
                // the sender can always reopen what they sent
                val me = if (Me.canReceiveLocked && (recipients.isNotEmpty() || waiting.isNotEmpty())) listOf(Sealed.Recipient(Me.agreeFingerprint(), Me.agreePublicKey())) else emptyList()
                val all = (recipients + me).distinctBy { it.fingerprint }
                val result = plain.inputStream().buffered().use { i ->
                    out.outputStream().buffered().use { o -> Sealed.seal(i, o, passphrase, all, waiting = waiting, senderEmail = People.email) }
                }
                // keep the file key, locked in the Keystore, for people who will join later
                if (waiting.isNotEmpty()) People.keepForLater(c, result.fileId, out.name, waiting, result.fileKey)
                fileId = result.fileId
                result.fileKey.fill(0)
            } finally {
                plain.delete()
                passphrase?.fill(' ')
            }
        }
        return Built(out, fileId, docs.size, spaces.filter { sp -> docs.any { it.spaceId() == sp.id } }.joinToString(" ") { it.tag })
    }

    /** Opens an e-mail app with the file attached and the recipients filled in. */
    fun email(c: Context, file: File, to: List<String>) {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_EMAIL, to.toTypedArray())
            .putExtra(Intent.EXTRA_SUBJECT, "Stow: ${file.name}")
            .putExtra(Intent.EXTRA_TEXT, "Open the attached file with Stow. It is encrypted.")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        runCatching { c.startActivity(send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { share(c, file) }
    }

    fun share(c: Context, file: File) {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(send, "Send ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Adds what a .stow file holds. Documents already on this phone are skipped. Returns a one-line summary. */
    /** The file is locked for a person who has not been let in yet; the sender has been asked. */
    class Waiting(val sender: String, val fileId: String) : Exception("Waiting for the sender")

    suspend fun open(c: Context, store: Store, uri: Uri, passphrase: CharArray?): String {
        val sealed = withContext(Dispatchers.IO) { isSealed(c, uri) }
        var how = ""
        val pack = if (!sealed) withContext(Dispatchers.IO) {
            c.contentResolver.openInputStream(uri)?.use { readPack(it.buffered()) } ?: error("The file could not be opened")
        } else withContext(Dispatchers.Default) {
            val tmp = File(c.cacheDir, "open_${System.nanoTime()}.zip")
            try {
                (c.contentResolver.openInputStream(uri) ?: error("The file could not be opened")).use { raw ->
                    val inp = java.io.DataInputStream(raw.buffered())
                    val h = Sealed.readHeader(inp)
                    val mine = Me.agreeFingerprint()
                    val key = when {
                        mine.isNotBlank() && mine in h.recipients -> { how = "Opened with this phone's key."; Sealed.unlockWithKey(h, mine, Me.agreePublicKey(), Me::agree) }
                        passphrase != null -> { how = "Opened with the passphrase."; Sealed.unlockWithPassphrase(h, passphrase) }
                        else -> {
                            val w = if (People.email.isNotBlank()) h.waitingFor(People.email) else null
                            if (w != null) {
                                // keep a copy, ask the sender to let this phone in, and open it when they do
                                withContext(Dispatchers.IO) { People.waitingFile(c, h.fileId).let { f -> c.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } } } }
                                People.askSender(h.fileId, w.senderEmail)
                                throw Waiting(w.senderEmail, h.fileId)
                            }
                            throw NeedPassphrase(h.recipients.size, h.hasPassphrase, h.waiting > 0,
                                h.stanzas.filterIsInstance<Sealed.Stanza.Waiting>().firstOrNull()?.senderEmail ?: "", h.recipients)
                        }
                    }
                    try { tmp.outputStream().buffered().use { o -> Sealed.decryptBody(h, inp, o, key) } } finally { key.fill(0) }
                }
                tmp.inputStream().buffered().use { readPack(it) }
            } finally {
                tmp.delete()
                passphrase?.fill(' ')
            }
        }
        return importPack(c, store, pack, sealed, how)
    }

    /** Opens a file kept while waiting, with the key the sender wrapped for this phone. */
    suspend fun openWithKey(c: Context, store: Store, file: File, fileKey: ByteArray): String {
        val pack = withContext(Dispatchers.Default) {
            val tmp = File(c.cacheDir, "open_${System.nanoTime()}.zip")
            try {
                file.inputStream().use { raw ->
                    val inp = java.io.DataInputStream(raw.buffered())
                    val h = Sealed.readHeader(inp)
                    tmp.outputStream().buffered().use { o -> Sealed.decryptBody(h, inp, o, fileKey) }
                }
                tmp.inputStream().buffered().use { readPack(it) }
            } finally {
                tmp.delete(); fileKey.fill(0)
            }
        }
        return importPack(c, store, pack, true, "Opened with the key the sender sent for this phone.")
    }

    private suspend fun importPack(c: Context, store: Store, pack: Pack, sealed: Boolean, how: String): String {
        val plan = planImport(pack, store.spaces.toList(), store.docs.map { it.id }.toSet())
        val dir = File(c.filesDir, "docs").apply { mkdirs() }
        val ready = withContext(Dispatchers.IO) {
            plan.docs.map { d ->
                val bytes = pack.files[d.photoPath]
                if (bytes == null) d.copy(photoPath = "", thumbPath = "")
                else {
                    val photo = File(dir, "import_${d.id.filter { it.isLetterOrDigit() || it == '-' }.take(80)}.jpg").apply { writeBytes(bytes) }
                    d.copy(photoPath = photo.absolutePath, thumbPath = makeThumb(photo.absolutePath, File(dir, "thumb_${d.id.filter { it.isLetterOrDigit() || it == '-' }.take(80)}.jpg")))
                }
            }
        }
        plan.newSpaces.forEach { store.addSpaceExact(it) }
        store.addAll(ready)
        val where = plan.spaceIds.joinToString(", ") { store.space(it).tag }
        // every document of the pack that is here now, including ones that were here already
        val here = store.docs.map { it.id }.toSet()
        lastImport = Imported(pack.senderEmail, pack.sender, ready.size, plan.spaceIds.joinToString(" ") { store.space(it).tag }, pack.note,
            (ready.map { it.id } + pack.docs.map { it.id }).distinct().filter { it in here })
        return buildString {
            append("Added ${ready.size} document${if (ready.size == 1) "" else "s"}")
            if (where.isNotBlank()) append(" to ").append(where)
            if (pack.sender.isNotBlank()) append(" from ").append(pack.sender)
            append('.')
            append(if (pack.signed) " Signed by key ${pack.senderKey}; unchanged since it was sent." else " This file was not signed, so its sender cannot be checked.")
            if (!sealed) append(" It was not encrypted.") else append(" ").append(how)
            if (plan.skipped > 0) append(" ${plan.skipped} were already on this phone.")
            if (pack.note.isNotBlank()) append(" Note: “").append(pack.note).append("”")
        }
    }
}
