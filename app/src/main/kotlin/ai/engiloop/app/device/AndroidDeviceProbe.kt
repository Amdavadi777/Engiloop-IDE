package ai.engiloop.app.device

import ai.engiloop.app.runtime.RuntimePaths
import ai.engiloop.core.compat.DeviceSnapshot
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.system.Os
import android.system.OsConstants

/** Reads real device facts for the first-launch compatibility report (spec 4.1). */
object AndroidDeviceProbe {
    fun snapshot(context: Context, paths: RuntimePaths): DeviceSnapshot {
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val pm = context.getSystemService(PowerManager::class.java)
        val stat = StatFs(context.filesDir.path)
        val restricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) am.isBackgroundRestricted else false
        return DeviceSnapshot(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            totalRamBytes = mem.totalMem,
            availableRamBytes = mem.availMem,
            lowRamDevice = am.isLowRamDevice,
            freeStorageBytes = stat.availableBytes,
            pageSizeBytes = Os.sysconf(OsConstants._SC_PAGESIZE),
            backgroundRestricted = restricted,
            ignoringBatteryOptimizations = pm.isIgnoringBatteryOptimizations(context.packageName),
            prootLauncherPresent = paths.prootBinary.canExecute() && paths.prootLoader.exists(),
        )
    }
}
