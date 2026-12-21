package app.filemanagerpro.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.GeneralSecurityException
import kotlin.random.Random

/** Batch rename, duplicates, text editing and the vault. */
class ToolsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: Path
    private lateinit var journal: TempJournal
    private lateinit var ops: FileOps
    private lateinit var bin: RecycleBin

    @Before
    fun setUp() {
        root = tmp.root.toPath().toRealPath()
        journal = TempJournal(root.resolve(".journal").toFile())
        ops = FileOps(journal)
        bin = RecycleBin(ops) { listOf(root) }
    }

    private fun put(name: String, data: ByteArray, age: Long = 0): Path = root.resolve(name).also {
        Files.createDirectories(it.parent)
        Files.write(it, data)
        Files.setLastModifiedTime(it, FileTime.fromMillis(1_700_000_000_000 - age))
    }

    private fun put(name: String, text: String, age: Long = 0) = put(name, text.toByteArray(), age)
    private fun text(name: String) = Files.readAllBytes(root.resolve(name)).decodeToString()
    private fun entry(p: Path) = Listing.entry(p)!!
    private fun names(dir: Path) = Files.newDirectoryStream(dir).use { s -> s.map { it.fileName.toString() }.sorted() }

    // Batch rename

    private fun rename(files: List<Path>, rule: BatchRename.Rule) = BatchRename(ops).rename(files.map(::entry), rule, Job())

    @Test
    fun numbersFilesAndKeepsExtensions() {
        val r = rename(listOf(put("d/x.jpg", "1"), put("d/y.PNG", "2"), put("d/z", "3")), BatchRename.Rule.Number("ছবি"))
        assertEquals(3, r.done)
        assertEquals(listOf("ছবি 01.jpg", "ছবি 02.PNG", "ছবি 03"), names(root.resolve("d")))
    }

    @Test
    fun newNamesMayOverlapOldOnes() {
        val r = rename(listOf(put("d/P 01.txt", "one"), put("d/P 02.txt", "two"), put("d/P 03.txt", "three")), BatchRename.Rule.Number("P", 2))
        assertTrue(r.failures.isEmpty())
        assertEquals(listOf("P 02.txt", "P 03.txt", "P 04.txt"), names(root.resolve("d")))
        assertEquals("one", text("d/P 02.txt"))
        assertEquals("three", text("d/P 04.txt"))
    }

    @Test
    fun namesThatSwapPlacesLoseNothing() {
        // In this order, numbering turns the two names around.
        val r = rename(listOf(put("d/S 02.txt", "b"), put("d/S 01.txt", "a")), BatchRename.Rule.Number("S"))
        assertEquals(2, r.done)
        assertEquals(listOf("S 01.txt", "S 02.txt"), names(root.resolve("d")))
        assertEquals("b", text("d/S 01.txt"))
        assertEquals("a", text("d/S 02.txt"))
    }

    @Test
    fun batchRenameNeverReplacesAnotherFile() {
        val a = put("d/a.txt", "a")
        put("d/N 01.txt", "keep")
        val r = rename(listOf(a), BatchRename.Rule.Number("N"))
        assertEquals(0, r.done)
        assertEquals(1, r.failures.size)
        assertEquals("keep", text("d/N 01.txt"))
    }

    @Test
    fun badBatchNamesAreReported() {
        val e = listOf(entry(put("d/ab.txt", "1")), entry(put("d/cb.txt", "2")))
        fun problem(rule: BatchRename.Rule) = BatchRename.problem(e, BatchRename.names(e, rule), listOf("ab.txt", "cb.txt", "X 02.txt"))
        assertNotNull(problem(BatchRename.Rule.Add("a/", "")))
        assertNotNull(problem(BatchRename.Rule.Number("X")))
        assertNull(problem(BatchRename.Rule.Add("new ", "")))
        assertNotNull(BatchRename.problem(e, listOf("k.txt", "K.txt"), emptyList()))
        assertNotNull(BatchRename.problem(e, listOf(".txt", "k.txt"), emptyList()))
    }

    // Duplicates

    @Test
    fun findsCopiesByContentsOnly() {
        val big = Random(1).nextBytes(300_000)
        val old = put("a/old.bin", big, age = 5000)
        val copy = put("b/copy.bin", big)
        put("b/almost.bin", big.copyOf().also { it[299_999]++ })
        put("same name/old.bin", "other")
        put(".hidden/copy.bin", big)
        put("Android/copy.bin", big)
        put("e1", "")
        put("e2", "")
        val groups = Duplicates(bin).scan(listOf(root), { true })
        assertEquals(1, groups.size)
        assertEquals(listOf(old.toString(), copy.toString()), groups[0].files.map { it.path })
        assertEquals(300_000L, groups[0].wasted)
        assertTrue(Duplicates(bin).scan(listOf(root), { false }).isEmpty())
    }

    @Test
    fun theLastCopyIsAlwaysKept() {
        val a = put("a.txt", "same", age = 10)
        val b = put("b.txt", "same")
        val d = Duplicates(bin)
        val groups = d.scan(listOf(root), { true })
        val all = d.remove(groups, setOf(a.toString(), b.toString()), Job())
        assertEquals(0, all.done)
        assertEquals(2, all.failures.size)
        // The copy that was meant to stay has changed meanwhile.
        put("a.txt", "different")
        assertEquals(0, d.remove(groups, setOf(b.toString()), Job()).done)
        assertTrue(Files.exists(b))
        put("a.txt", "same", age = 10)
        assertEquals(1, d.remove(groups, setOf(b.toString()), Job()).done)
        assertTrue(Files.exists(a) && !Files.exists(b))
        assertEquals(1, bin.list().size)
    }

    // Text

    @Test
    fun editedTextKeepsItsFormat() {
        val t = TextFile(journal)
        val win = put("w.txt", "এক\r\nদুই\r\n")
        t.save(t.load(win).also { assertEquals("এক\nদুই\n", it.text) }, "এক\nতিন\n")
        assertEquals("এক\r\nতিন\r\n", text("w.txt"))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val mark = put("m.txt", bom + "hi".toByteArray())
        t.save(t.load(mark).also { assertEquals("hi", it.text) }, "ho")
        assertArrayEquals(bom + "ho".toByteArray(), Files.readAllBytes(mark))
        val mixed = t.load(put("x.txt", "a\r\nb\nc"))
        t.save(mixed, mixed.text)
        assertEquals("a\r\nb\nc", text("x.txt"))
        val empty = t.load(put("empty.txt", ""))
        t.save(empty, "now\nfull")
        assertEquals("now\nfull", text("empty.txt"))
    }

    @Test
    fun binaryFilesAreNotEdited() {
        val t = TextFile(journal)
        val bad = listOf(put("b.txt", byteArrayOf(-1, -40, 0, 5)), put("n.txt", byteArrayOf(65, 0, 66)), put("big.txt", ByteArray(600_000) { 65 }))
        for (p in bad) assertThrows(IOException::class.java) { t.load(p) }
    }

    @Test
    fun savingNeverOverwritesNewerChanges() {
        val t = TextFile(journal)
        val loaded = t.load(put("d/a.txt", "one", age = 9000))
        put("d/a.txt", "changed elsewhere")
        assertThrows(ChangedMeanwhileException::class.java) { t.save(loaded, "mine") }
        assertEquals("changed elsewhere", text("d/a.txt"))
        t.save(loaded, "mine", asCopy = true)
        assertEquals("mine", text("d/a (1).txt"))
        assertEquals(listOf("a (1).txt", "a.txt"), names(root.resolve("d")))
    }

    // Vault

    private class FakeKey(private val x: Byte = 7) : DeviceKey {
        override fun wrap(data: ByteArray) = byteArrayOf(x) + data.map { (it + x).toByte() }.toByteArray()
        override fun unwrap(data: ByteArray): ByteArray {
            if (data[0] != x) throw GeneralSecurityException("other phone")
            return data.drop(1).map { (it - x).toByte() }.toByteArray()
        }
    }

    private val store get() = root.resolve(Vault.FOLDER)
    private fun vault(key: DeviceKey = FakeKey(), io: DeviceIo = DeviceIo()) = Vault(store, key, journal, io, iterations = 1000)
    private fun stored() = names(store).filter { it.endsWith(".fmpv") }

    @Test
    fun vaultKeepsFilesOfEverySize() {
        val v = vault()
        v.create("1234")
        for (size in listOf(0, 1, 65_535, 65_536, 65_537, 200_000)) {
            val data = Random(size).nextBytes(size)
            val p = put("d/গোপন $size.jpg", data)
            val stamp = Files.getLastModifiedTime(p)
            assertEquals(1, v.add(listOf(p), Job()).done)
            assertFalse(Files.exists(p))
            val item = v.list().single()
            assertEquals("গোপন $size.jpg", item.entry.name)
            assertEquals(size.toLong(), item.entry.size)
            assertEquals(1, v.takeOut(listOf(item), root, Job()).done)
            assertArrayEquals(data, Files.readAllBytes(p))
            assertEquals(stamp, Files.getLastModifiedTime(p))
            assertTrue(v.list().isEmpty())
        }
    }

    @Test
    fun nothingReadableIsStored() {
        val v = vault()
        v.create("1234")
        v.add(listOf(put("secret-name.txt", "secret words ".repeat(50))), Job())
        for (n in names(store)) {
            val raw = String(Files.readAllBytes(store.resolve(n)), Charsets.ISO_8859_1)
            assertFalse(n.contains("secret") || raw.contains("secret"))
        }
    }

    @Test
    fun onlyTheRightPinOpensTheVault() {
        vault().create("1234")
        val v = vault()
        assertThrows(VaultLockedException::class.java) { v.list() }
        assertFalse(v.unlock("1235"))
        assertFalse(v.isOpen)
        assertTrue(v.unlock("1234"))
        v.lock()
        assertThrows(VaultLockedException::class.java) { v.list() }
        assertThrows(IOException::class.java) { v.create("9999") }
    }

    @Test
    fun recoveryKeyWorksAfterAReinstall() {
        val first = vault()
        val recovery = first.create("1234")
        first.add(listOf(put("a.txt", "text")), Job())
        val other = vault(FakeKey(9))
        assertThrows(IOException::class.java) { other.unlock("1234") }
        assertFalse(other.recover("AAAA-AAAA-AAAA-AAAA-AAAA-AAAA", "5678"))
        assertFalse(other.recover("", "5678"))
        assertTrue(other.recover(recovery.lowercase().replace("-", " "), "5678"))
        assertEquals("a.txt", other.list().single().entry.name)
        assertTrue(vault(FakeKey(9)).unlock("5678"))
    }

    @Test
    fun changedOrShortenedVaultFilesAreNoticed() {
        val v = vault()
        v.create("1234")
        v.add(listOf(put("a.bin", ByteArray(200_000) { 1 })), Job())
        val file = store.resolve(stored().single())
        val good = Files.readAllBytes(file)
        val item = v.list().single()
        // One changed byte, a cut end, and exactly the last block missing.
        val bad = listOf(good.copyOf().also { it[150_000]++ }, good.copyOf(good.size - 10), good.copyOf(good.size - (200_000 - 3 * 65_536) - 16))
        for (b in bad) {
            Files.write(file, b)
            assertEquals(0, v.takeOut(listOf(item), root, Job()).done)
            assertFalse(Files.exists(root.resolve("a.bin")))
            assertTrue(Files.exists(file))
        }
        Files.write(file, good)
        assertEquals(1, v.takeOut(listOf(item), root, Job()).done)
    }

    @Test
    fun originalStaysWhenAddingFails() {
        val broken = object : DeviceIo() {
            var corrupt = false
            var free = Long.MAX_VALUE
            override fun usableSpace(dir: Path) = free
            override fun openOutput(path: Path) = object : FileOutputStream(path.toFile()) {
                override fun write(b: ByteArray, off: Int, len: Int) =
                    super.write(if (corrupt && len > 1000) b.copyOf().also { it[off + 5]++ } else b, off, len)
            }
        }
        val v = vault(io = broken)
        v.create("1234")
        val p = put("a.bin", ByteArray(100_000))
        broken.corrupt = true
        assertEquals(0, v.add(listOf(p), Job()).done)
        broken.corrupt = false
        broken.free = 10
        assertEquals(0, v.add(listOf(p), Job()).done)
        broken.free = Long.MAX_VALUE
        assertTrue(v.add(listOf(p), Job().also { it.cancel() }).cancelled)
        assertTrue(Files.exists(p))
        assertTrue(stored().isEmpty())
        assertTrue(names(store).none { it.endsWith(".part") })
    }

    @Test
    fun lostKeysNeverLeadToANewVaultOverOldFiles() {
        val v = vault()
        v.create("1234")
        v.add(listOf(put("a.txt", "x")), Job())
        Files.delete(store.resolve("keys"))
        assertTrue(vault().unlock("1234"))
        Files.delete(store.resolve("keys.bak"))
        assertEquals(Vault.State.DAMAGED, vault().state())
        assertThrows(IOException::class.java) { vault().create("1234") }
    }
}
