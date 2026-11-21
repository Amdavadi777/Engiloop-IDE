package ai.engiloop.core.security

import ai.engiloop.core.compat.PerformanceMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Masks credentials before text is kept in a log, shown in diagnostics or shared (spec 22).
 * Covers common provider key formats, bearer/basic auth headers, URL credentials and
 * `key=value` style secrets. It is a safety net, not a guarantee, so secrets are also kept
 * out of logs at the source.
 */
object Redactor {
    private const val MASK = "••••"
    private val patterns = listOf(
        Regex("""\b(sk-(?:ant-|proj-|or-v1-)?[A-Za-z0-9_\-]{16,})"""),          // Anthropic, OpenAI, OpenRouter
        Regex("""\b(AIza[0-9A-Za-z_\-]{30,})"""),                                 // Google API keys
        Regex("""\b(gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{40,})"""), // GitHub tokens
        Regex("""\b(glpat-[A-Za-z0-9_\-]{20,})"""),                               // GitLab
        Regex("""\b(xox[abposr]-[A-Za-z0-9-]{10,})"""),                           // Slack
        Regex("""\b(AKIA[0-9A-Z]{16})"""),                                        // AWS access key id
        Regex("""\b(hf_[A-Za-z0-9]{30,})"""),                                     // Hugging Face
        Regex("""\b(gsk_[A-Za-z0-9]{40,})"""),                                    // Groq
        Regex("""\b(eyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,})"""), // JWTs
    )
    private val headers = Regex("""(?i)\b(authorization|x-api-key|api-key|apikey|x-goog-api-key|cookie)("?\s*[:=]\s*)("?)(bearer\s+|basic\s+)?([^\s",;]+)""")
    private val assignments = Regex("""(?i)\b([A-Z0-9_]*(?:API_?KEY|SECRET|TOKEN|PASSWORD|PASSWD)[A-Z0-9_]*)("?\s*[=:]\s*)("?)([^\s"]{4,})""")
    private val urlCreds = Regex("""(?i)\b([a-z][a-z0-9+.\-]*://)([^/\s:@]+):([^/\s@]+)@""")

    fun redact(text: String): String {
        var out = text
        out = urlCreds.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}:$MASK@" }
        out = headers.replace(out) { m -> m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + m.groupValues[4] + MASK }
        out = assignments.replace(out) { m -> m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + MASK }
        for (p in patterns) out = p.replace(out, MASK)
        return out
    }
}

/**
 * Safe defaults for the agent (spec 22: "never execute untrusted commands automatically").
 * EngiLoop appends these rules to the engine's global `permissions`, which the engine applies
 * after each agent's own rules, so they take precedence. Only rules EngiLoop added are removed
 * when the setting is turned off; the user's own rules are left alone.
 */
object SafeMode {
    val rules: List<JsonObject> = listOf(
        rule("shell", "*", "ask"),
        rule("read", "*.env", "ask"),
        rule("read", "*.env.*", "ask"),
        rule("read", "*.env.example", "allow"),
        rule("external_directory", "*", "ask"),
    )

    private fun rule(action: String, resource: String, effect: String) = JsonObject(
        mapOf("action" to JsonPrimitive(action), "resource" to JsonPrimitive(resource), "effect" to JsonPrimitive(effect)),
    )

    fun apply(config: JsonObject, enabled: Boolean): JsonObject {
        val current: List<JsonElement> = (config["permissions"] as? JsonArray) ?: emptyList()
        val others = current.filter { it !in rules }
        val next = if (enabled) others + rules else others
        if (next == current) return config
        return JsonObject(config + ("permissions" to JsonArray(next)))
    }

    fun isEnabled(config: JsonObject): Boolean {
        val current = (config["permissions"] as? JsonArray) ?: return false
        return rules.all { it in current }
    }
}

/** Resource limits per performance mode (spec 17), so low-RAM phones stay responsive. */
data class PerformanceProfile(
    val editorMaxBytes: Long,
    val terminalKeepChars: Int,
    val chatHistoryMessages: Int,
    val maxTerminals: Int,
) {
    companion object {
        fun of(mode: PerformanceMode?): PerformanceProfile = when (mode ?: PerformanceMode.STANDARD) {
            PerformanceMode.LITE -> PerformanceProfile(1L * 1024 * 1024, 128 * 1024, 80, 1)
            PerformanceMode.STANDARD -> PerformanceProfile(4L * 1024 * 1024, 512 * 1024, 200, 4)
            PerformanceMode.PRO -> PerformanceProfile(8L * 1024 * 1024, 1024 * 1024, 400, 8)
        }
    }
}
