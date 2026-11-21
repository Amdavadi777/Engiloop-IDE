package ai.engiloop.app.ui.workspace

import ai.engiloop.app.ui.projects.ProjectsViewModel
import ai.engiloop.app.ui.theme.CodeTextStyle
import ai.engiloop.core.chat.ChatItem
import ai.engiloop.core.chat.ToolStatus
import ai.engiloop.core.runtime.EngineState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun AgentPanel(
    modifier: Modifier = Modifier,
    vm: AgentViewModel = viewModel(),
    projects: ProjectsViewModel = viewModel(),
    onOpenModels: () -> Unit = {},
) {
    val project by projects.current.collectAsState()
    val engine by vm.engineState.collectAsState()
    val ui by vm.ui.collectAsState()

    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PanelTitle("Agent")
            AssistChip(
                onClick = onOpenModels,
                label = { Text("Model: ${ui.model ?: "Default"}", maxLines = 1) },
                trailingIcon = { Icon(Icons.Outlined.Tune, "Configure models and providers", Modifier.size(14.dp)) },
            )
        }
        when (val s = engine) {
            is EngineState.Running -> RunningAgent(s, ui, vm, project?.let(projects::guestPathOf), onOpenModels)
            EngineState.Starting -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Starting OpenCode engine…", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                Text("Starting Linux guest userland and initializing agent socket…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onOpenModels) { Text("Models & Providers") }
            }
            is EngineState.Provisioning -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Setting up Linux userland…", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                Text("First run: installing git, ripgrep, and certificates. This happens once.", style = MaterialTheme.typography.bodySmall)
                Text(s.lastLine, style = CodeTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onOpenModels) { Text("Models & Providers") }
            }
            EngineState.NotInstalled -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The engine is not running. Start it to chat with the agent and run tasks.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::startEngine) { Text("Start engine") }
                    OutlinedButton(onClick = onOpenModels) { Text("Models & Providers") }
                }
            }
            is EngineState.Unsupported -> Text(s.reason, color = MaterialTheme.colorScheme.error)
            is EngineState.Crashed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The engine stopped${s.exitCode?.let { " (exit $it)" } ?: ""}.", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                Text(s.lastLog, style = CodeTextStyle, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::startEngine) { Text("Restart engine") }
                    OutlinedButton(onClick = onOpenModels) { Text("Models & Providers") }
                }
            }
        }
    }
}

@Composable
private fun RunningAgent(s: EngineState.Running, ui: AgentUiState, vm: AgentViewModel, directory: String?, onOpenModels: () -> Unit) {
    var prompt by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(ui.chat.items.size) { if (ui.chat.items.isNotEmpty()) list.animateScrollToItem(ui.chat.items.size - 1) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("OpenCode ${s.version} on this device", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            AssistChip(
                onClick = onOpenModels,
                label = { Text("Model: ${ui.model ?: "Default"}", maxLines = 1) },
                trailingIcon = { Icon(Icons.Outlined.Tune, "Change model", Modifier.size(14.dp)) },
            )
        }
        if (ui.modes.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ui.modes.forEach { (id, label) -> FilterChip(selected = ui.mode == id, onClick = { vm.setMode(id) }, label = { Text(label) }) }
            }
        }
        if (ui.sessions.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ui.sessions.take(12).forEach { session ->
                    FilterChip(selected = session.id == ui.activeSessionId, onClick = { vm.selectSession(session.id) },
                        label = { Text(session.title ?: session.id.takeLast(6), maxLines = 1) })
                }
            }
        }
        ui.error?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::clearError) { Text("Dismiss") }
            }
        }
        if (ui.chat.revertStaged) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("The last turn is undone in your files. Keep the undo, or restore the changes?")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::confirmUndo) { Text("Keep undo") }
                        OutlinedButton(onClick = vm::restoreUndo) { Text("Restore") }
                    }
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.chat.items.isEmpty()) item {
                Text("Ask the agent about your project, or describe a task. Models are configured in the engine.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(ui.chat.items, key = { it.key }) { item -> ChatRow(item, vm) }
        }
        if (ui.chat.running) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("Agent is working", style = MaterialTheme.typography.bodySmall)
            }
        } else if (ui.chat.items.any { it is ChatItem.User } && !ui.chat.revertStaged) {
            TextButton(onClick = vm::undoLastTurn) { Text("Undo last turn") }
        }
        Row(Modifier.fillMaxWidth().imePadding(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(prompt, { prompt = it }, Modifier.weight(1f), placeholder = { Text("Describe a task") }, maxLines = 6)
            if (ui.chat.running) {
                IconButton(onClick = vm::cancel) { Icon(Icons.Outlined.Stop, "Cancel") }
            } else {
                IconButton(onClick = { if (directory != null) vm.send(prompt, directory) else vm.send(prompt); prompt = "" }, enabled = prompt.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send")
                }
            }
        }
    }
}

