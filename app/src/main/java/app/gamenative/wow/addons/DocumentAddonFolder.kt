package app.gamenative.wow.addons

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * An addons folder inside another app's private storage, such as DroidDeck's, reached through the folder picker.
 * [path] leads from the picked folder [rootId] to `AddOns` and is matched ignoring case, as Wine does; missing folders
 * are created by the first install.
 *
 * The picked folder can be `AddOns` itself, so the database is kept inside it. Zips are unpacked in [cacheDir] and then
 * copied over file by file.
 */
class DocumentAddonFolder(
    private val docs: Documents,
    private val rootId: String,
    private val path: List<String>,
    private val cacheDir: File,
) : AddonFolder {
    override val records: AddonRecords = object : AddonRecords {
        private val temp = "${AddonDb.FILE_NAME}.tmp"

        @Synchronized
        override fun load(): List<InstalledAddon> {
            val files = docs.children(find() ?: return emptyList())
            // Only the temp file is left when the app was killed halfway through a save.
            val file = files.firstOrNull { it.name == AddonDb.FILE_NAME } ?: files.firstOrNull { it.name == temp } ?: return emptyList()
            return AddonDb.decode(docs.read(file.id).use { it.readBytes().decodeToString() })
        }

        @Synchronized
        override fun save(list: List<InstalledAddon>) {
            val dir = findOrCreate()
            val files = docs.children(dir)
            files.filter { it.name == temp }.forEach { docs.delete(it.id) }
            val new = docs.create(dir, temp, dir = false)
            docs.write(new).use { it.write(AddonDb.encode(list).toByteArray()) }
            files.filter { it.name == AddonDb.FILE_NAME }.forEach { docs.delete(it.id) }
            docs.rename(new, AddonDb.FILE_NAME)
        }
    }

    override fun names(): List<String> {
        val dir = find() ?: return emptyList()
        var children = docs.children(dir)
        if (children.any { it.name.startsWith(NEW) || it.name.startsWith(OLD) }) {
            recover(children)
            children = docs.children(dir)
        }
        return children.filter { it.isDir && !it.name.startsWith(".") && AddonFolder.plainName(it.name) }.map { it.name }
    }

    override fun tocs(name: String): File {
        if (!AddonFolder.plainName(name)) throw IOException("bad folder name")
        val local = File(cacheDir, "addon-tocs/$name")
        local.deleteRecursively()
        local.mkdirs()
        val folder = find()?.let { child(it, name) } ?: return local
        docs.children(folder.id)
            .filter { !it.isDir && it.name.endsWith(".toc", ignoreCase = true) && AddonFolder.plainName(it.name) }
            .forEach { toc -> docs.read(toc.id).use { input -> File(local, toc.name).outputStream().use { input.copyTo(it) } } }
        return local
    }

    override fun <T> staging(block: (File) -> T): T {
        val staging = File(cacheDir, "addon-extract-${System.nanoTime()}")
        if (!staging.mkdirs()) throw IOException("cannot create ${staging.path}")
        try {
            return block(staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    override fun newDownload() = File(cacheDir, "addon-download-${System.nanoTime()}.zip")

    /**
     * The slow copying is done under hidden names first, so a failure there leaves the installed addons alone. Then each
     * old folder is renamed aside and the new one renamed in, undone in reverse if one fails.
     */
    override fun swapIn(folders: List<Pair<File, String>>) {
        val dir = findOrCreate()
        val nonce = System.nanoTime()
        val copied = mutableListOf<Pair<String, String>>() // id to name
        val undo = mutableListOf<() -> Unit>()
        val backups = mutableListOf<String>()
        try {
            for ((folder, name) in folders) {
                val id = docs.create(dir, "$NEW$nonce-$name", dir = true)
                copied += id to name
                copy(folder, id)
            }
            for ((id, name) in copied) {
                child(dir, name)?.let { old ->
                    val backup = docs.rename(old.id, "$OLD$nonce-${old.name}")
                    backups += backup
                    undo += { docs.rename(backup, old.name) }
                }
                val placed = docs.rename(id, name)
                undo += { docs.delete(placed) }
            }
        } catch (e: IOException) {
            undo.asReversed().forEach { step -> runCatching(step) }
            runCatching { docs.children(dir).filter { it.name.startsWith("$NEW$nonce-") }.forEach { docs.delete(it.id) } }
            throw e
        }
        // One that can't be deleted now is tried again by recover().
        backups.forEach { runCatching { docs.delete(it) } }
    }

    override fun delete(name: String) {
        if (!AddonFolder.plainName(name)) return
        val dir = find() ?: return
        docs.children(dir).firstOrNull { it.isDir && it.name == name }?.let { docs.delete(it.id) }
    }

    /**
     * Tries everything an install needs in the picked folder, on a hidden folder of its own, and throws when the app that
     * owns the files doesn't allow one of them.
     */
    fun check() {
        val name = "$CHECK${System.nanoTime()}"
        val id = docs.create(rootId, name, dir = true)
        var folder = id
        var file: String? = null
        try {
            file = docs.create(id, "check.toc", dir = false)
            docs.write(file).use { it.write(name.toByteArray()) }
            folder = docs.rename(id, "$name-renamed")
            val found = docs.children(folder).singleOrNull { it.name == "check.toc" } ?: throw FileNotFoundException("check.toc is missing")
            file = found.id
            if (docs.read(found.id).use { it.readBytes().decodeToString() } != name) throw IOException("check.toc has the wrong content")
            docs.delete(folder)
            if (docs.children(rootId).any { it.name.startsWith(name) }) throw IOException("the folder wasn't deleted")
        } catch (e: IOException) {
            // Some apps only delete empty folders.
            file?.let { runCatching { docs.delete(it) } }
            runCatching { docs.delete(folder) }
            throw e
        }
    }

    /** Finishes a swap the app was killed in: half-made copies go, and an old folder comes back if nothing replaced it. */
    private fun recover(children: List<Documents.Doc>) {
        children.filter { it.name.startsWith(NEW) }.forEach { runCatching { docs.delete(it.id) } }
        children.filter { it.name.startsWith(OLD) }.forEach { old ->
            val name = old.name.removePrefix(OLD).substringAfter('-')
            runCatching {
                if (children.any { it.name.equals(name, ignoreCase = true) }) docs.delete(old.id) else docs.rename(old.id, name)
            }
        }
    }

    private fun copy(from: File, toId: String) {
        from.listFiles().orEmpty().forEach { file ->
            val id = docs.create(toId, file.name, dir = file.isDirectory)
            if (file.isDirectory) copy(file, id) else docs.write(id).use { out -> file.inputStream().use { it.copyTo(out) } }
        }
    }

    private fun find(): String? = path.fold(rootId as String?) { id, name -> id?.let { child(it, name)?.id } }

    private fun findOrCreate(): String = path.fold(rootId) { id, name -> child(id, name)?.id ?: docs.create(id, name, dir = true) }

    private fun child(id: String, name: String): Documents.Doc? {
        val dirs = docs.children(id).filter { it.isDir }
        return dirs.firstOrNull { it.name == name } ?: dirs.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    private companion object {
        const val NEW = ".foreverywhere-new-"
        const val OLD = ".foreverywhere-old-"
        const val CHECK = ".foreverywhere-check-"
    }
}
