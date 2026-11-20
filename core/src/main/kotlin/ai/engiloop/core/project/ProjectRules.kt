package ai.engiloop.core.project

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

object ProjectNames {
    private val SAFE = Regex("[^A-Za-z0-9._-]+")

    /** A folder name that is safe on every filesystem and inside the Linux guest. */
    fun folderFor(displayName: String): String =
        displayName.trim().replace(SAFE, "-").trim('-', '.').take(64).ifEmpty { "project" }

    /** Picks a folder that does not exist yet: name, name-2, name-3 … */
    fun uniqueFolder(root: File, displayName: String): String {
        val base = folderFor(displayName)
        if (!File(root, base).exists()) return base
        return generateSequence(2) { it + 1 }.map { "$base-$it" }.first { !File(root, it).exists() }
    }

    fun validateDisplayName(name: String): String? = when {
        name.isBlank() -> "Enter a name."
        name.length > 80 -> "Use 80 characters or fewer."
        else -> null
    }
}

object GitUrls {
    private val HTTPS = Regex("""^https://[A-Za-z0-9.-]+(:\d+)?/[A-Za-z0-9._~/-]+?(\.git)?/?$""")

    /** Only plain HTTPS URLs are accepted: no credentials in the URL, no shell metacharacters. */
    fun isAllowed(url: String) = HTTPS.matches(url.trim()) && "@" !in url

    fun folderName(url: String): String =
        url.trim().trimEnd('/').substringAfterLast('/').removeSuffix(".git").ifEmpty { "repository" }
}

/**
 * Extracts a ZIP into a new project folder with zip-slip protection and size limits,
 * so a hostile archive can neither write outside the project nor fill the disk.
 */
object ZipImport {
    data class Limits(val maxEntries: Int = 50_000, val maxTotalBytes: Long = 2L * 1024 * 1024 * 1024)
    data class Result(val files: Int, val bytes: Long)

    fun extract(input: InputStream, target: File, limits: Limits = Limits()): Result {
        val root = target.canonicalFile
        root.mkdirs()
        var files = 0
        var total = 0L
        ZipInputStream(input).use { zip ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++files > limits.maxEntries) throw IOException("Archive has more than ${limits.maxEntries} entries.")
                val out = File(root, entry.name).canonicalFile
                if (out != root && !out.path.startsWith(root.path + File.separator)) {
                    throw IOException("Archive entry escapes the project folder: ${entry.name}")
                }
                if (entry.isDirectory) { out.mkdirs(); continue }
                out.parentFile!!.mkdirs()
                out.outputStream().use { o ->
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limits.maxTotalBytes) throw IOException("Archive expands beyond ${limits.maxTotalBytes / (1024 * 1024)} MB.")
                        o.write(buf, 0, n)
                    }
                }
            }
        }
        return Result(files, total)
    }

    /** If the ZIP holds a single top-level folder (common for GitHub downloads), lift its contents up one level. */
    fun flattenSingleRoot(target: File) {
        val children = target.listFiles().orEmpty()
        val only = children.singleOrNull()?.takeIf { it.isDirectory } ?: return
        only.listFiles().orEmpty().forEach { it.renameTo(File(target, it.name)) }
        only.delete()
    }
}
