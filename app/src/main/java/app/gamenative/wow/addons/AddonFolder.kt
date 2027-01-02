package app.gamenative.wow.addons

import app.gamenative.wow.install.GameData
import java.io.File
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/**
 * An `Interface/AddOns` folder and the few things the addon manager does in it. [FileAddonFolder] uses plain files;
 * [DocumentAddonFolder] goes through Android's folder picker, for games inside another app's private storage.
 */
interface AddonFolder {
    /** Folder names in it, without hidden ones. Throws when the folder can't be read, so nothing is taken for removed. */
    fun names(): List<String>

    /** A local folder called [name] with at least the TOC files of that addon folder. */
    fun tocs(name: String): File

    /** Runs [block] with an empty folder to unpack in, and deletes it afterwards. */
    fun <T> staging(block: (File) -> T): T

    /** A file to download a zip to. */
    fun newDownload(): File

    /** Puts every local folder in place under its name, replacing one already there. All of them, or none. */
    fun swapIn(folders: List<Pair<File, String>>)

    /** Deletes the addon folder [name]; anything that isn't a plain name is ignored. */
    fun delete(name: String)

    /** The installed-addon database kept with this folder. */
    val records: AddonRecords

    companion object {
        internal fun plainName(name: String) = name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name
    }
}

/**
 * An addons folder the app can open as ordinary files. Android refuses to rename some folders in shared storage (#118),
 * so whatever [rename] throws for is copied instead.
 */
class FileAddonFolder internal constructor(private val dir: File, private val rename: (File, File) -> Unit) : AddonFolder {
    constructor(dir: File) : this(dir, { from, to -> Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE) })

    override val records: AddonRecords get() = AddonDb.forAddonsDir(dir)

    override fun names(): List<String> {
        if (dir.list().orEmpty().any(OLD::matches)) synchronized(swapLock) { recover() }
        return dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.map { it.name }
    }

    override fun tocs(name: String) = File(dir, name)

    /** Inside [dir], so the swap is a rename on the same filesystem. */
    override fun <T> staging(block: (File) -> T): T {
        dir.mkdirs()
        val staging = File(dir, "$TEMP_PREFIX${System.nanoTime()}")
        if (!staging.mkdirs()) throw IOException("cannot create ${staging.path}")
        try {
            return block(staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    override fun newDownload(): File {
        val parent = dir.absoluteFile.parentFile ?: dir
        parent.mkdirs()
        return File(parent, ".foreverywhere-download-${System.nanoTime()}.zip")
    }

    /** Each existing folder is moved aside, the new one moved in, then the old one deleted. A failure puts every folder back. */
    override fun swapIn(folders: List<Pair<File, String>>): Unit = synchronized(swapLock) {
        val nonce = System.nanoTime()
        val done = mutableListOf<Pair<File, File?>>() // target to its backup
        try {
            for ((folder, name) in folders) {
                val target = File(dir, name)
                val backup = if (target.exists()) File(dir, ".$name.old-$nonce") else null
                backup?.let { moveAside(target, it) }
                done += target to backup
                // The unpacked folder itself goes with the staging folder.
                renameOrCopy(folder, target, "cannot move $name into place")
            }
        } catch (e: IOException) {
            val stranded = done.asReversed().filterNot { (target, backup) -> putBack(target, backup) }.mapNotNull { it.second }
            if (stranded.isEmpty()) throw e
            throw IOException("${e.message}. The old version is still in ${stranded.joinToString { it.name }}", e)
        }
        done.forEach { (target, _) -> deleteOld(target.name) }
    }

    private fun moveAside(target: File, backup: File) {
        val copied = try {
            renameOrCopy(target, backup, "cannot move aside ${target.name}")
        } catch (e: IOException) {
            discard(backup)
            throw e
        }
        if (!copied) return
        try {
            GameData.deleteNoFollow(target.toPath())
        } catch (e: IOException) {
            // Part of it may be gone already.
            val whole = runCatching { copyMissing(backup, target) }.isSuccess
            if (whole) discard(backup)
            val where = if (whole) "" else ". A full copy is in ${backup.name}"
            throw IOException("cannot remove the old ${target.name}: ${reason(e)}$where", e)
        }
    }

    /** Returns whether it had to copy, which leaves [from] where it was. */
    private fun renameOrCopy(from: File, to: File, failure: String): Boolean {
        val refused = try {
            rename(from, to)
            return false
        } catch (e: IOException) {
            e
        }
        try {
            copyMissing(from, to)
        } catch (e: IOException) {
            throw IOException("$failure: ${reason(refused)}; copying failed too: ${reason(e)}", e)
        }
        return true
    }

    /** Undoes a swap of [target]. False when the old version is still in [backup]. */
    private fun putBack(target: File, backup: File?): Boolean = try {
        if (target.exists()) GameData.deleteNoFollow(target.toPath())
        if (backup != null && renameOrCopy(backup, target, "cannot put back ${target.name}")) discard(backup)
        true
    } catch (e: IOException) {
        // Half an addon would keep recover() from trying again.
        discard(target)
        false
    }

    /** Brings back addons an earlier failed swap left under their hidden name, unless the addon is there again. */
    private fun recover() {
        val present = dir.list().orEmpty().map { it.lowercase() }
        dir.listFiles().orEmpty()
            .filter { it.isDirectory }
            .groupBy { OLD.matchEntire(it.name)?.groupValues?.get(1) }
            .forEach { (name, old) -> if (name != null && name.lowercase() !in present) putBack(File(dir, name), old.maxBy { it.lastModified() }) }
    }

    /** Deletes hidden old versions of the addon folder [name]. One that can't be deleted is tried again next time. */
    private fun deleteOld(name: String) {
        dir.listFiles().orEmpty()
            .filter { OLD.matchEntire(it.name)?.groupValues?.get(1).equals(name, ignoreCase = true) }
            .forEach(::discard)
    }

    private fun discard(folder: File) {
        runCatching { GameData.deleteNoFollow(folder.toPath()) }
    }

    /** Copies what [to] doesn't have yet. */
    private fun copyMissing(from: File, to: File) {
        if (!from.isDirectory) {
            if (!to.exists()) Files.copy(from.toPath(), to.toPath())
            return
        }
        val files = from.listFiles() ?: throw IOException("cannot read ${from.name}")
        if (!to.isDirectory) Files.createDirectory(to.toPath())
        files.forEach { copyMissing(it, File(to, it.name)) }
    }

    /** The system's own words, without the long paths Java puts before them. */
    private fun reason(e: IOException) = (e as? FileSystemException)?.reason ?: e.message ?: e.javaClass.simpleName

    override fun delete(name: String) {
        if (!AddonFolder.plainName(name)) return
        val target = File(dir, name)
        if (target.canonicalFile.parentFile != dir.canonicalFile) return
        synchronized(swapLock) {
            deleteOld(name) // or recover() would bring the addon back
            target.deleteRecursively()
        }
    }

    private companion object {
        const val TEMP_PREFIX = ".foreverywhere-extract-"

        /** The hidden name of an old version during a swap. */
        val OLD = Regex("""\.(.+)\.old-\d+""")

        /** Shared, as more than one of these can be open on the same folder. */
        val swapLock = Any()
    }
}
