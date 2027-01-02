package app.gamenative.wow

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Remembers which asset a folder was unpacked from, in a file that is written last. An update of the app that brings a
 * new version of the asset then replaces the folder, and so does unpacking that was cut short.
 */
internal object UnpackedAsset {
    private const val MARK = ".unpacked-from"

    fun checksum(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The checksum of the asset [dir] was unpacked from, or "" if that's unknown or it wasn't finished. */
    fun source(dir: File): String = File(dir, MARK).takeIf { it.isFile }?.readText().orEmpty()

    /**
     * Makes [dir] hold what [unpack] gets out of the asset with this [checksum], unless it already does.
     * Leaves no folder behind when that fails.
     */
    fun update(dir: File, checksum: String, unpack: (File) -> Boolean): Boolean {
        if (source(dir) == checksum) return true
        dir.deleteRecursively()
        dir.mkdirs()
        if (!unpack(dir)) {
            dir.deleteRecursively()
            return false
        }
        File(dir, MARK).writeText(checksum)
        return true
    }
}
