package ai.engiloop.app.ui.git

import ai.engiloop.app.container
import ai.engiloop.app.ui.projects.ProjectsViewModel
import ai.engiloop.app.ui.theme.CodeTextStyle
import ai.engiloop.core.git.GitCommands
import ai.engiloop.core.git.VcsFileStatus
import ai.engiloop.core.git.VcsInfo
import ai.engiloop.core.runtime.EngineState
import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GitState(
    val dir: String? = null,
    val info: VcsInfo? = null,
    val files: List<VcsFileStatus> = emptyList(),
    val branches: List<String> = emptyList(),
    val log: String = "",
    val hasIdentity: Boolean = true,
    val busy: String? = null,
    val message: String? = null,
    val error: String? = null,
)

/**
 * Git (spec 16). Reads come from the engine's VCS API; writes run the real `git` binary in
 * the userland with an argv list, never a shell string.
 */
class GitViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = app.container.engine
    val engineState: StateFlow<EngineState> = engine.state
    private val _state = MutableStateFlow(GitState())
    val state: StateFlow<GitState> = _state.asStateFlow()

    fun load(dir: String) {
        _state.update { if (it.dir == dir) it else GitState(dir = dir) }
        val client = engine.client ?: return
        viewModelScope.launch {
            try {
                val info = client.vcs(dir)
                if (info.provider == null) { _state.update { it.copy(info = info, files = emptyList(), branches = emptyList()) }; return@launch }
                val files = client.vcsStatus(dir)
                val branches = runCatching { client.vcsBranches(dir) }.getOrDefault(emptyList())
                val log = engine.runGuest(GitCommands.log(dir), 30_000).output
                val identity = engine.runGuest(GitCommands.identity(), 30_000).exitCode == 0
                _state.update { it.copy(info = info, files = files, branches = branches, log = log, hasIdentity = identity) }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message) }
            }
        }
    }

    fun dismiss() = _state.update { it.copy(message = null, error = null) }

    fun init() = act("Creating a git repository") { dir -> engine.client?.vcsInit(dir) ?: error("Start the engine first."); "Repository created." }

    fun commitAll(message: String) = act("Committing") { dir ->
        run(GitCommands.stageAll(dir))
        run(GitCommands.commit(dir, message))
        "Committed."
    }

    fun createBranch(name: String) = act("Creating $name") { dir -> run(GitCommands.createBranch(dir, name.trim())); "Switched to new branch ${name.trim()}." }
    fun switchBranch(name: String) = act("Switching to $name") { dir -> run(GitCommands.switchBranch(dir, name)); "Switched to $name." }
    fun pull() = act("Pulling") { dir -> run(GitCommands.pull(dir), 5 * 60_000); "Pulled." }
    fun push() = act("Pushing") { dir ->
        val branch = _state.value.info?.branch?.current ?: error("No current branch.")
        run(GitCommands.push(dir, branch), 5 * 60_000)
        "Pushed $branch."
    }
    fun setIdentity(name: String, email: String) = act("Saving identity") {
        GitCommands.setIdentity(name, email).forEach { cmd -> run(cmd) }
        "Saved. Commits will use $email."
    }

    private suspend fun run(args: List<String>, timeoutMs: Long = 60_000): String {
        val r = engine.runGuest(args, timeoutMs)
        if (r.exitCode != 0) throw IllegalStateException(GitCommands.explain(r.output).ifBlank { "git exited with ${r.exitCode}" })
        return r.output
    }

    private fun act(label: String, block: suspend (String) -> String) {
        val dir = _state.value.dir ?: return
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label, message = null, error = null) }
        viewModelScope.launch {
            try {
                val msg = block(dir)
                _state.update { it.copy(busy = null, message = msg) }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, error = e.message ?: e.javaClass.simpleName) }
            }
            load(dir)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GitPanel(modifier: Modifier = Modifier, vm: GitViewModel = viewModel(), projects: ProjectsViewModel = viewModel()) {
    val project by projects.current.collectAsState()
    val engine by vm.engineState.collectAsState()
    val state by vm.state.collectAsState()
    val dir = project?.let(projects::guestPathOf)
    LaunchedEffect(dir, engine is EngineState.Running) { if (dir != null) vm.load(dir) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            dir == null -> { Text("Open a project to use git."); return@Column }
            engine !is EngineState.Running -> { Text("Start the engine to use git."); return@Column }
        }
        state.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(it, style = MaterialTheme.typography.bodySmall) }
        state.error?.let { Row(verticalAlignment = Alignment.CenterVertically) {
            Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error); TextButton(onClick = vm::dismiss) { Text("OK") } } }
        state.message?.let { Row(verticalAlignment = Alignment.CenterVertically) {
            Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary); TextButton(onClick = vm::dismiss) { Text("OK") } } }

        val info = state.info
        if (info == null) { Text("Loading…", style = MaterialTheme.typography.bodySmall); return@Column }
        if (info.provider == null) {
            Text("This project is not a git repository.")
            OutlinedButton(onClick = vm::init, enabled = state.busy == null) { Text("Initialize git") }
            return@Column
        }
        if (!state.hasIdentity) IdentityForm(vm)

        var branchMenu by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Branch: ${info.branch.current ?: "(detached)"}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { branchMenu = true }) { Text("Switch") }
            DropdownMenu(branchMenu, { branchMenu = false }) {
                state.branches.forEach { b -> DropdownMenuItem(text = { Text(b) }, onClick = { branchMenu = false; vm.switchBranch(b) }) }
            }
        }
        var newBranch by rememberSaveable { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newBranch, { newBranch = it }, Modifier.weight(1f), label = { Text("New branch") }, singleLine = true)
            TextButton(onClick = { vm.createBranch(newBranch); newBranch = "" }, enabled = GitCommands.validBranch(newBranch.trim()) && state.busy == null) { Text("Create") }
        }

        Text("Changes (${state.files.size})", style = MaterialTheme.typography.titleSmall)
        if (state.files.isEmpty()) Text("Working tree clean.", style = MaterialTheme.typography.bodySmall)
        state.files.forEach { f ->
            Row {
                Text(f.file, Modifier.weight(1f), style = CodeTextStyle, maxLines = 1)
                Text("${f.status} +${f.additions} -${f.deletions}", style = MaterialTheme.typography.labelSmall)
            }
        }
        var message by rememberSaveable { mutableStateOf("") }
        OutlinedTextField(message, { message = it }, Modifier.fillMaxWidth(), label = { Text("Commit message") }, minLines = 2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.commitAll(message); message = "" }, enabled = message.isNotBlank() && state.files.isNotEmpty() && state.busy == null) { Text("Commit all") }
            OutlinedButton(onClick = vm::pull, enabled = state.busy == null) { Text("Pull") }
            OutlinedButton(onClick = vm::push, enabled = state.busy == null) { Text("Push") }
        }
        Text("Push and pull use the project's remote. Private remotes need a credential set up with git in the terminal.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.log.isNotBlank()) {
            Text("Recent commits", style = MaterialTheme.typography.titleSmall)
            Text(state.log, style = CodeTextStyle)
        }
    }
}

@Composable
private fun IdentityForm(vm: GitViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    Text("Set the name and email git records on your commits.", style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
    OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true)
    TextButton(onClick = { vm.setIdentity(name, email) }, enabled = name.isNotBlank() && email.isNotBlank()) { Text("Save") }
}
