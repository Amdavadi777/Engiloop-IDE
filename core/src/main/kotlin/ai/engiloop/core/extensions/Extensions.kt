package ai.engiloop.core.extensions

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** An MCP server as EngiLoop edits it; maps to OpenCode's `Mcp.LocalConfig` / `Mcp.RemoteConfig`. */
data class McpServerSpec(
    val name: String,
    val remote: Boolean,
    val command: List<String> = emptyList(),
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val environment: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
)

/** One row of `/api/mcp` (OpenCode `Mcp.Server`). */
@Serializable
data class McpStatus(val name: String, val status: McpState, val title: String? = null, val integrationID: String? = null)

@Serializable
data class McpState(val status: String, val error: String? = null)

/** One row of `/api/plugin` (OpenCode `Plugin.Info`). */
@Serializable
data class PluginInfo(val id: String? = null, val source: PluginSource, val state: PluginState)

@Serializable
data class PluginSource(
    val type: String,
    val target: String? = null,
    val version: String? = null,
    val outdated: Boolean? = null,
    val updating: Boolean? = null,
    val path: String? = null,
)

@Serializable
data class PluginState(val status: String, val error: String? = null)

@Serializable
data class PluginCheckRequest(val target: String? = null)

@Serializable
data class PluginUpdateRequest(val targets: List<String>)

class ConfigFileException(message: String) : Exception(message)

/**
 * Reads and edits the global OpenCode config (`~/.config/opencode/opencode.json` inside the
 * guest) so MCP servers and plugins survive engine restarts. Only `mcp.servers` and `plugins`
 * are touched; every other key, and unknown fields inside a server entry, are kept as they are.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
object OpenCodeConfig {
    const val FILE = ".config/opencode/opencode.json"
    private val json = Json { prettyPrint = true; prettyPrintIndent = "  " }
    private val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,47}$")

    fun validName(name: String) = NAME.matches(name)

    fun parse(text: String?): JsonObject {
        if (text.isNullOrBlank()) return JsonObject(emptyMap())
        return try {
            Json.parseToJsonElement(text) as? JsonObject ?: throw ConfigFileException("opencode.json is not a JSON object.")
        } catch (e: ConfigFileException) {
            throw e
        } catch (e: Exception) {
            throw ConfigFileException("opencode.json could not be read as plain JSON (comments are not supported here). Fix or remove it in the terminal. ${e.message}")
        }
    }

    fun servers(config: JsonObject): List<McpServerSpec> {
        val servers = ((config["mcp"] as? JsonObject)?.get("servers") as? JsonObject) ?: return emptyList()
        return servers.mapNotNull { (name, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val remote = o.str("type") == "remote"
            McpServerSpec(
                name = name,
                remote = remote,
                command = (o["command"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                url = o.str("url").orEmpty(),
                headers = o.strMap("headers"),
                environment = o.strMap("environment"),
                enabled = (o["disabled"] as? JsonPrimitive)?.booleanOrNull != true,
            )
        }.sortedBy { it.name.lowercase() }
    }

    /** The engine's wire form of [s], merged over any fields EngiLoop does not edit. */
    fun serverJson(s: McpServerSpec, existing: JsonObject? = null): JsonObject {
        val keep = existing.orEmpty().filterKeys { it !in EDITED }
        val mine = buildMap<String, JsonElement> {
            put("type", JsonPrimitive(if (s.remote) "remote" else "local"))
            if (s.remote) {
                put("url", JsonPrimitive(s.url))
                if (s.headers.isNotEmpty()) put("headers", JsonObject(s.headers.mapValues { JsonPrimitive(it.value) }))
            } else {
                put("command", JsonArray(s.command.map(::JsonPrimitive)))
                if (s.environment.isNotEmpty()) put("environment", JsonObject(s.environment.mapValues { JsonPrimitive(it.value) }))
            }
            if (!s.enabled) put("disabled", JsonPrimitive(true))
        }
        return JsonObject(keep + mine)
    }

    fun withServer(config: JsonObject, s: McpServerSpec): JsonObject {
        require(validName(s.name)) { "Invalid server name" }
        val mcp = config["mcp"] as? JsonObject ?: JsonObject(emptyMap())
        val servers = mcp["servers"] as? JsonObject ?: JsonObject(emptyMap())
        val updated = JsonObject(servers + (s.name to serverJson(s, servers[s.name] as? JsonObject)))
        return JsonObject(config + ("mcp" to JsonObject(mcp + ("servers" to updated))))
    }

    fun withoutServer(config: JsonObject, name: String): JsonObject {
        val mcp = config["mcp"] as? JsonObject ?: return config
        val servers = mcp["servers"] as? JsonObject ?: return config
        return JsonObject(config + ("mcp" to JsonObject(mcp + ("servers" to JsonObject(servers - name)))))
    }

    /** Package plugins declared in config, as written (e.g. "opencode-foo@1.2.0"). */
    fun plugins(config: JsonObject): List<String> = (config["plugins"] as? JsonArray).orEmpty().mapNotNull {
        when (it) {
            is JsonPrimitive -> it.contentOrNull
            is JsonObject -> it.str("package") ?: it.str("name")
            else -> null
        }
    }

    fun withPlugin(config: JsonObject, spec: String): JsonObject {
        val list = (config["plugins"] as? JsonArray).orEmpty()
        if (list.any { (it as? JsonPrimitive)?.contentOrNull == spec }) return config
        return JsonObject(config + ("plugins" to JsonArray(list + JsonPrimitive(spec))))
    }

    fun withoutPlugin(config: JsonObject, spec: String): JsonObject {
        val list = (config["plugins"] as? JsonArray ?: return config).filterNot { (it as? JsonPrimitive)?.contentOrNull == spec }
        return JsonObject(config + ("plugins" to JsonArray(list)))
    }

    fun render(config: JsonObject): String = json.encodeToString(JsonObject.serializer(), config) + "\n"

    /** npm package names, optionally scoped and with a version or tag. */
    private val PACKAGE = Regex("^(@[a-z0-9][a-z0-9._~-]*/)?[a-z0-9][a-z0-9._~-]*(@[A-Za-z0-9._^~<>=*+-]+)?$")
    fun validPackage(spec: String) = spec.length <= 214 && PACKAGE.matches(spec)

    private val EDITED = setOf("type", "command", "url", "headers", "environment", "disabled")
    private fun JsonObject?.orEmpty() = this ?: JsonObject(emptyMap())
    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.strMap(k: String) =
        (this[k] as? JsonObject)?.mapNotNull { (key, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { key to it } }?.toMap().orEmpty()
}

