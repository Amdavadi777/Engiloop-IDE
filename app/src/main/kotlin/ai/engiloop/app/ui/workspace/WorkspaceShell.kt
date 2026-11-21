package ai.engiloop.app.ui.workspace

import ai.engiloop.app.container
import ai.engiloop.app.diagnostics.DiagnosticsScreen
import ai.engiloop.app.ui.storage.StorageScreen
import ai.engiloop.app.ui.models.ModelHubScreen
import ai.engiloop.app.ui.extensions.ExtensionsScreen
import ai.engiloop.app.ui.account.AccountScreen
import ai.engiloop.app.ui.settings.SettingsScreen
import ai.engiloop.app.ui.about.AboutScreen
import ai.engiloop.app.ui.projects.ProjectsScreen
import ai.engiloop.app.ui.projects.ProjectsViewModel
import androidx.compose.foundation.clickable
import androidx.lifecycle.viewmodel.compose.viewModel
import ai.engiloop.core.runtime.EngineState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material.icons.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val Pane.label get() = when (this) { Pane.AGENT -> "Agent"; Pane.EDITOR -> "Editor"; Pane.FILES -> "Files"; Pane.TERMINAL -> "Terminal" }
private val Pane.icon: ImageVector get() = when (this) {
    Pane.AGENT -> Icons.AutoMirrored.Outlined.Chat
    Pane.EDITOR -> Icons.Outlined.Code
    Pane.FILES -> Icons.Outlined.FolderOpen
    Pane.TERMINAL -> Icons.Outlined.Terminal
}

