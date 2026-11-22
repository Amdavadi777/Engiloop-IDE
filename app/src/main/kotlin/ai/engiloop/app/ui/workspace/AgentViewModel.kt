package ai.engiloop.app.ui.workspace

import ai.engiloop.app.EngiLoopApplication
import ai.engiloop.core.chat.ChatItem
import ai.engiloop.core.chat.ChatReducer
import ai.engiloop.core.chat.ChatState
import ai.engiloop.core.chat.DefaultAgents
import ai.engiloop.core.engine.CreateSessionRequest
import ai.engiloop.core.engine.EngineLaunchSpec
import ai.engiloop.core.engine.LocationRef
import ai.engiloop.core.engine.SessionInfo
import ai.engiloop.core.models.ModelCatalog
import ai.engiloop.core.runtime.EngineState
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AgentUiState(
    val sessions: List<SessionInfo> = emptyList(),
    val activeSessionId: String? = null,
    val chat: ChatState = ChatState(),
    /** Modes the running engine actually offers (agent ids it reported). */
    val modes: List<Pair<String, String>> = emptyList(),
    val mode: String = "build",
    val error: String? = null,
    /** "provider/model" new sessions use; null means the engine's own default. */
    val model: String? = null,
)

/**
 * Drives real OpenCode sessions (spec 7, 8): prompts, streamed events, tool calls,
 * permission replies, cancel and undo. Every row comes from the engine's own events.
 */
class AgentViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = (app as EngiLoopApplication).container.engine
    val engineState: StateFlow<EngineState> = engine.state

    private val _ui = MutableStateFlow(AgentUiState())
    val ui: StateFlow<AgentUiState> = _ui.asStateFlow()
    private var events: Job? = null

    init {
        // Follow the model chosen in the model hub; switch the open session too.
        viewModelScope.launch {
            (app as EngiLoopApplication).container.preferences.defaultModel.collect { key ->
                val changed = _ui.value.model != key
                _ui.update { it.copy(model = key) }
                val ref = ModelCatalog.parseKey(key) ?: return@collect
                val id = _ui.value.activeSessionId ?: return@collect
                if (changed) attempt { engine.client?.switchModel(id, ref) }
            }
        }
        viewModelScope.launch {
            engine.state.collect { s -> if (s is EngineState.Running) onEngineReady() else { events?.cancel(); events = null } }
        }
    }

    fun startEngine() = engine.start()

    private fun onEngineReady() {
        val client = engine.client ?: return
        viewModelScope.launch {
            attempt {
                val sessions = client.sessions()
                val agents = runCatching { client.agents() }.getOrDefault(emptyList())
                val ids = agents.filter { !it.hidden && it.mode != "subagent" }.map { it.id }.toSet()
                val modes = if (ids.isNotEmpty()) DefaultAgents.modes.filter { it.first in ids }.ifEmpty { DefaultAgents.modes } else DefaultAgents.modes
                _ui.update { it.copy(sessions = sessions, modes = modes, mode = if (it.mode in ids) it.mode else modes.firstOrNull()?.first ?: "build") }
            }
        }
        events?.cancel()
        events = viewModelScope.launch {
            runCatching {
                client.events().collect { e ->
                    val active = _ui.value.activeSessionId ?: return@collect
                    // Permission prompts can come from a sub-agent's own session; never hide them.
                    val isPermission = e.type.startsWith("permission.")
                    if (!isPermission && e.sessionId != null && e.sessionId != active) return@collect
                    _ui.update { it.copy(chat = ChatReducer.reduce(it.chat, e)) }
                }
            }.onFailure { e -> _ui.update { it.copy(error = "Event stream closed: ${e.message}") } }
        }
    }

    fun send(text: String, guestDirectory: String = EngineLaunchSpec.GUEST_WORKSPACE) {
        val client = engine.client ?: return
        viewModelScope.launch {
            attempt {
                val id = _ui.value.activeSessionId ?: client.createSession(
                    CreateSessionRequest(agent = _ui.value.mode, model = ModelCatalog.parseKey(_ui.value.model), location = LocationRef(guestDirectory)),
                ).also { s -> _ui.update { it.copy(sessions = listOf(s) + it.sessions, activeSessionId = s.id) } }.id
                val inbox = client.prompt(id, text)
                val messageId = (inbox["data"] as? kotlinx.serialization.json.JsonObject)?.get("id")?.toString()?.trim('"')
                    ?: "local-${System.currentTimeMillis()}"
                _ui.update { it.copy(chat = it.chat.copy(items = it.chat.items + ChatItem.User(messageId, text))) }
            }
        }
    }

    fun selectSession(id: String) {
        val client = engine.client ?: return
        _ui.update { it.copy(activeSessionId = id, chat = ChatState()) }
        viewModelScope.launch {
            attempt {
                val history = ChatReducer.fromHistory(client.messages(id, (getApplication<Application>() as EngiLoopApplication).container.performance.value.chatHistoryMessages))
                _ui.update { if (it.activeSessionId == id) it.copy(chat = history.copy(running = it.chat.running)) else it }
            }
        }
    }

    fun newSession() = _ui.update { it.copy(activeSessionId = null, chat = ChatState(), error = null) }

    fun setModel(key: String?) {
        _ui.update { it.copy(model = key, error = null) }
        viewModelScope.launch {
            (getApplication<Application>() as EngiLoopApplication).container.preferences.setDefaultModel(key)
            val ref = ModelCatalog.parseKey(key)
            val id = _ui.value.activeSessionId
            if (id != null && ref != null) {
                attempt { engine.client?.switchModel(id, ref) }
            }
        }
    }

    fun setMode(mode: String) {
        _ui.update { it.copy(mode = mode) }
        val id = _ui.value.activeSessionId ?: return
        viewModelScope.launch { attempt { engine.client?.setAgent(id, mode) } }
    }

    fun cancel() = withSession { c, id -> c.interrupt(id) }

    fun replyPermission(requestId: String, decision: String) = withSession { c, id -> c.replyPermission(id, requestId, decision) }

    /** Stages an undo of the last turn: files and conversation go back to before the last prompt. */
    fun undoLastTurn() {
        val last = _ui.value.chat.items.filterIsInstance<ChatItem.User>().lastOrNull() ?: return
        withSession { c, id -> c.revertStage(id, last.id) }
    }

    fun confirmUndo() = withSession { c, id -> c.revertCommit(id); selectSession(id) }
    fun restoreUndo() = withSession { c, id -> c.revertClear(id) }
    fun clearError() = _ui.update { it.copy(error = null) }

    private fun withSession(block: suspend (ai.engiloop.app.engine.OpenCodeClient, String) -> Unit) {
        val c = engine.client ?: return
        val id = _ui.value.activeSessionId ?: return
        viewModelScope.launch { attempt { block(c, id) } }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        runCatching { block() }.onFailure { e -> _ui.update { it.copy(error = e.message ?: e.javaClass.simpleName) } }
    }
}
