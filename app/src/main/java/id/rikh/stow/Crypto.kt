package id.rikh.stow

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encryption for files that leave the phone.
 *
 * A random 256-bit file key encrypts the data with AES-256-GCM in 1 MiB segments (the STREAM construction):
 * each segment has its own nonce and authenticates the whole header, its index and whether it is the last one,
 * so nothing can be changed, reordered, dropped or cut short without the tag failing.
 *
 * The file key is wrapped once per way in ("stanza"), like age:
 *  - for a person: ECDH on P-256 between a fresh one-time key and the person's public key, HKDF-SHA256, AES-256-GCM.
 *    Only the phone holding that person's private key (in its Android Keystore) can unwrap it.
 *  - for a passphrase: Argon2id (RFC 9106: 64 MiB, 3 passes, 4 lanes) with a random salt, then AES-256-GCM.
 */
object Sealed {
    private val MAGIC = "STOWSEAL".toByteArray(Charsets.US_ASCII)
    private const val SEGMENT = 1 shl 20
    private const val TAG_BITS = 128
    private const val PASS: Int = 1
    private const val TO: Int = 2
    private const val WAITING: Int = 3

    data class Cost(val memoryKiB: Int = 65536, val passes: Int = 3, val lanes: Int = 4)

    /** A person the file is locked for: their key fingerprint and public key (X.509 encoded P-256). */
    class Recipient(val fingerprint: String, val publicKey: ByteArray)

    sealed class Stanza {
        class Pass(val cost: Cost, val salt: ByteArray, val nonce: ByteArray, val wrapped: ByteArray) : Stanza()
        class To(val fingerprint: String, val ephemeral: ByteArray, val nonce: ByteArray, val wrapped: ByteArray) : Stanza()
        /**
         * For someone not on Stow yet: no key is wrapped for them. It says only who it is for (a hash of their
         * e-mail) and whom to ask (the sender's e-mail). The sender's phone wraps the key for them later, after approving.
         */
        class Waiting(val emailHash: ByteArray, val senderEmail: String) : Stanza()
    }

    fun emailHash(email: String): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(("stow-email:" + email.trim().lowercase()).toByteArray()).copyOf(16)

    /** What the sender keeps to let a waiting recipient in later. */
    class SealResult(val fileId: String, val fileKey: ByteArray)