/**
 * Adaptive workspace (spec 6). Phones get one pane at a time with a bottom bar; wider
 * windows (tablets, foldables, landscape) get agent | editor | files side by side with
 * a bottom panel. Panes keep their state when hidden.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceShell(windowSize: WindowSizeClass) {
    val engine by LocalContext.current.container.engine.state.collectAsState()
    val wide = windowSize.widthSizeClass != WindowWidthSizeClass.Compact
    val ws: WorkspaceViewModel = viewModel()
    val layout by ws.layout.collectAsState()
    val agentVm: AgentViewModel = viewModel()
    if (windowSize.widthSizeClass == WindowWidthSizeClass.Medium) LaunchedEffect(Unit) { ws.applyMediumDefaults() }
    var overflow by remember { mutableStateOf(false) }
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    var storage by rememberSaveable { mutableStateOf(false) }
    var projectsOpen by rememberSaveable { mutableStateOf(false) }
    var modelsOpen by rememberSaveable { mutableStateOf(false) }
    var extensionsOpen by rememberSaveable { mutableStateOf(false) }
    var accountOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    val projectsVm: ProjectsViewModel = viewModel()
    val project by projectsVm.current.collectAsState()
    if (projectsOpen) {
        Box(Modifier.safeDrawingPadding()) { ProjectsScreen(onClose = { projectsOpen = false }, vm = projectsVm) }
        return
    }
    if (modelsOpen) {
        Box(Modifier.safeDrawingPadding()) { ModelHubScreen(onClose = { modelsOpen = false }) }
        return
    }
    if (extensionsOpen) {
        Box(Modifier.safeDrawingPadding()) { ExtensionsScreen(onClose = { extensionsOpen = false }) }
        return
    }
    if (accountOpen) {
        Box(Modifier.safeDrawingPadding()) { AccountScreen(onClose = { accountOpen = false }) }
        return
    }
    if (settingsOpen) {
        Box(Modifier.safeDrawingPadding()) { SettingsScreen(onClose = { settingsOpen = false }) }
        return
    }
    if (aboutOpen) {
        Box(Modifier.safeDrawingPadding()) { AboutScreen(onClose = { aboutOpen = false }) }
        return
    }
    if (diagnostics) {
        Box(Modifier.safeDrawingPadding()) { DiagnosticsScreen(onClose = { diagnostics = false }) }
        return
    }
    if (storage) {
        Box(Modifier.safeDrawingPadding()) { StorageScreen(onClose = { storage = false }) }
        return
    }

    Scaffold(
        modifier = Modifier.safeDrawingPadding().onPreviewKeyEvent { e -> handleShortcut(e, ws, wide) },
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.clickable { projectsOpen = true }) {
                        Text("EngiLoop", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(project?.name ?: "Open a project", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                },
                actions = {
                    AssistChip(onClick = { modelsOpen = true }, label = { Text(engineLabel(engine)) })
                    IconButton(onClick = { agentVm.newSession(); ws.showPane(Pane.AGENT) }) { Icon(Icons.Outlined.AddComment, "New session") }
                    IconButton(onClick = { ws.openTerminal(wide) }) { Icon(Icons.Outlined.Terminal, "Terminal") }
                    if (wide) {
                        IconButton(onClick = ws::toggleLeft) { Icon(Icons.Outlined.ViewSidebar, "Toggle agent panel (Ctrl+B)") }
                        IconButton(onClick = ws::toggleBottom) { Icon(Icons.Outlined.WebAsset, "Toggle bottom panel (Ctrl+J)") }
                        IconButton(onClick = ws::toggleRight) { Icon(Icons.Outlined.VerticalSplit, "Toggle files panel (Ctrl+E)") }
                    }
                    Box {
                        IconButton(onClick = { overflow = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                            DropdownMenuItem(text = { Text("Projects") }, onClick = { overflow = false; projectsOpen = true })
                            DropdownMenuItem(text = { Text("Models and providers") }, onClick = { overflow = false; modelsOpen = true })
                            DropdownMenuItem(text = { Text("MCP servers and plugins") }, onClick = { overflow = false; extensionsOpen = true })
                            DropdownMenuItem(text = { Text("Account and plan") }, onClick = { overflow = false; accountOpen = true })
                            DropdownMenuItem(text = { Text("Settings") }, onClick = { overflow = false; settingsOpen = true })
                            DropdownMenuItem(text = { Text("Storage") }, onClick = { overflow = false; storage = true })
                            DropdownMenuItem(text = { Text("Device diagnostics") }, onClick = { overflow = false; diagnostics = true })
                            DropdownMenuItem(text = { Text("About and licenses") }, onClick = { overflow = false; aboutOpen = true })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = { if (!wide) CompactNav(layout.pane, ws::showPane) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val openProjects = { projectsOpen = true }
            val openModels = { modelsOpen = true }
            if (wide) WideWorkspace(layout, ws, openProjects, openModels) else CompactWorkspace(layout.pane, ws, openProjects, openModels)
        }
    }
}

@Composable
private fun CompactNav(current: Pane, onSelect: (Pane) -> Unit) {
    NavigationBar {
        Pane.entries.forEach { p ->
            NavigationBarItem(
                selected = current == p, onClick = { onSelect(p) },
                icon = { Icon(p.icon, null) }, label = { Text(p.label) },
            )
        }
    }
}

@Composable
private fun CompactWorkspace(pane: Pane, ws: WorkspaceViewModel, onOpenProjects: () -> Unit, onOpenModels: () -> Unit) {
    val holder = rememberSaveableStateHolder()
    holder.SaveableStateProvider(pane.name) {
        when (pane) {
            Pane.AGENT -> AgentPanel(onOpenModels = onOpenModels)
            Pane.EDITOR -> EditorPanel(ws = ws)
            Pane.FILES -> FilesPanel(onOpenProjects = onOpenProjects, onOpenFile = ws::openFile)
            Pane.TERMINAL -> TerminalPanel()
        }
    }
}

@Composable
private fun WideWorkspace(layout: LayoutState, ws: WorkspaceViewModel, onOpenProjects: () -> Unit, onOpenModels: () -> Unit) {
    val surface = MaterialTheme.colorScheme.surface
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (layout.showLeft) {
                AgentPanel(
                    Modifier.width(layout.leftWidthDp.dp).fillMaxHeight().background(surface),
                    onOpenModels = onOpenModels,
                )
                Divider(vertical = true, onDragDp = ws::resizeLeft)
            }
            EditorPanel(Modifier.weight(1f), ws = ws)
            if (layout.showRight) {
                Divider(vertical = true, onDragDp = ws::resizeRight)
                FilesPanel(
                    Modifier.width(layout.rightWidthDp.dp).fillMaxHeight().background(surface),
                    onOpenProjects = onOpenProjects, onOpenFile = ws::openFile,
                )
            }
        }
        if (layout.showBottom) {
            Divider(vertical = false, onDragDp = ws::resizeBottom)
            BottomPanel(Modifier.height(layout.bottomHeightDp.dp).fillMaxWidth().background(surface), layout.bottomTab, ws::selectBottomTab)
        }
    }
}

/** Hardware keyboard shortcuts for tablets and keyboard cases. */
private fun handleShortcut(e: KeyEvent, ws: WorkspaceViewModel, wide: Boolean): Boolean {
    if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return false
    when (e.key) {
        Key.One -> ws.showPane(Pane.AGENT)
        Key.Two -> ws.showPane(Pane.EDITOR)
        Key.Three -> ws.showPane(Pane.FILES)
        Key.Four, Key.Grave -> ws.openTerminal(wide)
        Key.B -> ws.toggleLeft()
        Key.E -> ws.toggleRight()
        Key.J -> ws.toggleBottom()
        else -> return false
    }
    return true
}

/** A drag handle between panes. [onDragDp] receives the drag delta in dp. */
@Composable
private fun Divider(vertical: Boolean, onDragDp: (Float) -> Unit) {
    val density = LocalDensity.current
    val state = rememberDraggableState { px -> onDragDp(with(density) { px.toDp().value }) }
    val thickness: Dp = 6.dp
    val color = MaterialTheme.colorScheme.outlineVariant
    Box(
        (if (vertical) Modifier.width(thickness).fillMaxHeight() else Modifier.height(thickness).fillMaxWidth())
            .background(color)
            .draggable(state, if (vertical) Orientation.Horizontal else Orientation.Vertical),
    )
}

private fun engineLabel(s: EngineState) = when (s) {
    is EngineState.Running -> "Engine ${s.version}"
    EngineState.Starting -> "Engine starting"
    is EngineState.Provisioning -> "Setting up"
    EngineState.NotInstalled -> "Engine off"
    is EngineState.Crashed -> "Engine stopped"
    is EngineState.Unsupported -> "Engine unavailable"
}
