package ai.engiloop.core

import ai.engiloop.core.compat.PerformanceMode
import ai.engiloop.core.extensions.OpenCodeConfig
import ai.engiloop.core.security.PerformanceProfile
import ai.engiloop.core.security.Redactor
import ai.engiloop.core.security.SafeMode
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HardeningTest {
    @Test fun `redacts common secrets`() {
        val cases = mapOf(
            "key sk-ant-api03-AbCdEfGhIjKlMnOpQrStUv end" to "key •••• end",
            "OPENAI_API_KEY=sk-proj-abcdefghijklmnopqrstuvwx" to "OPENAI_API_KEY=••••",
            "Authorization: Bearer abc.def.ghi" to "Authorization: Bearer ••••",
            "\"x-api-key\": \"zzzzzzzzzz\"" to "\"x-api-key\": \"••••\"",
            "clone https://user:ghp_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa@github.com/a/b" to "clone https://user:••••@github.com/a/b",
            "token ghp_012345678901234567890123456789012345" to "token ••••",
            "google AIzaSyA-1234567890abcdefghijklmnopqrstu" to "google ••••",
            "aws AKIAABCDEFGHIJKLMNOP" to "aws ••••",
            "DB_PASSWORD: hunter22" to "DB_PASSWORD: ••••",
        )
        cases.forEach { (input, expected) -> assertEquals(expected, Redactor.redact(input), input) }
        val plain = "Compiling 12 files in 3.2s (sk is short)"
        assertEquals(plain, Redactor.redact(plain))
    }

    @Test fun `safe mode adds and removes only its own rules`() {
        val user = OpenCodeConfig.parse("""{"model":"x","permissions":[{"action":"webfetch","resource":"*","effect":"deny"}]}""")
        val on = SafeMode.apply(user, true)
        assertTrue(SafeMode.isEnabled(on))
        assertEquals(1 + SafeMode.rules.size, (on["permissions"] as JsonArray).size)
        assertEquals(on, SafeMode.apply(on, true), "idempotent")
        val off = SafeMode.apply(on, false)
        assertFalse(SafeMode.isEnabled(off))
        assertEquals(user["permissions"], off["permissions"])
        assertEquals("ask", ((on["permissions"] as JsonArray).last { it.toString().contains("shell") } as kotlinx.serialization.json.JsonObject)["effect"].toString().trim('"'))
    }

    @Test fun `performance profiles scale with mode`() {
        val lite = PerformanceProfile.of(PerformanceMode.LITE)
        val pro = PerformanceProfile.of(PerformanceMode.PRO)
        assertTrue(lite.editorMaxBytes < pro.editorMaxBytes && lite.terminalKeepChars < pro.terminalKeepChars)
        assertEquals(PerformanceProfile.of(PerformanceMode.STANDARD), PerformanceProfile.of(null))
    }
}
