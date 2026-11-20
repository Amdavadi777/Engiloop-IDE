package ai.engiloop.app.ui.workspace

import ai.engiloop.app.container
import ai.engiloop.app.ui.theme.CodeTextStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun PanelTitle(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant)

/** States plainly that a feature is not built yet, and in which phase it lands. */
@Composable
fun NotBuiltYet(feature: String, phase: Int, note: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$feature is not built yet.", style = MaterialTheme.typography.bodyMedium)
        Text("Planned for phase $phase.${note?.let { " $it" } ?: ""}", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EditorPanel(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelTitle("Editor")
        NotBuiltYet("The code editor", 8, "Sora Editor, CodeMirror 6 and Monaco are being compared on real devices first.")
    }
}

/** Real listing of the on-device projects directory. Editing actions arrive in phase 5. */
@Composable
fun FilesPanel(modifier: Modifier = Modifier) {
    val root = LocalContext.current.container.paths.projects
    val entries = remember(root) { root.mkdirs(); root.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).orEmpty() }
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelTitle("Files")
        if (entries.isEmpty()) {
            Text("No projects yet. Projects are stored on this device in the app's private storage.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            NotBuiltYet("Create, import and clone", 5)
        }
        LazyColumn {
            items(entries) { f ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (f.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(f.name, style = CodeTextStyle)
                }
            }
        }
    }
}

@Composable
fun TerminalPanel(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelTitle("Terminal")
        NotBuiltYet("The terminal", 11, "It will attach to the engine's own PTY API (/api/pty) inside the same userland.")
    }
}

private val bottomTabs = listOf("Terminal", "Problems", "Output", "Logs", "Build", "Git")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomPanel(modifier: Modifier = Modifier) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab) {
            bottomTabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        Column(Modifier.padding(12.dp)) {
            when (bottomTabs[tab]) {
                "Terminal" -> NotBuiltYet("The terminal", 11)
                "Git" -> NotBuiltYet("Git changes", 11)
                "Build" -> NotBuiltYet("Build results", 11)
                else -> NotBuiltYet(bottomTabs[tab], 7)
            }
        }
    }
}
