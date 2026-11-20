package ai.engiloop.app.ui.onboarding

import ai.engiloop.app.container
import ai.engiloop.core.runtime.ComponentState
import ai.engiloop.core.runtime.ManifestValidator
import ai.engiloop.core.storage.StoragePlan
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun RuntimeSetupScreen(onFinish: () -> Unit) {
    val installer = LocalContext.current.container.installer
    val manifest = installer.manifest
    val states by installer.states.collectAsState(initial = emptyMap())
    val context = LocalContext.current
    val problems = remember(states) {
        val free = android.os.StatFs(context.filesDir.path).availableBytes
        val missing = installer.missing()
        ManifestValidator.problems(manifest) + if (StoragePlan.hasRoom(missing, free)) emptyList()
        else listOf("Not enough free storage: ${mb(StoragePlan.requiredBytes(missing))} needed, ${mb(free)} free.")
    }
    val allVerified = manifest.components.all { states[it.id] is ComponentState.Verified }
    val busy = states.values.any { it is ComponentState.Downloading || it is ComponentState.Verifying || it is ComponentState.Extracting }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Install the engine", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Total download: ${mb(manifest.totalDownloadBytes)}. Every file is checked against its SHA-256 " +
                    "before it is installed. Your projects are stored separately and are never removed by this step.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            manifest.components.forEach { c ->
                Card {
                    Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(c.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(if (c.sizeBytes > 0) mb(c.sizeBytes) else "size unknown")
                        }
                        Text("Version ${c.version} · ${c.license}", style = MaterialTheme.typography.bodySmall)
                        when (val s = states[c.id] ?: ComponentState.NotInstalled) {
                            ComponentState.NotInstalled -> Text("Not installed")
                            ComponentState.Paused -> Text("Paused. Resuming continues from the partial download.")
                            is ComponentState.Downloading -> {
                                LinearProgressIndicator(
                                    progress = { if (s.totalBytes > 0) s.downloadedBytes.toFloat() / s.totalBytes else 0f },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text("${mb(s.downloadedBytes)} of ${mb(s.totalBytes)}")
                            }
                            ComponentState.Verifying -> Text("Verifying SHA-256…")
                            ComponentState.Extracting -> Text("Installing…")
                            is ComponentState.Verified -> Text("Verified and installed", color = MaterialTheme.colorScheme.primary)
                            is ComponentState.Failed -> Text(s.reason, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            if (problems.isNotEmpty() && !busy && !allVerified) {
                Text("Install is not available yet", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                problems.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (allVerified) {
                    Button(onClick = onFinish) { Text("Open workspace") }
                } else if (busy) {
                    OutlinedButton(onClick = installer::pause) { Text("Pause") }
                    OutlinedButton(onClick = installer::cancel) { Text("Cancel") }
                } else {
                    Button(onClick = installer::install, enabled = problems.isEmpty()) {
                        Text(if (states.values.any { it is ComponentState.Paused || it is ComponentState.Failed }) "Resume" else "Download and install")
                    }
                }
            }
            if (!allVerified) {
                TextButton(onClick = onFinish) { Text("Continue without the engine (agent features stay off)") }
            }
        }
    }
}

private fun mb(bytes: Long) = "%.0f MB".format(bytes / (1024.0 * 1024.0))
