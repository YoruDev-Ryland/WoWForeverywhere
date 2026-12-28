package app.gamenative.wow.addons

import android.content.Context
import android.net.Uri
import app.gamenative.wow.product.GameVersion
import app.gamenative.wow.product.WowProduct
import java.io.File

/**
 * Addon manager mode: the app manages the addons of one WoW install that runs some other way (DroidDeck,
 * Winlator, a copy synced from a PC) and does nothing else. It opens straight to that folder's addons.
 */
object AddonMode {
    private const val PREFS = "wow_settings"
    private const val KEY_ENABLED = "addon_mode"
    private const val KEY_FOLDER = "addon_mode_folder"
    private const val KEY_VERSION = "addon_mode_version"
    private const val KEY_TREE = "addon_mode_tree"
    private const val KEY_TREE_PATH = "addon_mode_tree_path"

    /**
     * An `Interface/AddOns` folder and the game version its addons are for, when the folder name tells. With a [tree],
     * the folder is inside another app's private storage: [addonsDir] is only its name on screen, and it's opened through
     * the picked folder [tree], at [treePath] inside it.
     */
    data class Folder(val addonsDir: File, val version: GameVersion?, val tree: String? = null, val treePath: String = "") {
        fun open(context: Context): AddonFolder {
            tree ?: return FileAddonFolder(addonsDir)
            val docs = DocumentTree(context.contentResolver, Uri.parse(tree))
            return DocumentAddonFolder(docs, docs.rootId, treePath.split('/').filter { it.isNotEmpty() }, context.cacheDir)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The folder being managed, or null when the mode is off. */
    fun folder(context: Context): Folder? {
        val prefs = prefs(context)
        if (!prefs.getBoolean(KEY_ENABLED, false)) return null
        val folder = lastFolder(context) ?: return null
        return folder.copy(version = folder.version ?: GameVersion.fromKey(null))
    }

    fun enable(context: Context, addonsDir: File, version: GameVersion) = enable(context, Folder(addonsDir, version), version)

    fun enable(context: Context, folder: Folder, version: GameVersion) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, true)
            .putString(KEY_FOLDER, folder.addonsDir.absolutePath)
            .putString(KEY_TREE, folder.tree)
            .putString(KEY_TREE_PATH, folder.treePath)
            .putString(KEY_VERSION, version.key)
            .apply()
    }

    /** Turns the mode off. The folder is remembered, so turning it back on starts from it. */
    fun disable(context: Context) {
        prefs(context).edit().putBoolean(KEY_ENABLED, false).apply()
    }

    /** The last folder used, kept after the mode is turned off. */
    fun lastFolder(context: Context): Folder? {
        val prefs = prefs(context)
        val path = prefs.getString(KEY_FOLDER, null) ?: return null
        return Folder(
            File(path),
            prefs.getString(KEY_VERSION, null)?.let(GameVersion::fromKey),
            prefs.getString(KEY_TREE, null),
            prefs.getString(KEY_TREE_PATH, null).orEmpty(),
        )
    }

    /**
     * The addon folders [picked] stands for. Accepts the `AddOns` folder itself, `Interface`, a version
     * folder (`_retail_`, `_classic_era_`), or the game folder holding one or more of those. An `AddOns`
     * folder that doesn't exist yet is listed when its version folder does; it's created on first install.
     */
    fun resolve(picked: File): List<Folder> {
        val name = picked.name
        return when {
            name.equals("AddOns", ignoreCase = true) -> listOf(Folder(picked, versionOf(picked.parentFile?.parentFile)))
            name.equals("Interface", ignoreCase = true) -> listOf(Folder(child(picked, "AddOns"), versionOf(picked.parentFile)))
            versionOf(picked) != null || child(picked, "Interface").isDirectory -> listOf(Folder(addonsIn(picked), versionOf(picked)))
            else -> picked.listFiles { f -> f.isDirectory && versionOf(f) != null }.orEmpty()
                .sortedBy { it.name }
                .map { Folder(addonsIn(it), versionOf(it)) }
        }
    }

    /**
     * The same for a folder picked inside another app's private storage: [rootId] in [docs], which [tree] gives access to.
     * Folders above the picked one can't be opened, so a version there is told by its name alone.
     */
    fun resolve(docs: Documents, rootId: String, tree: String): List<Folder> {
        val name = docs.get(rootId).name
        // DroidDeck and most others use the file's path as its id, which shows the folders above.
        val picked = rootId.substringAfter(':').let { if (it.trimEnd('/').endsWith("/$name")) File(it) else File(name) }

        fun dir(id: String, child: String) = docs.children(id).firstOrNull { it.isDir && it.name.equals(child, ignoreCase = true) }

        fun folder(path: List<String>, version: GameVersion?) =
            Folder(path.fold(picked) { file, segment -> File(file, segment) }, version, tree, path.joinToString("/"))

        fun addonsIn(id: String): List<String> {
            val ui = dir(id, "Interface") ?: return listOf("Interface", "AddOns")
            return listOf(ui.name, dir(ui.id, "AddOns")?.name ?: "AddOns")
        }

        fun version(id: String, folderName: String): GameVersion? {
            val flavor = docs.children(id).firstOrNull { !it.isDir && it.name == ".flavor.info" }
            val code = flavor?.let { runCatching { docs.read(it.id).use { input -> input.reader().readLines() }.getOrNull(1)?.trim() }.getOrNull() }
            return versionOf(code, folderName)
        }

        if (name.equals("AddOns", ignoreCase = true)) return listOf(folder(emptyList(), versionOf(picked.parentFile?.parentFile)))
        if (name.equals("Interface", ignoreCase = true)) {
            return listOf(folder(listOf(dir(rootId, "AddOns")?.name ?: "AddOns"), versionOf(picked.parentFile)))
        }
        val own = version(rootId, name)
        if (own != null || dir(rootId, "Interface") != null) return listOf(folder(addonsIn(rootId), own))
        return docs.children(rootId).filter { it.isDir }.sortedBy { it.name }.mapNotNull { child ->
            version(child.id, child.name)?.let { folder(listOf(child.name) + addonsIn(child.id), it) }
        }
    }

    /** The game version a version folder is for: from `.flavor.info` if it has one, else from its name. */
    fun versionOf(dir: File?): GameVersion? {
        dir ?: return null
        val code = runCatching { File(dir, ".flavor.info").readLines().getOrNull(1)?.trim() }.getOrNull()
        return versionOf(code, dir.name)
    }

    private fun versionOf(code: String?, folderName: String): GameVersion? {
        val product = WowProduct.fromCode(code) ?: WowProduct.entries.firstOrNull { it.flavorDir.equals(folderName, ignoreCase = true) }
        return product?.let(GameVersion::of)
    }

    private fun addonsIn(versionDir: File) = child(child(versionDir, "Interface"), "AddOns")

    /** [name] inside [dir], matching an existing folder's case so a Windows copy's `Addons` is reused. */
    private fun child(dir: File, name: String): File =
        dir.listFiles()?.firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) } ?: File(dir, name)
}
