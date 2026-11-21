package ai.engiloop.app.engine

import ai.engiloop.core.engine.AgentInfo
import ai.engiloop.core.engine.AgentRequest
import ai.engiloop.core.engine.CreateSessionRequest
import ai.engiloop.core.engine.PermissionReplyRequest
import ai.engiloop.core.engine.RevertStageRequest
import ai.engiloop.core.engine.DataEnvelope
import ai.engiloop.core.engine.EngineEvent
import ai.engiloop.core.engine.FileDiffInfo
import ai.engiloop.core.engine.ModelRef
import ai.engiloop.core.git.VcsFileStatus
import ai.engiloop.core.git.VcsInfo
import ai.engiloop.core.terminal.PtyCreateRequest
import ai.engiloop.core.terminal.PtyInfo
import ai.engiloop.core.terminal.PtyUpdateRequest
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import ai.engiloop.core.extensions.McpStatus
import ai.engiloop.core.extensions.PluginCheckRequest
import ai.engiloop.core.extensions.PluginInfo
import ai.engiloop.core.extensions.PluginUpdateRequest
import ai.engiloop.core.models.AuthAttempt
import ai.engiloop.core.models.AuthAttemptStatus
import ai.engiloop.core.models.CredentialSummary
import ai.engiloop.core.models.KeyConnectRequest
import ai.engiloop.core.models.MethodConnectRequest
import ai.engiloop.core.models.ModelInfo
import ai.engiloop.core.models.OAuthCompleteRequest
import ai.engiloop.core.models.ProviderInfo
import ai.engiloop.core.models.SwitchModelRequest
import ai.engiloop.core.engine.OpenCodeApi
import ai.engiloop.core.engine.PromptRequest
import ai.engiloop.core.engine.ServerInfo
import ai.engiloop.core.engine.SessionInfo
import ai.engiloop.core.engine.SseParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Thin client for the local OpenCode server. All agent behaviour (planning, tools,
 * permissions, providers, MCP) happens inside the engine; this only calls its API.
 */
class OpenCodeClient(private val baseUrl: String, password: String) {
    private val auth = Credentials.basic(OpenCodeApi.USERNAME, password)
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // event stream stays open
        .build()
    private val jsonType = "application/json".toMediaType()
    private val json = OpenCodeApi.json

    suspend fun info(): ServerInfo = get(OpenCodeApi.INFO, ServerInfo.serializer())

    suspend fun sessions(): List<SessionInfo> =
        get(OpenCodeApi.SESSIONS, DataEnvelope.serializer(ListSerializer(SessionInfo.serializer()))).data

    suspend fun createSession(request: CreateSessionRequest): SessionInfo =
        post(OpenCodeApi.SESSIONS, request, CreateSessionRequest.serializer(), DataEnvelope.serializer(SessionInfo.serializer())).data

    suspend fun prompt(sessionId: String, text: String): JsonObject =
        post(OpenCodeApi.prompt(sessionId), PromptRequest(text), PromptRequest.serializer(), JsonObject.serializer())

    suspend fun messages(sessionId: String, limit: Int = 200): List<JsonElement> =
        get(OpenCodeApi.messages(sessionId) + "?limit=$limit&order=asc", DataEnvelope.serializer(ListSerializer(JsonElement.serializer()))).data

    suspend fun agents(): List<AgentInfo> = get(OpenCodeApi.AGENTS, DataEnvelope.serializer(ListSerializer(AgentInfo.serializer()))).data

    suspend fun setAgent(sessionId: String, agent: String) =
        send("POST", OpenCodeApi.sessionAgent(sessionId), json.encodeToString(AgentRequest.serializer(), AgentRequest(agent)))

    suspend fun interrupt(sessionId: String) = send("POST", OpenCodeApi.interrupt(sessionId), "{}")

    suspend fun replyPermission(sessionId: String, requestId: String, decision: String) = send(
        "POST", OpenCodeApi.permissionReply(sessionId, requestId),
        json.encodeToString(PermissionReplyRequest.serializer(), PermissionReplyRequest(decision)),
    )

    /** Undo: stage a revert to just before [messageId], then commit or clear it. */
    suspend fun revertStage(sessionId: String, messageId: String) =
        send("POST", OpenCodeApi.revertStage(sessionId), json.encodeToString(RevertStageRequest.serializer(), RevertStageRequest(messageId)))
    suspend fun revertCommit(sessionId: String) = send("POST", OpenCodeApi.revertCommit(sessionId), "{}")
    suspend fun revertClear(sessionId: String) = send("DELETE", OpenCodeApi.revert(sessionId), null)

