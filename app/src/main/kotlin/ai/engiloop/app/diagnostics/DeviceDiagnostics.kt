package ai.engiloop.app.diagnostics

import ai.engiloop.app.AppContainer
import ai.engiloop.app.BuildConfig
import ai.engiloop.app.device.AndroidDeviceProbe
import ai.engiloop.core.compat.CompatibilityEvaluator
import ai.engiloop.core.diagnostics.CheckResult
import ai.engiloop.core.diagnostics.CheckStatus
import ai.engiloop.core.diagnostics.DiagnosticReport
import ai.engiloop.core.engine.EngineLaunchSpec
import ai.engiloop.core.engine.Provisioning
import ai.engiloop.core.runtime.EngineState
import android.content.Context
import java.io.File
import java.time.Instant

/**
 * Phase 3 device checks. Each step runs for real on the device and records its own
 * output, so the report can be trusted when deciding whether a device is supported.
 */
class DeviceDiagnostics(private val context: Context, private val c: AppContainer) {

    suspend fun run(onProgress: (CheckResult) -> Unit): DiagnosticReport {
        val checks = mutableListOf<CheckResult>()
        fun record(r: CheckResult) { checks += r; onProgress(r) }
        suspend fun guest(name: String, args: List<String>, firstLine: Boolean = false, timeoutMs: Long = 60_000) =
            record(guestCheck(name, args, firstLine, timeoutMs))

        val snapshot = AndroidDeviceProbe.snapshot(context, c.paths)
        val compat = CompatibilityEvaluator.evaluate(snapshot)

        record(
            if (snapshot.prootLauncherPresent) CheckResult("Runtime launcher", CheckStatus.PASS, c.paths.prootBinary.path)
            else CheckResult("Runtime launcher", CheckStatus.FAIL, "libproot.so missing from this APK"),
        )
        c.installer.manifest.components.forEach { comp ->
            record(
                if (c.installer.isInstalled(comp)) CheckResult("Installed: ${comp.id}", CheckStatus.PASS, "version ${comp.version}, hash verified")
                else CheckResult("Installed: ${comp.id}", CheckStatus.FAIL, "not installed"),
            )
        }
        val ready = snapshot.prootLauncherPresent && c.installer.manifest.components.all(c.installer::isInstalled)
        if (!ready) {
            record(CheckResult("Guest commands", CheckStatus.SKIPPED, "Install the runtime first"))
        } else {
            guest("Guest kernel (uname -a)", listOf("/usr/bin/uname", "-a"))
            guest("Guest C library", listOf("/usr/bin/ldd", "--version"), firstLine = true)
            val provisioned = File(c.paths.componentDir("rootfs"), Provisioning.MARKER).exists()
            if (provisioned) {
                guest("git", listOf("/usr/bin/git", "--version"))
                guest("ripgrep", listOf("/usr/bin/rg", "--version"), firstLine = true)
            } else {
                record(CheckResult("git / ripgrep", CheckStatus.SKIPPED, "First-run setup has not run yet (start the engine once)"))
            }
            guest("OpenCode binary starts", listOf("${EngineLaunchSpec.GUEST_ENGINE_DIR}/bin/opencode", "--version"), timeoutMs = 120_000)
        }
        when (val s = c.engine.state.value) {
            is EngineState.Running -> {
                val started = System.currentTimeMillis()
                val info = runCatching { c.engine.client!!.info() }
                record(
                    info.fold(
                        { CheckResult("Engine API (GET /api/info)", CheckStatus.PASS, "OpenCode ${it.version}, pid ${it.pid}", System.currentTimeMillis() - started) },
                        { CheckResult("Engine API (GET /api/info)", CheckStatus.FAIL, it.message ?: "error") },
                    ),
                )
            }
            is EngineState.Crashed -> record(CheckResult("Engine API", CheckStatus.FAIL, "Engine stopped: ${s.lastLog.takeLast(300)}"))
            else -> record(CheckResult("Engine API", CheckStatus.SKIPPED, "Start the engine from the Agent panel, then run again"))
        }

        val after = AndroidDeviceProbe.snapshot(context, c.paths)
        return DiagnosticReport(BuildConfig.VERSION_NAME, Instant.now().toString(), after, compat, checks)
    }

    private suspend fun guestCheck(name: String, args: List<String>, firstLine: Boolean, timeoutMs: Long): CheckResult {
        val r = c.engine.runGuest(args, timeoutMs)
        val out = if (firstLine) r.output.lineSequence().firstOrNull().orEmpty() else r.output
        return when (r.exitCode) {
            0 -> CheckResult(name, CheckStatus.PASS, out, r.durationMs)
            null -> CheckResult(name, CheckStatus.FAIL, "Timed out or failed to start. $out", r.durationMs)
            else -> CheckResult(name, CheckStatus.FAIL, "exit ${r.exitCode}: $out", r.durationMs)
        }
    }
}
