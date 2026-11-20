package ai.engiloop.core

import ai.engiloop.core.compat.CompatibilityEvaluator
import ai.engiloop.core.compat.DeviceSnapshot
import ai.engiloop.core.diagnostics.CheckResult
import ai.engiloop.core.diagnostics.CheckStatus
import ai.engiloop.core.diagnostics.DiagnosticReport
import kotlin.test.Test
import kotlin.test.assertTrue

class DiagnosticReportTest {
    @Test fun `markdown report lists every check and escapes table breakers`() {
        val gb = 1024L * 1024 * 1024
        val d = DeviceSnapshot("Samsung", "SM-X710", 34, listOf("arm64-v8a"), 7 * gb, 3 * gb, false, 40 * gb, 4096, false, false, true)
        val r = DiagnosticReport(
            "0.1.0", "2026-11-20T09:00:00Z", d, CompatibilityEvaluator.evaluate(d),
            listOf(
                CheckResult("Guest uname", CheckStatus.PASS, "Linux localhost 5.15 | aarch64", 840),
                CheckResult("Engine server", CheckStatus.SKIPPED, "Engine not started"),
                CheckResult("git", CheckStatus.FAIL, "not found\nexit 127"),
            ),
        )
        val md = r.toMarkdown()
        assertTrue("Samsung SM-X710" in md)
        assertTrue("5.15 \\| aarch64" in md)
        assertTrue("not found<br>exit 127" in md)
        assertTrue("1 passed, 1 failed, 1 skipped." in md)
    }
}
