package ai.engiloop.core.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

// Wire models for OpenCode's /api/provider, /api/model, /api/integration and /api/credential.
// Only the fields EngiLoop shows are decoded; unknown fields are ignored. Credential values
// (API keys, tokens) are deliberately never decoded so they cannot end up in UI state or logs.

@Serializable
data class ProviderInfo(
    val id: String,
    val name: String,
    val integrationID: String? = null,
    val activation: String = "auto",
)

@Serializable
data class ModelCapabilities(
    val tools: Boolean = false,
    val input: List<String> = emptyList(),
    val output: List<String> = emptyList(),
)

@Serializable
data class ModelLimit(val context: Long = 0, val output: Long = 0)

@Serializable
data class ModelCost(val input: Double = 0.0, val output: Double = 0.0)

@Serializable
data class ModelTime(val released: Double = 0.0)

@Serializable
data class ModelVariant(val id: String)

@Serializable
data class ModelInfo(
    val id: String,
    val providerID: String,
    val name: String,
    val family: String? = null,
    val type: String? = null,
    val capabilities: ModelCapabilities = ModelCapabilities(),
    val variants: List<ModelVariant> = emptyList(),
    val time: ModelTime = ModelTime(),
    val cost: List<ModelCost> = emptyList(),
    val status: String = "active",
    val enabled: Boolean = true,
    val limit: ModelLimit = ModelLimit(),
) {
    val key: String get() = "$providerID/$id"
    val vision: Boolean get() = "image" in capabilities.input
    /** Base price tier; models.dev lists larger-context tiers after it. */
    val baseCost: ModelCost? get() = cost.firstOrNull()
    val free: Boolean get() = baseCost?.let { it.input == 0.0 && it.output == 0.0 } ?: false
}

@Serializable
data class CredentialSummary(
    val id: String,
    val integrationID: String,
    val label: String = "",
    val active: Boolean = false,
)

@Serializable
data class AuthAttempt(
    val attemptID: String,
    /** Empty for command attempts, which have no browser step. */
    val url: String = "",
    val instructions: String = "",
    val mode: String = "auto",
    val paste: Boolean? = null,
)

@Serializable
data class AuthAttemptStatus(val status: String, val message: String? = null)

@Serializable
data class KeyConnectRequest(val key: String, val answer: Map<String, JsonElement>? = null, val label: String? = null)

@Serializable
data class MethodConnectRequest(val methodID: String, val answer: Map<String, JsonElement>? = null, val label: String? = null)

@Serializable
data class OAuthCompleteRequest(val code: String? = null)

@Serializable
data class SwitchModelRequest(val model: ai.engiloop.core.engine.ModelRef)

/** A form field an auth method asks for (Form.Field in the engine). */
data class AuthField(
    val key: String,
    val type: String,
    val title: String,
    val description: String?,
    val required: Boolean,
    val placeholder: String?,
    val default: String?,
    val options: List<Pair<String, String>>,
    val secret: Boolean,
    val hidden: Boolean,
)

/** Integration.Method: how a provider can be connected. */
sealed interface AuthMethod {
    val label: String
    data class Key(override val label: String, val fields: List<AuthField>) : AuthMethod
    data class OAuth(val id: String, override val label: String, val fields: List<AuthField>) : AuthMethod
    data class External(val id: String, override val label: String, val fields: List<AuthField>) : AuthMethod
    data class Command(val id: String, override val label: String, val command: List<String>) : AuthMethod
    data class Env(val names: List<String>) : AuthMethod { override val label = "Environment variable" }
}

sealed interface Connection {
    data class Credential(val id: String, val label: String, val method: String, val needsAuth: String?) : Connection
    data class Env(val name: String) : Connection
}

data class IntegrationSummary(
    val id: String,
    val name: String,
    val methods: List<AuthMethod>,
    val connections: List<Connection>,
    val fromMcp: Boolean,
) {
    val connected: Boolean get() = connections.isNotEmpty()
}

object IntegrationParser {
    fun parse(items: List<JsonElement>): List<IntegrationSummary> = items.mapNotNull { (it as? JsonObject)?.let(::one) }

    private fun one(o: JsonObject): IntegrationSummary? {
        val id = o.str("id") ?: return null
        val methods = (o["methods"] as? JsonArray).orEmpty().mapNotNull { m -> (m as? JsonObject)?.let(::method) }
        val connections = (o["connections"] as? JsonArray).orEmpty().mapNotNull { c -> (c as? JsonObject)?.let(::connection) }
        val source = ((o["metadata"] as? JsonObject)?.get("source") as? JsonPrimitive)?.contentOrNull
        return IntegrationSummary(id, o.str("name") ?: id, methods, connections, source == "mcp")
    }

