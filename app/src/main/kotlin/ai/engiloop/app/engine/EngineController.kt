package ai.engiloop.app.engine

import ai.engiloop.app.data.AppPreferences
import ai.engiloop.core.editor.TextFiles
import ai.engiloop.core.extensions.OpenCodeConfig
import ai.engiloop.core.security.Redactor
import ai.engiloop.core.security.SafeMode
import kotlinx.coroutines.flow.first
import ai.engiloop.app.runtime.RuntimePaths
import ai.engiloop.core.chat.DefaultAgents
import ai.engiloop.core.engine.EngineLaunchSpec
import ai.engiloop.core.engine.Provisioning
import ai.engiloop.core.runtime.EngineState
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import java.io.File
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.ArrayDeque

/**
 * Starts the official OpenCode server inside the proot userland and reports only what
 * actually happened: [EngineState.Running] requires a successful GET /api/info.
 */
class EngineController(
    private val context: Context,
    private val paths: RuntimePaths,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<EngineState>(EngineState.NotInstalled)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private var process: Process? = null
    private var password: String? = null
    private val log = ArrayDeque<String>()

    var client: OpenCodeClient? = null
        private set

    fun start() {
        if (process?.isAlive == true) return
        if (!paths.prootBinary.canExecute() || !paths.prootLoader.exists()) {
            _state.value = EngineState.Unsupported(
                "This build does not include the runtime launcher (libproot.so). See docs/RUNTIME.md.",
            )
            return
        }
        val rootfs = paths.componentDir("rootfs")
        val engine = paths.componentDir("opencode")
        if (!rootfs.isDirectory || !engine.isDirectory) {
            _state.value = EngineState.NotInstalled
            return
        }

        _state.value = EngineState.Starting
        scope.launch(Dispatchers.IO) {
            try {
                paths.ensureDirs()
                val secret = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
                val spec = spec(port = ServerSocket(0).use { it.localPort }, password = secret)
                if (!File(rootfs, Provisioning.MARKER).exists() && !provision(spec)) return@launch
                installAgentModes()
                applySafeMode()
                _state.value = EngineState.Starting
                val started = runCatching { processFor(spec, spec.command()) }.getOrElse {
                    fail(null, "Could not start the runtime launcher: ${it.message}")
                    return@launch
                }
                process = started
                password = secret
                launch { pumpLog(started) }
                waitUntilHealthy(spec, secret, started)
            } catch (t: Throwable) {
                fail(null, "Engine startup error: ${t.message ?: t::class.java.simpleName}\n${t.stackTraceToString()}")
            }
        }
    }

    private fun spec(port: Int, password: String) = EngineLaunchSpec(
        nativeLibraryDir = paths.nativeLibraryDir.path,
        rootfsDir = paths.componentDir("rootfs").path,
        engineDir = paths.componentDir("opencode").path,
        projectsDir = paths.projects.path,
        homeDir = paths.home.path,
        prootTmpDir = paths.prootTmp.path,
        port = port,
        password = password,
    )

    /** Writes EngiLoop's Ask/Debug/Review agent files; only these names are touched. */
    /** Writes or removes EngiLoop's safe-mode permission rules in the engine's global config. */
    private suspend fun applySafeMode() {
        val on = AppPreferences(context).askBeforeCommands.first()
        val file = File(paths.home, OpenCodeConfig.FILE)
        try {
            val config = OpenCodeConfig.parse(file.takeIf { it.isFile }?.readText())
            val next = SafeMode.apply(config, on)
            if (next != config) { file.parentFile?.mkdirs(); TextFiles.write(file, OpenCodeConfig.render(next)) }
        } catch (e: Exception) {
            synchronized(log) { log.addLast("[engiloop] Could not apply safe mode: ${e.message}") }
        }
    }

    private fun installAgentModes() {
        val dir = File(paths.home, DefaultAgents.DIR).apply { mkdirs() }
        DefaultAgents.files.forEach { (name, text) -> File(dir, name).writeText(text + "\n") }
    }

    data class GuestResult(val exitCode: Int?, val output: String, val durationMs: Long)

    /**
     * Runs one command inside the userland and returns its real output. Used by the
     * device diagnostics; exitCode is null when it timed out or could not start.
     */
    suspend fun runGuest(args: List<String>, timeoutMs: Long = 60_000): GuestResult = withContext(Dispatchers.IO) {
        paths.ensureDirs()
        val s = spec(port = 0, password = "")
        val started = System.currentTimeMillis()
        val p = runCatching { processFor(s, s.guest(args)) }.getOrElse {
            return@withContext GuestResult(null, "Could not start: ${it.message}", 0)
        }
        val out = StringBuilder()
        val reader = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { if (out.length < 8000) out.appendLine(it) } } }
            .apply { isDaemon = true; start() }
        val finished = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (!finished) p.destroyForcibly()
        reader.join(1000)
        GuestResult(if (finished) p.exitValue() else null, out.toString().trim(), System.currentTimeMillis() - started)
    }

    private fun processFor(spec: EngineLaunchSpec, cmd: List<String>): Process {
        val wrappedCmd = listOf(
            "/system/bin/sh",
            "-c",
            "export LD_LIBRARY_PATH=\"\$1\"; shift; exec \"\$@\"",
            "sh",
            spec.nativeLibraryDir,
        ) + cmd
        return ProcessBuilder(wrappedCmd).redirectErrorStream(true).apply {
            environment().apply {
                spec.environmentToRemove().forEach { remove(it) }
                putAll(spec.environment(nameservers()))
            }
        }.start()
    }

    /** Android's current DNS servers, so the guest resolves names the same way the device does. */
    private fun nameservers(): List<String> = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork ?: return Provisioning.FALLBACK_NAMESERVERS
        val servers = cm.getLinkProperties(network)?.dnsServers.orEmpty()
            .mapNotNull { it.hostAddress?.substringBefore('%') }
        servers.ifEmpty { Provisioning.FALLBACK_NAMESERVERS }
    }.getOrDefault(Provisioning.FALLBACK_NAMESERVERS)

    /** Runs the one-time userland setup and streams its real output into the state. */
    private fun provision(spec: EngineLaunchSpec): Boolean {
        _state.value = EngineState.Provisioning("Preparing Ubuntu…")
        val p = runCatching { processFor(spec, spec.provisionCommand()) }.getOrElse {
            fail(null, "Could not start the runtime launcher: ${it.message}")
            return false
        }
        runCatching {
            p.inputStream.bufferedReader().forEachLine { line ->
                synchronized(log) { log.addLast(line); while (log.size > LOG_LINES) log.removeFirst() }
                if (line.isNotBlank()) _state.value = EngineState.Provisioning(line.take(160))
            }
        }
        val exit = runCatching { p.waitFor() }.getOrDefault(1)
        if (exit != 0) { fail(exit, "Setting up the Linux userland failed. Check the network and retry."); return false }
        return true
    }

    /** The engine's recent console output, secrets already masked. */
    fun recentLog(): List<String> = synchronized(log) { log.toList() }

    fun stop() {
        process?.destroy()
        process = null
        client = null
        password = null
        _state.value = EngineState.NotInstalled
        runCatching { context.stopService(Intent(context, EngineService::class.java)) }
    }

    private suspend fun waitUntilHealthy(spec: EngineLaunchSpec, secret: String, p: Process) {
        val candidate = OpenCodeClient(spec.baseUrl, secret)
        val deadline = System.currentTimeMillis() + STARTUP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) { fail(p.exitValue(), "The engine exited during startup."); return }
            val info = runCatching { candidate.info() }.getOrNull()
            if (info != null) {
                client = candidate
                _state.value = EngineState.Running(spec.baseUrl, info.version)
                runCatching { context.startService(Intent(context, EngineService::class.java)) }
                val exit = p.waitFor()
                if (process === p) fail(exit, "The engine stopped.")
                return
            }
            delay(500)
        }
        p.destroy()
        fail(null, "The engine did not answer within ${STARTUP_TIMEOUT_MS / 1000} seconds.")
    }

    private fun fail(exit: Int?, message: String) {
        client = null
        val tail = synchronized(log) { log.joinToString("\n") }
        _state.value = EngineState.Crashed(exit, "$message\n$tail".trim())
        runCatching { context.stopService(Intent(context, EngineService::class.java)) }
    }

    private fun pumpLog(p: Process) {
        p.inputStream.bufferedReader().forEachLine { line ->
            val masked = password?.let { line.replace(it, "••••") } ?: line // never keep the secret in logs
            val safe = Redactor.redact(masked)
            synchronized(log) {
                log.addLast(safe)
                while (log.size > LOG_LINES) log.removeFirst()
            }
        }
    }

    companion object {
        private const val STARTUP_TIMEOUT_MS = 90_000L
        private const val LOG_LINES = 200
    }
}
