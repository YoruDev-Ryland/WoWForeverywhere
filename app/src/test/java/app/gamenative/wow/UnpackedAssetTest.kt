package app.gamenative.wow

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UnpackedAssetTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dir by lazy { File(folder.root, "component") }

    private fun checksum(text: String) = UnpackedAsset.checksum(text.byteInputStream())

    private fun unpack(text: String) = UnpackedAsset.update(dir, checksum(text)) { File(it, "library").writeText(text).let { true } }

    @Test
    fun anAssetIsUnpackedOnce() {
        assertTrue(unpack("one"))
        assertEquals(checksum("one"), UnpackedAsset.source(dir))
        assertTrue(UnpackedAsset.update(dir, checksum("one")) { throw AssertionError("unpacked again") })
    }

    @Test
    fun anotherVersionReplacesEverything() {
        unpack("one")
        File(dir, "leftover").writeText("")
        assertTrue(unpack("two"))
        assertEquals("two", File(dir, "library").readText())
        assertFalse(File(dir, "leftover").exists())
        assertNotEquals(checksum("one"), UnpackedAsset.source(dir))
    }

    /** What earlier builds unpacked, and what was cut short, has no mark. */
    @Test
    fun aFolderWithoutAMarkIsReplaced() {
        dir.mkdirs()
        File(dir, "profile.json").writeText("{}")
        assertEquals("", UnpackedAsset.source(dir))
        assertTrue(unpack("one"))
        assertFalse(File(dir, "profile.json").exists())
    }

    @Test
    fun nothingIsLeftWhenUnpackingFails() {
        assertFalse(UnpackedAsset.update(dir, checksum("one")) { File(it, "profile.json").writeText("{}"); false })
        assertFalse(dir.exists())
    }
}
