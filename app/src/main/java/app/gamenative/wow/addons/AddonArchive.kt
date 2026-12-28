package app.gamenative.wow.addons

import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/** Safely installs an addon zip into `Interface/AddOns`. */
object AddonArchive {
    private val driveLetter = Regex("^[A-Za-z]:")
    private val flavorSuffix = Regex("[_-](Mainline|Classic|Vanilla|TBC|BCC|Wrath|WOTLKC|Cata|Mists|Standard)$", RegexOption.IGNORE_CASE)
    /** Every version suffix a client loads a TOC by, for telling whether a folder already matches its TOC. */
    private val loadedSuffix = Regex(
        "[_-](Mainline|Classic|Vanilla|TBC|BCC|Wrath|WOTLKC|Cata|Mists|MoP|Standard|Retail|Forever|Camelot)$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * True when folder [old] is [new] with a version suffix added ("Foo_Forever" for "Foo"): the name an earlier
     * install gave the same addon before its folder name was kept.
     */
    internal fun isSuffixedCopy(old: String, new: String): Boolean =
        !old.equals(new, ignoreCase = true) && old.replace(loadedSuffix, "").equals(new, ignoreCase = true)

    /**
     * Extracts [zip] into [folder] and returns the top-level addon folder names written, sorted.
     *
     * - The zip is fully extracted into the folder's staging dir first, so a corrupt zip leaves
     *   existing folders untouched. [AddonFolder.swapIn] then replaces all folders, or none.
     * - A single wrapper folder with no `.toc` whose children have TOCs is unwrapped.
     * - WoW only loads an addon from a folder named like its `.toc`, so a folder whose name matches none of its TOCs
     *   (GitHub's "Download ZIP" gives "<repo>-main") is installed under the TOC's name, and TOCs at the zip's root
     *   make the whole zip one addon named after them.
     * - Mac metadata (`__MACOSX/`, `._` files) is skipped.
     * - Entries that are absolute or contain `..` throw `IOException("unsafe path")`.
     */
    fun install(zip: File, folder: AddonFolder): List<String> = folder.staging { staging ->
        val content = File(staging, "content")
        extract(zip, content)
        val root = unwrap(content)
        val folders = if (hasToc(root)) listOf(root to tocName(root)!!) else childDirs(root).map { it to (tocName(it) ?: it.name) }
        if (folders.isEmpty()) throw IOException("no addon folders in ${zip.name}")
        if (folders.map { it.second.lowercase() }.distinct().size != folders.size) throw IOException("two addons named alike in ${zip.name}")
        folder.swapIn(folders)
        folders.map { it.second }.sorted()
    }

    fun install(zip: File, addonsDir: File): List<String> = install(zip, FileAddonFolder(addonsDir))

    private fun extract(zip: File, dest: File) {
        val destPath = dest.canonicalFile.toPath()
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = safeName(entry.name)
                if (name.split('/').let { parts -> parts.first() == "__MACOSX" || parts.last().startsWith("._") }) continue
                val target = File(dest, name)
                if (!target.canonicalFile.toPath().startsWith(destPath)) throw IOException("unsafe path")
                if (entry.isDirectory || entry.name.endsWith("/") || entry.name.endsWith("\\")) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    /** Normalizes separators and rejects absolute paths and `..` segments. */
    private fun safeName(raw: String): String {
        val name = raw.replace('\\', '/')
        val segments = name.split('/')
        if (name.startsWith("/") || driveLetter.containsMatchIn(name) || segments.any { it == ".." }) {
            throw IOException("unsafe path")
        }
        return segments.filter { it.isNotEmpty() && it != "." }.joinToString("/")
    }

    private fun childDirs(dir: File): List<File> = dir.listFiles()
        .orEmpty()
        .filter { it.isDirectory && !it.name.startsWith(".") && it.name != "__MACOSX" }

    private fun hasToc(dir: File): Boolean = dir.listFiles().orEmpty().any { it.isFile && it.name.endsWith(".toc", ignoreCase = true) }

    private fun unwrap(staging: File): File {
        val top = childDirs(staging)
        val only = top.singleOrNull() ?: return staging
        return if (!hasToc(only) && childDirs(only).any(::hasToc)) only else staging
    }

    /**
     * The folder name WoW needs for the addon in [dir]: [dir]'s own name when one of its TOCs is named after it
     * ("Details" holding Details_Mainline.toc, "QuestieDB" holding only QuestieDB_Forever.toc, "Bagnon_Forever" holding
     * Bagnon_Forever.toc), otherwise its TOC's name without a flavor suffix. Null without a TOC.
     */
    private fun tocName(dir: File): String? {
        val tocs = dir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".toc", ignoreCase = true) && !it.name.startsWith(".") }
            .map { it.name.substringBeforeLast('.') }
            .sorted()
        if (tocs.isEmpty()) return null
        val matchesFolder = tocs.any {
            it.equals(dir.name, ignoreCase = true) || it.replace(loadedSuffix, "").equals(dir.name, ignoreCase = true)
        }
        if (matchesFolder) return dir.name
        val bases = tocs.map { it.replace(flavorSuffix, "") }
        return bases.groupingBy { it }.eachCount().maxBy { it.value }.key.takeIf(AddonFolder::plainName)
            ?: throw IOException("unsafe path")
    }
}
