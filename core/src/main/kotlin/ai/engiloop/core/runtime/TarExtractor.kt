package ai.engiloop.core.runtime

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Minimal streaming tar reader (ustar, GNU long names, pax `path`/`linkpath`).
 * A Linux root filesystem needs symlinks and mode bits, which java.util.zip cannot give us,
 * and pulling in a full archive library for this one job is not worth the APK size.
 */
class TarExtractor(private val sink: Sink) {

    interface Sink {
        fun directory(path: String, mode: Int)
        fun file(path: String, mode: Int, size: Long, data: InputStream)
        fun symlink(path: String, target: String)
        fun hardlink(path: String, target: String)
    }

    fun extractTarGz(input: InputStream, stripPrefix: String = "") =
        extractTar(GZIPInputStream(input, 1 shl 16), stripPrefix)

    fun extractTar(input: InputStream, stripPrefix: String = "") {
        val header = ByteArray(512)
        var longName: String? = null
        var longLink: String? = null
        var paxPath: String? = null
        var paxLink: String? = null

        while (true) {
            if (!readFully(input, header)) return
            if (header.all { it.toInt() == 0 }) return // end-of-archive marker

            val type = header[156].toInt().toChar()
            val size = parseOctal(header, 124, 12)
            val mode = parseOctal(header, 100, 8).toInt()
            val prefix = string(header, 345, 155)
            val baseName = string(header, 0, 100)
            val rawName = paxPath ?: longName ?: if (prefix.isNotEmpty()) "$prefix/$baseName" else baseName
            val rawLink = paxLink ?: longLink ?: string(header, 157, 100)

            when (type) {
                'L' -> { longName = readString(input, size); continue }
                'K' -> { longLink = readString(input, size); continue }
                'x' -> {
                    val pax = parsePax(readString(input, size))
                    paxPath = pax["path"]; paxLink = pax["linkpath"]
                    continue
                }
                'g' -> { skip(input, padded(size)); continue }
            }
            longName = null; longLink = null; paxPath = null; paxLink = null

            val name = strip(normalize(rawName), stripPrefix)
            if (name == null) { skip(input, padded(size)); continue }

            when (type) {
                '5' -> sink.directory(name, mode)
                '2' -> sink.symlink(name, rawLink)
                '1' -> sink.hardlink(name, strip(normalize(rawLink), stripPrefix) ?: throw IOException("Hardlink outside archive: $rawLink"))
                '0', '\u0000', '7' -> {
                    val body = BoundedStream(input, size)
                    sink.file(name, mode, size, body)
                    body.drain()
                    skip(input, padded(size) - size)
                    continue
                }
                else -> Unit // devices, fifos: not needed in an app sandbox
            }
            skip(input, padded(size))
        }
    }

    companion object {
        /** Rejects absolute paths and `..` so an archive can never write outside its target. */
        fun normalize(path: String): String {
            val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
            if (parts.any { it == ".." }) throw IOException("Unsafe path in archive: $path")
            return parts.joinToString("/")
        }

        private fun strip(path: String, prefix: String): String? {
            val p = normalize(prefix)
            if (p.isEmpty()) return path.ifEmpty { null }
            if (path == p) return null
            return if (path.startsWith("$p/")) path.removePrefix("$p/") else null
        }

        private fun padded(size: Long) = (size + 511) / 512 * 512

        private fun parseOctal(b: ByteArray, off: Int, len: Int): Long {
            // GNU base-256 encoding for large files
            if (b[off].toInt() and 0x80 != 0) {
                var v = 0L
                for (i in off + 1 until off + len) v = (v shl 8) or (b[i].toLong() and 0xff)
                return v
            }
            val s = String(b, off, len, Charsets.US_ASCII).trim { it == ' ' || it == '\u0000' }
            return if (s.isEmpty()) 0 else s.toLong(8)
        }

        private fun string(b: ByteArray, off: Int, len: Int): String {
            var end = off
            while (end < off + len && b[end].toInt() != 0) end++
            return String(b, off, end - off, Charsets.UTF_8)
        }

        private fun parsePax(text: String): Map<String, String> = text.lineSequence()
            .mapNotNull { line ->
                val record = line.substringAfter(' ', "")
                val eq = record.indexOf('=')
                if (eq < 0) null else record.substring(0, eq) to record.substring(eq + 1)
            }.toMap()

        private fun readFully(input: InputStream, buf: ByteArray): Boolean {
            var off = 0
            while (off < buf.size) {
                val r = input.read(buf, off, buf.size - off)
                if (r < 0) { if (off == 0) return false else throw EOFException("Truncated tar header") }
                off += r
            }
            return true
        }

        private fun readString(input: InputStream, size: Long): String {
            val bytes = ByteArray(size.toInt())
            if (!readFully(input, bytes)) throw EOFException("Truncated tar entry")
            skip(input, padded(size) - size)
            return String(bytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
        }

        private fun skip(input: InputStream, n: Long) {
            var left = n
            while (left > 0) {
                val s = input.skip(left)
                if (s <= 0) { if (input.read() < 0) throw EOFException("Truncated tar data"); left-- } else left -= s
            }
        }
    }

    private class BoundedStream(private val inner: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val r = inner.read()
            if (r < 0) throw EOFException("Truncated tar data")
            left--
            return r
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val r = inner.read(b, off, minOf(len.toLong(), left).toInt())
            if (r < 0) throw EOFException("Truncated tar data")
            left -= r
            return r
        }
        fun drain() = skip(this, left)
        override fun close() = Unit // never close the outer archive stream
    }
}

/** Writes into a directory, refusing any symlink that escapes it. */
open class DirectorySink(private val root: File) : TarExtractor.Sink {
    private val canonicalRoot = root.canonicalFile

    protected fun target(path: String): File {
        val f = File(root, path)
        val parent = f.parentFile!!.canonicalFile
        if (parent != canonicalRoot && !parent.path.startsWith(canonicalRoot.path + File.separator)) {
            throw IOException("Archive entry escapes install directory: $path")
        }
        return f
    }

    override fun directory(path: String, mode: Int) { target(path).mkdirs() }

    override fun file(path: String, mode: Int, size: Long, data: InputStream) {
        val f = target(path)
        f.parentFile!!.mkdirs()
        if (f.exists() || isLink(f)) f.delete()
        f.outputStream().use { data.copyTo(it) }
        if (mode and 0b001_001_001 != 0) f.setExecutable(true, false)
    }

    override fun symlink(path: String, target: String) {
        val f = target(path)
        f.parentFile!!.mkdirs()
        if (f.exists() || isLink(f)) f.delete()
        // Absolute targets are fine: they resolve inside the guest root under proot.
        java.nio.file.Files.createSymbolicLink(f.toPath(), java.nio.file.Paths.get(target))
    }

    override fun hardlink(path: String, target: String) {
        // Android app storage does not allow link(2) for apps; copy instead.
        val src = target(target)
        val f = target(path)
        f.parentFile!!.mkdirs()
        src.copyTo(f, overwrite = true)
        if (src.canExecute()) f.setExecutable(true, false)
    }

    private fun isLink(f: File) = java.nio.file.Files.isSymbolicLink(f.toPath())
}
