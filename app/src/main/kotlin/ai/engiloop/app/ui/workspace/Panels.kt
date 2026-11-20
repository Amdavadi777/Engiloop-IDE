package ai.engiloop.app.ui.workspace

import ai.engiloop.app.container
import ai.engiloop.app.ui.projects.ProjectsViewModel
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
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
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorPanel(modifier: Modifier = Modifier, ws: WorkspaceViewModel = viewModel()) {
    val tabs by ws.tabs.collectAsState()
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelTitle("Editor")
        if (tabs.open.isNotEmpty()) {
            PrimaryScrollableTabRow(selectedTabIndex = tabs.open.indexOf(tabs.active).coerceAtLeast(0), edgePadding = 0.dp) {
                tabs.open.forEach { f ->
                    Tab(selected = f == tabs.active, onClick = { ws.activate(f) }, text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, maxLines = 1)
                            IconButton(onClick = { ws.close(f) }, modifier = Modifier.size(24.dp)) { Icon(Icons.Outlined.Close, "Close ${f.name}", Modifier.size(14.dp)) }
                        }
                    })
                }
            }
        }
        NotBuiltYet("The code editor", 8, "Files you open from the explorer appear as tabs here.")
    }
}

/**
 * Project explorer (spec 10): a lazily loaded tree of the open project's real folder.
 * Folders are read only when expanded, so large projects stay fast.
 */
@Composable
fun FilesPanel(
    modifier: Modifier = Modifier,
    projects: ProjectsViewModel = viewModel(),
    onOpenProjects: () -> Unit = {},
    onOpenFile: (File) -> Unit = {},
) {
    val project by projects.current.collectAsState()
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PanelTitle(project?.name ?: "Files")
            TextButton(onClick = onOpenProjects) { Text("Projects") }
        }
        val p = project
        if (p == null) {
            Text("No project open. Create, import or clone one from Projects.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        FileTree(projects.dirOf(p), onOpenFile)
    }
}

private data class TreeRow(val file: File, val depth: Int)

@Composable
private fun FileTree(root: File, onOpenFile: (File) -> Unit) {
    val expanded = remember(root) { mutableStateListOf<String>() }
    var version by remember(root) { mutableIntStateOf(0) }
    val rows = remember(root, expanded.toList(), version) {
        fun children(dir: File) = dir.listFiles().orEmpty()
            .filter { it.name != ".git" }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        buildList {
            fun walk(dir: File, depth: Int) {
                children(dir).forEach { f ->
                    add(TreeRow(f, depth))
                    if (f.isDirectory && f.path in expanded) walk(f, depth + 1)
                }
            }
            walk(root, 0)
        }
    }
    if (rows.isEmpty()) Text("This project is empty.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = { version++ }) { Text("Refresh") }
    LazyColumn {
        items(rows, key = { it.file.path }) { row ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        if (row.file.isDirectory) {
                            if (row.file.path in expanded) expanded.remove(row.file.path) else expanded.add(row.file.path)
                        } else onOpenFile(row.file)
                    }
                    .padding(start = (row.depth * 14).dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    when {
                        row.file.isDirectory && row.file.path in expanded -> Icons.Outlined.FolderOpen
                        row.file.isDirectory -> Icons.Outlined.Folder
                        else -> Icons.Outlined.Description
                    },
                    null, Modifier.size(18.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(row.file.name, style = CodeTextStyle, maxLines = 1)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomPanel(modifier: Modifier = Modifier, tab: BottomTab, onSelect: (BottomTab) -> Unit) {
    Column(modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab.ordinal) {
            BottomTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { onSelect(t) }, text = { Text(t.label) }) }
        }
        Column(Modifier.padding(12.dp)) {
            when (tab) {
                BottomTab.TERMINAL -> NotBuiltYet("The terminal", 11)
                BottomTab.GIT -> NotBuiltYet("Git changes", 11)
                BottomTab.BUILD -> NotBuiltYet("Build results", 11)
                BottomTab.LOGS -> EngineLog()
                BottomTab.PROBLEMS -> NotBuiltYet("Problems", 8, "Diagnostics come from language servers with the editor.")
                BottomTab.OUTPUT -> NotBuiltYet("Run output", 11)
            }
        }
    }
}

/** Live tail of the engine's own console output (refreshes every second while visible). */
@Composable
private fun EngineLog() {
    val engine = LocalContext.current.container.engine
    var lines by remember { mutableStateOf(engine.recentLog()) }
    LaunchedEffect(Unit) { while (true) { lines = engine.recentLog(); kotlinx.coroutines.delay(1000) } }
    if (lines.isEmpty()) Text("No engine output yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn { items(lines) { Text(it, style = CodeTextStyle) } }
}
