package app.gamenative.wow.addons

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test

/** Swaps on storage where Android refuses to rename some folders (#118). Everything but the refused rename is real. */
class FileAddonFolderTest {
    private lateinit var root: File
    private lateinit var addons: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("addon-folder").toFile()
        addons = File(root, "Interface/AddOns").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.walkTopDown().filter { it.isDirectory }.forEach { it.setWritable(true) }
        root.deleteRecursively()
    }

    /** An addon folder in the game with [files]. */
    private fun installed(name: String, vararg files: Pair<String, String>) = write(File(addons, name), *files)

    /** An unpacked addon waiting to be swapped in. */
    private fun unpacked(name: String, vararg files: Pair<String, String>) = write(File(root, "staging/$name"), *files) to name

    private fun write(dir: File, vararg files: Pair<String, String>): File {
        for ((path, text) in files) File(dir, path).apply { parentFile!!.mkdirs() }.writeText(text)
        return dir
    }

    private fun contents(dir: File): Map<String, String> =
        dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }

    private fun hidden() = addons.list()!!.filter { it.startsWith(".") }

    /** The addons folder on storage that refuses each rename [refused] says so for. */
    private fun folder(refused: (from: File, to: File) -> Boolean) = FileAddonFolder(addons) { from, to ->
        if (refused(from, to)) throw IOException("Operation not permitted")
        if (!from.renameTo(to)) throw IOException("rename failed")
    }

    @Test
    fun copiesTheNewVersionInWhenItCannotBeRenamed() {
        installed("Foo", "Foo.toc" to "old", "stale.lua" to "stale")
        folder { _, to -> to.name == "Foo" }.swapIn(listOf(unpacked("Foo", "Foo.toc" to "new", "libs/a.lua" to "a")))
        assertEquals(mapOf("Foo.toc" to "new", "libs/a.lua" to "a"), contents(File(addons, "Foo")))
        assertEquals(emptyList<String>(), hidden())
    }

    @Test
    fun replacesAnOldVersionThatCannotBeRenamed() {
        installed("Foo", "Foo.toc" to "old", "libs/stale.lua" to "stale")
        folder { from, _ -> from == File(addons, "Foo") }.swapIn(listOf(unpacked("Foo", "Foo.toc" to "new")))
        assertEquals(mapOf("Foo.toc" to "new"), contents(File(addons, "Foo")))
        assertEquals(emptyList<String>(), hidden())
    }

    @Test
    fun failedInstallPutsEveryOldVersionBackEvenWithoutRenames() {
        installed("Foo", "Foo.toc" to "old foo", "libs/a.lua" to "a")
        installed("Bar", "Bar.toc" to "old bar")
        val missing = File(root, "staging/gone") to "Bar" // can be neither renamed nor copied
        assertThrows(IOException::class.java) {
            folder { _, to -> !to.name.startsWith(".") }.swapIn(listOf(unpacked("Foo", "Foo.toc" to "new"), missing))
        }
        assertEquals(mapOf("Foo.toc" to "old foo", "libs/a.lua" to "a"), contents(File(addons, "Foo")))
        assertEquals(mapOf("Bar.toc" to "old bar"), contents(File(addons, "Bar")))
        assertEquals(emptyList<String>(), hidden())
    }

    @Test
    fun oldVersionThatCannotBeRemovedStaysWhole() {
        val old = installed("Foo", "Foo.toc" to "old", "a.lua" to "a", "locked/b.lua" to "b", "z.lua" to "z")
        File(old, "locked").setWritable(false)
        assumeFalse("root ignores permissions", File(old, "locked").canWrite())
        assertThrows(IOException::class.java) {
            folder { from, _ -> from == old }.swapIn(listOf(unpacked("Foo", "Foo.toc" to "new")))
        }
        assertEquals(mapOf("Foo.toc" to "old", "a.lua" to "a", "locked/b.lua" to "b", "z.lua" to "z"), contents(old))
        assertEquals(emptyList<String>(), hidden())
    }

    @Test
    fun errorSaysWhyAndWhereTheOldVersionIsWhenItCannotBePutBack() {
        installed("Foo", "Foo.toc" to "old")
        val missing = File(root, "staging/gone") to "Foo"
        val folder = folder { from, to ->
            // From here on nothing can be created in AddOns, so the old version can't come back either.
            if (to.name == "Foo") addons.setWritable(false)
            to.name == "Foo"
        }
        val error = assertThrows(IOException::class.java) { folder.swapIn(listOf(missing)) }
        assumeFalse("root ignores permissions", addons.canWrite())
        val backup = hidden().single()
        assertEquals(mapOf("Foo.toc" to "old"), contents(File(addons, backup)))
        assertTrue(error.message, "Operation not permitted" in error.message!!)
        assertTrue(error.message, backup in error.message!!)
    }

    @Test
    fun addonLeftHiddenByAnEarlierFailureComesBack() {
        installed(".LayerSwap.old-427466759944271", "LayerSwap.toc" to "old")
        assertEquals(listOf("LayerSwap"), FileAddonFolder(addons).names())
        assertEquals(mapOf("LayerSwap.toc" to "old"), contents(File(addons, "LayerSwap")))
        assertEquals(emptyList<String>(), hidden())
    }

    @Test
    fun hiddenOldVersionNeverReplacesAnInstalledAddon() {
        installed(".Foo.old-1", "Foo.toc" to "old")
        installed("Foo", "Foo.toc" to "reinstalled")
        assertEquals(listOf("Foo"), FileAddonFolder(addons).names())
        assertEquals(mapOf("Foo.toc" to "reinstalled"), contents(File(addons, "Foo")))
    }

    @Test
    fun otherHiddenFoldersAreLeftAlone() {
        installed(".git", "config" to "x")
        installed(".Foo.old-backup", "Foo.toc" to "mine")
        assertEquals(emptyList<String>(), FileAddonFolder(addons).names())
        assertEquals(listOf(".Foo.old-backup", ".git"), hidden().sorted())
    }

    @Test
    fun updatingClearsHiddenOldVersionsOfThatAddonOnly() {
        installed(".Foo.old-1", "Foo.toc" to "older")
        installed("Foo", "Foo.toc" to "old")
        installed(".Bar.old-2", "Bar.toc" to "bar")
        FileAddonFolder(addons).swapIn(listOf(unpacked("Foo", "Foo.toc" to "new")))
        assertEquals(listOf(".Bar.old-2"), hidden())
    }

    @Test
    fun removedAddonDoesNotComeBackFromAHiddenOldVersion() {
        installed(".Foo.old-1", "Foo.toc" to "older")
        installed("Foo", "Foo.toc" to "installed")
        val folder = FileAddonFolder(addons)
        folder.delete("Foo")
        assertEquals(emptyList<String>(), folder.names())
        assertFalse(File(addons, "Foo").exists())
    }
}
