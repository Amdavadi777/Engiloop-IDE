package ai.engiloop.core.engine

/**
 * Incremental parser for `text/event-stream`. OpenCode's /api/event writes one JSON
 * object per `data:` frame; we follow the full SSE rules so comments, multi-line data
 * and `\r\n` endings from proxies do not break it.
 */
class SseParser(private val onEvent: (SseEvent) -> Unit) {
    private val data = StringBuilder()
    private var eventName: String? = null
    private var lastId: String? = null
    private val line = StringBuilder()
    private var lastWasCr = false

    fun feed(chunk: CharSequence) {
        for (c in chunk) {
            when {
                c == '\n' && lastWasCr -> lastWasCr = false
                c == '\n' || c == '\r' -> { lastWasCr = c == '\r'; endLine() }
                else -> { lastWasCr = false; line.append(c) }
            }
        }
    }

    private fun endLine() {
        val l = line.toString()
        line.clear()
        if (l.isEmpty()) { dispatch(); return }
        if (l.startsWith(":")) return
        val colon = l.indexOf(':')
        val field = if (colon < 0) l else l.substring(0, colon)
        var value = if (colon < 0) "" else l.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "data" -> { if (data.isNotEmpty()) data.append('\n'); data.append(value) }
            "event" -> eventName = value
            "id" -> lastId = value
        }
    }

    private fun dispatch() {
        if (data.isEmpty() && eventName == null) return
        onEvent(SseEvent(eventName ?: "message", data.toString(), lastId))
        data.clear()
        eventName = null
    }
}

data class SseEvent(val event: String, val data: String, val id: String?)
