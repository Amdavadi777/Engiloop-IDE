package ai.engiloop.app.runtime

import ai.engiloop.core.runtime.ComponentState
import ai.engiloop.core.runtime.DefaultManifest
import ai.engiloop.core.runtime.RuntimeManifest
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

/** Queues and reports runtime component installs. Pause keeps partial files; cancel deletes them. */
class RuntimeInstaller(context: Context, private val paths: RuntimePaths) {
    private val work = WorkManager.getInstance(context)
    val manifest: RuntimeManifest = DefaultManifest.load()

    fun install() {
        val requests = manifest.components.filterNot(::isInstalled).map { c ->
            OneTimeWorkRequestBuilder<ComponentDownloadWorker>()
                .setInputData(workDataOf(ComponentDownloadWorker.KEY_COMPONENT to c.id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresStorageNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .addTag(componentTag(c.id))
                .build()
        }
        if (requests.isEmpty()) return
        var chain = work.beginUniqueWork(UNIQUE, ExistingWorkPolicy.KEEP, requests.first())
        requests.drop(1).forEach { chain = chain.then(it) }
        chain.enqueue()
    }

    fun pause() { work.cancelUniqueWork(UNIQUE) }

    fun cancel() {
        work.cancelUniqueWork(UNIQUE)
        paths.downloads.deleteRecursively()
        paths.runtimeRoot.listFiles { f -> f.name.endsWith(".staging") }?.forEach { it.deleteRecursively() }
    }

    /** Version recorded at install time, or null. A different version than the manifest means an update is available. */
    fun installedVersion(id: String): String? =
        paths.componentMarker(id).takeIf { it.exists() }?.readLines()?.firstOrNull()

    fun missing() = manifest.components.filterNot(::isInstalled)

    /** Deletes the runtime (Ubuntu, engine, partial downloads). Projects and agent data are kept. */
    fun removeRuntime() {
        cancel()
        paths.runtimeRoot.deleteRecursively()
        paths.prootTmp.deleteRecursively()
    }

    fun isInstalled(c: ai.engiloop.core.runtime.RuntimeComponent): Boolean {
        val marker = paths.componentMarker(c.id)
        return marker.exists() && marker.readLines().getOrNull(1) == c.sha256 && paths.componentDir(c.id).isDirectory
    }

    val states: Flow<Map<String, ComponentState>> = work.getWorkInfosByTagFlow(TAG).map { infos ->
        manifest.components.associate { c ->
            val info = infos.filter { componentTag(c.id) in it.tags }.maxByOrNull { it.runAttemptCount }
            c.id to when {
                isInstalled(c) -> ComponentState.Verified(c.version)
                info == null -> if (paths.partialDownload(c.id).exists()) ComponentState.Paused else ComponentState.NotInstalled
                else -> stateOf(info, c.sizeBytes)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun stateOf(info: WorkInfo, size: Long): ComponentState = when (info.state) {
        WorkInfo.State.RUNNING -> when (info.progress.getString(ComponentDownloadWorker.KEY_PHASE)) {
            ComponentDownloadWorker.PHASE_VERIFYING -> ComponentState.Verifying
            ComponentDownloadWorker.PHASE_EXTRACTING -> ComponentState.Extracting
            else -> ComponentState.Downloading(info.progress.getLong(ComponentDownloadWorker.KEY_DOWNLOADED, 0), size)
        }
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> ComponentState.Downloading(0, size)
        WorkInfo.State.CANCELLED -> ComponentState.Paused
        WorkInfo.State.FAILED -> ComponentState.Failed(
            info.outputData.getString(ComponentDownloadWorker.KEY_ERROR) ?: "Install failed",
            info.outputData.getBoolean(ComponentDownloadWorker.KEY_RETRYABLE, true),
        )
        WorkInfo.State.SUCCEEDED -> ComponentState.NotInstalled // marker check above wins when it really succeeded
    }

    companion object {
        private const val UNIQUE = "runtime-install"
        private const val TAG = "runtime"
        private fun componentTag(id: String) = "component:$id"
    }
}