@Composable
private fun ChatRow(item: ChatItem, vm: AgentViewModel) {
    when (item) {
        is ChatItem.User -> Text(
            item.text,
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)).padding(10.dp),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        is ChatItem.AssistantText -> MarkdownText(item.text)
        is ChatItem.Reasoning -> Collapsible("Thinking", item.text)
        is ChatItem.Tool -> ToolCard(item)
        is ChatItem.Permission -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Permission: ${item.action}", fontWeight = FontWeight.SemiBold)
                item.message?.let { Text(it) }
                item.resources.forEach { Text(it, style = CodeTextStyle) }
                if (item.decision == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.replyPermission(item.id, "once") }) { Text("Allow once") }
                        OutlinedButton(onClick = { vm.replyPermission(item.id, "always") }) { Text("Always") }
                        TextButton(onClick = { vm.replyPermission(item.id, "reject") }) { Text("Reject") }
                    }
                } else Text("Answered: ${item.decision}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is ChatItem.StepSummary -> if (item.files.isNotEmpty()) {
            Text("Changed: ${item.files.joinToString()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        is ChatItem.Error -> Text(item.message, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ToolCard(t: ChatItem.Tool) {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(8.dp))
            .clickable { open = !open }.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val status = when (t.status) {
            ToolStatus.STREAMING -> "preparing"
            ToolStatus.RUNNING -> "running"
            ToolStatus.DONE -> "done"
            ToolStatus.FAILED -> "failed"
        }
        Text("${t.name} · $status", style = CodeTextStyle, color = if (t.status == ToolStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        if (open) {
            if (t.input.isNotBlank()) Text(t.input, style = CodeTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            t.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (t.output.isNotBlank()) SelectionContainer { Text(t.output, style = CodeTextStyle) }
        }
    }
}

@Composable
private fun Collapsible(title: String, text: String) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.clickable { open = !open }) {
        Text(if (open) "▾ $title" else "▸ $title", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (open) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Minimal Markdown: fenced code blocks get a monospace block with a copy button; other text stays selectable. */
@Composable
private fun MarkdownText(text: String) {
    val clipboard = LocalClipboardManager.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        splitFences(text).forEach { (isCode, body) ->
            if (isCode) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = { clipboard.setText(AnnotatedString(body)) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.ContentCopy, "Copy code", Modifier.size(16.dp))
                        }
                    }
                    SelectionContainer { Text(body, style = CodeTextStyle, modifier = Modifier.horizontalScroll(rememberScrollState())) }
                }
            } else if (body.isNotBlank()) {
                SelectionContainer { Text(body.trim()) }
            }
        }
    }
}

private fun splitFences(text: String): List<Pair<Boolean, String>> {
    val parts = mutableListOf<Pair<Boolean, String>>()
    var inCode = false
    val buf = StringBuilder()
    text.lines().forEach { line ->
        if (line.trimStart().startsWith("```")) {
            parts += inCode to buf.toString().trimEnd('\n'); buf.clear(); inCode = !inCode
        } else buf.appendLine(line)
    }
    if (buf.isNotEmpty()) parts += inCode to buf.toString().trimEnd('\n')
    return parts
}
