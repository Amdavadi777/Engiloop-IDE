package ai.engiloop.core.runtime

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Describes every downloadable runtime component. The app ships a default manifest;
 * later the backend serves a signed one (spec 21: runtime download metadata).
 */
@Serializable
data class RuntimeManifest(
    val schema: Int,
    val components: List<RuntimeComponent>,
) {
    val totalDownloadBytes: Long get() = components.sumOf { it.sizeBytes }

    companion object {
        val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
        fun parse(text: String): RuntimeManifest = json.decodeFromString(serializer(), text)
    }
}

@Serializable
data class RuntimeComponent(
    /** Stable id, also the install directory name under the runtime root. */
    val id: String,
    val title: String,
    val version: String,
    val url: String,
    /** Exact download size, shown to the user before starting (spec 5). */
    val sizeBytes: Long,
    /** Approximate unpacked size, used for the storage check and dashboard. */
    val installedBytes: Long,
    /**
     * Lowercase hex SHA-256 of the downloaded file. Null means nobody has pinned a hash
     * for this artifact yet; the installer refuses such components rather than trusting them.
     */
    val sha256: String?,
    val format: ArchiveFormat,
    /** Only entries under this archive prefix are extracted, with the prefix removed. */
    val stripPrefix: String = "",
    val license: String,
    val sourceUrl: String,
)

@Serializable
enum class ArchiveFormat { TAR_GZ }

/** Validation done before any byte is downloaded. */
object ManifestValidator {
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    fun problems(manifest: RuntimeManifest): List<String> = buildList {
        if (manifest.schema != 1) add("Unsupported manifest schema ${manifest.schema}.")
        val ids = manifest.components.map { it.id }
        if (ids.size != ids.toSet().size) add("Duplicate component ids.")
        manifest.components.forEach { c ->
            if (!c.url.startsWith("https://")) add("${c.id}: download URL must use HTTPS.")
            if (c.sha256 == null) add("${c.id}: no SHA-256 has been pinned for this artifact yet.")
            else if (!HEX64.matches(c.sha256)) add("${c.id}: SHA-256 is malformed.")
            if (c.sizeBytes <= 0) add("${c.id}: size is unknown.")
            if (!Regex("^[a-z0-9-]+$").matches(c.id)) add("${c.id}: id must be lowercase letters, digits and dashes.")
        }
    }
}
