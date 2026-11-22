package ai.engiloop.app.ui.workspace

import ai.engiloop.app.container
import ai.engiloop.app.ui.projects.ProjectsViewModel
import ai.engiloop.app.ui.git.GitPanel
import ai.engiloop.app.ui.terminal.TerminalPane
import ai.engiloop.app.ui.editor.ChangesState
import ai.engiloop.app.ui.editor.CodeEditor
import ai.engiloop.app.ui.editor.EditorDoc
import ai.engiloop.app.ui.editor.EditorHandle
import ai.engiloop.app.ui.editor.EditorViewModel
import ai.engiloop.core.engine.FileDiffInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Language
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.luminance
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
    val editor: EditorViewModel = viewModel()
    val projects: ProjectsViewModel = viewModel()
    val project by projects.current.collectAsState()
    val doc by editor.doc.collectAsState()
    val dirty by editor.dirty.collectAsState()
    val cursor by editor.cursor.collectAsState()
    val message by editor.message.collectAsState()
    val handle = remember { EditorHandle() }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var webPreview by rememberSaveable(tabs.active) { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    // Switching tabs saves the file being left first (autosave on focus change).
    LaunchedEffect(tabs.active, reviewing) {
        if (!reviewing) { handle.saveIfDirty(); editor.show(tabs.active) }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(start = 4.dp)) { PanelTitle(if (reviewing) "Review changes" else "Editor") }
            val isHtml = tabs.active?.extension.equals("html", ignoreCase = true) || tabs.active?.extension.equals("htm", ignoreCase = true)
            if (!reviewing && isHtml && doc is EditorDoc.Text) {
                IconButton(onClick = { webPreview = !webPreview }) {
                    Icon(
                        if (webPreview) Icons.Outlined.Code else Icons.Outlined.Language,
                        if (webPreview) "View Code" else "Live Web Preview",
                    )
                }
            }
            if (!reviewing && doc is EditorDoc.Text) {
                IconButton(onClick = { handle.run("undo") }) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo") }
                IconButton(onClick = { handle.run("redo") }) { Icon(Icons.AutoMirrored.Outlined.Redo, "Redo") }
                IconButton(onClick = { handle.run("find") }) { Icon(Icons.Outlined.Search, "Find and replace") }
                IconButton(onClick = { handle.run("goto") }) { Icon(Icons.Outlined.FormatListNumbered, "Go to line") }
                IconButton(onClick = handle::save) { Icon(Icons.Outlined.Save, "Save (Ctrl+S)") }
            }
            IconButton(onClick = {
                handle.saveIfDirty()
                reviewing = !reviewing
                if (reviewing) project?.let { editor.loadChanges(projects.guestPathOf(it)) }
            }) { Icon(if (reviewing) Icons.Outlined.Code else Icons.Outlined.Difference, if (reviewing) "Back to editor" else "Review changes") }
        }
        if (!reviewing && tabs.open.isNotEmpty()) {
            PrimaryScrollableTabRow(selectedTabIndex = tabs.open.indexOf(tabs.active).coerceAtLeast(0), edgePadding = 0.dp) {
                tabs.open.forEach { f ->
                    Tab(selected = f == tabs.active, onClick = { ws.activate(f) }, text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text((if (f.path in dirty) "● " else "") + f.name, maxLines = 1)
                            IconButton(onClick = { if (f == tabs.active) handle.saveIfDirty(); ws.close(f) }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Outlined.Close, "Close ${f.name}", Modifier.size(14.dp))
                            }
                        }
                    })
                }
            }
            // Antigravity-style Breadcrumbs
            tabs.active?.let { activeFile ->
                val relPath = project?.let { p -> activeFile.relativeToOrNull(projects.dirOf(p))?.path } ?: activeFile.name
                val crumbs = relPath.replace('\\', '/').split('/')
                Row(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(horizontal = 12.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    crumbs.forEachIndexed { i, part ->
                        Text(
                            part,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (i == crumbs.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (i == crumbs.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (i < crumbs.lastIndex) {
                            Text(" › ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
        message?.let { m ->
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = editor::clearMessage) { Text("Dismiss") }
            }
        }
        if (reviewing && doc !is EditorDoc.Diff && doc !is EditorDoc.Patch && doc !is EditorDoc.Loading) {
            ChangesList(editor, onOpen = { change -> project?.let { editor.review(projects.dirOf(it), change) } })
            return@Column
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val d = doc
            if (webPreview && d is EditorDoc.Text) {
                AndroidView(
                    factory = { ctx ->
                        android.webkit.WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = true
                            settings.allowContentAccess = true
                        }
                    },
                    update = { webView ->
                        val baseDir = d.file.parentFile?.toURI()?.toString() ?: ""
                        webView.loadDataWithBaseURL(baseDir, d.text, "text/html", "utf-8", null)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                when (d) {
                    EditorDoc.Empty -> Column(Modifier.padding(12.dp)) {
                        Text("Open a file from the Files panel to edit it.", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    EditorDoc.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    is EditorDoc.Problem -> Text(d.message, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    is EditorDoc.Patch -> SelectionContainer {
                        Text(d.patch, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), style = CodeTextStyle)
                    }
                    else -> Unit
                }
                // The WebView stays alive across tabs so switching files is instant.
                if (d is EditorDoc.Text || d is EditorDoc.Diff || d == EditorDoc.Loading) {
                    CodeEditor(d, dark, editor, handle, Modifier.fillMaxSize())
                }
            }
        }
        if (reviewing && (doc is EditorDoc.Diff || doc is EditorDoc.Patch)) {
            TextButton(onClick = { editor.show(null) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Back to changed files") }
        } else if (doc is EditorDoc.Text) {
            Text("Ln ${cursor.first}, Col ${cursor.second}  ·  UTF-8", Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChangesList(editor: EditorViewModel, onOpen: (FileDiffInfo) -> Unit) {
    val changes by editor.changes.collectAsState()
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val c = changes) {
            ChangesState.Idle -> Text("Open a project to review its changes.", style = MaterialTheme.typography.bodySmall)
            ChangesState.Loading -> CircularProgressIndicator()
            is ChangesState.Failed -> Text(c.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            is ChangesState.Loaded -> if (c.files.isEmpty()) {
                Text("No uncommitted changes.", style = MaterialTheme.typography.bodySmall)
            } else LazyColumn {
                items(c.files, key = { it.file }) { f ->
                    Row(Modifier.fillMaxWidth().clickable { onOpen(f) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(f.file, Modifier.weight(1f), style = CodeTextStyle, maxLines = 1)
                        Text(f.status.replaceFirstChar { it.uppercase() } + "  ", style = MaterialTheme.typography.labelSmall)
                        Text("+${f.additions}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(" -${f.deletions}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalPanel(modifier: Modifier = Modifier) {
    // Phones have no bottom panel, so git lives next to the terminal here.
    var showGit by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = if (showGit) 1 else 0) {
            Tab(selected = !showGit, onClick = { showGit = false }, text = { Text("Terminal") })
            Tab(selected = showGit, onClick = { showGit = true }, text = { Text("Git") })
        }
        if (showGit) GitPanel() else TerminalPane()
    }
}

/** States plainly that something is not available, without promising a date. */
@Composable
private fun Unavailable(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomPanel(modifier: Modifier = Modifier, tab: BottomTab, onSelect: (BottomTab) -> Unit) {
    Column(modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab.ordinal) {
            BottomTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { onSelect(t) }, text = { Text(t.label) }) }
        }
        when (tab) {
            BottomTab.TERMINAL -> TerminalPane()
            BottomTab.GIT -> GitPanel()
            BottomTab.LOGS -> Column(Modifier.padding(12.dp)) { EngineLog() }
            BottomTab.BUILD -> Column(Modifier.padding(12.dp)) {
                Unavailable("There is no separate build runner. Run builds in the Terminal tab (for example ./gradlew build or npm run build); the agent can also run them.")
            }
            BottomTab.OUTPUT -> Column(Modifier.padding(12.dp)) {
                Unavailable("Run programs in the Terminal tab; their output appears there.")
            }
            BottomTab.PROBLEMS -> Column(Modifier.padding(12.dp)) {
                Unavailable("Not available: the engine runs language servers, but its HTTP API does not expose their diagnostics.")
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
