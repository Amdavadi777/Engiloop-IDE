package ai.engiloop.app.ui.settings

import ai.engiloop.app.container
import ai.engiloop.core.compat.PerformanceMode
import ai.engiloop.core.runtime.EngineState
import ai.engiloop.core.security.PerformanceProfile
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Security and performance settings (spec 17, 22). */
@Composable
fun SettingsScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val ask by c.preferences.askBeforeCommands.collectAsState(initial = true)
    val mode by c.preferences.performanceMode.collectAsState(initial = null)
    val engine by c.engine.state.collectAsState()
    var changed by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                Text("Settings", style = MaterialTheme.typography.headlineSmall)
            }

            Text("Security", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ask before the agent runs commands")
                    Text("Also asks before reading .env files and touching files outside the project. Recommended.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(ask, { on -> scope.launch { c.preferences.setAskBeforeCommands(on); changed = true } })
            }
            if (changed && engine is EngineState.Running) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Restart the engine to apply.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { c.engine.stop(); c.engine.start(); changed = false }) { Text("Restart engine") }
            }
            Text("How EngiLoop protects your work", style = MaterialTheme.typography.titleSmall)
            listOf(
                "The engine listens only on this device (127.0.0.1) and needs a random password created at each start.",
                "Provider keys are stored by the engine inside EngiLoop's private storage; EngiLoop's own account tokens are encrypted with an Android Keystore key.",
                "Keys and tokens are masked in logs and in shared diagnostics.",
                "Nothing in EngiLoop's storage is included in cloud backups, and credentials are excluded from device-to-device transfer.",
                "The editor and terminal pages can only load files bundled with the app.",
                "Runtime downloads are checked against SHA-256 hashes before use.",
            ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }

            Text("Performance", style = MaterialTheme.typography.titleMedium)
            PerformanceMode.entries.forEach { m ->
                val p = PerformanceProfile.of(m)
                Row(Modifier.fillMaxWidth().clickable { scope.launch { c.preferences.setPerformanceMode(m) } }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton((mode ?: PerformanceMode.STANDARD) == m, { scope.launch { c.preferences.setPerformanceMode(m) } })
                    Column {
                        Text(m.name.lowercase().replaceFirstChar { it.uppercase() })
                        Text("Files up to ${p.editorMaxBytes / 1024 / 1024} MB in the editor, ${p.maxTerminals} terminal(s), ${p.terminalKeepChars / 1024} KB of terminal history, ${p.chatHistoryMessages} chat messages loaded",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
