package ai.engiloop.core.storage

import ai.engiloop.core.runtime.RuntimeComponent
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** What the storage dashboard shows (spec 4.4). [removable] says whether cleaning it can lose user work. */
enum class StorageCategory(val label: String, val removable: Boolean) {
    APP("App", false),
    UBUNTU("Ubuntu runtime", true),
    ENGINE("OpenCode engine", true),
    DOWNLOADS("Partial downloads", true),
    CACHE("Cache and temporary files", true),
    ENGINE_DATA("Agent sessions and settings", false),
    PROJECTS("Projects", false),
}

object DiskUsage {
    /** Bytes used under [root], never following symlinks (the Ubuntu tree is full of absolute ones). */
    fun of(root: File): Long {
        if (!root.exists()) return 0
        if (Files.isSymbolicLink(root.toPath())) return 0
        if (root.isFile) return root.length()
        var total = 0L
        Files.walk(root.toPath()).use { stream ->
            stream.forEach { p ->
                if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) total += runCatching { Files.size(p) }.getOrDefault(0)
            }
        }
        return total
    }
}

object StoragePlan {
    /** Headroom for the download and the unpacked copy existing at the same time, plus a safety margin. */
    private const val MARGIN = 256L * 1024 * 1024

    fun requiredBytes(missing: List<RuntimeComponent>): Long =
        if (missing.isEmpty()) 0 else missing.sumOf { it.sizeBytes + it.installedBytes } + MARGIN

    fun hasRoom(missing: List<RuntimeComponent>, freeBytes: Long) = freeBytes >= requiredBytes(missing)
}
