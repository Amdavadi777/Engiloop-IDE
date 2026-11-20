package ai.engiloop.app.ui.workspace

import ai.engiloop.app.ui.theme.CodeTextStyle
import ai.engiloop.core.runtime.EngineState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import ai.engiloop.app.ui.projects.ProjectsViewModel

@Composable
fun AgentPanel(modifier: Modifier = Modifier, vm: AgentViewModel = viewModel(), projects: ProjectsViewModel = viewModel()) {
    val project by projects.current.collectAsState()
    val engine by vm.engineState.collectAsState()
    val ui by vm.ui.collectAsState()

    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelTitle("Agent")
        when (val s = engine) {
            is EngineState.Running -> RunningAgent(s, ui, vm, project?.let(projects::guestPathOf))
            EngineState.Starting -> Text("Starting the OpenCode engine…")
            is EngineState.Provisioning -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("First run: installing git and ripgrep into the Linux userland. This happens once.")
                Text(s.lastLine, style = CodeTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            EngineState.NotInstalled -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The engine is not running. If the runtime is installed, start it here.")
                Button(onClick = vm::startEngine) { Text("Start engine") }
            }
            is EngineState.Unsupported -> Text(s.reason, color = MaterialTheme.colorScheme.error)
            is EngineState.Crashed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The engine stopped${s.exitCode?.let { " (exit $it)" } ?: ""}.", color = MaterialTheme.colorScheme.error)
                Text(s.lastLog, style = CodeTextStyle, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                Button(onClick = vm::startEngine) { Text("Restart engine") }
            }
        }
    }
}

@Composable
private fun RunningAgent(s: EngineState.Running, ui: AgentUiState, vm: AgentViewModel, directory: String?) {
    var prompt by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("OpenCode ${s.version} on this device", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        if (ui.sessions.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ui.sessions.take(4).forEach { session ->
                    FilterChip(
                        selected = session.id == ui.activeSessionId,
                        onClick = { vm.selectSession(session.id) },
                        label = { Text(session.title ?: session.id.takeLast(6)) },
                    )
                }
            }
        }
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Text(
            ui.transcript.ifBlank { "Ask the agent about your project. Models and providers are configured in the engine." },
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
        )
        if (ui.activity.isNotEmpty()) {
            Text("Engine activity", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(ui.activity.takeLast(30)) { line ->
                    Text(line.type + (line.detail?.let { "  $it" } ?: ""), style = CodeTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth().imePadding()) {
            OutlinedTextField(
                value = prompt, onValueChange = { prompt = it },
                modifier = Modifier.weight(1f), placeholder = { Text("Describe a task") }, maxLines = 6,
            )
            IconButton(onClick = { if (directory != null) vm.send(prompt, directory) else vm.send(prompt); prompt = "" }, enabled = prompt.isNotBlank()) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}
