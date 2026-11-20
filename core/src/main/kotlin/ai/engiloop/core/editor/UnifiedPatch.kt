package ai.engiloop.core.editor

/**
 * Rebuilds the "before" text of a file from its current text and the unified diff the
 * engine reports (`/api/vcs/diff`), so the editor can show a side-by-side review.
 * Returns null when the patch does not match the current text (for example the file
 * changed again since the diff was taken); the caller then shows the raw patch instead.
 */
object UnifiedPatch {
    private val HUNK = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

    private data class Hunk(val newStart: Int, val oldLines: List<String>, val newLines: List<String>)

    fun original(current: String, patch: String): String? {
        val hunks = parse(patch) ?: return null
        val crlf = current.contains("\r\n")
        val text = if (crlf) current.replace("\r\n", "\n") else current
        val endsWithNewline = text.endsWith("\n")
        val lines = if (text.isEmpty()) mutableListOf() else text.split("\n").let { if (endsWithNewline) it.dropLast(1) else it }.toMutableList()
        // Apply from the bottom up so earlier line numbers stay valid.
        for (h in hunks.sortedByDescending { it.newStart }) {
            val start = if (h.newLines.isEmpty()) h.newStart else h.newStart - 1
            if (start < 0 || start + h.newLines.size > lines.size) return null
            if (lines.subList(start, start + h.newLines.size) != h.newLines) return null
            repeat(h.newLines.size) { lines.removeAt(start) }
            lines.addAll(start, h.oldLines)
        }
        val out = lines.joinToString("\n") + if (endsWithNewline && lines.isNotEmpty()) "\n" else ""
        return if (crlf) out.replace("\n", "\r\n") else out
    }

    private fun parse(patch: String): List<Hunk>? {
        val hunks = mutableListOf<Hunk>()
        var old: MutableList<String>? = null
        var new: MutableList<String>? = null
        var newStart = 0
        fun flush() { if (old != null) hunks += Hunk(newStart, old!!, new!!) }
        for (raw in patch.replace("\r\n", "\n").split("\n")) {
            val m = HUNK.find(raw)
            if (m != null) {
                flush()
                newStart = m.groupValues[3].toInt()
                old = mutableListOf(); new = mutableListOf()
                continue
            }
            val o = old ?: continue // file headers before the first hunk
            when {
                raw.startsWith("+") -> new!! += raw.substring(1)
                raw.startsWith("-") -> o += raw.substring(1)
                raw.startsWith(" ") -> { o += raw.substring(1); new!! += raw.substring(1) }
                raw.startsWith("\\") -> Unit // "\ No newline at end of file"
                raw.isEmpty() -> Unit
                raw.startsWith("diff ") || raw.startsWith("---") || raw.startsWith("+++") || raw.startsWith("index ") -> { flush(); old = null; new = null }
                else -> return null
            }
        }
        flush()
        return hunks
    }
}
