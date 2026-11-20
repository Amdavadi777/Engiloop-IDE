package ai.engiloop.app.ui.projects

import ai.engiloop.app.data.ProjectEntity
import ai.engiloop.core.project.ProjectNames
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.text.DateFormat
import java.util.Date

private sealed interface Dialog {
    data object Create : Dialog
    data class ImportZip(val uri: Uri) : Dialog
    data object Clone : Dialog
    data class Rename(val p: ProjectEntity) : Dialog
    data class Delete(val p: ProjectEntity) : Dialog
}

@Composable
fun ProjectsScreen(onClose: () -> Unit, vm: ProjectsViewModel = viewModel()) {
    BackHandler(onBack = onClose)
    val active by vm.active.collectAsState()
    val archived by vm.archived.collectAsState()
    val current by vm.current.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    var showArchived by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) dialog = Dialog.ImportZip(uri) }

    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Projects", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = onClose) { Text("Close") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { dialog = Dialog.Create }, enabled = busy == null) { Text("New") }
                OutlinedButton(onClick = { pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed")) }, enabled = busy == null) { Text("Import ZIP") }
                OutlinedButton(onClick = { dialog = Dialog.Clone }, enabled = busy == null) { Text("Clone") }
            }
            busy?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = vm::clearError) { Text("Dismiss") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !showArchived, onClick = { showArchived = false }, label = { Text("Active (${active.size})") })
                FilterChip(selected = showArchived, onClick = { showArchived = true }, label = { Text("Archived (${archived.size})") })
            }
            val list = if (showArchived) archived else active
            if (list.isEmpty()) Text(if (showArchived) "No archived projects." else "No projects yet. Create one, import a ZIP, or clone a Git repository.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(list, key = { it.id }) { p ->
                    ProjectRow(
                        p, isCurrent = p.id == current?.id,
                        onOpen = { vm.open(p); onClose() },
                        onRename = { dialog = Dialog.Rename(p) },
                        onArchive = { vm.setArchived(p, !p.archived) },
                        onDelete = { dialog = Dialog.Delete(p) },
                    )
                }
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        Dialog.Create -> NameDialog("New project", "Create", "", { dialog = null }) { vm.create(it); dialog = null }
        is Dialog.ImportZip -> NameDialog("Import ZIP as", "Import", "Imported project", { dialog = null }) { vm.importZip(d.uri, it); dialog = null }
        is Dialog.Rename -> NameDialog("Rename project", "Rename", d.p.name, { dialog = null }) { vm.rename(d.p, it); dialog = null }
        Dialog.Clone -> CloneDialog(onDismiss = { dialog = null }) { vm.clone(it); dialog = null }
        is Dialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Delete ${d.p.name}?") },
            text = { Text("This permanently deletes the folder ${vm.dirOf(d.p).name} and every file in it from this device. It cannot be undone. Archive the project instead to hide it without deleting.") },
            confirmButton = { TextButton(onClick = { vm.delete(d.p); dialog = null }) { Text("Delete permanently", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProjectRow(p: ProjectEntity, isCurrent: Boolean, onOpen: () -> Unit, onRename: () -> Unit, onArchive: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.name + if (isCurrent) "  (open)" else "", fontWeight = FontWeight.SemiBold)
            Text(
                "${p.folder} · ${p.source.name.lowercase()} · opened ${DateFormat.getDateInstance().format(Date(p.lastOpenedAt))}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Project actions") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text(if (p.archived) "Unarchive" else "Archive") }, onClick = { menu = false; onArchive() })
                DropdownMenuItem(text = { Text("Delete…") }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, action: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val problem = ProjectNames.validateDisplayName(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") },
                supportingText = { Text(problem ?: "Folder: ${ProjectNames.folderFor(name)}") }, isError = problem != null && name.isNotEmpty())
        },
        confirmButton = { TextButton(enabled = problem == null, onClick = { onConfirm(name) }) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CloneDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var url by remember { mutableStateOf("https://") }
    val ok = ai.engiloop.core.project.GitUrls.isAllowed(url)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clone a Git repository") },
        text = {
            OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("HTTPS URL") },
                supportingText = { Text("Public repositories for now. Signing in to GitHub arrives with the Git phase.") })
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onConfirm(url) }) { Text("Clone") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
