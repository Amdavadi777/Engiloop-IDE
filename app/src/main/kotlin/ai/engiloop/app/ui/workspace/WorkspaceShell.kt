package ai.engiloop.app.ui.workspace

import ai.engiloop.app.container
import ai.engiloop.app.diagnostics.DiagnosticsScreen
import ai.engiloop.app.ui.storage.StorageScreen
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
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material.icons.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.mutableFloatStateOf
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

private enum class Pane(val label: String, val icon: ImageVector) {
    AGENT("Agent", Icons.AutoMirrored.Outlined.Chat),
    EDITOR("Editor", Icons.Outlined.Code),
    FILES("Files", Icons.Outlined.FolderOpen),
    TERMINAL("Terminal", Icons.Outlined.Terminal),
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
    var showLeft by rememberSaveable { mutableStateOf(true) }
    var showRight by rememberSaveable { mutableStateOf(true) }
    var showBottom by rememberSaveable { mutableStateOf(false) }
    var pane by rememberSaveable { mutableStateOf(Pane.AGENT) }
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    var storage by rememberSaveable { mutableStateOf(false) }
    var projectsOpen by rememberSaveable { mutableStateOf(false) }
    val projectsVm: ProjectsViewModel = viewModel()
    val project by projectsVm.current.collectAsState()
    if (projectsOpen) {
        Box(Modifier.safeDrawingPadding()) { ProjectsScreen(onClose = { projectsOpen = false }, vm = projectsVm) }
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
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.clickable { projectsOpen = true }) {
                        Text("EngiLoop", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(project?.name ?: "Open a project", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                },
                actions = {
                    AssistChip(onClick = {}, label = { Text(engineLabel(engine)) })
                    if (wide) {
                        IconButton(onClick = { showLeft = !showLeft }) { Icon(Icons.Outlined.ViewSidebar, "Toggle agent panel") }
                        IconButton(onClick = { showBottom = !showBottom }) { Icon(Icons.Outlined.WebAsset, "Toggle bottom panel") }
                        IconButton(onClick = { showRight = !showRight }) { Icon(Icons.Outlined.VerticalSplit, "Toggle files panel") }
                    }
                    IconButton(onClick = { storage = true }) { Icon(Icons.Outlined.Storage, "Storage") }
                    IconButton(onClick = { diagnostics = true }) { Icon(Icons.Outlined.MonitorHeart, "Device diagnostics") }
                    IconButton(onClick = {}, enabled = false) { Icon(Icons.Outlined.Settings, "Settings (not built yet)") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = { if (!wide) CompactNav(pane) { pane = it } },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val openProjects = { projectsOpen = true }
            if (wide) WideWorkspace(showLeft, showRight, showBottom, openProjects) else CompactWorkspace(pane, openProjects)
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
private fun CompactWorkspace(pane: Pane, onOpenProjects: () -> Unit) {
    val holder = rememberSaveableStateHolder()
    holder.SaveableStateProvider(pane.name) {
        when (pane) {
            Pane.AGENT -> AgentPanel()
            Pane.EDITOR -> EditorPanel()
            Pane.FILES -> FilesPanel(onOpenProjects = onOpenProjects)
            Pane.TERMINAL -> TerminalPanel()
        }
    }
}

@Composable
private fun WideWorkspace(showLeft: Boolean, showRight: Boolean, showBottom: Boolean, onOpenProjects: () -> Unit) {
    var leftWidth by rememberSaveable { mutableFloatStateOf(360f) }
    var rightWidth by rememberSaveable { mutableFloatStateOf(260f) }
    var bottomHeight by rememberSaveable { mutableFloatStateOf(220f) }
    val surface = MaterialTheme.colorScheme.surface

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (showLeft) {
                AgentPanel(Modifier.width(leftWidth.dp).fillMaxHeight().background(surface))
                Divider(vertical = true) { leftWidth = (leftWidth + it).coerceIn(240f, 640f) }
            }
            EditorPanel(Modifier.weight(1f))
            if (showRight) {
                Divider(vertical = true) { rightWidth = (rightWidth - it).coerceIn(180f, 480f) }
                FilesPanel(Modifier.width(rightWidth.dp).fillMaxHeight().background(surface), onOpenProjects = onOpenProjects)
            }
        }
        if (showBottom) {
            Divider(vertical = false) { bottomHeight = (bottomHeight - it).coerceIn(120f, 520f) }
            BottomPanel(Modifier.height(bottomHeight.dp).fillMaxWidth().background(surface))
        }
    }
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
