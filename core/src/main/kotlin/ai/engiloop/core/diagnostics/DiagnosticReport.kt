package ai.engiloop.core.diagnostics

import ai.engiloop.core.compat.CompatibilityReport
import ai.engiloop.core.compat.DeviceSnapshot

enum class CheckStatus { PASS, FAIL, SKIPPED }

data class CheckResult(val name: String, val status: CheckStatus, val detail: String, val durationMs: Long? = null)

/**
 * The phase 3 device test record (spec 25: "maintain a documented test report").
 * Every line comes from a check that actually ran on the device.
 */
data class DiagnosticReport(
    val appVersion: String,
    val generatedAtUtc: String,
    val device: DeviceSnapshot,
    val compatibility: CompatibilityReport,
    val checks: List<CheckResult>,
) {
    val passed get() = checks.count { it.status == CheckStatus.PASS }
    val failed get() = checks.count { it.status == CheckStatus.FAIL }

    fun toMarkdown(): String = buildString {
        val gb = 1024.0 * 1024 * 1024
        appendLine("# EngiLoop device test report")
        appendLine()
        appendLine("- App: $appVersion")
        appendLine("- Generated: $generatedAtUtc")
        appendLine("- Device: ${device.manufacturer} ${device.model}, Android API ${device.sdkInt}")
        appendLine("- ABIs: ${device.supportedAbis.joinToString()}")
        appendLine("- RAM: %.1f GB total, %.1f GB free at report time".format(device.totalRamBytes / gb, device.availableRamBytes / gb))
        appendLine("- Free storage: %.1f GB".format(device.freeStorageBytes / gb))
        appendLine("- Page size: ${device.pageSizeBytes / 1024} KB")
        appendLine("- Tier: ${compatibility.tier}, suggested mode: ${compatibility.recommendedMode ?: "none"}")
        appendLine()
        appendLine("| Check | Result | Time | Detail |")
        appendLine("|---|---|---|---|")
        checks.forEach { c ->
            val detail = c.detail.replace("|", "\\|").replace("\n", "<br>").take(400)
            appendLine("| ${c.name} | ${c.status} | ${c.durationMs?.let { "$it ms" } ?: ""} | $detail |")
        }
        appendLine()
        appendLine("$passed passed, $failed failed, ${checks.size - passed - failed} skipped.")
        if (compatibility.issues.isNotEmpty()) {
            appendLine()
            appendLine("Compatibility notes:")
            compatibility.issues.forEach { appendLine("- ${it.severity}: ${it.message}") }
        }
    }
}
