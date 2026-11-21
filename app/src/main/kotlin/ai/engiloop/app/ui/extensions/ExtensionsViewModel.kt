package ai.engiloop.app.ui.extensions

import ai.engiloop.app.container
import ai.engiloop.core.editor.TextFiles
import ai.engiloop.core.extensions.ConfigFileException
import ai.engiloop.core.extensions.McpServerSpec
import ai.engiloop.core.extensions.McpStatus
import ai.engiloop.core.extensions.OpenCodeConfig
import ai.engiloop.core.extensions.PluginInfo
import ai.engiloop.core.models.AuthMethod
import ai.engiloop.core.models.IntegrationParser
import ai.engiloop.core.models.MethodConnectRequest
import ai.engiloop.core.runtime.EngineState
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File

/** A language runtime local MCP servers commonly need (npx, uvx/pipx). */
enum class GuestRuntime(val label: String, val probe: String, val packages: String) {
    NODE("Node.js and npm (for npx servers)", "usr/bin/node", "nodejs npm"),
    PYTHON("Python 3 and pipx (for Python servers)", "usr/bin/python3", "python3 python3-pip python3-venv pipx"),
}

data class ExtensionsState(
    val servers: List<McpServerSpec> = emptyList(),
    val status: Map<String, McpStatus> = emptyMap(),
    val configuredPlugins: List<String> = emptyList(),
    val plugins: List<PluginInfo> = emptyList(),
    val runtimes: Map<GuestRuntime, Boolean> = emptyMap(),
    val busy: String? = null,
    val message: String? = null,
    val error: String? = null,
    /** Plugin changes are loaded by the engine at start. */
    val restartNeeded: Boolean = false,
)

/**
 * MCP servers and plugins (spec 13). Definitions are written to the engine's own global
 * config file so they survive restarts, and applied to the running engine at once through
 * its MCP API. Local servers run inside EngiLoop's Ubuntu userland, not on Android.
 */
class ExtensionsViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    private val engine = c.engine
    private val configFile = File(c.paths.home, OpenCodeConfig.FILE)
    private val rootfs = c.paths.componentDir("rootfs")

    private val _state = MutableStateFlow(ExtensionsState())
    val state: StateFlow<ExtensionsState> = _state.asStateFlow()
    val engineState: StateFlow<EngineState> = engine.state

    init {
        viewModelScope.launch {
            engine.state.collectLatest { s ->
                refresh()
                if (s !is EngineState.Running) return@collectLatest
                runCatching {
                    engine.client?.events()?.collect { e -> if (e.type.startsWith("mcp.") || e.type == "plugin.updated") refreshLive() }
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                val config = withContext(Dispatchers.IO) { readConfig() }
                val runtimes = withContext(Dispatchers.IO) { GuestRuntime.entries.associateWith { File(rootfs, it.probe).exists() } }
                _state.update { it.copy(servers = OpenCodeConfig.servers(config), configuredPlugins = OpenCodeConfig.plugins(config), runtimes = runtimes) }
            } catch (e: ConfigFileException) {
                _state.update { it.copy(error = e.message) }
            }
            refreshLive()
        }
    }

    private suspend fun refreshLive() {
        val client = engine.client ?: return
        runCatching {
            val status = client.mcpServers().associateBy { it.name }
            val plugins = client.plugins()
            _state.update { it.copy(status = status, plugins = plugins) }
        }.onFailure { e -> _state.update { it.copy(error = "Could not read MCP status: ${e.message}") } }
    }

    fun dismiss() = _state.update { it.copy(message = null, error = null) }

    fun saveServer(spec: McpServerSpec, previousName: String?) = work("Saving ${spec.name}") {
        require(OpenCodeConfig.validName(spec.name)) { "Use letters, digits, - or _ for the name." }
        if (spec.remote) require(spec.url.startsWith("https://") || spec.url.startsWith("http://127.0.0.1") || spec.url.startsWith("http://localhost")) {
            "Remote servers need an https:// URL (plain http is only allowed for this device)."
        } else require(spec.command.isNotEmpty()) { "Enter the command that starts the server." }
        var config = readConfig()
        if (previousName == null) ai.engiloop.app.billing.PlanGate.mcpServers(OpenCodeConfig.servers(config).size, c.account.tier.value)
        if (previousName != null && previousName != spec.name) config = OpenCodeConfig.withoutServer(config, previousName)
        config = OpenCodeConfig.withServer(config, spec)
        writeConfig(config)
        engine.client?.let { client ->
            if (previousName != null && previousName != spec.name) runCatching { client.mcpRemove(previousName) }
            val entry = ((config["mcp"] as JsonObject)["servers"] as JsonObject)[spec.name] as JsonObject
            client.mcpAdd(spec.name, entry)
        }
        "Saved ${spec.name}."
    }

    fun removeServer(name: String) = work("Removing $name") {
        writeConfig(OpenCodeConfig.withoutServer(readConfig(), name))
        engine.client?.let { runCatching { it.mcpRemove(name) } }
        "Removed $name."
    }

    fun setConnected(name: String, connect: Boolean) = work(if (connect) "Connecting $name" else "Stopping $name") {
        val client = engine.client ?: error("Start the engine first.")
        if (connect) client.mcpConnect(name) else client.mcpDisconnect(name)
        null
    }

    /** Remote servers that need OAuth are registered by the engine as integrations; sign in through that. */
    fun signIn(server: McpStatus, openUrl: (String) -> Unit) = work("Signing in to ${server.name}") {
        val client = engine.client ?: error("Start the engine first.")
        val integrationId = server.integrationID ?: error("The engine did not report how to sign in to ${server.name}.")
        val integration = IntegrationParser.parse(client.integrations()).firstOrNull { it.id == integrationId }
            ?: error("The engine has no sign-in for ${server.name}.")
        val oauth = integration.methods.filterIsInstance<AuthMethod.OAuth>().firstOrNull()
            ?: error("${server.name} does not offer browser sign-in.")
        val attempt = client.startOAuth(integrationId, MethodConnectRequest(oauth.id))
        withContext(Dispatchers.Main) { openUrl(attempt.url) }
        repeat(150) { // up to five minutes
            delay(2_000)
            val s = runCatching { client.oauthStatus(integrationId, attempt.attemptID) }.getOrNull() ?: return@repeat
            when (s.status) {
                "complete" -> { runCatching { client.mcpConnect(server.name) }; return@work "Signed in to ${server.name}." }
                "failed" -> error("Sign-in failed: ${s.message}")
                "expired" -> error("The sign-in link expired.")
            }
        }
        error("Timed out waiting for sign-in.")
    }

    fun addPlugin(spec: String) = work("Adding $spec") {
        require(OpenCodeConfig.validPackage(spec.trim())) { "Enter an npm package name, optionally with @version." }
        ai.engiloop.app.billing.PlanGate.plugins(c.account.tier.value)
        writeConfig(OpenCodeConfig.withPlugin(readConfig(), spec.trim()))
        _state.update { it.copy(restartNeeded = true) }
        "Added $spec. Restart the engine to load it."
    }

    fun removePlugin(spec: String) = work("Removing $spec") {
        writeConfig(OpenCodeConfig.withoutPlugin(readConfig(), spec))
        _state.update { it.copy(restartNeeded = true) }
        "Removed $spec. Restart the engine to unload it."
    }

    fun checkUpdates() = work("Checking for plugin updates") {
        val client = engine.client ?: error("Start the engine first.")
        val list = client.checkPlugins()
        _state.update { it.copy(plugins = list) }
        val outdated = list.count { it.source.outdated == true }
        if (outdated == 0) "All plugins are up to date." else "$outdated plugin update(s) available."
    }

    fun updatePlugins() = work("Updating plugins") {
        val client = engine.client ?: error("Start the engine first.")
        val targets = _state.value.plugins.filter { it.source.outdated == true }.mapNotNull { it.source.target }
        if (targets.isEmpty()) return@work "Nothing to update."
        client.updatePlugins(targets)
        "Updated ${targets.size} plugin(s)."
    }

    fun restartEngine() {
        _state.update { it.copy(restartNeeded = false) }
        engine.stop()
        engine.start()
    }

    fun installRuntime(r: GuestRuntime) = work("Installing ${r.label}. This can take several minutes") {
        val script = "set -e; export DEBIAN_FRONTEND=noninteractive; apt-get update; apt-get install -y --no-install-recommends ${r.packages}; apt-get clean"
        val result = engine.runGuest(listOf("/bin/sh", "-c", script), timeoutMs = 20 * 60_000)
        if (result.exitCode != 0) error("Install failed (exit ${result.exitCode}): ${result.output.takeLast(600)}")
        "Installed ${r.label}."
    }

    private fun readConfig(): JsonObject = OpenCodeConfig.parse(configFile.takeIf { it.isFile }?.readText())

    private fun writeConfig(config: JsonObject) {
        configFile.parentFile?.mkdirs()
        TextFiles.write(configFile, OpenCodeConfig.render(config))
    }

    /** Runs [block] off the main thread; its return value (if any) is shown as a notice. */
    private fun work(label: String, block: suspend () -> String?) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label, error = null, message = null) }
        viewModelScope.launch {
            try {
                val msg = withContext(Dispatchers.IO) { block() }
                _state.update { it.copy(busy = null, message = msg) }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, error = e.message ?: e.javaClass.simpleName) }
            }
            refresh()
        }
    }
}
