package app.filemanagerpro.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class ZipTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private lateinit var a: Path
    private lateinit var b: Path
    private var space = Long.MAX_VALUE
    private val zip by lazy {
        Zip(TempJournal(tmp.root.resolve("journal")), object : DeviceIo() {
            override fun usableSpace(dir: Path) = space
        })
    }

    @Before
    fun setUp() {
        a = tmp.newFolder("a").toPath()
        b = tmp.newFolder("b").toPath()
    }

    private fun put(path: String, bytes: ByteArray): Path = a.resolve(path).also { Files.createDirectories(it.parent); Files.write(it, bytes) }

    private fun raw(vararg entries: Pair<String, String>): Path = a.resolve("raw.zip").also { p ->
        ZipOutputStream(Files.newOutputStream(p)).use { z -> for ((n, t) in entries) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }

    private fun tree(dir: Path): Set<String> = Files.walk(dir).use { w -> w.filter { it != dir }.map { dir.relativize(it).toString().replace('\\', '/') }.toList().toSet() }

    private fun sample(): List<Path> {
        put("Docs/note.txt", "hello".repeat(10_000).toByteArray())
        put("Docs/ভাড়ার রসিদ.pdf", Random(1).nextBytes(700_000))
        put("Docs/zero.jpg", ByteArray(0))
        put("Docs/photo.jpg", Random(2).nextBytes(400_000))
        Files.createDirectories(a.resolve("Docs/Empty"))
        return listOf(a.resolve("Docs"), put("single.txt", "x".toByteArray()))
    }

    private fun roundTrip(password: String?) {
        val r = zip.compress(sample(), b, "out.zip", Job(), password)
        assertEquals(emptyList<Failure>(), r.failures)
        assertEquals(5, r.done)
        val archive = b.resolve("out.zip")
        assertEquals(password != null, zip.read(archive).needsPassword)
        val x = zip.extract(archive, b, Job(), password, newFolder = "out")
        assertEquals(emptyList<Failure>(), x.failures)
        assertEquals(5, x.done)
        assertEquals(tree(a), tree(b.resolve("out")))
        for (f in tree(a)) if (Files.isRegularFile(a.resolve(f))) assertArrayEquals(f, Files.readAllBytes(a.resolve(f)), Files.readAllBytes(b.resolve("out/$f")))
        assertEquals(setOf("out.zip", "out"), b.toFile().list()!!.toSet())
    }

    @Test fun roundTripKeepsEveryByte() = roundTrip(null)

    @Test fun roundTripWithPassword() = roundTrip("গোপন 123")

    @Test
    fun otherProgramsCanReadOurZip() {
        zip.compress(sample(), b, "out.zip", Job())
        val names = ArrayList<String>()
        ZipInputStream(Files.newInputStream(b.resolve("out.zip"))).use { z -> while (true) names.add((z.nextEntry ?: break).name).also { z.readBytes() } }
        assertTrue(names.toString(), names.containsAll(listOf("Docs/ভাড়ার রসিদ.pdf", "Docs/Empty/", "single.txt")))
    }

    @Test
    fun wrongOrMissingPasswordLeavesNothing() {
        zip.compress(sample(), b, "out.zip", Job(), "right")
        for (p in listOf("wrong", null, "")) {
            val r = zip.extract(b.resolve("out.zip"), b, Job(), p, newFolder = "out")
            assertEquals(0, r.done)
            assertEquals("Wrong password", r.failures.single().reason)
            assertEquals(listOf("out.zip"), b.toFile().list()!!.toList())
        }
    }

    @Test
    fun namesThatLeaveTheFolderAreBlocked() {
        val r = zip.extract(raw("../evil.txt" to "1", "x/../../evil2.txt" to "1", "..\\evil3.txt" to "1", "/abs.txt" to "ok", "good.txt" to "ok"), b, Job())
        assertEquals(3, r.failures.size)
        assertEquals(setOf("abs.txt", "good.txt"), tree(b))
        assertFalse(tmp.root.list()!!.any { it.startsWith("evil") })
        assertNull(Zip.safePath(".."))
        assertEquals("a_b/c", Zip.safePath("a:b/./c"))
    }

    @Test
    fun damagedZipIsReportedAndLeavesNoPartialFile() {
        val p = raw("big.bin" to "abcdefgh".repeat(50_000))
        RandomAccessFile(p.toFile(), "rw").use { it.seek(120); it.write(ByteArray(40) { 0x55 }) }
        val r = zip.extract(p, b, Job(), newFolder = "n")
        assertEquals(0, r.done)
        assertEquals(1, r.failures.size)
        assertEquals(emptySet<String>(), tree(b))
        val notZip = put("fake.zip", "this is not a zip".toByteArray())
        assertTrue(runCatching { zip.read(notZip) }.exceptionOrNull()!!.message!!.startsWith("The ZIP is damaged"))
    }

    @Test
    fun existingFilesFollowTheAnswer() {
        val p = raw("f.txt" to "new")
        Files.write(b.resolve("f.txt"), "old".toByteArray())
        zip.extract(p, b, Job(onConflict = { ConflictChoice.SKIP }))
        assertEquals("old", String(Files.readAllBytes(b.resolve("f.txt"))))
        zip.extract(p, b, Job(onConflict = { ConflictChoice.KEEP_BOTH }))
        assertEquals(setOf("f.txt", "f (1).txt"), tree(b))
        zip.extract(p, b, Job(onConflict = { ConflictChoice.REPLACE }))
        assertEquals("new", String(Files.readAllBytes(b.resolve("f.txt"))))
    }

    @Test
    fun cancelAndFullPhoneLeaveNothing() {
        val sources = sample()
        lateinit var job: Job
        job = Job(onProgress = { if (it.bytesDone > 300_000) job.cancel() })
        assertTrue(zip.compress(sources, b, "c.zip", job).cancelled)
        assertEquals(emptySet<String>(), tree(b))
        zip.compress(sources, a, "ok.zip", Job())
        job = Job(onProgress = { if (it.bytesDone > 10_000) job.cancel() })
        assertTrue(zip.extract(a.resolve("ok.zip"), b, job, newFolder = "n").cancelled)
        assertFalse(tree(b).any { ".part" in it })
        space = 1000
        val r = zip.extract(a.resolve("ok.zip"), tmp.newFolder("c").toPath(), Job(), newFolder = "n")
        assertEquals("Not enough free space", r.failures.single().reason)
    }

    @Test
    fun listsFoldersThatTheZipNeverMentions() {
        val c = zip.read(raw("a/b/c.txt" to "1", "a/d.txt" to "1", "z.txt" to "1"))
        assertEquals(listOf("a", "z.txt"), c.list("").map { it.name })
        assertEquals(listOf("b", "d.txt"), c.list("a").map { it.name })
        assertEquals(listOf("a/b/c.txt"), c.list("a/b").map { it.path })
        assertEquals(3, c.fileCount)
        val r = zip.extract(a.resolve("raw.zip"), b, Job(), only = "a/b/c.txt")
        assertEquals(listOf(b.resolve("c.txt").toString()), r.outputs)
    }
}
