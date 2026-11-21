package ai.engiloop.app.runtime

import android.content.Context
import java.io.File

/**
 * On-device layout. Runtime files live in internal storage (noBackup) because they must
 * not be visible to other apps and are re-downloadable. Projects live separately so that
 * cleaning or updating the runtime never touches user work (spec 4.4, 18).
 */
class RuntimePaths(context: Context) {
    val nativeLibraryDir: File = File(context.applicationInfo.nativeLibraryDir)
    val runtimeRoot: File = File(context.noBackupFilesDir, "runtime")
    val downloads: File = File(context.cacheDir, "runtime-downloads")
    val prootTmp: File = File(context.cacheDir, "proot-tmp")
    val home: File = File(context.filesDir, "home")
    val projects: File = File(context.filesDir, "projects")

    fun componentDir(id: String) = File(runtimeRoot, id)
    fun componentMarker(id: String) = File(runtimeRoot, "$id.installed")
    fun partialDownload(id: String) = File(downloads, "$id.part")

    val prootBinary get() = File(nativeLibraryDir, "libproot.so")
    val prootLoader get() = File(nativeLibraryDir, "libproot-loader.so")

    fun ensureDirs() = listOf(runtimeRoot, downloads, prootTmp, home, projects).forEach { it.mkdirs() }
}
