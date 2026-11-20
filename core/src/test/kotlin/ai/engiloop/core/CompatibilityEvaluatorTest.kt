package ai.engiloop.core

import ai.engiloop.core.compat.CompatibilityEvaluator
import ai.engiloop.core.compat.DeviceSnapshot
import ai.engiloop.core.compat.DeviceTier
import ai.engiloop.core.compat.PerformanceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompatibilityEvaluatorTest {
    private val gb = 1024L * 1024 * 1024
    private fun device(ramGb: Double, sdk: Int, freeGb: Long, abi: String = "arm64-v8a", proot: Boolean = true, page: Long = 4096) =
        DeviceSnapshot("Test", "Phone", sdk, listOf(abi), (ramGb * gb).toLong(), 2 * gb, false, freeGb * gb, page, false, true, proot)

    @Test fun `marketed 6 GB phone is minimum tier in lite mode`() {
        val r = CompatibilityEvaluator.evaluate(device(5.5, 29, 4))
        assertEquals(DeviceTier.MINIMUM, r.tier)
        assertEquals(PerformanceMode.LITE, r.recommendedMode)
        assertTrue(r.canInstallRuntime)
    }

    @Test fun `8 GB Android 12 is recommended`() =
        assertEquals(DeviceTier.RECOMMENDED, CompatibilityEvaluator.evaluate(device(7.4, 31, 6)).tier)

    @Test fun `12 GB Android 14 with space is premium`() =
        assertEquals(PerformanceMode.PRO, CompatibilityEvaluator.evaluate(device(11.2, 34, 20)).recommendedMode)

    @Test fun `premium RAM without storage drops a tier`() =
        assertEquals(DeviceTier.RECOMMENDED, CompatibilityEvaluator.evaluate(device(11.2, 34, 6)).tier)

    @Test fun `4 GB device is blocked`() {
        val r = CompatibilityEvaluator.evaluate(device(3.6, 33, 50))
        assertEquals(DeviceTier.UNSUPPORTED, r.tier)
        assertFalse(r.canInstallRuntime)
        assertTrue(r.issues.any { it.code == "ram" })
    }

    @Test fun `32-bit only device is blocked`() =
        assertFalse(CompatibilityEvaluator.evaluate(device(8.0, 33, 50, abi = "armeabi-v7a")).canInstallRuntime)

    @Test fun `Android 9 is blocked`() =
        assertFalse(CompatibilityEvaluator.evaluate(device(8.0, 28, 50)).canInstallRuntime)

    @Test fun `low storage is blocked`() =
        assertTrue(CompatibilityEvaluator.evaluate(device(8.0, 33, 2)).issues.any { it.code == "storage" })

    @Test fun `missing launcher blocks install`() =
        assertFalse(CompatibilityEvaluator.evaluate(device(8.0, 33, 50, proot = false)).canInstallRuntime)

    @Test fun `16 KB pages warn but do not block`() {
        val r = CompatibilityEvaluator.evaluate(device(8.0, 35, 50, page = 16384))
        assertTrue(r.canInstallRuntime)
        assertTrue(r.issues.any { it.code == "page-size" })
    }
}
