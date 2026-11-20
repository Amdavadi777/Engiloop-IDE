package ai.engiloop.app.ui.storage

import ai.engiloop.app.container
import ai.engiloop.core.storage.DiskUsage
import ai.engiloop.core.storage.StorageCategory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Storage dashboard (spec 4.4). Cleaning never touches projects or agent sessions. */
@Composable
fun StorageScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var usage by remember { mutableStateOf<Map<StorageCategory, Long>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var confirmRemove by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        usage = withContext(Dispatchers.IO) {
            val p = c.paths
            mapOf(
                StorageCategory.APP to File(context.applicationInfo.sourceDir).length() + DiskUsage.of(p.nativeLibraryDir),
                StorageCategory.UBUNTU to DiskUsage.of(p.componentDir("rootfs")),
                StorageCategory.ENGINE to DiskUsage.of(p.componentDir("opencode")),
                StorageCategory.DOWNLOADS to DiskUsage.of(p.downloads),
                StorageCategory.CACHE to DiskUsage.of(context.cacheDir) - DiskUsage.of(p.downloads),
                StorageCategory.ENGINE_DATA to DiskUsage.of(p.home),
                StorageCategory.PROJECTS to DiskUsage.of(p.projects),
            )
        }
    }

    fun clean(block: () -> Unit) = scope.launch { withContext(Dispatchers.IO) { block() }; refresh++ }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Storage", style = MaterialTheme.typography.headlineSmall)
            val u = usage
            if (u == null) { Text("Measuring…"); return@Column }
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StorageCategory.entries.forEach { cat ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(cat.label, fontWeight = if (cat.removable) FontWeight.Normal else FontWeight.SemiBold)
                            Text(mb(u[cat] ?: 0))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total", fontWeight = FontWeight.SemiBold)
                        Text(mb(u.values.sum()), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            c.installer.manifest.components.forEach { comp ->
                val installed = c.installer.installedVersion(comp.id)
                if (installed != null && !c.installer.isInstalled(comp)) {
                    Text("${comp.title}: version ${comp.version} is available (installed: $installed).")
                    Button(onClick = { c.engine.stop(); c.installer.install() }) { Text("Update ${comp.title}") }
                }
            }
            OutlinedButton(onClick = {
                clean { c.paths.prootTmp.deleteRecursively(); context.cacheDir.listFiles()?.filter { it != c.paths.downloads }?.forEach { it.deleteRecursively() } }
            }) { Text("Clear cache and temporary files") }
            OutlinedButton(onClick = { clean { c.installer.cancel() } }) { Text("Delete partial downloads") }
            OutlinedButton(onClick = { confirmRemove = true }) { Text("Remove runtime (keeps projects)") }
            Text(
                "Projects and agent sessions are never deleted from this screen.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onClose) { Text("Close") }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove the runtime?") },
            text = { Text("Ubuntu and the OpenCode engine are deleted (about ${mb((usage?.get(StorageCategory.UBUNTU) ?: 0) + (usage?.get(StorageCategory.ENGINE) ?: 0))}). Your projects and agent sessions stay. You can download the runtime again later.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; c.engine.stop(); clean { c.installer.removeRuntime() } }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

private fun mb(bytes: Long) = if (bytes >= 1024L * 1024 * 1024) "%.2f GB".format(bytes / (1024.0 * 1024 * 1024)) else "%.0f MB".format(bytes / (1024.0 * 1024))