    private fun method(m: JsonObject): AuthMethod? {
        val fields = (m["form"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::field) }
        return when (m.str("type")) {
            "key" -> AuthMethod.Key(m.str("label") ?: "API key", fields)
            "oauth" -> AuthMethod.OAuth(m.str("id") ?: return null, m.str("label") ?: "Sign in", fields)
            "external" -> AuthMethod.External(m.str("id") ?: return null, m.str("label") ?: "External", fields)
            "command" -> AuthMethod.Command(m.str("id") ?: return null, m.str("label") ?: "Command",
                (m["command"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            "env" -> AuthMethod.Env((m["names"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            else -> null // a method type this version of EngiLoop does not know; never guessed
        }
    }

    private fun field(f: JsonObject): AuthField? {
        val key = f.str("key") ?: return null
        val options = (f["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> (o.str("value") ?: return@let null) to (o.str("label") ?: o.str("value")!!) } }
        val title = f.str("title") ?: key
        return AuthField(
            key = key, type = f.str("type") ?: "string", title = title, description = f.str("description"),
            required = (f["required"] as? JsonPrimitive)?.booleanOrNull ?: false,
            placeholder = f.str("placeholder"), default = (f["default"] as? JsonPrimitive)?.contentOrNull,
            options = options,
            secret = Regex("key|secret|token|password", RegexOption.IGNORE_CASE).containsMatchIn("$key $title"),
            hidden = (f["hidden"] as? JsonPrimitive)?.booleanOrNull ?: false,
        )
    }

    private fun connection(c: JsonObject): Connection? {
        val needsAuth = (c["status"] as? JsonObject)?.str("message")
        return when (c.str("type")) {
            "credential" -> Connection.Credential(c.str("id") ?: return null, c.str("label") ?: "", c.str("method") ?: "key", needsAuth)
            "env" -> Connection.Env(c.str("name") ?: return null)
            else -> null
        }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    /** Turns typed answers into the engine's Form.Answer (string, number, boolean or list). */
    fun answer(fields: List<AuthField>, values: Map<String, String>): Map<String, JsonElement>? {
        val out = LinkedHashMap<String, JsonElement>()
        for (f in fields) {
            val v = values[f.key]?.trim().orEmpty()
            if (v.isEmpty()) continue
            out[f.key] = when (f.type) {
                "number", "integer" -> JsonPrimitive(v.toDoubleOrNull() ?: continue)
                "boolean" -> JsonPrimitive(v.toBooleanStrictOrNull() ?: continue)
                "multiselect" -> JsonArray(v.split(',').map { JsonPrimitive(it.trim()) }.filter { it.content.isNotEmpty() })
                else -> JsonPrimitive(v)
            }
        }
        return out.ifEmpty { null }
    }

    /** Required, visible fields that are still empty. */
    fun missing(fields: List<AuthField>, values: Map<String, String>): List<AuthField> =
        fields.filter { it.required && !it.hidden && it.type != "external" && values[it.key].isNullOrBlank() }
}

data class ModelFilter(
    val query: String = "",
    val toolsOnly: Boolean = true,
    val visionOnly: Boolean = false,
    val freeOnly: Boolean = false,
    val includeDeprecated: Boolean = false,
)

/** Searching, filtering and grouping the engine's model list for the model hub (spec 12). */
object ModelCatalog {
    fun filter(models: List<ModelInfo>, f: ModelFilter): List<ModelInfo> {
        val terms = f.query.lowercase().split(' ').filter { it.isNotBlank() }
        return models.filter { m ->
            (m.type == null || m.type == "chat") &&
                m.enabled &&
                (!f.toolsOnly || m.capabilities.tools) &&
                (!f.visionOnly || m.vision) &&
                (!f.freeOnly || m.free) &&
                (f.includeDeprecated || m.status != "deprecated") &&
                terms.all { t -> listOfNotNull(m.name, m.id, m.providerID, m.family).any { it.lowercase().contains(t) } }
        }
    }

    /** Providers in name order, newest models first inside each. */
    fun grouped(models: List<ModelInfo>, providers: List<ProviderInfo>): List<Pair<String, List<ModelInfo>>> {
        val names = providers.associate { it.id to it.name }
        return models.groupBy { it.providerID }
            .map { (id, list) -> (names[id] ?: id) to list.sortedByDescending { it.time.released } }
            .sortedBy { it.first.lowercase() }
    }

    fun formatContext(tokens: Long): String = when {
        tokens <= 0 -> "?"
        tokens >= 1_000_000 -> "${trim(tokens / 1_000_000.0)}M"
        tokens >= 1_000 -> "${trim(tokens / 1_000.0)}K"
        else -> tokens.toString()
    }

    /** "$3 / $15 per M tokens", "Free", or null when the engine has no price. */
    fun formatCost(m: ModelInfo): String? {
        val c = m.baseCost ?: return null
        if (m.free) return "Free"
        return "$${trim(c.input)} in / $${trim(c.output)} out per 1M tokens"
    }

    /** Parses a stored "provider/model" key. */
    fun parseKey(key: String?): ai.engiloop.core.engine.ModelRef? {
        if (key == null) return null
        val slash = key.indexOf('/')
        if (slash <= 0 || slash == key.length - 1) return null
        return ai.engiloop.core.engine.ModelRef(id = key.substring(slash + 1), providerID = key.substring(0, slash))
    }

    private fun trim(d: Double): String {
        val r = Math.round(d * 100) / 100.0
        return if (r == Math.floor(r)) r.toLong().toString() else r.toString()
    }
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
