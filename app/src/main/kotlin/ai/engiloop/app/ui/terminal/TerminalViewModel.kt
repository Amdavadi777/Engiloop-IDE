package ai.engiloop.app.ui.terminal

import ai.engiloop.app.container
import ai.engiloop.app.engine.OpenCodeClient
import ai.engiloop.core.runtime.EngineState
import ai.engiloop.core.terminal.PtyCreateRequest
import ai.engiloop.core.terminal.PtyProtocol
import ai.engiloop.core.terminal.PtyUpdateRequest
import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

enum class TermStatus { CONNECTING, CONNECTED, RECONNECTING, EXITED }

/**
 * One engine PTY and its WebSocket. Output is kept (up to [KEEP] chars) so the terminal
 * view can be rebuilt after a rotation or pane switch without losing what was on screen.
 */
class TerminalSession(
    val id: String,
    val title: String,
    private val dir: String,
    private val client: OpenCodeClient,
    private val scope: CoroutineScope,
    private val keep: Int = KEEP,
) {
    private val main = Handler(Looper.getMainLooper())
    private val kept = StringBuilder()
    private val queued = StringBuilder()
    private var flushPosted = false
    private var socket: WebSocket? = null
    private var closedByUs = false

    private val _status = MutableStateFlow(TermStatus.CONNECTING)
    val status: StateFlow<TermStatus> = _status.asStateFlow()

    /** The attached view's writer; called on the main thread. */
    var sink: ((String) -> Unit)? = null
        set(value) { field = value; if (value != null) value(synchronized(kept) { kept.toString() }) }
    /** Clears the attached view (before a full replay on reconnect). */
    var onReset: (() -> Unit)? = null

    fun connect() {
        _status.value = if (_status.value == TermStatus.CONNECTING) TermStatus.CONNECTING else TermStatus.RECONNECTING
        // A reconnect replays the whole buffer, so start the screen and the copy afresh.
        synchronized(kept) { kept.clear() }
        main.post { onReset?.invoke() }
        socket = client.connectPty(dir, id, cursor = null, listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { _status.value = TermStatus.CONNECTED }
            override fun onMessage(webSocket: WebSocket, text: String) = output(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val b = bytes.toByteArray()
                if (PtyProtocol.cursorOf(b) == null) PtyProtocol.textOf(b)?.let(::output)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); ended(code) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { ended(if (response?.code == 404) 4404 else 1006) }
        })
    }

    private fun ended(code: Int) {
        if (closedByUs) return
        // 1000 or 4404: the shell exited. 1012: the engine reloaded the location. Anything else: retry.
        if (code == 1000 || code == 4404) { _status.value = TermStatus.EXITED; output("\r\n[process exited]\r\n"); return }
        _status.value = TermStatus.RECONNECTING
        scope.launch { delay(1_000); if (!closedByUs) connect() }
    }

    private fun output(text: String) {
        synchronized(kept) {
            kept.append(text)
            if (kept.length > keep) kept.delete(0, kept.length - keep)
        }
        synchronized(queued) {
            queued.append(text)
            if (flushPosted) return
            flushPosted = true
        }
        // Coalesce bursts (e.g. `ls -R`) into one bridge call per frame.
        main.postDelayed({
            val chunk = synchronized(queued) { flushPosted = false; queued.toString().also { queued.clear() } }
            sink?.invoke(chunk)
        }, 16)
    }

    fun send(text: String) { socket?.send(text) }

    fun resize(cols: Int, rows: Int) {
        scope.launch { runCatching { client.resizePty(dir, id, PtyUpdateRequest(size = PtyProtocol.size(cols, rows))) } }
    }

    fun close() {
        closedByUs = true
        socket?.close(1000, null)
        scope.launch { runCatching { client.removePty(dir, id) } }
    }

    companion object { const val KEEP = 512 * 1024 }
}

data class TerminalsState(val sessions: List<TerminalSession> = emptyList(), val active: Int = 0, val error: String? = null)

/** Terminal tabs (spec 15). Shared by the phone pane and the tablet bottom panel. */
class TerminalViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = app.container.engine
    val engineState: StateFlow<EngineState> = engine.state
    private val _state = MutableStateFlow(TerminalsState())
    val state: StateFlow<TerminalsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            engine.state.collect { s -> if (s !is EngineState.Running) dropAll() }
        }
    }

    fun open(guestDirectory: String, title: String) {
        val client = engine.client ?: run { _state.update { it.copy(error = "Start the engine to open a terminal.") }; return }
        try {
            ai.engiloop.app.billing.PlanGate.terminals(_state.value.sessions.size, getApplication<Application>().container.account.tier.value)
        } catch (e: ai.engiloop.app.billing.UpgradeRequired) { _state.update { it.copy(error = e.message) }; return }
        val perfMax = getApplication<Application>().container.performance.value.maxTerminals
        if (_state.value.sessions.size >= perfMax) {
            _state.update { it.copy(error = "Performance mode allows $perfMax open terminal(s) on this device. Close one, or change the mode in Settings.") }
            return
        }
        viewModelScope.launch {
            try {
                val pty = client.createPty(guestDirectory, PtyCreateRequest(cwd = guestDirectory, title = title, env = mapOf("TERM" to "xterm-256color")))
                val keep = getApplication<Application>().container.performance.value.terminalKeepChars
                val session = TerminalSession(pty.id, title, guestDirectory, client, viewModelScope, keep).also { it.connect() }
                _state.update { it.copy(sessions = it.sessions + session, active = it.sessions.size, error = null) }
            } catch (e: Exception) {
                _state.update { it.copy(error = "Could not open a terminal: ${e.message}") }
            }
        }
    }

    fun select(index: Int) = _state.update { it.copy(active = index.coerceIn(0, (it.sessions.size - 1).coerceAtLeast(0))) }

    fun close(session: TerminalSession) {
        session.close()
        _state.update { s ->
            val list = s.sessions - session
            s.copy(sessions = list, active = s.active.coerceAtMost((list.size - 1).coerceAtLeast(0)))
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun dropAll() {
        _state.value.sessions.forEach { it.close() }
        _state.update { it.copy(sessions = emptyList(), active = 0) }
    }

    override fun onCleared() { _state.value.sessions.forEach { it.close() } }
}
