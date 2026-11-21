package ai.engiloop.core.compat

/** Hardware tiers from spec section 4. These are proposed targets, not proven engine requirements. */
enum class DeviceTier { UNSUPPORTED, MINIMUM, RECOMMENDED, PREMIUM }

/** Performance modes from spec section 4.2. */
enum class PerformanceMode(val maxActiveSessions: Int, val maxEditorTabs: Int, val projectIndexing: Boolean) {
    LITE(maxActiveSessions = 1, maxEditorTabs = 3, projectIndexing = false),
    STANDARD(maxActiveSessions = 3, maxEditorTabs = 10, projectIndexing = true),
    PRO(maxActiveSessions = 6, maxEditorTabs = 25, projectIndexing = true),
}

enum class Severity { BLOCKER, WARNING, INFO }

data class CompatibilityIssue(val code: String, val severity: Severity, val message: String)

data class CompatibilityReport(
    val tier: DeviceTier,
    val recommendedMode: PerformanceMode?,
    val issues: List<CompatibilityIssue>,
) {
    /** Installation is only allowed when no blocker was found (spec 4.1). */
    val canInstallRuntime: Boolean get() = issues.none { it.severity == Severity.BLOCKER }
}

object CompatibilityEvaluator {
    private const val GB = 1024L * 1024 * 1024

    // Marketed "6 GB" phones report less than 6 GiB to apps because the kernel and
    // carve-outs reserve memory, so thresholds allow ~12% headroom below nominal.
    private val MIN_RAM = (5.25 * GB).toLong()
    private val RECOMMENDED_RAM = (7.0 * GB).toLong()
    private val PREMIUM_RAM = (10.5 * GB).toLong()

    private const val ANDROID_10 = 29
    private const val ANDROID_12 = 31
    private const val ANDROID_13 = 33

    /** Download plus unpacked size of the runtime, with room for a first project (spec 4: 3 GB before setup). */
    val MIN_FREE_STORAGE = 3 * GB
    private val RECOMMENDED_FREE_STORAGE = 5 * GB
    private val PREMIUM_FREE_STORAGE = 10 * GB

    fun evaluate(d: DeviceSnapshot): CompatibilityReport {
        val issues = mutableListOf<CompatibilityIssue>()

        if ("arm64-v8a" !in d.supportedAbis) {
            issues += CompatibilityIssue(
                "abi", Severity.BLOCKER,
                "The OpenCode runtime is only published for ARM64. This device reports ${d.supportedAbis.joinToString()}.",
            )
        }
        if (d.sdkInt < ANDROID_10) {
            issues += CompatibilityIssue("android-version", Severity.BLOCKER, "Android 10 or newer is required.")
        }
        if (d.totalRamBytes < MIN_RAM) {
            issues += CompatibilityIssue(
                "ram", Severity.BLOCKER,
                "At least 6 GB of RAM is required. This device has ${gib(d.totalRamBytes)} usable.",
            )
        }
        if (d.freeStorageBytes < MIN_FREE_STORAGE) {
            issues += CompatibilityIssue(
                "storage", Severity.BLOCKER,
                "At least 3 GB of free storage is required before setup. ${gib(d.freeStorageBytes)} is free.",
            )
        }
        if (!d.prootLauncherPresent) {
            issues += CompatibilityIssue(
                "launcher", Severity.BLOCKER,
                "This build of EngiLoop is missing its runtime launcher (libproot.so), so the engine cannot start.",
            )
        }
        if (d.pageSizeBytes != 4096L) {
            issues += CompatibilityIssue(
                "page-size", Severity.WARNING,
                "This device uses ${d.pageSizeBytes / 1024} KB memory pages. The engine has not been verified on " +
                    "16 KB page devices yet and may fail to start.",
            )
        }
        if (d.lowRamDevice) {
            issues += CompatibilityIssue("low-ram-flag", Severity.WARNING, "Android marks this as a low-RAM device.")
        }
        if (d.backgroundRestricted) {
            issues += CompatibilityIssue(
                "background", Severity.WARNING,
                "Background activity is restricted for EngiLoop. Long agent tasks may stop when you leave the app.",
            )
        }
        if (!d.ignoringBatteryOptimizations) {
            issues += CompatibilityIssue(
                "battery", Severity.INFO,
                "Battery optimisation is on. Agent work continues while a foreground notification is shown.",
            )
        }

        val tier = when {
            issues.any { it.severity == Severity.BLOCKER } -> DeviceTier.UNSUPPORTED
            d.totalRamBytes >= PREMIUM_RAM && d.sdkInt >= ANDROID_13 && d.freeStorageBytes >= PREMIUM_FREE_STORAGE ->
                DeviceTier.PREMIUM
            d.totalRamBytes >= RECOMMENDED_RAM && d.sdkInt >= ANDROID_12 && d.freeStorageBytes >= RECOMMENDED_FREE_STORAGE ->
                DeviceTier.RECOMMENDED
            else -> DeviceTier.MINIMUM
        }
        val mode = when (tier) {
            DeviceTier.UNSUPPORTED -> null
            DeviceTier.MINIMUM -> PerformanceMode.LITE
            DeviceTier.RECOMMENDED -> PerformanceMode.STANDARD
            DeviceTier.PREMIUM -> PerformanceMode.PRO
        }
        return CompatibilityReport(tier, mode, issues)
    }

    private fun gib(bytes: Long) = "%.1f GB".format(bytes.toDouble() / GB)
}
