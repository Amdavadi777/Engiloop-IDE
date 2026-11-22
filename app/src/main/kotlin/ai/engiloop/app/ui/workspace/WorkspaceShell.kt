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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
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
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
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
    val activeModel by LocalContext.current.container.preferences.defaultModel.collectAsState(initial = null)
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
                        Text("EngiLoop Studio", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        Text(project?.name ?: "Open a project", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                },
                actions = {
                    AssistChip(onClick = { modelsOpen = true }, label = { Text(engineLabel(engine)) })
                    IconButton(onClick = { agentVm.newSession(); ws.showPane(Pane.AGENT) }) { Icon(Icons.Outlined.AddComment, "New session") }
                    IconButton(onClick = { ws.openTerminal(wide) }) { Icon(Icons.Outlined.Terminal, "Terminal") }
                    if (wide) {
                        IconButton(onClick = ws::toggleLeft) { Icon(Icons.Outlined.FolderOpen, "Toggle Explorer (Ctrl+E)") }
                        IconButton(onClick = ws::toggleBottom) { Icon(Icons.Outlined.WebAsset, "Toggle dev panel (Ctrl+J)") }
                        IconButton(onClick = ws::toggleRight) { Icon(Icons.AutoMirrored.Outlined.Chat, "Toggle AI Agent (Ctrl+B)") }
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
        bottomBar = {
            if (wide) {
                StatusBar(
                    engine = engine,
                    activeModel = activeModel,
                    onOpenModels = { modelsOpen = true },
                    onToggleTerminal = { ws.openTerminal(true) },
                )
            } else {
                CompactNav(layout.pane, ws::showPane)
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val openProjects = { projectsOpen = true }
            val openModels = { modelsOpen = true }
            val openSettings = { settingsOpen = true }
            if (wide) WideWorkspace(layout, ws, openProjects, openModels, openSettings)
            else CompactWorkspace(layout.pane, ws, openProjects, openModels)
        }
    }
}

@Composable
private fun CompactNav(current: Pane, onSelect: (Pane) -> Unit) {
    val items = listOf(Pane.FILES, Pane.EDITOR, Pane.AGENT, Pane.TERMINAL)
    NavigationBar {
        items.forEach { p ->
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
            Pane.FILES -> FilesPanel(onOpenProjects = onOpenProjects, onOpenFile = ws::openFile)
            Pane.EDITOR -> EditorPanel(ws = ws)
            Pane.AGENT -> AgentPanel(onOpenModels = onOpenModels, onOpenFile = ws::openFile)
            Pane.TERMINAL -> TerminalPanel()
        }
    }
}

@Composable
private fun ActivityRail(
    showExplorer: Boolean,
    onToggleExplorer: () -> Unit,
    showAgent: Boolean,
    onToggleAgent: () -> Unit,
    showTerminal: Boolean,
    onToggleTerminal: () -> Unit,
    onOpenProjects: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Surface(
        modifier = Modifier.width(48.dp).fillMaxHeight(),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                IconButton(
                    onClick = onToggleExplorer,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = if (showExplorer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(Icons.Outlined.FolderOpen, "Explorer / Files (Ctrl+E)")
                }
                IconButton(
                    onClick = onToggleAgent,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = if (showAgent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Chat, "AI Agent (Ctrl+B)")
                }
                IconButton(
                    onClick = onToggleTerminal,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = if (showTerminal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(Icons.Outlined.Terminal, "Terminal / DevTools (Ctrl+J)")
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                IconButton(onClick = onOpenModels) {
                    Icon(Icons.Outlined.Tune, "Models & Providers", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onOpenProjects) {
                    Icon(Icons.Outlined.AccountTree, "Projects", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun StatusBar(
    engine: EngineState,
    activeModel: String?,
    onOpenModels: () -> Unit,
    onToggleTerminal: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().height(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.clickable(onClick = onToggleTerminal),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.Terminal, "Terminal", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Terminal", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("UTF-8", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.clickable(onClick = onOpenModels),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        activeModel ?: "Default Model",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        Modifier.size(7.dp).background(
                            when (engine) {
                                is EngineState.Running -> androidx.compose.ui.graphics.Color(0xFF4CAF50)
                                is EngineState.Starting, is EngineState.Provisioning -> androidx.compose.ui.graphics.Color(0xFFFFC107)
                                else -> MaterialTheme.colorScheme.error
                            },
                            CircleShape,
                        )
                    )
                    Text(
                        engineLabel(engine),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun WideWorkspace(
    layout: LayoutState,
    ws: WorkspaceViewModel,
    onOpenProjects: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surface
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            ActivityRail(
                showExplorer = layout.showLeft,
                onToggleExplorer = ws::toggleLeft,
                showAgent = layout.showRight,
                onToggleAgent = ws::toggleRight,
                showTerminal = layout.showBottom,
                onToggleTerminal = ws::toggleBottom,
                onOpenProjects = onOpenProjects,
                onOpenModels = onOpenModels,
                onOpenSettings = onOpenSettings,
            )
            // Left Panel: Files / Explorer
            if (layout.showLeft) {
                FilesPanel(
                    Modifier.width(layout.leftWidthDp.dp).fillMaxHeight().background(surface),
                    onOpenProjects = onOpenProjects,
                    onOpenFile = ws::openFile,
                )
                Divider(vertical = true, onDragDp = ws::resizeLeft)
            }
            // Center Panel: Editor
            EditorPanel(Modifier.weight(1f), ws = ws)
            // Right Panel: AI Agent Assistant
            if (layout.showRight) {
                Divider(vertical = true, onDragDp = ws::resizeRight)
                AgentPanel(
                    Modifier.width(layout.rightWidthDp.dp).fillMaxHeight().background(surface),
                    onOpenModels = onOpenModels,
                    onOpenFile = ws::openFile,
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
        Key.One -> ws.showPane(Pane.FILES)
        Key.Two -> ws.showPane(Pane.EDITOR)
        Key.Three -> ws.showPane(Pane.AGENT)
        Key.Four, Key.Grave -> ws.openTerminal(wide)
        Key.E -> ws.toggleLeft()
        Key.B -> ws.toggleRight()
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
