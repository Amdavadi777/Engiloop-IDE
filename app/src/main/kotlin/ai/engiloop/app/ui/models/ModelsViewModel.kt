package ai.engiloop.app.ui.models

import ai.engiloop.app.container
import ai.engiloop.core.models.AuthAttempt
import ai.engiloop.core.models.AuthMethod
import ai.engiloop.core.models.IntegrationParser
import ai.engiloop.core.models.IntegrationSummary
import ai.engiloop.core.models.KeyConnectRequest
import ai.engiloop.core.models.MethodConnectRequest
import ai.engiloop.core.models.ModelFilter
import ai.engiloop.core.models.ModelInfo
import ai.engiloop.core.models.ProviderInfo
import ai.engiloop.core.runtime.EngineState
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HubState(
    val loading: Boolean = false,
    val providers: List<ProviderInfo> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val integrations: List<IntegrationSummary> = emptyList(),
    val filter: ModelFilter = ModelFilter(),
    val error: String? = null,
    val notice: String? = null,
)

/** A sign-in that is waiting on the browser or a pasted code. */
data class PendingAuth(val integrationId: String, val name: String, val attempt: AuthAttempt, val status: String = "pending")

/**
 * Model hub (spec 12): everything shown comes from the running engine's provider, model
 * and integration APIs. Keys and tokens are sent to the engine, which stores them in its
 * own credential store inside the app sandbox; EngiLoop never keeps or logs them.
 */
class ModelsViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = app.container.engine
    private val prefs = app.container.preferences

    private val _state = MutableStateFlow(HubState())
    val state: StateFlow<HubState> = _state.asStateFlow()
    private val _pending = MutableStateFlow<PendingAuth?>(null)
    val pending: StateFlow<PendingAuth?> = _pending.asStateFlow()
    val defaultModel: StateFlow<String?> = prefs.defaultModel.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val engineState: StateFlow<EngineState> = engine.state
    private var poll: Job? = null

    fun startEngine() = engine.start()

    init {
        // Reload when the engine starts, and whenever it announces a catalogue change
        // (new credential, plugin models). collectLatest drops the old stream on restart.
        viewModelScope.launch {
            engine.state.collectLatest { s ->
                if (s !is EngineState.Running) return@collectLatest
                refresh()
                runCatching {
                    engine.client?.events()?.collect { e ->
                        if (e.type in REFRESH_EVENTS) refresh()
                    }
                }
            }
        }
    }

    fun refresh() {
        val c = engine.client ?: return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val providers = c.providers()
                val models = c.models()
                val integrations = IntegrationParser.parse(c.integrations()).filter { !it.fromMcp }
                _state.update { it.copy(loading = false, providers = providers, models = models, integrations = integrations) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Could not load providers: ${e.message}") }
            }
        }
    }

    fun setFilter(f: ModelFilter) = _state.update { it.copy(filter = f) }
    fun dismiss() = _state.update { it.copy(error = null, notice = null) }

    fun setDefault(model: ModelInfo?) = viewModelScope.launch { prefs.setDefaultModel(model?.key) }

    fun setDefaultKey(key: String?) = viewModelScope.launch {
        prefs.setDefaultModel(key)
        notice("Active model set to ${key ?: "engine default"}.")
    }

    fun selectDefaultModelForProvider(providerId: String, models: List<ModelInfo>): String? {
        val matches = models.filter { it.providerID.equals(providerId, ignoreCase = true) && it.enabled }
        val preferred = matches.firstOrNull { m ->
            listOf("flash", "4o", "sonnet", "chat", "llama").any { m.id.lowercase().contains(it) }
        } ?: matches.firstOrNull()
        if (preferred != null) return preferred.key
        return when (providerId.lowercase()) {
            "google", "gemini" -> "google/gemini-2.5-flash"
            "openai" -> "openai/gpt-4o"
            "anthropic" -> "anthropic/claude-3-7-sonnet"
            "groq" -> "groq/llama-3.3-70b-versatile"
            "deepseek" -> "deepseek/deepseek-chat"
            "openrouter" -> "openrouter/auto"
            "ollama" -> "ollama/llama3.2"
            else -> null
        }
    }

    fun connectKey(i: IntegrationSummary, method: AuthMethod.Key, key: String, values: Map<String, String>, label: String) = act { client ->
        client.connectKey(i.id, KeyConnectRequest(key.trim(), IntegrationParser.answer(method.fields, values), label.ifBlank { null }))
        val models = runCatching { client.models() }.getOrDefault(emptyList())
        val targetModel = selectDefaultModelForProvider(i.id, models)
        if (targetModel != null) {
            prefs.setDefaultModel(targetModel)
            notice("${i.name} connected! Active model set to $targetModel.")
        } else {
            notice("${i.name} connected successfully.")
        }
    }

    fun connectExternal(i: IntegrationSummary, method: AuthMethod.External, values: Map<String, String>, label: String) = act { client ->
        client.connectExternal(i.id, MethodConnectRequest(method.id, IntegrationParser.answer(method.fields, values), label.ifBlank { null }))
        val models = runCatching { client.models() }.getOrDefault(emptyList())
        val targetModel = selectDefaultModelForProvider(i.id, models)
        if (targetModel != null) {
            prefs.setDefaultModel(targetModel)
            notice("${i.name} connected! Active model set to $targetModel.")
        } else {
            notice("${i.name} connected successfully.")
        }
    }

    /** Starts OAuth; the UI opens [AuthAttempt.url] in the browser. The engine's callback runs on this device. */
    fun startOAuth(i: IntegrationSummary, method: AuthMethod.OAuth, values: Map<String, String>, label: String, onUrl: (String) -> Unit) = act { c ->
        val attempt = c.startOAuth(i.id, MethodConnectRequest(method.id, IntegrationParser.answer(method.fields, values), label.ifBlank { null }))
        _pending.value = PendingAuth(i.id, i.name, attempt)
        onUrl(attempt.url)
        watch(i.id, attempt.attemptID, command = false)
    }

    fun startCommand(i: IntegrationSummary, method: AuthMethod.Command, label: String) = act { c ->
        val attempt = c.startCommand(i.id, MethodConnectRequest(method.id, null, label.ifBlank { null }))
        _pending.value = PendingAuth(i.id, i.name, attempt)
        watch(i.id, attempt.attemptID, command = true)
    }

    fun submitCode(code: String) {
        val p = _pending.value ?: return
        act { it.completeOAuth(p.integrationId, p.attempt.attemptID, code.trim().ifBlank { null }) }
    }

    fun cancelPending() {
        val p = _pending.value ?: return
        poll?.cancel()
        _pending.value = null
        if (p.attempt.url.isNotEmpty()) act { it.cancelOAuth(p.integrationId, p.attempt.attemptID) }
    }

    fun disconnect(credentialId: String, name: String) = act {
        it.removeCredential(credentialId)
        notice("Removed the $name sign-in.")
    }

    private fun watch(integrationId: String, attemptId: String, command: Boolean) {
        poll?.cancel()
        poll = viewModelScope.launch {
            while (true) {
                delay(2_000)
                val c = engine.client ?: break
                val s = runCatching {
                    if (command) c.commandStatus(integrationId, attemptId) else c.oauthStatus(integrationId, attemptId)
                }.getOrNull() ?: continue
                when (s.status) {
                    "pending" -> _pending.update { it?.copy(status = s.message ?: "pending") }
                    "complete" -> {
                        _pending.value = null
                        val targetModel = selectDefaultModelForProvider(integrationId, emptyList())
                        if (targetModel != null) prefs.setDefaultModel(targetModel)
                        notice("Signed in! Active model set to ${targetModel ?: integrationId}.")
                        refresh()
                        break
                    }
                    "failed" -> { _pending.value = null; _state.update { it.copy(error = "Sign-in failed: ${s.message}") }; break }
                    "expired" -> { _pending.value = null; _state.update { it.copy(error = "The sign-in link expired. Try again.") }; break }
                }
            }
        }
    }

    private fun notice(text: String) = _state.update { it.copy(notice = text) }

    private fun act(block: suspend (ai.engiloop.app.engine.OpenCodeClient) -> Unit) {
        val c = engine.client
        if (c == null) { _state.update { it.copy(error = "Start the engine first.") }; return }
        viewModelScope.launch {
            try { block(c); refresh() } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private companion object {
        val REFRESH_EVENTS = setOf("integration.updated", "provider.updated", "model.updated")
    }
}
