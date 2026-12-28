package app.gamenative.wow.addons

import app.gamenative.wow.product.GameVersion
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DocumentAddonFolderTest {
    /** Another app's files, with paths as ids like DroidDeck's. [failOn] makes a call fail. */
    private class FakeDocuments : Documents {
        var failOn: (String, String) -> Boolean = { _, _ -> false }
        var deletesOnlyEmptyFolders = false

        private fun step(call: String, arg: String) {
            if (failOn(call, arg)) throw IOException("$call $arg")
        }

        private fun file(id: String) = File(id).also { if (!it.exists()) throw IOException("$id not found") }
        private fun doc(f: File) = Documents.Doc(f.path, f.name, f.isDirectory)
        override fun get(id: String) = doc(file(id))
        override fun children(id: String): List<Documents.Doc> {
            step("children", id)
            return file(id).listFiles().orEmpty().map(::doc)
        }

        override fun create(parentId: String, name: String, dir: Boolean): String {
            step("create", name)
            val f = File(file(parentId), name)
            check(!f.exists()) { "the provider would have made \"$name (2)\"" }
            check(if (dir) f.mkdir() else f.createNewFile())
            return f.path
        }

        override fun rename(id: String, name: String): String {
            step("rename", name)
            val target = File(file(id).parentFile, name)
            if (target.exists() || !File(id).renameTo(target)) throw IOException("rename to $name")
            return target.path
        }

        override fun delete(id: String) {
            step("delete", File(id).name)
            val f = file(id)
            if (!(if (deletesOnlyEmptyFolders) f.delete() else f.deleteRecursively())) throw IOException("delete $id")
        }

        override fun read(id: String) = file(id).inputStream()
        override fun write(id: String): java.io.OutputStream {
            step("write", File(id).name)
            return file(id).outputStream()
        }
    }

    private val docs = FakeDocuments()
    private lateinit var root: File
    private lateinit var game: File
    private lateinit var addons: File
    private lateinit var cache: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("documents").toFile()
        game = File(root, "World of Warcraft").apply { mkdirs() }
        addons = File(game, "_forever_/Interface/AddOns").apply { mkdirs() }
        cache = File(root, "cache").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun folder(picked: File = addons, vararg path: String) = DocumentAddonFolder(docs, picked.path, path.toList(), cache)

    private fun zip(vararg entries: Pair<String, String>) = TestZips.write(File(root, "a.zip"), TestZips.text(*entries))

    private fun names() = addons.list().orEmpty().sorted()

    @Test
    fun installsReplacesAndRemoves() {
        val f = folder()
        assertEquals(listOf("Foo"), AddonArchive.install(zip("Foo/Foo.toc" to "## Version: 1", "Foo/old.lua" to "", "Foo/lib/x/y.lua" to "deep"), f))
        assertEquals("deep", File(addons, "Foo/lib/x/y.lua").readText())

        AddonArchive.install(zip("Foo/Foo.toc" to "## Version: 2", "Foo_Options/Foo_Options.toc" to ""), f)
        assertEquals(listOf("Foo", "Foo_Options"), names())
        assertEquals("## Version: 2", File(addons, "Foo/Foo.toc").readText())
        assertFalse("nothing of the old version stays", File(addons, "Foo/old.lua").exists())

        f.delete("../AddOns")
        f.delete("..")
        f.delete("Foo_Options")
        assertEquals(listOf("Foo"), names())
        assertEquals("only TOC copies stay in the cache", emptyList<String>(), cache.list().orEmpty().filter { it != "addon-tocs" })
    }

    @Test
    fun replacesAFolderWrittenInOtherCase() {
        File(addons, "foo").mkdirs()
        AddonArchive.install(zip("Foo/Foo.toc" to ""), folder())
        assertEquals(listOf("Foo"), names())
    }

    @Test
    fun aFailureAtAnyStepKeepsTheInstalledAddons() {
        val steps = listOf(
            { c: String, n: String -> c == "create" && n == "Bar.toc" },
            { c: String, _: String -> c == "write" },
            { c: String, n: String -> c == "rename" && n == "Foo" },
            { c: String, n: String -> c == "rename" && n.endsWith("-Bar") },
            { c: String, n: String -> c == "rename" && n == "Bar" },
        )
        steps.forEachIndexed { i, fail ->
            addons.listFiles().orEmpty().forEach { it.deleteRecursively() }
            File(addons, "Foo").mkdirs()
            File(addons, "Foo/Foo.toc").writeText("old foo")
            File(addons, "Bar").mkdirs()
            File(addons, "Bar/Bar.toc").writeText("old bar")
            var failed = false
            docs.failOn = { call, arg -> (!failed && fail(call, arg)).also { if (it) failed = true } }
            assertThrows("step $i", IOException::class.java) { AddonArchive.install(zip("Foo/Foo.toc" to "new", "Bar/Bar.toc" to "new"), folder()) }
            docs.failOn = { _, _ -> false }
            assertEquals("step $i", listOf("Bar", "Foo"), names())
            assertEquals("step $i", "old foo", File(addons, "Foo/Foo.toc").readText())
            assertEquals("step $i", "old bar", File(addons, "Bar/Bar.toc").readText())
        }
    }

    @Test
    fun finishesASwapTheAppWasKilledIn() {
        File(addons, ".foreverywhere-new-1-Foo").mkdirs()
        File(addons, ".foreverywhere-old-1-My-Addon").mkdirs()
        File(addons, ".foreverywhere-old-1-Done").mkdirs()
        File(addons, "Done").mkdirs()
        assertEquals(listOf("Done", "My-Addon"), folder().names().sorted())
        assertEquals(listOf("Done", "My-Addon"), names())
    }

    @Test
    fun aFolderThatCannotBeReadIsAnErrorAndNotEmpty() {
        docs.failOn = { call, _ -> call == "children" }
        assertThrows(IOException::class.java) { folder().names() }
        assertThrows(IOException::class.java) { folder().records.load() }
    }

    @Test
    fun recordsSurviveASaveCutShort() {
        val f = folder()
        val list = listOf(InstalledAddon("a", "Á", listOf("A"), "1", AddonFlavor.MAIN, null, 1))
        f.records.save(emptyList())
        f.records.save(list)
        assertEquals(list, f.records.load())
        assertEquals(listOf(AddonDb.FILE_NAME), names())
        File(addons, AddonDb.FILE_NAME).renameTo(File(addons, "${AddonDb.FILE_NAME}.tmp"))
        assertEquals(list, f.records.load())
        f.records.save(list)
        assertEquals(listOf(AddonDb.FILE_NAME), names())
    }

    @Test
    fun scansAddonsAlreadyThereAndCreatesAMissingFolder() {
        File(addons, "Foo").mkdirs()
        File(addons, "Foo/Foo.toc").writeText("## Interface: 16001\n## Title: Foo Title\n## X-Curse-Project-ID: 12\n")
        val found = AddonScanner.scan(folder(game, "_forever_", "interface", "addons"), emptyList()).single()
        assertEquals("Foo Title", found.name)
        assertEquals(SourceRef("curseforge", "12"), found.source)

        val empty = File(root, "_retail_").apply { mkdirs() }
        val f = folder(empty, "Interface", "AddOns")
        assertEquals(emptyList<String>(), f.names())
        AddonArchive.install(zip("Foo/Foo.toc" to ""), f)
        assertTrue(File(empty, "Interface/AddOns/Foo/Foo.toc").isFile)
    }

    @Test
    fun checkRefusesAppsThatDoNotAllowAnInstall() {
        folder().check()
        assertEquals("the check cleans up", emptyList<String>(), names())
        docs.failOn = { call, _ -> call == "rename" }
        assertThrows(IOException::class.java) { folder().check() }
        docs.failOn = { _, _ -> false }
        docs.deletesOnlyEmptyFolders = true
        assertThrows(IOException::class.java) { folder().check() }
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun resolvesThePickedFolderFromAnyLevel() {
        fun pick(dir: File) = AddonMode.resolve(docs, dir.path, "content://tree")
        assertEquals(AddonMode.Folder(addons, GameVersion.FOREVER, "content://tree", ""), pick(addons).single())
        assertEquals(AddonMode.Folder(addons, GameVersion.FOREVER, "content://tree", "AddOns"), pick(addons.parentFile!!).single())
        assertEquals(AddonMode.Folder(addons, GameVersion.FOREVER, "content://tree", "Interface/AddOns"), pick(addons.parentFile!!.parentFile!!).single())

        File(game, "_retail_").mkdirs()
        File(game, "Data").mkdirs()
        assertEquals(listOf("_forever_/Interface/AddOns", "_retail_/Interface/AddOns"), pick(game).map { it.treePath })
        assertEquals(emptyList<AddonMode.Folder>(), pick(File(game, "Data")))

        val renamed = File(root, "my-wow").apply { mkdirs() }
        File(renamed, ".flavor.info").writeText("Product Flavor!STRING:0\nwow_anniversary\n")
        assertEquals(GameVersion.ANNIVERSARY, pick(renamed).single().version)
        assertNull(pick(File(root, "x/Interface/AddOns").apply { mkdirs() }).single().version)
    }
}