    /** The readable start of a sealed file: who it is locked for, before anything is decrypted. */
    class Header(val version: Int, val bytes: ByteArray, val stanzas: List<Stanza>, val prefix: ByteArray) {
        val recipients get() = stanzas.filterIsInstance<Stanza.To>().map { it.fingerprint }
        val hasPassphrase get() = stanzas.any { it is Stanza.Pass }
        /** Stable id of this file, the same on every phone. */
        val fileId: String get() = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).copyOf(16).joinToString("") { "%02x".format(it) }
        fun waitingFor(email: String): Stanza.Waiting? = emailHash(email).let { h -> stanzas.filterIsInstance<Stanza.Waiting>().firstOrNull { it.emailHash.contentEquals(h) } }
        val waiting get() = stanzas.filterIsInstance<Stanza.Waiting>().size
    }

    class WrongPassphrase : Exception("Wrong passphrase, or the file was damaged or changed")
    class NotForThisPhone : Exception("This file was not locked for this phone's key")

    fun isSealed(head: ByteArray): Boolean = head.size >= MAGIC.size && head.copyOf(MAGIC.size).contentEquals(MAGIC)

    fun deriveKey(passphrase: CharArray, salt: ByteArray, cost: Cost): ByteArray {
        val p = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt).withMemoryAsKB(cost.memoryKiB).withIterations(cost.passes).withParallelism(cost.lanes).build()
        return ByteArray(32).also { Argon2BytesGenerator().apply { init(p) }.generateBytes(passphrase, it) }
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) { mac.update(t); mac.update(info); mac.update(i.toByte()); t = mac.doFinal(); out.write(t); i++ }
        return out.toByteArray().copyOf(length)
    }

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce)); updateAAD(aad); doFinal(data)
        }

    private val PASS_AAD = "stow-stanza-passphrase".toByteArray()
    private fun toInfo(fp: String) = "stow-stanza-recipient:$fp".toByteArray()

    /** Shared secret for a recipient, from the sender's side: a one-time key pair, so every file has a new secret. */
    private fun agreeAsSender(recipientPub: ByteArray, random: SecureRandom): Pair<ByteArray, ByteArray> {
        val eph = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
        val peer = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(recipientPub))
        val secret = KeyAgreement.getInstance("ECDH").run { init(eph.private); doPhase(peer, true); generateSecret() }
        return eph.public.encoded to secret
    }

    /** Wraps a file key for one person's public key. Used when sealing, and later for someone who joined afterwards. */
    fun wrapFor(r: Recipient, fileKey: ByteArray, random: SecureRandom = SecureRandom()): Stanza.To {
        val (eph, secret) = agreeAsSender(r.publicKey, random)
        val kek = hkdf(secret, eph + r.publicKey, toInfo(r.fingerprint))
        val nonce = ByteArray(12).also(random::nextBytes)
        return Stanza.To(r.fingerprint, eph, nonce, gcm(Cipher.ENCRYPT_MODE, kek, nonce, toInfo(r.fingerprint), fileKey))
    }

    /** Unwraps a key wrapped for this phone, whether it came inside the file or later from the sender. */
    fun unwrap(s: Stanza.To, myPub: ByteArray, agree: (ByteArray) -> ByteArray): ByteArray {
        val kek = hkdf(agree(s.ephemeral), s.ephemeral + myPub, toInfo(s.fingerprint))
        return try { gcm(Cipher.DECRYPT_MODE, kek, s.nonce, toInfo(s.fingerprint), s.wrapped) } catch (e: AEADBadTagException) { throw NotForThisPhone() }
    }

    fun seal(
        input: InputStream, output: OutputStream, passphrase: CharArray?, recipients: List<Recipient> = emptyList(),
        cost: Cost = Cost(), random: SecureRandom = SecureRandom(), waiting: List<String> = emptyList(), senderEmail: String = "",
    ): SealResult {
        require(passphrase != null || recipients.isNotEmpty()) { "A file must be locked for someone" }
        require(waiting.isEmpty() || (senderEmail.isNotBlank() && recipients.isNotEmpty())) { "Waiting recipients need a signed-in sender" }
        val fileKey = ByteArray(32).also(random::nextBytes)
        val stanzas = ArrayList<Stanza>()
        for (r in recipients) stanzas.add(wrapFor(r, fileKey, random))
        for (w in waiting) stanzas.add(Stanza.Waiting(emailHash(w), senderEmail.trim().lowercase()))
        if (passphrase != null) {
            val salt = ByteArray(16).also(random::nextBytes)
            val nonce = ByteArray(12).also(random::nextBytes)
            stanzas.add(Stanza.Pass(cost, salt, nonce, gcm(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt, cost), nonce, PASS_AAD, fileKey)))
        }
        val prefix = ByteArray(8).also(random::nextBytes)
        val header = headerBytes(stanzas, prefix)
        val out = DataOutputStream(output)
        out.write(header)
        val buf = ByteArray(SEGMENT)
        var current = readFull(input, buf)
        var index = 0
        while (true) {
            val next = ByteArray(SEGMENT)
            val nextLen = if (current == SEGMENT) readFull(input, next) else 0
            val last = nextLen == 0
            val ct = gcm(Cipher.ENCRYPT_MODE, fileKey, nonce(prefix, index), aad(header, index, last), buf.copyOf(current))
            out.writeInt(ct.size); out.write(ct)
            if (last) break
            next.copyInto(buf); current = nextLen; index++
        }
        out.flush()
        val fileId = java.security.MessageDigest.getInstance("SHA-256").digest(header).copyOf(16).joinToString("") { "%02x".format(it) }
        return SealResult(fileId, fileKey)
    }

    private fun headerBytes(stanzas: List<Stanza>, prefix: ByteArray): ByteArray = ByteArrayOutputStream().also { b ->
        DataOutputStream(b).run {
            write(MAGIC); writeByte(2); writeByte(stanzas.size)
            for (s in stanzas) {
                val body = ByteArrayOutputStream().also { bb ->
                    DataOutputStream(bb).run {
                        when (s) {
                            is Stanza.Pass -> { writeInt(s.cost.memoryKiB); writeInt(s.cost.passes); writeInt(s.cost.lanes); write(s.salt); write(s.nonce); writeShort(s.wrapped.size); write(s.wrapped) }
                            is Stanza.To -> {
                                val fp = s.fingerprint.toByteArray(); writeShort(fp.size); write(fp)
                                writeShort(s.ephemeral.size); write(s.ephemeral); write(s.nonce); writeShort(s.wrapped.size); write(s.wrapped)
                            }
                            is Stanza.Waiting -> { write(s.emailHash); val e = s.senderEmail.toByteArray(); writeShort(e.size); write(e) }
                        }
                    }
                }.toByteArray()
                writeByte(when (s) { is Stanza.Pass -> PASS; is Stanza.To -> TO; is Stanza.Waiting -> WAITING }); writeShort(body.size); write(body)
            }
            write(prefix); writeInt(SEGMENT)
        }
    }.toByteArray()

    /** Reads the header only. The stream is left at the first segment. */
    fun readHeader(inp: DataInputStream): Header {
        val magic = ByteArray(MAGIC.size).also { inp.readFully(it) }
        if (!magic.contentEquals(MAGIC)) throw IllegalStateException("This file is not encrypted by Stow")
        val version = inp.readUnsignedByte()
        val raw = ByteArrayOutputStream()
        val rec = DataOutputStream(raw).apply { write(MAGIC); writeByte(version) }
        fun bytes(n: Int) = ByteArray(n).also { inp.readFully(it); rec.write(it) }
        fun int() = inp.readInt().also { rec.writeInt(it) }
        fun short() = inp.readUnsignedShort().also { rec.writeShort(it) }
        fun byte() = inp.readUnsignedByte().also { rec.writeByte(it) }
        val stanzas = ArrayList<Stanza>()
        when (version) {
            1 -> { // files from Stow 0.4.2: the passphrase key is the file key
                val cost = Cost(int(), int(), int())
                stanzas.add(Stanza.Pass(cost, bytes(16), ByteArray(0), ByteArray(0)))
            }
            2 -> {
                val n = byte()
                if (n !in 1..32) throw IllegalStateException("The file's settings are not valid")
                repeat(n) {
                    val type = byte()
                    val len = short()
                    val body = DataInputStream(bytes(len).inputStream())
                    fun take(k: Int) = ByteArray(k).also { body.readFully(it) }
                    stanzas.add(
                        when (type) {
                            PASS -> Stanza.Pass(Cost(body.readInt(), body.readInt(), body.readInt()), take(16), take(12), take(body.readUnsignedShort()))
                            TO -> Stanza.To(String(take(body.readUnsignedShort())), take(body.readUnsignedShort()), take(12), take(body.readUnsignedShort()))
                            WAITING -> Stanza.Waiting(take(16), String(take(body.readUnsignedShort())))
                            else -> throw IllegalStateException("This file needs a newer Stow")
                        }
                    )
                }
            }
            else -> throw IllegalStateException("This file needs a newer Stow")
        }
        stanzas.filterIsInstance<Stanza.Pass>().forEach { s ->
            if (s.cost.memoryKiB !in 8192..1_048_576 || s.cost.passes !in 1..20 || s.cost.lanes !in 1..16) throw IllegalStateException("The file's settings are not valid")
        }
        val prefix = bytes(8)
        if (int() != SEGMENT) throw IllegalStateException("The file's settings are not valid")
        return Header(version, raw.toByteArray(), stanzas, prefix)
    }

    fun unlockWithPassphrase(h: Header, passphrase: CharArray): ByteArray {
        val s = h.stanzas.filterIsInstance<Stanza.Pass>().firstOrNull() ?: throw WrongPassphrase()
        val key = deriveKey(passphrase, s.salt, s.cost)
        if (h.version == 1) return key
        return try { gcm(Cipher.DECRYPT_MODE, key, s.nonce, PASS_AAD, s.wrapped) } catch (e: AEADBadTagException) { throw WrongPassphrase() }
    }

    /**
     * Unwraps the file key with this phone's key. [myPub] identifies it; [agree] does ECDH with the
     * one-time public key inside the Keystore and returns the shared secret.
     */
    fun unlockWithKey(h: Header, myFingerprint: String, myPub: ByteArray, agree: (ByteArray) -> ByteArray): ByteArray {
        val s = h.stanzas.filterIsInstance<Stanza.To>().firstOrNull { it.fingerprint == myFingerprint } ?: throw NotForThisPhone()
        return unwrap(s, myPub, agree)
    }

    /** Decrypts the segments after the header with the unwrapped file key. */
    fun decryptBody(h: Header, inp: DataInputStream, output: OutputStream, fileKey: ByteArray) {
        var index = 0
        while (true) {
            val len = try { inp.readInt() } catch (e: java.io.EOFException) { throw WrongPassphrase() }
            if (len < 16 || len > SEGMENT + 16) throw WrongPassphrase()
            val ct = ByteArray(len).also { try { inp.readFully(it) } catch (e: java.io.EOFException) { throw WrongPassphrase() } }
            val last = atEnd(inp)
            val pt = try {
                Cipher.getInstance("AES/GCM/NoPadding").run {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(fileKey, "AES"), GCMParameterSpec(TAG_BITS, nonce(h.prefix, index)))
                    updateAAD(aad(h.bytes, index, last)); doFinal(ct)
                }
            } catch (e: AEADBadTagException) { throw WrongPassphrase() }
            output.write(pt)
            if (last) break
            index++
        }
        output.flush()
    }

    /** Passphrase-only convenience, used by tests and older callers. */
    fun open(input: InputStream, output: OutputStream, passphrase: CharArray) {
        val inp = DataInputStream(input.buffered())
        val h = readHeader(inp)
        decryptBody(h, inp, output, unlockWithPassphrase(h, passphrase))
    }

    private fun atEnd(inp: DataInputStream): Boolean { inp.mark(1); val b = inp.read(); inp.reset(); return b < 0 }

    private fun nonce(prefix: ByteArray, index: Int) = ByteArray(12).also {
        prefix.copyInto(it, 0)
        it[8] = (index ushr 24).toByte(); it[9] = (index ushr 16).toByte(); it[10] = (index ushr 8).toByte(); it[11] = index.toByte()
    }

    private fun aad(header: ByteArray, index: Int, last: Boolean) = header + byteArrayOf(
        (index ushr 24).toByte(), (index ushr 16).toByte(), (index ushr 8).toByte(), index.toByte(), if (last) 1 else 0,
    )

    private fun readFull(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return n
    }

    /** A passphrase to read aloud: 6 groups of 4 letters and digits without look-alikes (about 124 bits). */
    fun suggestPassphrase(random: SecureRandom = SecureRandom()): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        return (1..6).joinToString("-") { (1..4).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("") }
    }
}
