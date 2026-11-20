package ai.engiloop.app.engine

import ai.engiloop.core.engine.CreateSessionRequest
import ai.engiloop.core.engine.DataEnvelope
import ai.engiloop.core.engine.EngineEvent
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
