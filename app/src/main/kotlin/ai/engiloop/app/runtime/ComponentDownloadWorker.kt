package ai.engiloop.app.runtime

import ai.engiloop.app.container
import ai.engiloop.core.runtime.ArchiveFormat
import ai.engiloop.core.runtime.DefaultManifest
import ai.engiloop.core.runtime.DirectorySink
import ai.engiloop.core.runtime.ManifestValidator
import ai.engiloop.core.runtime.ResumePlan
import ai.engiloop.core.runtime.RuntimeComponent
import ai.engiloop.core.runtime.Sha256
import ai.engiloop.core.runtime.TarExtractor
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads, verifies and extracts one runtime component. Each step is real; nothing is
 * marked installed until the SHA-256 matched and extraction finished (spec 5).
 */
class ComponentDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val paths = context.container.paths

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(KEY_COMPONENT) ?: return@withContext Result.failure(error("Missing component id"))
        val component = DefaultManifest.load().components.firstOrNull { it.id == id }
            ?: return@withContext Result.failure(error("Unknown component $id"))

        val problems = ManifestValidator.problems(DefaultManifest.load()).filter { it.startsWith("$id:") }
        if (problems.isNotEmpty()) return@withContext Result.failure(error(problems.joinToString(" "), retryable = false))

        paths.ensureDirs()
        runCatching { setForeground(foregroundInfo(component, 0)) }

        try {
            val part = paths.partialDownload(id)
            download(component, part)
            setProgress(workDataOf(KEY_PHASE to PHASE_VERIFYING))
            if (!Sha256.matches(part, component.sha256!!)) {
                part.delete() // never resume onto a corrupt file
                return@withContext Result.failure(error("Checksum mismatch for ${component.title}. The download was discarded.", retryable = true))
            }
            setProgress(workDataOf(KEY_PHASE to PHASE_EXTRACTING))
            install(component, part)
            part.delete()
            Result.success(workDataOf(KEY_COMPONENT to id))
        } catch (e: IOException) {
            // Network errors keep the partial file, so a retry resumes where it stopped.
            if (runAttemptCount < 3) Result.retry() else Result.failure(error(e.message ?: e.javaClass.simpleName, retryable = true))
        }
    }

    private suspend fun download(c: RuntimeComponent, part: File) {
        val action = ResumePlan.plan(if (part.exists()) part.length() else 0, c.sizeBytes)
        if (action == ResumePlan.Action.AlreadyComplete) return

        val request = Request.Builder().url(c.url).apply {
            if (action is ResumePlan.Action.Resume) header("Range", "bytes=${action.from}-")
        }.build()

        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download failed: HTTP ${response.code}")
            val append = ResumePlan.appendAllowed(action, response.code, response.header("Content-Range"))
            var written = if (append) part.length() else 0L
            val body = response.body ?: throw IOException("Empty response")
            FileOutputStream(part, append).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(1 shl 16)
                    var lastReport = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive() // pause and cancel stop here; the .part file stays
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        if (written - lastReport > 512 * 1024) {
                            lastReport = written
                            setProgress(workDataOf(KEY_PHASE to PHASE_DOWNLOADING, KEY_DOWNLOADED to written, KEY_TOTAL to c.sizeBytes))
                            runCatching { setForeground(foregroundInfo(c, (written * 100 / c.sizeBytes).toInt())) }
                        }
                    }
                }
            }
            if (written != c.sizeBytes) throw IOException("Download ended early: $written of ${c.sizeBytes} bytes")
        }
    }

    /** Extracts into a staging directory and swaps it in, so a failed update keeps the old version. */
    private fun install(c: RuntimeComponent, archive: File) {
        val staging = File(paths.runtimeRoot, "${c.id}.staging").apply { deleteRecursively(); mkdirs() }
        when (c.format) {
            ArchiveFormat.TAR_GZ -> archive.inputStream().use { TarExtractor(DirectorySink(staging)).extractTarGz(it, c.stripPrefix) }
        }
        val target = paths.componentDir(c.id)
        val old = File(paths.runtimeRoot, "${c.id}.old")
        old.deleteRecursively()
        if (target.exists() && !target.renameTo(old)) throw IOException("Could not replace ${c.id}")
        if (!staging.renameTo(target)) { old.renameTo(target); throw IOException("Could not install ${c.id}") }
        old.deleteRecursively()
        paths.componentMarker(c.id).writeText("${c.version}\n${c.sha256}\n")
    }

    private fun foregroundInfo(c: RuntimeComponent, percent: Int): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Runtime downloads", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading ${c.title}")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIFICATION_ID, n)
    }

    private fun error(message: String, retryable: Boolean = false) =
        workDataOf(KEY_ERROR to message, KEY_RETRYABLE to retryable)

    companion object {
        const val KEY_COMPONENT = "component"
        const val KEY_PHASE = "phase"
        const val KEY_DOWNLOADED = "downloaded"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        const val KEY_RETRYABLE = "retryable"
        const val PHASE_DOWNLOADING = "downloading"
        const val PHASE_VERIFYING = "verifying"
        const val PHASE_EXTRACTING = "extracting"
        private const val CHANNEL = "runtime-downloads"
        private const val NOTIFICATION_ID = 41

        private val http = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