    /** Uncommitted changes in a project (git working tree), with a unified patch per file. */
    suspend fun workingChanges(guestDirectory: String): List<FileDiffInfo> = get(
        OpenCodeApi.VCS_DIFF + "?mode=working&" + OpenCodeApi.locationQuery(guestDirectory),
        DataEnvelope.serializer(ListSerializer(FileDiffInfo.serializer())),
    ).data

    // Model hub (spec 12). Lists come straight from the engine, never from a hard-coded catalog.
    suspend fun providers(): List<ProviderInfo> =
        get(OpenCodeApi.PROVIDERS, DataEnvelope.serializer(ListSerializer(ProviderInfo.serializer()))).data
    suspend fun models(): List<ModelInfo> =
        get(OpenCodeApi.MODELS, DataEnvelope.serializer(ListSerializer(ModelInfo.serializer()))).data
    suspend fun integrations(): List<JsonElement> =
        get(OpenCodeApi.INTEGRATIONS, DataEnvelope.serializer(ListSerializer(JsonElement.serializer()))).data
    suspend fun credentials(): List<CredentialSummary> =
        get(OpenCodeApi.CREDENTIALS, DataEnvelope.serializer(ListSerializer(CredentialSummary.serializer()))).data

    suspend fun connectKey(integrationId: String, request: KeyConnectRequest) =
        send("POST", OpenCodeApi.connectKey(integrationId), json.encodeToString(KeyConnectRequest.serializer(), request))
    suspend fun connectExternal(integrationId: String, request: MethodConnectRequest) =
        send("POST", OpenCodeApi.connectExternal(integrationId), json.encodeToString(MethodConnectRequest.serializer(), request))
    suspend fun startOAuth(integrationId: String, request: MethodConnectRequest): AuthAttempt = post(
        OpenCodeApi.connectOAuth(integrationId), request, MethodConnectRequest.serializer(), DataEnvelope.serializer(AuthAttempt.serializer()),
    ).data
    suspend fun oauthStatus(integrationId: String, attemptId: String): AuthAttemptStatus =
        get(OpenCodeApi.oauthAttempt(integrationId, attemptId), DataEnvelope.serializer(AuthAttemptStatus.serializer())).data
    suspend fun completeOAuth(integrationId: String, attemptId: String, code: String?) = send(
        "POST", OpenCodeApi.oauthAttempt(integrationId, attemptId) + "/complete",
        json.encodeToString(OAuthCompleteRequest.serializer(), OAuthCompleteRequest(code)),
    )
    suspend fun cancelOAuth(integrationId: String, attemptId: String) = send("DELETE", OpenCodeApi.oauthAttempt(integrationId, attemptId), null)
    suspend fun startCommand(integrationId: String, request: MethodConnectRequest): AuthAttempt = post(
        OpenCodeApi.connectCommand(integrationId), request, MethodConnectRequest.serializer(), DataEnvelope.serializer(AuthAttempt.serializer()),
    ).data
    suspend fun commandStatus(integrationId: String, attemptId: String): AuthAttemptStatus =
        get(OpenCodeApi.commandAttempt(integrationId, attemptId), DataEnvelope.serializer(AuthAttemptStatus.serializer())).data
    suspend fun activateCredential(credentialId: String) = send("POST", OpenCodeApi.credential(credentialId) + "/activate", "{}")
    suspend fun removeCredential(credentialId: String) = send("DELETE", OpenCodeApi.credential(credentialId), null)

    suspend fun switchModel(sessionId: String, model: ModelRef) =
        send("POST", OpenCodeApi.sessionModel(sessionId), json.encodeToString(SwitchModelRequest.serializer(), SwitchModelRequest(model)))

