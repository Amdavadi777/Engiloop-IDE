package ai.engiloop.core.compat

/**
 * Facts read from the device on first launch. Everything here is measured, never
 * assumed: the Android layer fills it from Build, ActivityManager, StatFs and Os.
 */
data class DeviceSnapshot(
    val manufacturer: String,
    val model: String,
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val lowRamDevice: Boolean,
    val freeStorageBytes: Long,
    /** Kernel page size. 16 KB page devices need binaries aligned for 16 KB. */
    val pageSizeBytes: Long,
    /** True when the app's background work is restricted by the user or OEM. */
    val backgroundRestricted: Boolean,
    /** True when the app is exempt from battery optimisation (Doze). */
    val ignoringBatteryOptimizations: Boolean,
    /** True when the bundled proot launcher exists and is executable in nativeLibraryDir. */
    val prootLauncherPresent: Boolean,
)
