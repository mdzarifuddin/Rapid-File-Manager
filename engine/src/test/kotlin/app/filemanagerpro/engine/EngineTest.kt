package app.filemanagerpro.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class EngineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Folders a and b behave like two separate drives. */
    private inner class FakeDevice : DeviceIo() {
        var free = Long.MAX_VALUE
        var writeError: String? = null
        var corrupt = false

        override fun usableSpace(dir: Path) = free

        override fun rename(from: Path, to: Path) {
            if (from.startsWith(a) != to.startsWith(a)) throw AtomicMoveNotSupportedException("$from", "$to", "EXDEV")
            super.rename(from, to)
        }

        override fun openOutput(path: Path): FileOutputStream = object : FileOutputStream(path.toFile()) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                writeError?.let { throw IOException(it) }
                val data = if (corrupt) b.copyOf().also { it[off] = (it[off] + 1).toByte() } else b
                super.write(data, off, len)
            }
        }
    }

    private lateinit var a: Path
    private lateinit var b: Path
    private lateinit var device: FakeDevice
    private lateinit var ops: FileOps
    private lateinit var bin: RecycleBin

    @Before
    fun setUp() {
        val root = tmp.root.toPath().toRealPath()
        a = Files.createDirectory(root.resolve("a"))
        b = Files.createDirectory(root.resolve("b"))
        device = FakeDevice()
        ops = FileOps(TempJournal(root.resolve("journal").toFile()), device)
        bin = RecycleBin(ops, device) { listOf(a, b) }
    }

    private fun Path.put(text: String): Path {
        Files.createDirectories(parent)
        return Files.write(this, text.toByteArray())
    }

    private val Path.text get() = String(Files.readAllBytes(this))
    private val Path.present get() = Files.exists(this)
    private fun Path.names() = Files.newDirectoryStream(this).use { s -> s.map { it.fileName.toString() }.sorted() }
    private fun OpResult.ok() {
        assertEquals(emptyList<Failure>(), failures)
        assertFalse(cancelled)
    }

    @Test
    fun copiesTreeWithBanglaNames() {
        a.resolve("ছবি/গ্রাম/নদী ১.txt").put("জল")
        Files.createDirectories(a.resolve("ছবি/empty"))
        ops.copy(listOf(a.resolve("ছবি")), b, Job()).ok()
        assertEquals("জল", b.resolve("ছবি/গ্রাম/নদী ১.txt").text)
        assertTrue(b.resolve("ছবি/empty").present)
        assertTrue(a.resolve("ছবি/গ্রাম/নদী ১.txt").present)
    }

    @Test
    fun copyKeepsModifiedTime() {
        val f = a.resolve("x").put("1")
        Files.setLastModifiedTime(f, FileTime.fromMillis(1_000_000_000_000))
        ops.copy(listOf(f), b, Job()).ok()
        assertEquals(1_000_000_000_000, Files.getLastModifiedTime(b.resolve("x")).toMillis())
    }

    @Test
    fun moveAcrossDrives() {
        a.resolve("d/x").put("1")
        a.resolve("d/e/y").put("2")
        val r = ops.move(listOf(a.resolve("d")), b, Job())
        r.ok()
        assertEquals(setOf(b.resolve("d/x").toString(), b.resolve("d/e/y").toString()), r.outputs.toSet())
        assertFalse(a.resolve("d").present)
        assertEquals("1", b.resolve("d/x").text)
        assertEquals("2", b.resolve("d/e/y").text)
    }

    @Test
    fun moveWithinDrive() {
        val f = a.resolve("x").put("1")
        Files.createDirectory(a.resolve("d"))
        ops.move(listOf(f), a.resolve("d"), Job()).ok()
        assertFalse(f.present)
        assertEquals("1", a.resolve("d/x").text)
    }

    @Test
    fun moveToSameFolderChangesNothing() {
        ops.move(listOf(a.resolve("x").put("1")), a, Job()).ok()
        assertEquals(listOf("x"), a.names())
    }

    @Test
    fun copyToSameFolderNumbersTheCopy() {
        val f = a.resolve("x.txt").put("1")
        repeat(2) { ops.copy(listOf(f), a, Job()).ok() }
        assertEquals(listOf("x (1).txt", "x (2).txt", "x.txt"), a.names())
    }

    @Test
    fun folderIntoItselfIsRefused() {
        val d = a.resolve("d")
        d.resolve("e/x").put("1")
        assertEquals(1, ops.move(listOf(d), d.resolve("e"), Job()).failures.size)
        assertEquals(1, ops.copy(listOf(d), d.resolve("e"), Job()).failures.size)
        assertEquals(listOf("x"), d.resolve("e").names())
    }

    @Test
    fun conflictChoices() {
        val f = a.resolve("x").put("new")
        b.resolve("x").put("old")
        assertEquals(1, ops.move(listOf(f), b, Job(onConflict = { ConflictChoice.SKIP })).skipped)
        assertEquals("old", b.resolve("x").text)
        assertTrue(f.present)
        ops.copy(listOf(f), b, Job(onConflict = { ConflictChoice.KEEP_BOTH })).ok()
        assertEquals("new", b.resolve("x (1)").text)
        assertEquals("old", b.resolve("x").text)
        ops.move(listOf(f), b, Job(onConflict = { ConflictChoice.REPLACE })).ok()
        assertEquals("new", b.resolve("x").text)
        assertFalse(f.present)
    }

    @Test
    fun replaceNeverDeletesAFolder() {
        val f = a.resolve("x").put("file")
        b.resolve("x/keep").put("safe")
        ops.copy(listOf(f), b, Job(onConflict = { ConflictChoice.REPLACE })).ok()
        assertEquals("safe", b.resolve("x/keep").text)
        assertEquals("file", b.resolve("x (1)").text)
    }

    @Test
    fun mergeKeepsSkippedOriginals() {
        a.resolve("d/x").put("new")
        a.resolve("d/y").put("y")
        b.resolve("d/x").put("old")
        ops.move(listOf(a.resolve("d")), b, Job(onConflict = { ConflictChoice.SKIP })).ok()
        assertEquals("new", a.resolve("d/x").text)
        assertEquals("old", b.resolve("d/x").text)
        assertFalse(a.resolve("d/y").present)
        assertEquals("y", b.resolve("d/y").text)
    }

    @Test
    fun fullDriveIsCaughtBeforeCopying() {
        val f = a.resolve("x").put("12345")
        device.free = 3
        assertEquals("Not enough free space", ops.copy(listOf(f), b, Job()).failures.single().reason)
        assertEquals("Not enough free space", ops.move(listOf(f), b, Job()).failures.single().reason)
        assertTrue(f.present)
        assertEquals(emptyList<String>(), b.names())
    }

    @Test
    fun driveFillingUpMidwayLeavesNoPartialFile() {
        val f = a.resolve("x").put("12345")
        device.writeError = "write failed: ENOSPC"
        assertEquals("Not enough free space", ops.move(listOf(f), b, Job()).failures.single().reason)
        assertTrue(f.present)
        assertEquals(emptyList<String>(), b.names())
    }

    @Test
    fun removedDriveKeepsOriginals() {
        val x = a.resolve("x").put("1")
        val y = a.resolve("y").put("2")
        device.writeError = "EIO"
        assertEquals(2, ops.move(listOf(x, y), b, Job()).failures.size)
        assertTrue(x.present && y.present)
    }

    @Test
    fun damagedCopyKeepsOriginal() {
        val f = a.resolve("x").put("12345")
        device.corrupt = true
        assertEquals(1, ops.move(listOf(f), b, Job()).failures.size)
        assertEquals("12345", f.text)
        assertEquals(emptyList<String>(), b.names())
    }

    @Test
    fun cancelMidwayLeavesNoPartialFile() {
        val size = 5L shl 20
        val f = Files.write(a.resolve("big"), ByteArray(size.toInt()))
        lateinit var job: Job
        job = Job(onProgress = { if (it.bytesDone > (2 shl 20)) job.cancel() })
        assertTrue(ops.move(listOf(f), b, job).cancelled)
        assertEquals(size, Files.size(f))
        assertEquals(emptyList<String>(), b.names())
    }

    @Test
    fun crashLeftoversAreCleanedButNothingElse() {
        val file = tmp.root.toPath().resolve("j").toFile()
        val part = b.resolve(".fmp-1.part").put("half")
        val user = b.resolve("mine.txt").put("keep")
        TempJournal(file).apply { add(part); add(user) }
        assertEquals(1, TempJournal(file).cleanUp())
        assertFalse(part.present)
        assertTrue(user.present)
        assertFalse(file.exists())
    }

    @Test
    fun leftoversOnARemovedDriveAreCleanedWhenItReturns() {
        val file = tmp.root.toPath().resolve("j").toFile()
        val card = tmp.root.toPath().resolve("card")
        val part = card.resolve(".fmp-1.part")
        TempJournal(file).add(part)
        val journal = TempJournal(file)
        assertEquals(0, journal.cleanUp())
        // Other work in between must not forget it.
        val other = b.resolve(".fmp-2.part")
        journal.add(other)
        journal.remove(other)
        part.put("half")
        assertEquals(1, TempJournal(file).cleanUp())
        assertFalse(part.present)
        assertFalse(file.exists())
    }

    @Test
    fun cleanerListsOnlyRealJunk() {
        val junkFiles = listOf(a.resolve("Download/old.tmp").put("1"), a.resolve("app.log").put("1"))
        a.resolve("Download/setup.apk").put("1")
        a.resolve("Documents/thesis.docx").put("1")
        a.resolve("Android/data/x/cache.tmp").put("1")
        a.resolve(".marker/x.tmp").put("1")
        Files.createDirectories(a.resolve("Music"))
        Files.createDirectories(a.resolve("Pictures/Old/deep/deeper"))
        Files.createDirectories(a.resolve("Documents/Empty"))
        val later = Junk { System.currentTimeMillis() + 2L * 24 * 60 * 60 * 1000 }
        val r = later.scan(listOf(a)) { true }
        assertEquals(junkFiles.map { it.toString() }.toSet(), r.temporary.map { it.path }.toSet())
        assertEquals(listOf("setup.apk"), r.installers.map { it.name })
        assertEquals(setOf("Old", "Empty"), r.emptyFolders.map { it.name }.toSet())
        // Fresh files may still be in use.
        val fresh = Junk().scan(listOf(a)) { true }
        assertTrue(fresh.temporary.isEmpty() && fresh.emptyFolders.isEmpty())
    }

    @Test
    fun cleanerKeepsAFolderThatGotAFileAfterTheScan() {
        val gone = Files.createDirectories(a.resolve("p/gone/inner")).parent
        val used = Files.createDirectories(a.resolve("p/used/inner")).parent
        val file = used.resolve("inner/new.txt").put("important")
        val r = Junk().removeEmpty(listOf(gone, used), Job())
        assertEquals(1, r.done)
        assertEquals(1, r.failures.size)
        assertFalse(gone.present)
        assertEquals("important", file.text)
    }

    @Test
    fun foldersAreDescribedByWhatTheyHold() {
        fun info(name: String, vararg files: String, showHidden: Boolean = false): FolderInfo? {
            val dir = Files.createDirectories(a.resolve(name))
            files.forEach { dir.resolve(it).put("1") }
            return FolderInfo.read(dir, showHidden)
        }
        assertEquals(FolderInfo(3, Kind.IMAGE), info("photos", "1.jpg", "2.PNG", "note.txt"))
        assertEquals(FolderInfo(2, Kind.MEDIA), info("camera", "1.jpg", "2.mp4"))
        assertEquals(FolderInfo(2, Kind.DOCUMENT), info("papers", "1.pdf", "2.docx"))
        assertEquals(FolderInfo(3, Kind.MIXED), info("mix", "1.pdf", "2.mp3", "3.jpg"))
        assertEquals(FolderInfo(0, null), info("empty"))
        assertEquals(FolderInfo(1, null), info("odd", "1.xyz"))
        assertEquals(FolderInfo(0, null), info("hidden", ".a.jpg"))
        assertEquals(FolderInfo(1, Kind.IMAGE), info("hidden", showHidden = true))
        assertEquals(FolderInfo(1, Kind.AUDIO), info("nested", "album/1.mp3", "album/2.mp3"))
        assertEquals(null, FolderInfo.read(a.resolve("missing"), false))
    }

    @Test
    fun renameRules() {
        val f = a.resolve("x.txt").put("1")
        a.resolve("y.txt").put("2")
        for (bad in listOf("", " ", "..", "a/b", "a:b", "y.txt", "ক".repeat(100))) {
            assertThrows(IOException::class.java) { ops.rename(f, bad) }
        }
        assertEquals("1", f.text)
        assertEquals("2", a.resolve("y.txt").text)
        ops.rename(f, "X.txt")
        assertEquals(listOf("X.txt", "y.txt"), a.names())
    }

    @Test
    fun longNamesCanStillBeNumbered() {
        val p = Names.free(a, "ক".repeat(83) + ".txt", false).fileName.toString()
        assertTrue(p.toByteArray().size <= 255)
        assertTrue(p.endsWith(" (1).txt"))
    }

    @Test
    fun binRoundTrip() {
        val f = a.resolve("d/নোট.txt").put("1")
        bin.put(listOf(a.resolve("d")), Job()).ok()
        assertFalse(a.resolve("d").present)
        assertEquals(emptyList<FileEntry>(), Listing.list(a, showHidden = true))
        bin.restore(bin.list(), Job()).ok()
        assertEquals("1", f.text)
        assertEquals(0, bin.list().size)
    }

    @Test
    fun restoreDoesNotOverwrite() {
        val f = a.resolve("d/x").put("old")
        bin.put(listOf(f), Job()).ok()
        f.put("new")
        bin.restore(bin.list(), Job()).ok()
        assertEquals("new", f.text)
        assertEquals("old", a.resolve("d/x (1)").text)
    }

    @Test
    fun restoreRecreatesMissingFolder() {
        val f = a.resolve("d/x").put("1")
        bin.put(listOf(f), Job()).ok()
        Files.delete(a.resolve("d"))
        bin.restore(bin.list(), Job()).ok()
        assertEquals("1", f.text)
    }

    @Test
    fun binRefusesDrivesAndKeepsDamagedEntries() {
        assertEquals(1, bin.put(listOf(a), Job()).failures.size)
        bin.put(listOf(a.resolve("x").put("1")), Job()).ok()
        Files.delete(a.resolve(RecycleBin.BIN).resolve(bin.list().single().id).resolve("info"))
        bin.restore(bin.list(), Job()).ok()
        assertEquals("1", a.resolve("x").text)
    }

    @Test
    fun emptyingBin() {
        a.resolve("d/x").put("1")
        bin.put(listOf(a.resolve("d")), Job()).ok()
        bin.deleteForever(bin.list(), Job()).ok()
        assertEquals(listOf(".nomedia"), a.resolve(RecycleBin.BIN).names())
    }

    @Test
    fun naturalSortWithFoldersFirst() {
        for (n in listOf("file10", "File2", "file1")) a.resolve(n).put("")
        Files.createDirectory(a.resolve("z"))
        val items = Listing.list(a, false)
        assertEquals(listOf("z", "file1", "File2", "file10"), Listing.sort(items, SortOrder()).map { it.name })
        assertEquals(listOf("z", "file10", "File2", "file1"), Listing.sort(items, SortOrder(SortKey.NAME, true)).map { it.name })
    }

    @Test
    fun searchFindsNestedNamesAndSkipsHiddenAndBin() {
        a.resolve("x/y/Rent 2026.pdf").put("1")
        a.resolve("rent.txt").put("1")
        a.resolve(".secret/rent.txt").put("1")
        a.resolve("নোট/ভাড়া.txt").put("1")
        bin.put(listOf(a.resolve("old rent").put("1")), Job()).ok()
        fun find(q: String, hidden: Boolean = false) =
            buildList { Search.run(listOf(a), q, hidden, { true }) { add(it.name) } }
        assertEquals(listOf("rent.txt", "Rent 2026.pdf"), find("RENT"))
        assertEquals(3, find("rent", hidden = true).size)
        assertEquals(listOf("ভাড়া.txt"), find("ভাড়া"))
    }

    @Test
    fun searchStopsWhenAsked() {
        repeat(50) { a.resolve("f$it").put("") }
        var found = 0
        Search.run(listOf(a), "f", false, { found < 3 }) { found++ }
        assertEquals(3, found)
    }

    @Test
    fun lists10000Files() {
        repeat(10_000) { Files.createFile(a.resolve("IMG_$it.jpg")) }
        val t = System.nanoTime()
        assertEquals(10_000, Listing.sort(Listing.list(a, false), SortOrder()).size)
        println("10,000 files listed and sorted in ${(System.nanoTime() - t) / 1_000_000} ms")
    }
}