    // MCP servers and plugins (spec 13).
    suspend fun mcpServers(): List<McpStatus> = get(OpenCodeApi.MCP, DataEnvelope.serializer(ListSerializer(McpStatus.serializer()))).data
    /** Applies a server config to the running engine now; the config file keeps it across restarts. */
    suspend fun mcpAdd(name: String, config: JsonObject) =
        send("PUT", OpenCodeApi.mcpServer(name), json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("config" to config))))
    suspend fun mcpRemove(name: String) = send("DELETE", OpenCodeApi.mcpServer(name), null)
    suspend fun mcpConnect(name: String) = send("POST", OpenCodeApi.mcpServer(name) + "/connect", "{}")
    suspend fun mcpDisconnect(name: String) = send("POST", OpenCodeApi.mcpServer(name) + "/disconnect", "{}")
    suspend fun plugins(): List<PluginInfo> = get(OpenCodeApi.PLUGINS, DataEnvelope.serializer(ListSerializer(PluginInfo.serializer()))).data
    suspend fun checkPlugins(): List<PluginInfo> = post(
        OpenCodeApi.PLUGINS + "/check", PluginCheckRequest(), PluginCheckRequest.serializer(), DataEnvelope.serializer(ListSerializer(PluginInfo.serializer())),
    ).data
    suspend fun updatePlugins(targets: List<String>) =
        send("POST", OpenCodeApi.PLUGINS + "/update", json.encodeToString(PluginUpdateRequest.serializer(), PluginUpdateRequest(targets)))

    // Terminal (spec 15): PTYs run inside the engine, in the same userland as the agent.
    private fun loc(dir: String) = "?" + OpenCodeApi.locationQuery(dir)
    suspend fun createPty(dir: String, request: PtyCreateRequest): PtyInfo =
        post(OpenCodeApi.PTY + loc(dir), request, PtyCreateRequest.serializer(), DataEnvelope.serializer(PtyInfo.serializer())).data
    suspend fun resizePty(dir: String, id: String, request: PtyUpdateRequest) =
        send("PUT", OpenCodeApi.pty(id) + loc(dir), json.encodeToString(PtyUpdateRequest.serializer(), request))
    suspend fun removePty(dir: String, id: String) = send("DELETE", OpenCodeApi.pty(id) + loc(dir), null)

    /** Opens the PTY stream. [cursor] resumes after a reconnect; -1 asks for no replay. */
    fun connectPty(dir: String, id: String, cursor: Long?, listener: WebSocketListener): WebSocket {
        val q = loc(dir) + (cursor?.let { "&cursor=$it" } ?: "")
        return http.newWebSocket(request(OpenCodeApi.pty(id) + "/connect" + q).build(), listener)
    }

    // Git through the engine's VCS API (read side); writes run git in the userland.
    suspend fun vcs(dir: String): VcsInfo = get(OpenCodeApi.VCS + loc(dir), DataEnvelope.serializer(VcsInfo.serializer())).data
    suspend fun vcsStatus(dir: String): List<VcsFileStatus> =
        get(OpenCodeApi.VCS_STATUS + loc(dir), DataEnvelope.serializer(ListSerializer(VcsFileStatus.serializer()))).data
    suspend fun vcsBranches(dir: String): List<String> =
        get(OpenCodeApi.VCS + "/branch" + loc(dir), DataEnvelope.serializer(ListSerializer(String.serializer()))).data
    suspend fun vcsInit(dir: String) = send("POST", OpenCodeApi.VCS + "/init" + loc(dir), "")

    /** Live engine events. Unknown event types are passed through untouched, never invented. */
    fun events(): Flow<EngineEvent> = callbackFlow {
        val call = http.newCall(request(OpenCodeApi.EVENTS).header("Accept", "text/event-stream").build())
        val parser = SseParser { e -> EngineEvent.parse(e.data)?.let { trySend(it) } }
        val reader = Thread {
            try {
                call.execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Event stream HTTP ${r.code}")
                    val src = r.body!!.charStream()
                    val buf = CharArray(8192)
                    while (isActive) {
                        val n = src.read(buf)
                        if (n < 0) break
                        parser.feed(String(buf, 0, n))
                    }
                }
                close()
            } catch (e: IOException) {
                close(e)
            }
        }.apply { name = "opencode-events"; isDaemon = true; start() }
        awaitClose { call.cancel(); reader.interrupt() }
    }.flowOn(Dispatchers.IO)

    /** For calls whose response body EngiLoop does not need. Errors still surface with the engine's message. */
    private suspend fun send(method: String, path: String, body: String?) = withContext(Dispatchers.IO) {
        val rb = body?.toRequestBody(jsonType)
        http.newCall(request(path).method(method, rb).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("$method $path failed: HTTP ${r.code} ${r.body?.string()?.take(300)}")
        }
    }

    private fun request(path: String) = Request.Builder().url(baseUrl + path).header("Authorization", auth)

    private suspend fun <T> get(path: String, out: KSerializer<T>): T = withContext(Dispatchers.IO) {
        http.newCall(request(path).get().build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GET $path failed: HTTP ${r.code}")
            json.decodeFromString(out, r.body!!.string())
        }
    }

    private suspend fun <I, T> post(path: String, body: I, inSer: KSerializer<I>, out: KSerializer<T>): T =
        withContext(Dispatchers.IO) {
            val req = request(path).post(json.encodeToString(inSer, body).toRequestBody(jsonType)).build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("POST $path failed: HTTP ${r.code} ${r.body?.string()?.take(300)}")
                json.decodeFromString(out, r.body!!.string())
            }
        }
}
