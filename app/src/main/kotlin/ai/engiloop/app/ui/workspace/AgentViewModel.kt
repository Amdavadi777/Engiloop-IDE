package ai.engiloop.app.ui.workspace

import ai.engiloop.app.EngiLoopApplication
import ai.engiloop.core.engine.CreateSessionRequest
import ai.engiloop.core.engine.EngineLaunchSpec
import ai.engiloop.core.engine.LocationRef
import ai.engiloop.core.engine.SessionInfo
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

data class ActivityLine(val type: String, val detail: String?)

data class AgentUiState(
    val sessions: List<SessionInfo> = emptyList(),
    val activeSessionId: String? = null,
    /** Assistant text as streamed by `session.text.delta`. */
    val transcript: String = "",
    /** Real engine events, newest last. Nothing here is synthesised by the app. */
    val activity: List<ActivityLine> = emptyList(),
    val error: String? = null,
)

/**
 * Phase 0 agent wiring: creates a real OpenCode session, sends prompts and shows the
 * engine's own event stream. Rich message rendering arrives in phase 7.
 */
class AgentViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = (app as EngiLoopApplication).container.engine
    val engineState: StateFlow<EngineState> = engine.state

    private val _ui = MutableStateFlow(AgentUiState())
    val ui: StateFlow<AgentUiState> = _ui.asStateFlow()
    private var events: Job? = null

    init {
        viewModelScope.launch {
            engine.state.collect { s ->
                if (s is EngineState.Running) onEngineReady() else { events?.cancel(); events = null }
            }
        }
    }

    fun startEngine() = engine.start()

    private fun onEngineReady() {
        val client = engine.client ?: return
        viewModelScope.launch {
            runCatching { client.sessions() }
                .onSuccess { list -> _ui.update { it.copy(sessions = list, error = null) } }
                .onFailure { e -> _ui.update { it.copy(error = e.message) } }
        }
        events?.cancel()
        events = viewModelScope.launch {
            runCatching {
                client.events().collect { e ->
                    val active = _ui.value.activeSessionId
                    if (e.sessionId != null && e.sessionId != active) return@collect
                    _ui.update { st ->
                        st.copy(
                            transcript = if (e.type == "session.text.delta") st.transcript + (e.dataString("delta") ?: "") else st.transcript,
                            activity = if (e.type == "session.text.delta") st.activity
                            else (st.activity + ActivityLine(e.type, e.dataString("tool") ?: e.dataString("name"))).takeLast(200),
                        )
                    }
                }
            }.onFailure { e -> _ui.update { it.copy(error = "Event stream closed: ${e.message}") } }
        }
    }

    fun send(text: String, guestDirectory: String = EngineLaunchSpec.GUEST_WORKSPACE) {
        val client = engine.client ?: return
        viewModelScope.launch {
            runCatching {
                val id = _ui.value.activeSessionId ?: client.createSession(
                    CreateSessionRequest(location = LocationRef(guestDirectory)),
                ).also { s -> _ui.update { it.copy(sessions = listOf(s) + it.sessions, activeSessionId = s.id) } }.id
                _ui.update { it.copy(transcript = it.transcript + "\n\n> $text\n\n") }
                client.prompt(id, text)
            }.onFailure { e -> _ui.update { it.copy(error = e.message) } }
        }
    }

    /** The next prompt starts a fresh engine session. */
    fun newSession() = _ui.update { it.copy(activeSessionId = null, transcript = "", activity = emptyList()) }

    fun selectSession(id: String) = _ui.update { it.copy(activeSessionId = id, transcript = "", activity = emptyList()) }
}
