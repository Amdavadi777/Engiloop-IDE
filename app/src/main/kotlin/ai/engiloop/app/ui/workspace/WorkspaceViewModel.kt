package ai.engiloop.app.ui.workspace

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

enum class Pane { AGENT, EDITOR, FILES, TERMINAL }

enum class BottomTab(val label: String) { TERMINAL("Terminal"), PROBLEMS("Problems"), OUTPUT("Output"), LOGS("Logs"), BUILD("Build"), GIT("Git") }

data class LayoutState(
    val pane: Pane = Pane.AGENT,
    val showLeft: Boolean = true,
    val showRight: Boolean = true,
    val showBottom: Boolean = false,
    val bottomTab: BottomTab = BottomTab.TERMINAL,
    val leftWidthDp: Float = 360f,
    val rightWidthDp: Float = 260f,
    val bottomHeightDp: Float = 220f,
)

data class EditorTabs(val open: List<File> = emptyList(), val active: File? = null)

/**
 * Shared workspace state (spec 6): which pane is visible on phones, which panels are
 * shown on tablets, panel sizes and open editor tabs. Living in a ViewModel keeps it
 * across rotation, folding and switching between phone and tablet layouts.
 */
class WorkspaceViewModel : ViewModel() {
    private val _layout = MutableStateFlow(LayoutState())
    val layout: StateFlow<LayoutState> = _layout.asStateFlow()
    private val _tabs = MutableStateFlow(EditorTabs())
    val tabs: StateFlow<EditorTabs> = _tabs.asStateFlow()
    private var mediumDefaultsApplied = false

    fun showPane(p: Pane) = _layout.update { it.copy(pane = p) }
    fun toggleLeft() = _layout.update { it.copy(showLeft = !it.showLeft) }
    fun toggleRight() = _layout.update { it.copy(showRight = !it.showRight) }
    fun toggleBottom() = _layout.update { it.copy(showBottom = !it.showBottom) }
    fun resizeLeft(deltaDp: Float) = _layout.update { it.copy(leftWidthDp = (it.leftWidthDp + deltaDp).coerceIn(240f, 640f)) }
    fun resizeRight(deltaDp: Float) = _layout.update { it.copy(rightWidthDp = (it.rightWidthDp - deltaDp).coerceIn(180f, 480f)) }
    fun resizeBottom(deltaDp: Float) = _layout.update { it.copy(bottomHeightDp = (it.bottomHeightDp - deltaDp).coerceIn(120f, 520f)) }
    fun selectBottomTab(t: BottomTab) = _layout.update { it.copy(bottomTab = t) }

    /** Opens the terminal wherever it lives in the current layout. */
    fun openTerminal(wide: Boolean) = _layout.update {
        if (wide) it.copy(showBottom = true, bottomTab = BottomTab.TERMINAL) else it.copy(pane = Pane.TERMINAL)
    }

    /** On medium widths (foldables, small tablets) three panels are too narrow, so files start hidden. */
    fun applyMediumDefaults() {
        if (mediumDefaultsApplied) return
        mediumDefaultsApplied = true
        _layout.update { it.copy(showRight = false) }
    }

    fun openFile(f: File) {
        _tabs.update { t -> t.copy(open = if (f in t.open) t.open else t.open + f, active = f) }
        _layout.update { it.copy(pane = Pane.EDITOR) }
    }

    fun activate(f: File) = _tabs.update { it.copy(active = f) }

    fun close(f: File) = _tabs.update { t ->
        val open = t.open - f
        t.copy(open = open, active = if (t.active == f) open.lastOrNull() else t.active)
    }
}
