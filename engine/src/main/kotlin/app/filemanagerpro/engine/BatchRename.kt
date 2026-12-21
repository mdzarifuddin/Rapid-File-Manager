package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths

/** Renames many files of one folder at once. Extensions always stay as they are. */
class BatchRename(private val ops: FileOps) {
    sealed interface Rule {
        /** "Trip 01.jpg", "Trip 02.jpg", … */
        data class Number(val base: String, val start: Int = 1) : Rule
        data class Replace(val find: String, val with: String) : Rule
        data class Add(val before: String, val after: String) : Rule
    }

    /**
     * Files whose new name is still in use wait until it is free, so "1 to 2, 2 to 3" works.
     * Every step leaves each file under a normal visible name, whatever happens in between.
     */
    fun rename(entries: List<FileEntry>, rule: Rule, job: Job): OpResult {
        val outputs = ArrayList<String>()
        val failures = ArrayList<Failure>()
        val waiting = ArrayDeque(entries.zip(names(entries, rule)).filter { (e, name) -> e.name != name }.map { (e, name) -> Paths.get(e.path) to name })
        val total = waiting.size
        var done = 0
        var stuck = 0
        while (waiting.isNotEmpty()) {
            if (job.isCancelled) return OpResult(done, 0, failures, true, outputs)
            job.onProgress(Progress(done, total, currentName = waiting.first().first.fileName.toString()))
            val (path, name) = waiting.removeFirst()
            val target = path.resolveSibling(name)
            if (isOther(path, target)) {
                if (waiting.none { it.first.toString().equals(target.toString(), ignoreCase = true) }) {
                    failures.add(Failure(path.toString(), "\"$name\" is already used here"))
                } else if (stuck++ < waiting.size) {
                    waiting.addLast(path to name)
                } else {
                    // A circle, such as swapping two names: step aside first.
                    stuck = 0
                    attempt(path, failures) {
                        outputs.add(path.toString())
                        waiting.addLast(ops.rename(path, Names.free(path.parent, name, false).fileName.toString()) to name)
                    }
                }
                continue
            }
            stuck = 0
            attempt(path, failures) {
                outputs.add(ops.rename(path, name).toString())
                outputs.add(path.toString())
                done++
            }
        }
        return OpResult(done, 0, failures, false, outputs)
    }

    private fun attempt(path: Path, failures: MutableList<Failure>, step: () -> Unit) {
        try {
            step()
        } catch (e: IOException) {
            failures.add(Failure(path.toString(), FileOps.describe(e)))
        }
    }

    /** On Android's storage "a.jpg" and "A.jpg" are the same file, and changing only the case is fine. */
    private fun isOther(path: Path, target: Path) =
        Files.exists(target, NOFOLLOW_LINKS) && !path.toString().equals(target.toString(), ignoreCase = true)

    companion object {
        fun names(entries: List<FileEntry>, rule: Rule): List<String> = entries.mapIndexed { i, e ->
            val dot = if (e.isDirectory) -1 else e.name.lastIndexOf('.')
            val stem = if (dot > 0) e.name.substring(0, dot) else e.name
            val ending = if (dot > 0) e.name.substring(dot) else ""
            val changed = when (rule) {
                is Rule.Number -> {
                    val digits = (rule.start + entries.size - 1).toString().length.coerceAtLeast(2)
                    (rule.base.trim() + " " + (rule.start + i).toString().padStart(digits, '0')).trim()
                }
                is Rule.Replace -> if (rule.find.isEmpty()) stem else stem.replace(rule.find, rule.with, ignoreCase = true)
                is Rule.Add -> rule.before + stem + rule.after
            }
            changed.trim() + ending
        }

        /** What stops these names from being used, or null. [taken] are all names in the folder. */
        fun problem(entries: List<FileEntry>, names: List<String>, taken: Collection<String>): String? {
            names.zip(entries).firstOrNull { (n, e) -> n != e.name && Names.problem(n) != null }?.let { return Names.problem(it.first) }
            if (names.zip(entries).any { (n, e) -> !e.isDirectory && n.startsWith('.') && !e.name.startsWith('.') }) return "Enter a name"
            val lower = names.map { it.lowercase() }
            if (lower.toSet().size < lower.size) return "Two files would get the same name"
            val own = entries.mapTo(HashSet()) { it.name.lowercase() }
            val clash = lower.firstOrNull { it !in own && taken.any { t -> t.lowercase() == it } }
            return clash?.let { "\"$it\" is already used here" }
        }
    }
}
