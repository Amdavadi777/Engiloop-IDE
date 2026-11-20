package ai.engiloop.core.terminal

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** OpenCode `Pty` (one row of `/api/pty`). */
@Serializable
data class PtyInfo(
    val id: String,
    val title: String = "",
    val command: String = "",
    val args: List<String> = emptyList(),
    val cwd: String = "",
    val status: String = "running",
    val pid: Long = 0,
    val exitCode: Int? = null,
)

@Serializable
data class PtyCreateRequest(
    val command: String? = null,
    val args: List<String>? = null,
    val cwd: String? = null,
    val title: String? = null,
    val env: Map<String, String>? = null,
)

@Serializable
data class PtySize(val rows: Int, val cols: Int)

@Serializable
data class PtyUpdateRequest(val title: String? = null, val size: PtySize? = null)

/**
 * The engine's PTY WebSocket protocol: output arrives as UTF-8 text frames; after the
 * replay, one binary control frame (0x00 followed by JSON `{"cursor":N}`) gives the
 * absolute output position so a reconnect can resume without duplicating output.
 */
object PtyProtocol {
    fun cursorOf(frame: ByteArray): Long? {
        if (frame.isEmpty() || frame[0] != 0.toByte()) return null
        val o = runCatching { Json.parseToJsonElement(String(frame, 1, frame.size - 1, Charsets.UTF_8)) as? JsonObject }.getOrNull()
        return (o?.get("cursor") as? JsonPrimitive)?.longOrNull
    }

    /** A binary frame that is not a control frame is terminal output. */
    fun textOf(frame: ByteArray): String? = if (frame.isNotEmpty() && frame[0] == 0.toByte()) null else String(frame, Charsets.UTF_8)

    /** Terminal size from the WebView, clamped to what the engine accepts (positive ints). */
    fun size(cols: Int, rows: Int) = PtySize(rows = rows.coerceIn(1, 1000), cols = cols.coerceIn(1, 1000))
}

/** Keys on the phone key row and the bytes a terminal expects for them. */
enum class TerminalKey(val label: String, val bytes: String?) {
    ESC("Esc", "\u001b"), TAB("Tab", "\t"), CTRL("Ctrl", null), ALT("Alt", null),
    UP("↑", "\u001b[A"), DOWN("↓", "\u001b[B"), LEFT("←", "\u001b[D"), RIGHT("→", "\u001b[C"),
    HOME("Home", "\u001b[H"), END("End", "\u001b[F"), PGUP("PgUp", "\u001b[5~"), PGDN("PgDn", "\u001b[6~"),
    PIPE("|", "|"), TILDE("~", "~"), SLASH("/", "/"), DASH("-", "-"),
}
