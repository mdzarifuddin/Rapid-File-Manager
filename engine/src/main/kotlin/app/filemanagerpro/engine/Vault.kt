package app.filemanagerpro.engine

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** A key that can't leave this phone. On Android it lives in the secure hardware. */
interface DeviceKey {
    @Throws(GeneralSecurityException::class)
    fun wrap(data: ByteArray): ByteArray

    @Throws(GeneralSecurityException::class)
    fun unwrap(data: ByteArray): ByteArray
}

/** [id] is the file's name in the vault; [entry] describes the original. */
data class VaultItem(val id: String, val entry: FileEntry)

class VaultLockedException : IOException("The vault is locked")

/**
 * Encrypted files in one folder.
 *
 * A random master key encrypts everything. It is stored twice: locked with the PIN and this phone's own key, and
 * locked with the recovery key. So a PIN can't be guessed from a copy of the folder, and the recovery key still
 * works on another phone or after a reinstall.
 *
 * File layout: MAGIC, 16 random bytes, then blocks of AES-256-GCM. Block 0 holds name, date and place; the last
 * block is marked, so a shortened or reordered file is noticed.
 */
class Vault(
    private val dir: Path,
    private val device: DeviceKey,
    private val journal: TempJournal,
    private val io: DeviceIo = DeviceIo(),
    private val iterations: Int = 310_000,
) {
    enum class State { NONE, READY, DAMAGED }

    private val random = SecureRandom()

    @Volatile
    private var master: ByteArray? = null
    val isOpen: Boolean get() = master != null

    private val keys = dir.resolve(KEYS)
    private val spareKeys = dir.resolve("$KEYS.bak")

    /** DAMAGED means files without any key: never start a new vault over them. */
    fun state(): State = when {
        Files.exists(keys) || Files.exists(spareKeys) -> State.READY
        ids().isNotEmpty() -> State.DAMAGED
        else -> State.NONE
    }

    /** Returns the recovery key, which is shown once and never stored. */
    @Throws(IOException::class)
    fun create(pin: String): String {
        if (state() != State.NONE) throw IOException("There is already a vault here")
        checkPin(pin)
        val key = ByteArray(32).also(random::nextBytes)
        val recovery = newRecoveryKey()
        Files.createDirectories(dir)
        runCatching { Files.createFile(dir.resolve(".nomedia")) }
        val p = Properties()
        putSecret(p, RECOVERY, normal(recovery), key, onlyHere = false)
        putSecret(p, PIN, pin, key, onlyHere = true)
        save(p)
        // Only a vault that is proven to open may take files.
        if (!same(key, open(RECOVERY, normal(recovery), false)) || !same(key, open(PIN, pin, true))) {
            Files.deleteIfExists(keys)
            Files.deleteIfExists(spareKeys)
            throw IOException("The vault couldn't be created on this phone")
        }
        master = key
        return recovery
    }

    /** False when the PIN is wrong. */
    @Throws(IOException::class)
    fun unlock(pin: String): Boolean {
        master = open(PIN, pin, true) ?: return false
        return true
    }

    /** Opens the vault with the recovery key and sets a new PIN for this phone. */
    @Throws(IOException::class)
    fun recover(recovery: String, newPin: String): Boolean {
        checkPin(newPin)
        val key = open(RECOVERY, normal(recovery), false) ?: return false
        master = key
        try {
            changePin(newPin)
        } catch (e: IOException) {
            // Without the new PIN saved, the vault must not stay open as if recovery had worked.
            master = null
            throw e
        }
        return true
    }

    @Throws(IOException::class)
    fun changePin(newPin: String) {
        checkPin(newPin)
        val p = load()
        putSecret(p, PIN, newPin, key(), onlyHere = true)
        save(p)
    }

    fun lock() {
        master = null
    }

    @Throws(IOException::class)
    fun list(): List<VaultItem> {
        val key = key()
        return ids().map { id ->
            try {
                Files.newInputStream(dir.resolve(id)).use { VaultItem(id, Reader(it, key).about) }
            } catch (_: IOException) {
                // Shown rather than hidden, so that a damaged file isn't silently missing.
                VaultItem(id, FileEntry("", "Damaged file", false, 0, 0))
            }
        }.sortedWith { a, b -> NaturalOrder.compare(a.entry.name, b.entry.name) }
    }

    /** Encrypts files and removes each original only after its encrypted copy has been read back and matches. */
    fun add(files: List<Path>, job: Job): OpResult = each(files, job, { it }) { path, report ->
        val before = Listing.entry(path) ?: throw IOException("This file can't be read")
        if (before.isDirectory || Files.isSymbolicLink(path)) throw IOException("Only files can go into the vault")
        if (before.size + before.size / 1000 + SPARE > io.usableSpace(dir)) throw NoSpaceException()
        val key = key()
        temporary(dir) { temp ->
            val sha = MessageDigest.getInstance("SHA-256")
            io.openOutput(temp).use { output ->
                val writer = Writer(output, key, before)
                Files.newInputStream(path).use { input ->
                    val buffer = ByteArray(BLOCK)
                    while (true) {
                        job.check()
                        val n = input.read(buffer)
                        if (n < 0) break
                        sha.update(buffer, 0, n)
                        writer.write(buffer, n)
                        report(n)
                    }
                }
                writer.finish()
                output.fd.sync()
            }
            val back = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(temp).use { Reader(it, key).copyTo(job) { b -> back.update(b) } }
            if (!MessageDigest.isEqual(sha.digest(), back.digest())) throw IOException("The encrypted copy doesn't match the original")
            if (Listing.entry(path) != before) throw IOException("The file changed while it was being added")
            io.rename(temp, dir.resolve(UUID.randomUUID().toString() + ENDING))
        }
        try {
            Files.delete(path)
        } catch (_: IOException) {
            throw IOException("It is in the vault, but the original couldn't be deleted")
        }
        path.toString()
    }

    /** Puts files back where they came from, or into [fallback] when that place is gone. */
    fun takeOut(items: List<VaultItem>, fallback: Path, job: Job): OpResult = each(items, job, { dir.resolve(it.id) }) { item, report ->
        val home = Paths.get(item.entry.path.ifEmpty { throw IOException("This file is damaged") }).parent
        val target = try {
            Files.createDirectories(home)
        } catch (_: IOException) {
            Files.createDirectories(fallback)
        }
        val out = decrypt(item, target, job, report)
        Files.delete(dir.resolve(item.id))
        out.toString()
    }

    /** A readable copy for viewing. The caller must delete it again. */
    fun preview(item: VaultItem, into: Path, job: Job): OpResult = each(listOf(item), job, { dir.resolve(it.id) }) { it, report ->
        decrypt(it, Files.createDirectories(into), job, report).toString()
    }

    fun delete(items: List<VaultItem>, job: Job): OpResult = each(items, job, { dir.resolve(it.id) }) { item, _ ->
        key()
        Files.delete(dir.resolve(item.id))
        null
    }

    private fun decrypt(item: VaultItem, into: Path, job: Job, report: (Int) -> Unit): Path = temporary(into) { temp ->
        val source = dir.resolve(item.id)
        if (Files.size(source) > io.usableSpace(into)) throw NoSpaceException()
        val about = Files.newInputStream(source).use { input ->
            val reader = Reader(input, key())
            io.openOutput(temp).use { output ->
                reader.copyTo(job) { b ->
                    output.write(b, 0, b.size)
                    report(b.size)
                }
                output.fd.sync()
            }
            reader.about
        }
        if (about.name.isBlank() || about.name == "." || about.name == "..") throw IOException(DAMAGED)
        runCatching { Files.setLastModifiedTime(temp, FileTime.fromMillis(about.modified)) }
        val wanted = into.resolve(about.name)
        val target = if (Files.exists(wanted, NOFOLLOW_LINKS)) Names.free(into, about.name, false) else wanted
        io.rename(temp, target)
        target
    }

    private fun <T> each(items: List<T>, job: Job, file: (T) -> Path, step: (T, (Int) -> Unit) -> String?): OpResult {
        val outputs = ArrayList<String>()
        val failures = ArrayList<Failure>()
        val sizes = items.map { runCatching { Files.size(file(it)) }.getOrDefault(0L) }
        val total = sizes.sum()
        var before = 0L
        var done = 0
        for ((i, item) in items.withIndex()) {
            val name = if (item is VaultItem) item.entry.name else file(item).fileName.toString()
            var bytes = before
            val report = { n: Int ->
                bytes += n
                job.onProgress(Progress(i, items.size, bytes, total, name))
            }
            try {
                job.check()
                report(0)
                step(item, report)?.let(outputs::add)
                done++
            } catch (_: CancelledException) {
                return OpResult(done, 0, failures, true, outputs)
            } catch (e: IOException) {
                failures.add(Failure(name, FileOps.describe(e)))
                if (e is VaultLockedException) break
            }
            before += sizes[i]
        }
        return OpResult(done, 0, failures, false, outputs)
    }

    private fun <T> temporary(folder: Path, use: (Path) -> T): T {
        val temp = folder.resolve(INTERNAL_PREFIX + UUID.randomUUID() + PART_SUFFIX)
        journal.add(temp)
        try {
            return use(temp)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
            journal.remove(temp)
        }
    }

    private fun ids(): List<String> = runCatching {
        Files.newDirectoryStream(dir).use { s -> s.map { it.fileName.toString() }.filter { it.endsWith(ENDING) } }
    }.getOrDefault(emptyList())

    private fun key(): ByteArray = master ?: throw VaultLockedException()

    // Keys

    private fun load(): Properties {
        for (file in listOf(keys, spareKeys)) {
            val p = Properties()
            val read = runCatching { Files.newBufferedReader(file).use(p::load) }.isSuccess
            if (read && p.getProperty("$RECOVERY.key") != null) return p
        }
        throw IOException("The vault's key file is damaged or missing")
    }

    /** Two copies, each written completely before it replaces the old one. */
    private fun save(p: Properties) {
        for (file in listOf(spareKeys, keys)) {
            val temp = file.resolveSibling(file.fileName.toString() + ".new")
            val text = ByteArrayOutputStream().also { p.store(it, null) }.toByteArray()
            io.openOutput(temp).use {
                it.write(text, 0, text.size)
                it.fd.sync()
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun putSecret(p: Properties, name: String, secret: String, key: ByteArray, onlyHere: Boolean) {
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val locked = nonce + gcm(Cipher.ENCRYPT_MODE, stretch(secret, salt, iterations), nonce).doFinal(key)
        val stored = try {
            if (onlyHere) device.wrap(locked) else locked
        } catch (e: GeneralSecurityException) {
            throw IOException("This phone's secure storage didn't respond", e)
        }
        p.setProperty("$name.salt", Base64.getEncoder().encodeToString(salt))
        p.setProperty("$name.rounds", iterations.toString())
        p.setProperty("$name.key", Base64.getEncoder().encodeToString(stored))
    }

    /** The master key, or null when [secret] is wrong. */
    private fun open(name: String, secret: String, onlyHere: Boolean): ByteArray? {
        val p = load()
        val stored: ByteArray
        val derived: SecretKeySpec
        try {
            stored = Base64.getDecoder().decode(p.getProperty("$name.key"))
            derived = stretch(secret, Base64.getDecoder().decode(p.getProperty("$name.salt")), p.getProperty("$name.rounds").toInt())
        } catch (_: RuntimeException) {
            throw IOException("The vault's key file is damaged")
        }
        val locked = try {
            if (onlyHere) device.unwrap(stored) else stored
        } catch (_: GeneralSecurityException) {
            // After a reinstall or on another phone.
            throw IOException("This vault was made by another installation. Open it with the recovery key")
        }
        return try {
            gcm(Cipher.DECRYPT_MODE, derived, locked.copyOf(12)).doFinal(locked, 12, locked.size - 12)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun stretch(secret: String, salt: ByteArray, rounds: Int): SecretKeySpec {
        // An empty secret is only possible for a mistyped recovery key.
        val spec = PBEKeySpec(secret.ifEmpty { " " }.toCharArray(), salt, rounds, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun newRecoveryKey(): String =
        (1..24).map { LETTERS[random.nextInt(LETTERS.length)] }.chunked(4).joinToString("-") { it.joinToString("") }

    private fun normal(recovery: String) = recovery.uppercase().filter { it in LETTERS }

    private fun same(a: ByteArray, b: ByteArray?) = b != null && MessageDigest.isEqual(a, b)

    private fun checkPin(pin: String) {
        if (pin.length < MIN_PIN) throw IOException("Use at least $MIN_PIN digits")
    }

    // Blocks

    private class Blocks(master: ByteArray, salt: ByteArray) {
        private val key = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(master, "HmacSHA256"))
            SecretKeySpec(doFinal(salt), "AES")
        }
        private var count = 0

        fun run(mode: Int, data: ByteArray, size: Int, last: Boolean): ByteArray {
            val nonce = ByteBuffer.allocate(12).put(if (last) 1 else 0).putInt(8, count++).array()
            check(count > 0)
            return gcm(mode, key, nonce).doFinal(data, 0, size)
        }
    }

    private inner class Writer(private val out: OutputStream, master: ByteArray, about: FileEntry) {
        private val blocks: Blocks
        private val pending = ByteArray(BLOCK)
        private var filled = 0

        init {
            val salt = ByteArray(16).also(random::nextBytes)
            blocks = Blocks(master, salt)
            val text = ByteArrayOutputStream()
            DataOutputStream(text).run {
                writeUTF(about.path)
                writeLong(about.size)
                writeLong(about.modified)
            }
            val head = blocks.run(Cipher.ENCRYPT_MODE, text.toByteArray(), text.size(), false)
            DataOutputStream(out).run {
                write(MAGIC)
                write(salt)
                writeInt(head.size)
                write(head)
            }
        }

        fun write(data: ByteArray, size: Int) {
            var at = 0
            while (at < size) {
                if (filled == BLOCK) flush(false)
                val n = minOf(size - at, BLOCK - filled)
                data.copyInto(pending, filled, at, at + n)
                filled += n
                at += n
            }
        }

        fun finish() = flush(true)

        private fun flush(last: Boolean) {
            val block = blocks.run(Cipher.ENCRYPT_MODE, pending, filled, last)
            out.write(block, 0, block.size)
            filled = 0
        }
    }

    private class Reader(input: InputStream, master: ByteArray) {
        private val input = PushbackInputStream(input, 1)
        private val blocks: Blocks
        val about: FileEntry

        init {
            try {
                val data = DataInputStream(this.input)
                if (!ByteArray(MAGIC.size).also(data::readFully).contentEquals(MAGIC)) throw IOException(DAMAGED)
                blocks = Blocks(master, ByteArray(16).also(data::readFully))
                val size = data.readInt()
                if (size !in TAG..MAX_ABOUT) throw IOException(DAMAGED)
                val text = DataInputStream(blocks.run(Cipher.DECRYPT_MODE, ByteArray(size).also(data::readFully), size, false).inputStream())
                val path = text.readUTF()
                about = FileEntry(path, path.substringAfterLast('/').substringAfterLast('\\'), false, text.readLong(), text.readLong())
            } catch (_: EOFException) {
                throw IOException(DAMAGED)
            } catch (_: GeneralSecurityException) {
                throw IOException(DAMAGED)
            }
        }

        fun copyTo(job: Job, use: (ByteArray) -> Unit) {
            val buffer = ByteArray(BLOCK + TAG)
            while (true) {
                job.check()
                var n = 0
                while (n < buffer.size) {
                    val r = input.read(buffer, n, buffer.size - n)
                    if (r < 0) break
                    n += r
                }
                val next = input.read()
                if (next >= 0) input.unread(next)
                val plain = try {
                    blocks.run(Cipher.DECRYPT_MODE, buffer, n, next < 0)
                } catch (_: GeneralSecurityException) {
                    throw IOException(DAMAGED)
                }
                use(plain)
                if (next < 0) return
            }
        }
    }

    companion object {
        const val FOLDER = INTERNAL_PREFIX + "vault"
        // 6 digits (1,000,000 combinations) raises the brute-force cost meaningfully
        // over a 4-digit PIN while staying easy to remember for a local vault.
        const val MIN_PIN = 6
        private const val KEYS = "keys"
        private const val PIN = "pin"
        private const val RECOVERY = "recovery"
        private const val ENDING = ".fmpv"
        private const val DAMAGED = "This file is damaged"
        private const val BLOCK = 64 * 1024
        private const val TAG = 16
        private const val SPARE = 1024 * 1024L
        private const val MAX_ABOUT = 256 * 1024
        private val MAGIC = "FMPV1".toByteArray()

        /** No 0, 1, I or O, which look alike on paper. */
        private const val LETTERS = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"

        private fun gcm(mode: Int, key: SecretKeySpec, nonce: ByteArray): Cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, nonce)) }
    }
}
