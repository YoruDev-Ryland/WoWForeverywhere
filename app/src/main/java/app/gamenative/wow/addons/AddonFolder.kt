package app.gamenative.wow.addons

import java.io.File
import java.io.IOException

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

/** An addons folder the app can open as ordinary files. */
class FileAddonFolder(private val dir: File) : AddonFolder {
    override val records: AddonRecords get() = AddonDb.forAddonsDir(dir)

    override fun names(): List<String> = dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.map { it.name }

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

    /** Each existing folder is moved aside, the new one renamed in, then the old one deleted. A failure rolls every folder back. */
    override fun swapIn(folders: List<Pair<File, String>>) {
        val nonce = System.nanoTime()
        val done = mutableListOf<Pair<File, File?>>() // target to its backup
        try {
            for ((folder, name) in folders) {
                val target = File(dir, name)
                var backup: File? = null
                if (target.exists()) {
                    backup = File(dir, ".$name.old-$nonce")
                    if (!target.renameTo(backup)) throw IOException("cannot move aside ${target.name}")
                }
                done += target to backup
                if (!folder.renameTo(target)) throw IOException("cannot move $name into place")
            }
        } catch (e: IOException) {
            for ((target, backup) in done.asReversed()) {
                target.deleteRecursively()
                backup?.renameTo(target)
            }
            throw e
        }
        done.forEach { (_, backup) -> backup?.deleteRecursively() }
    }

    override fun delete(name: String) {
        if (!AddonFolder.plainName(name)) return
        val target = File(dir, name)
        if (target.canonicalFile.parentFile != dir.canonicalFile) return
        target.deleteRecursively()
    }

    private companion object {
        const val TEMP_PREFIX = ".foreverywhere-extract-"
    }
}
