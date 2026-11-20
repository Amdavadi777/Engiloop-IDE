package ai.engiloop.core.editor

import java.io.File
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.ByteBuffer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Result of trying to open a file in the editor. */
sealed interface OpenResult {
    data class Text(val text: String, val hadBom: Boolean) : OpenResult
    data class TooLarge(val bytes: Long, val limit: Long) : OpenResult
    data object Binary : OpenResult
    data class Failed(val message: String) : OpenResult
}

/**
 * Reading and writing source files for the editor (spec 9). Only UTF-8 text is opened;
 * binary or oversized files are refused with a clear reason instead of being mangled.
 * Saves go to a temp file in the same folder and are then renamed over the original,
 * so a crash or a full disk never leaves a half-written file.
 */
object TextFiles {
    /** Larger files make the WebView editor sluggish on low-end phones. */
    const val MAX_BYTES: Long = 4L * 1024 * 1024

    private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun read(file: File, limit: Long = MAX_BYTES): OpenResult {
        return try {
            val size = file.length()
            if (size > limit) return OpenResult.TooLarge(size, limit)
            val bytes = file.readBytes()
            if (looksBinary(bytes)) return OpenResult.Binary
            val hadBom = bytes.size >= 3 && bytes[0] == BOM[0] && bytes[1] == BOM[1] && bytes[2] == BOM[2]
            val body = if (hadBom) bytes.copyOfRange(3, bytes.size) else bytes
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            OpenResult.Text(decoder.decode(ByteBuffer.wrap(body)).toString(), hadBom)
        } catch (_: CharacterCodingException) {
            OpenResult.Binary
        } catch (e: IOException) {
            OpenResult.Failed(e.message ?: "Could not read ${file.name}")
        } catch (e: SecurityException) {
            OpenResult.Failed(e.message ?: "No permission to read ${file.name}")
        }
    }

    /** A NUL byte in the first 8 KB is the usual sign of a binary file. */
    fun looksBinary(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 8192)
        for (i in 0 until n) if (bytes[i] == 0.toByte()) return true
        return false
    }

    /** Writes [text] as UTF-8 (keeping a BOM if the file had one) atomically. */
    @Throws(IOException::class)
    fun write(file: File, text: String, keepBom: Boolean = false) {
        val dir = file.absoluteFile.parentFile ?: throw IOException("No parent folder for ${file.path}")
        val tmp = File(dir, ".${file.name}.engiloop-save")
        try {
            tmp.outputStream().use { out ->
                if (keepBom) out.write(BOM)
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }
}
