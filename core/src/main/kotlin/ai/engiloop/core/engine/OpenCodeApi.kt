package ai.engiloop.core.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The subset of the OpenCode v2 HTTP API (packages/protocol/openapi.json, @opencode/cli 2.3.x)
 * that EngiLoop uses. EngiLoop never re-implements agent logic: it only drives the engine
 * through these routes and renders the events the engine emits.
 */
object OpenCodeApi {
    const val USERNAME = "opencode"

    const val INFO = "/api/info"
    const val EVENTS = "/api/event"
    const val SESSIONS = "/api/session"
    const val AGENTS = "/api/agent"
    const val PROVIDERS = "/api/provider"
    const val MODELS = "/api/model"
    const val MCP = "/api/mcp"
    const val FS_LIST = "/api/fs/list"
    const val VCS_STATUS = "/api/vcs/status"
    const val VCS_DIFF = "/api/vcs/diff"
    const val INTEGRATIONS = "/api/integration"
    const val CREDENTIALS = "/api/credential"
    const val PLUGINS = "/api/plugin"
    const val PTY = "/api/pty"
    const val VCS = "/api/vcs"
    fun pty(id: String) = "$PTY/${seg(id)}"
    fun mcpServer(name: String) = "/api/experimental/mcp/${seg(name)}"

    fun connectKey(integrationId: String) = "/api/integration/${seg(integrationId)}/connect/key"
    fun connectExternal(integrationId: String) = "/api/integration/${seg(integrationId)}/connect/external"
    fun connectOAuth(integrationId: String) = "/api/integration/${seg(integrationId)}/connect/oauth"
    fun oauthAttempt(integrationId: String, attemptId: String) = connectOAuth(integrationId) + "/" + seg(attemptId)
    fun connectCommand(integrationId: String) = "/api/integration/${seg(integrationId)}/connect/command"
    fun commandAttempt(integrationId: String, attemptId: String) = connectCommand(integrationId) + "/" + seg(attemptId)
    fun credential(id: String) = "/api/credential/${seg(id)}"
    fun sessionModel(sessionId: String) = "/api/session/$sessionId/model"

    /** Integration ids can be URLs (well-known sources), so path segments are encoded. */
    fun seg(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Query string that scopes a request to a project folder inside the guest. */
    fun locationQuery(guestDirectory: String) =
        "location%5Bdirectory%5D=" + java.net.URLEncoder.encode(guestDirectory, "UTF-8").replace("+", "%20")

    fun session(id: String) = "/api/session/$id"
    fun prompt(sessionId: String) = "/api/session/$sessionId/prompt"
    fun interrupt(sessionId: String) = "/api/session/$sessionId/interrupt"
    fun messages(sessionId: String) = "/api/session/$sessionId/message"
    fun permissionReply(sessionId: String, requestId: String) =
        "/api/session/$sessionId/permission/$requestId/reply"
    fun sessionAgent(sessionId: String) = "/api/session/$sessionId/agent"
    fun revertStage(sessionId: String) = "/api/session/$sessionId/revert/stage"
    fun revertCommit(sessionId: String) = "/api/session/$sessionId/revert/commit"
    fun revert(sessionId: String) = "/api/session/$sessionId/revert"

    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
}

@Serializable
data class ServerInfo(val version: String, val pid: Long, val urls: List<String> = emptyList())

@Serializable
data class ModelRef(val id: String, val providerID: String, val variant: String? = null)

@Serializable
data class LocationRef(val directory: String)

/** One entry of `/api/vcs/diff` (OpenCode `FileDiff.Info`). */
@Serializable
data class FileDiffInfo(
    val file: String,
    val patch: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val status: String = "modified",
    val more: Boolean? = null,
)

@Serializable
data class CreateSessionRequest(
    val title: String? = null,
    val agent: String? = null,
    val model: ModelRef? = null,
    val location: LocationRef? = null,
)

@Serializable
data class PromptRequest(val text: String)

@Serializable
data class AgentRequest(val agent: String)

/** Permission.Reply in the engine: once, always or reject. */
@Serializable
data class PermissionReplyRequest(val decision: String, val message: String? = null)

@Serializable
data class RevertStageRequest(val messageID: String, val files: Boolean? = true)

@Serializable
data class AgentInfo(val id: String, val name: String? = null, val description: String? = null, val mode: String? = null, val hidden: Boolean = false)

@Serializable
data class DataEnvelope<T>(val data: T)

@Serializable
data class SessionInfo(val id: String, val projectID: String, val title: String? = null, val agent: String? = null)

/** One event from /api/event. The payload stays raw JSON so new engine event types never break parsing. */
data class EngineEvent(val type: String, val raw: JsonObject) {
    val data: JsonObject? get() = raw["data"] as? JsonObject
    val sessionId: String? get() = dataString("sessionID") ?: (raw["sessionID"] as? JsonPrimitive)?.contentOrNull

    /** A string field from the event's `data` object, e.g. `delta` on `session.text.delta`. */
    fun dataString(key: String): String? = (data?.get(key) as? JsonPrimitive)?.contentOrNull

    companion object {
        fun parse(data: String): EngineEvent? {
            val obj = runCatching { OpenCodeApi.json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return null
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: return null
            return EngineEvent(type, obj)
        }
    }
}
