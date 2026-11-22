package ai.engiloop.app.ui.models

import ai.engiloop.app.ui.theme.CodeTextStyle
import ai.engiloop.core.models.AuthField
import ai.engiloop.core.models.AuthMethod
import ai.engiloop.core.models.Connection
import ai.engiloop.core.models.IntegrationParser
import ai.engiloop.core.models.IntegrationSummary
import ai.engiloop.core.models.ModelCatalog
import ai.engiloop.core.models.ModelInfo
import ai.engiloop.core.runtime.EngineState
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

/** Models and providers (spec 12). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelHubScreen(onClose: () -> Unit, vm: ModelsViewModel = viewModel()) {
    BackHandler(onBack = onClose)
    val state by vm.state.collectAsState()
    val engine by vm.engineState.collectAsState()
    val pending by vm.pending.collectAsState()
    val defaultModel by vm.defaultModel.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var connecting by remember { mutableStateOf<IntegrationSummary?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
            Text("Models and providers", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (state.loading) CircularProgressIndicator(Modifier.padding(8.dp)) else
                IconButton(onClick = vm::refresh) { Icon(Icons.Outlined.Refresh, "Refresh") }
        }
        if (engine !is EngineState.Running) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (engine) {
                                EngineState.Starting -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                is EngineState.Provisioning -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                else -> Icon(Icons.Outlined.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                text = when (val e = engine) {
                                    is EngineState.Running -> "Engine running"
                                    EngineState.Starting -> "Starting local engine…"
                                    is EngineState.Provisioning -> "Setting up Linux userland: ${e.lastLine}"
                                    is EngineState.Crashed -> "Engine stopped (exit ${e.exitCode ?: 1})"
                                    is EngineState.Unsupported -> "Engine not supported: ${e.reason}"
                                    EngineState.NotInstalled -> "Local engine is idle"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            "The OpenCode engine manages API keys, model connections, and tools on this device. Start it to configure and select models.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (engine) {
                                EngineState.Starting, is EngineState.Provisioning -> {
                                    Text("Initializing environment, please wait…", style = MaterialTheme.typography.bodySmall)
                                }
                                else -> {
                                    Button(onClick = vm::startEngine) {
                                        Text(if (engine is EngineState.Crashed) "Restart engine" else "Start engine")
                                    }
                                }
                            }
                        }
                    }
                }

                Text("Supported Providers", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Once the engine is active, you can connect accounts and API keys for:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val popularProviders = listOf(
                    "Anthropic Claude" to "Claude 3.7 Sonnet, Claude 3.5 Haiku",
                    "OpenAI" to "GPT-4o, GPT-4.5, o3-mini, o1",
                    "Google Gemini" to "Gemini 2.5 Pro, Gemini 2.5 Flash",
                    "DeepSeek" to "DeepSeek-V3, DeepSeek-R1",
                    "Ollama" to "Local and self-hosted models",
                    "OpenRouter / Groq / Mistral" to "Fast cloud inference, custom endpoints",
                )

                popularProviders.forEach { (name, models) ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                            Text(models, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            return@Column
        }
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Models") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Providers") })
        }
        state.error?.let { Banner(it, error = true, onDismiss = vm::dismiss) }
        state.notice?.let { Banner(it, error = false, onDismiss = vm::dismiss) }
        if (tab == 0) ModelsTab(vm) else ProvidersTab(
            items = state.integrations,
            models = state.models,
            defaultModel = defaultModel,
            vm = vm,
            onConnect = { connecting = it },
            onRemove = vm::disconnect,
        )
    }

    connecting?.let { i -> ConnectDialog(i, vm, onDismiss = { connecting = null }) }
    pending?.let { p ->
        var code by remember(p.attempt.attemptID) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Signing in to ${p.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(p.attempt.instructions.ifBlank { "Finish signing in, then come back to EngiLoop." })
                    if (p.status != "pending") Text(p.status, style = MaterialTheme.typography.bodySmall)
                    if (p.attempt.mode == "code" || p.attempt.paste == true) {
                        OutlinedTextField(code, { code = it }, label = { Text(if (p.attempt.mode == "code") "Code" else "Code or redirect URL (optional)") }, singleLine = true)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(end = 8.dp))
                        Text("Waiting for the engine to confirm…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                if (p.attempt.mode == "code" || p.attempt.paste == true)
                    TextButton(onClick = { vm.submitCode(code) }, enabled = code.isNotBlank()) { Text("Submit") }
            },
            dismissButton = { TextButton(onClick = vm::cancelPending) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Banner(text: String, error: Boolean, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        TextButton(onClick = onDismiss) { Text("OK") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelsTab(vm: ModelsViewModel) {
    val state by vm.state.collectAsState()
    val default by vm.defaultModel.collectAsState()
    val f = state.filter
    val shown = remember(state.models, f) { ModelCatalog.filter(state.models, f) }
    val groups = remember(shown, state.providers) { ModelCatalog.grouped(shown, state.providers) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(f.query, { vm.setFilter(f.copy(query = it)) }, Modifier.fillMaxWidth().padding(top = 8.dp),
            placeholder = { Text("Search models") }, singleLine = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(f.toolsOnly, { vm.setFilter(f.copy(toolsOnly = !f.toolsOnly)) }, label = { Text("Tool use") })
            FilterChip(f.visionOnly, { vm.setFilter(f.copy(visionOnly = !f.visionOnly)) }, label = { Text("Images") })
            FilterChip(f.freeOnly, { vm.setFilter(f.copy(freeOnly = !f.freeOnly)) }, label = { Text("Free") })
            FilterChip(f.includeDeprecated, { vm.setFilter(f.copy(includeDeprecated = !f.includeDeprecated)) }, label = { Text("Deprecated") })
        }
        Text("Agent work needs tool use, so that filter is on by default. Default for new sessions: ${default ?: "engine default"}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (groups.isEmpty()) {
            Text(if (state.models.isEmpty()) "The engine reports no models yet. Connect a provider in the Providers tab."
                 else "No models match these filters.", Modifier.padding(vertical = 16.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            groups.forEach { (provider, models) ->
                item(key = "h-$provider") {
                    Text(provider, Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                }
                items(models, key = { it.key }) { m -> ModelRow(m, selected = m.key == default, onSelect = { vm.setDefault(m) }) }
            }
            if (default != null) item { TextButton(onClick = { vm.setDefault(null) }) { Text("Use the engine's default model") } }
        }
    }
}

@Composable
private fun ModelRow(m: ModelInfo, selected: Boolean, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onSelect)
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge)
            val tags = buildList {
                add("${ModelCatalog.formatContext(m.limit.context)} context")
                if (m.vision) add("images")
                if (m.capabilities.tools) add("tools")
                if (m.status != "active") add(m.status)
                ModelCatalog.formatCost(m)?.let(::add)
            }
            Text(tags.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProvidersTab(
    items: List<IntegrationSummary>,
    models: List<ModelInfo>,
    defaultModel: String?,
    vm: ModelsViewModel,
    onConnect: (IntegrationSummary) -> Unit,
    onRemove: (String, String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = items.filter { query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true) }
        .sortedWith(compareBy({ !it.connected }, { it.name.lowercase() }))
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), placeholder = { Text("Search providers") }, singleLine = true)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.id }) { i ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(i.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            if (i.connected) Icon(Icons.Outlined.CheckCircle, "Connected", tint = MaterialTheme.colorScheme.primary)
                        }
                        i.connections.forEach { c ->
                            when (c) {
                                is Connection.Credential -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${c.label.ifBlank { "Signed in" }} (${c.method})" + (c.needsAuth?.let { ". $it" } ?: ""),
                                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                        color = if (c.needsAuth != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                    TextButton(onClick = { onRemove(c.id, i.name) }) { Text("Remove") }
                                }
                                is Connection.Env -> Text("From environment variable ${c.name}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (i.connected) {
                            val target = remember(i.id, models) { vm.selectDefaultModelForProvider(i.id, models) }
                            val isCurrent = defaultModel != null && (defaultModel == target || defaultModel.startsWith("${i.id}/", ignoreCase = true))
                            if (target != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { vm.setDefaultKey(target) },
                                        enabled = !isCurrent,
                                    ) {
                                        Text(if (isCurrent) "✓ Active in chat" else "Set as active model")
                                    }
                                    if (isCurrent) {
                                        Text(target, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                        if (i.methods.any { it !is AuthMethod.Env }) {
                            OutlinedButton(onClick = { onConnect(i) }) { Text(if (i.connected) "Add another sign-in" else "Connect") }
                        } else {
                            Text("This provider can only be configured with environment variables (${i.methods.filterIsInstance<AuthMethod.Env>().flatMap { it.names }.joinToString()}), which EngiLoop does not set.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectDialog(i: IntegrationSummary, vm: ModelsViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val methods = i.methods.filter { it !is AuthMethod.Env }
    var choice by remember { mutableStateOf(methods.firstOrNull()) }
    var key by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    val method = choice ?: return
    val fields = when (method) {
        is AuthMethod.Key -> method.fields
        is AuthMethod.OAuth -> method.fields
        is AuthMethod.External -> method.fields
        else -> emptyList()
    }
    val values = remember(method) {
        mutableStateMapOf<String, String>().apply { fields.forEach { f -> f.default?.let { put(f.key, it) } } }
    }
    val missing = IntegrationParser.missing(fields, values)
    val ready = missing.isEmpty() && (method !is AuthMethod.Key || key.isNotBlank())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect ${i.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (methods.size > 1) methods.forEach { m ->
                    Row(Modifier.fillMaxWidth().clickable { choice = m }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(m == method, { choice = m })
                        Text(m.label)
                    }
                }
                when (method) {
                    is AuthMethod.Key -> SecretField(key, { key = it }, method.label)
                    is AuthMethod.OAuth -> Text("Opens your browser to sign in. The engine on this device receives the result.", style = MaterialTheme.typography.bodySmall)
                    is AuthMethod.Command -> {
                        Text("The engine runs this inside EngiLoop's Linux environment:", style = MaterialTheme.typography.bodySmall)
                        Text(method.command.joinToString(" "), style = CodeTextStyle)
                    }
                    else -> Unit
                }
                fields.filter { !it.hidden }.forEach { f -> FieldInput(f, values[f.key].orEmpty()) { values[f.key] = it } }
                OutlinedTextField(label, { label = it }, label = { Text("Label (optional)") }, singleLine = true)
                Spacer(Modifier.padding(2.dp))
                Text("Keys are handed to the engine, which stores them in its credential store inside EngiLoop's private storage.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = ready, onClick = {
                when (method) {
                    is AuthMethod.Key -> vm.connectKey(i, method, key, values, label)
                    is AuthMethod.External -> vm.connectExternal(i, method, values, label)
                    is AuthMethod.OAuth -> vm.startOAuth(i, method, values, label) { url ->
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: ActivityNotFoundException) { }
                    }
                    is AuthMethod.Command -> vm.startCommand(i, method, label)
                    is AuthMethod.Env -> Unit
                }
                onDismiss()
            }) { Text(if (method is AuthMethod.OAuth) "Open browser" else "Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
}

private fun hint(f: AuthField): String? = when {
    f.type == "multiselect" -> "Separate values with commas" + if (f.options.isEmpty()) "" else ": " + f.options.joinToString { it.first }
    else -> f.description
}

@Composable
private fun FieldInput(f: AuthField, value: String, onChange: (String) -> Unit) {
    val title = f.title + if (f.required) " *" else ""
    when {
        f.type == "external" -> Text(f.description ?: f.title, style = MaterialTheme.typography.bodySmall)
        f.options.isNotEmpty() && f.type != "multiselect" -> Column {
            Text(title, style = MaterialTheme.typography.labelMedium)
            f.options.forEach { (v, l) ->
                Row(Modifier.clickable { onChange(v) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(value == v, { onChange(v) }); Text(l)
                }
            }
        }
        f.type == "boolean" -> Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(value == "true", { onChange(it.toString()) }); Text(title)
        }
        else -> OutlinedTextField(
            value, onChange, label = { Text(title) }, singleLine = true,
            placeholder = f.placeholder?.let { { Text(it) } },
            supportingText = hint(f)?.let { h -> { Text(h) } },
            visualTransformation = if (f.secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = when (f.type) {
                "number", "integer" -> KeyboardType.Number
                else -> if (f.secret) KeyboardType.Password else KeyboardType.Text
            }),
        )
    }
}