/** Splits a command line the way a POSIX shell would for simple quoting, without running a shell. */
object CommandLine {
    fun split(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var any = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quote != null && c == quote -> quote = null
                quote == '\'' -> cur.append(c)
                c == '\\' && i + 1 < line.length && quote != '\'' -> { cur.append(line[i + 1]); i++; any = true }
                quote == '"' -> cur.append(c)
                c == '\'' || c == '"' -> { quote = c; any = true }
                c.isWhitespace() -> { if (cur.isNotEmpty() || any) out += cur.toString(); cur.clear(); any = false }
                else -> { cur.append(c); any = true }
            }
            i++
        }
        if (quote != null) throw IllegalArgumentException("Unclosed quote")
        if (cur.isNotEmpty() || any) out += cur.toString()
        return out
    }

    fun join(args: List<String>) = args.joinToString(" ") { a ->
        if (a.isNotEmpty() && a.all { it.isLetterOrDigit() || it in "-_./:=@+,%" }) a else "'" + a.replace("'", "'\\''") + "'"
    }

    /** "KEY=value" lines to a map; blank lines and lines without '=' are ignored. */
    fun pairs(text: String, separator: Char = '='): Map<String, String> = text.lines().mapNotNull { l ->
        val i = l.indexOf(separator)
        if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1).trim()
    }.filter { it.first.isNotEmpty() }.toMap()
}
