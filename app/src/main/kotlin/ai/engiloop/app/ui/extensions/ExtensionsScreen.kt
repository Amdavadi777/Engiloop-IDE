package ai.engiloop.app.ui.extensions

import ai.engiloop.app.ui.theme.CodeTextStyle
import ai.engiloop.core.extensions.CommandLine
import ai.engiloop.core.extensions.McpServerSpec
import ai.engiloop.core.runtime.EngineState
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

/** MCP servers and plugins (spec 13). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionsScreen(onClose: () -> Unit, vm: ExtensionsViewModel = viewModel()) {
    BackHandler(onBack = onClose)
    val state by vm.state.collectAsState()
    val engine by vm.engineState.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var editing by remember { mutableStateOf<Pair<McpServerSpec?, Boolean>?>(null) } // (existing, open)

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
            Text("MCP servers and plugins", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = vm::refresh) { Icon(Icons.Outlined.Refresh, "Refresh") }
        }
        state.busy?.let { b ->
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(b, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        }
        state.error?.let { Note(it, error = true, onDismiss = vm::dismiss) }
        state.message?.let { Note(it, error = false, onDismiss = vm::dismiss) }
        if (engine !is EngineState.Running) {
            Text("The engine is not running, so live status is unavailable. Changes are still saved and load when it starts.",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("MCP servers") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Plugins") })
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tab == 0) McpTab(state, vm, onEdit = { editing = it to true }) else PluginsTab(state, vm)
        }
    }
    editing?.let { (existing, _) -> ServerDialog(existing, onDismiss = { editing = null }, onSave = { spec -> vm.saveServer(spec, existing?.name); editing = null }) }
}

@Composable
private fun Note(text: String, error: Boolean, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        TextButton(onClick = onDismiss) { Text("OK") }
    }
}

@Composable
private fun McpTab(state: ExtensionsState, vm: ExtensionsViewModel, onEdit: (McpServerSpec?) -> Unit) {
    val context = LocalContext.current
    Text("MCP servers give the agent extra tools. Local servers run inside EngiLoop's Linux environment, so they need their language runtime installed there first.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick = { onEdit(null) }) { Text("Add server") }
    if (state.servers.isEmpty()) Text("No MCP servers configured.", style = MaterialTheme.typography.bodyMedium)
    state.servers.forEach { s ->
        val live = state.status[s.name]
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(live?.title?.let { "$it (${s.name})" } ?: s.name, style = MaterialTheme.typography.titleSmall)
                        Text(if (s.remote) s.url else CommandLine.join(s.command), style = CodeTextStyle, maxLines = 2)
                    }
                    Switch(checked = live?.status?.status == "connected" || live?.status?.status == "pending",
                        enabled = live != null && state.busy == null,
                        onCheckedChange = { vm.setConnected(s.name, it) })
                }
                val status = live?.status
                Text(
                    when (status?.status) {
                        null -> if (s.enabled) "Not loaded by the engine yet" else "Disabled in config"
                        "connected" -> "Connected"
                        "pending" -> "Connecting…"
                        "disabled" -> "Stopped"
                        "needs_auth" -> "Needs sign-in: ${status.error}"
                        "failed" -> "Failed: ${status.error}"
                        else -> status.status
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status?.status in setOf("failed", "needs_auth")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (live?.status?.status == "needs_auth") TextButton(onClick = {
                        vm.signIn(live) { url -> try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: ActivityNotFoundException) {} }
                    }) { Text("Sign in") }
                    TextButton(onClick = { onEdit(s) }) { Text("Edit") }
                    TextButton(onClick = { vm.removeServer(s.name) }) { Text("Remove") }
                }
            }
        }
    }
    Text("Runtimes for local servers", style = MaterialTheme.typography.titleSmall)
    GuestRuntime.entries.forEach { r ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (state.runtimes[r] == true) Text("Installed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            else TextButton(onClick = { vm.installRuntime(r) }, enabled = state.busy == null) { Text("Install") }
        }
    }
}

@Composable
private fun PluginsTab(state: ExtensionsState, vm: ExtensionsViewModel) {
    var spec by rememberSaveable { mutableStateOf("") }
    Text("Plugins are npm packages the engine loads at start. They run with the engine's permissions inside EngiLoop's Linux environment, so only add plugins you trust.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (state.restartNeeded) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Restart the engine to apply plugin changes.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = vm::restartEngine) { Text("Restart engine") }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(spec, { spec = it }, Modifier.weight(1f), label = { Text("Package, e.g. name@1.2.3") }, singleLine = true)
        TextButton(onClick = { vm.addPlugin(spec); spec = "" }, enabled = spec.isNotBlank() && state.busy == null) { Text("Add") }
    }
    if (state.configuredPlugins.isNotEmpty()) {
        Text("In your config", style = MaterialTheme.typography.titleSmall)
        state.configuredPlugins.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p, Modifier.weight(1f), style = CodeTextStyle)
                TextButton(onClick = { vm.removePlugin(p) }) { Text("Remove") }
            }
        }
    }
    Text("Loaded by the engine", style = MaterialTheme.typography.titleSmall)
    if (state.plugins.isEmpty()) Text("None reported.", style = MaterialTheme.typography.bodySmall)
    state.plugins.forEach { p ->
        val name = p.source.target ?: p.id ?: p.source.path ?: p.source.type
        val detail = buildList {
            add(p.source.type)
            p.source.version?.let { add(it) }
            if (p.source.outdated == true) add("update available")
            if (p.state.status == "failed") add("failed: ${p.state.error}")
        }.joinToString(" · ")
        Column {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall,
                color = if (p.state.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = vm::checkUpdates, enabled = state.busy == null) { Text("Check for updates") }
        if (state.plugins.any { it.source.outdated == true }) OutlinedButton(onClick = vm::updatePlugins, enabled = state.busy == null) { Text("Update") }
    }
}

@Composable
private fun ServerDialog(existing: McpServerSpec?, onDismiss: () -> Unit, onSave: (McpServerSpec) -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var remote by remember { mutableStateOf(existing?.remote ?: false) }
    var command by remember { mutableStateOf(existing?.command?.let(CommandLine::join).orEmpty()) }
    var url by remember { mutableStateOf(existing?.url.orEmpty()) }
    var pairs by remember {
        mutableStateOf((if (existing?.remote == true) existing.headers.map { "${it.key}: ${it.value}" } else existing?.environment?.map { "${it.key}=${it.value}" }).orEmpty().joinToString("\n"))
    }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    val parsed = runCatching { CommandLine.split(command) }
    val error = when {
        name.isBlank() -> "Name is required."
        !remote && parsed.isFailure -> "The command has an unclosed quote."
        !remote && parsed.getOrNull().isNullOrEmpty() -> "Enter the command that starts the server."
        remote && url.isBlank() -> "URL is required."
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add MCP server" else "Edit ${existing.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.trim() }, label = { Text("Name") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.clickable { remote = false }, verticalAlignment = Alignment.CenterVertically) { RadioButton(!remote, { remote = false }); Text("Local command") }
                    Row(Modifier.clickable { remote = true }, verticalAlignment = Alignment.CenterVertically) { RadioButton(remote, { remote = true }); Text("Remote URL") }
                }
                if (remote) {
                    OutlinedTextField(url, { url = it.trim() }, label = { Text("URL") }, singleLine = true, placeholder = { Text("https://example.com/mcp") })
                    OutlinedTextField(pairs, { pairs = it }, label = { Text("Headers, one per line (Name: value)") }, minLines = 2)
                } else {
                    OutlinedTextField(command, { command = it }, label = { Text("Command") }, placeholder = { Text("npx -y @modelcontextprotocol/server-filesystem /workspace") })
                    OutlinedTextField(pairs, { pairs = it }, label = { Text("Environment, one per line (KEY=value)") }, minLines = 2)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Enabled", Modifier.weight(1f)); Switch(enabled, { enabled = it })
                }
                Text("Values are stored in the engine's config file in EngiLoop's private storage. Prefer tokens with the narrowest scope.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = error == null, onClick = {
                onSave(
                    McpServerSpec(
                        name = name, remote = remote,
                        command = if (remote) emptyList() else parsed.getOrDefault(emptyList()),
                        url = if (remote) url else "",
                        headers = if (remote) CommandLine.pairs(pairs, ':') else emptyMap(),
                        environment = if (remote) emptyMap() else CommandLine.pairs(pairs),
                        enabled = enabled,
                    ),
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
