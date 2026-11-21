package ai.engiloop.app.ui.editor

import ai.engiloop.app.container
import ai.engiloop.core.editor.OpenResult
import ai.engiloop.core.editor.TextFiles
import ai.engiloop.core.editor.UnifiedPatch
import ai.engiloop.core.engine.FileDiffInfo
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** What the editor surface shows for the active tab. */
sealed interface EditorDoc {
    data object Empty : EditorDoc
    data object Loading : EditorDoc
    data class Text(val file: File, val text: String) : EditorDoc
    data class Problem(val file: File, val message: String) : EditorDoc
    data class Diff(val title: String, val original: String, val modified: String, val name: String) : EditorDoc
    data class Patch(val title: String, val patch: String) : EditorDoc
}

sealed interface ChangesState {
    data object Idle : ChangesState
    data object Loading : ChangesState
    data class Loaded(val files: List<FileDiffInfo>) : ChangesState
    data class Failed(val message: String) : ChangesState
}

/**
 * Editor state (spec 9): loads files safely, writes them atomically, tracks which tabs
 * have unsaved changes, and builds review diffs from the engine's git working-tree diff.
 */
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = app.container.engine

    private val _doc = MutableStateFlow<EditorDoc>(EditorDoc.Empty)
    val doc: StateFlow<EditorDoc> = _doc.asStateFlow()
    private val _dirty = MutableStateFlow<Set<String>>(emptySet())
    val dirty: StateFlow<Set<String>> = _dirty.asStateFlow()
    private val _cursor = MutableStateFlow(1 to 1)
    val cursor: StateFlow<Pair<Int, Int>> = _cursor.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _changes = MutableStateFlow<ChangesState>(ChangesState.Idle)
    val changes: StateFlow<ChangesState> = _changes.asStateFlow()

    private val bom = ConcurrentHashMap<String, Boolean>()

    fun show(file: File?) {
        if (file == null) { _doc.value = EditorDoc.Empty; return }
        _doc.value = EditorDoc.Loading
        viewModelScope.launch {
            _doc.value = when (val r = withContext(Dispatchers.IO) { TextFiles.read(file, getApplication<Application>().container.performance.value.editorMaxBytes) }) {
                is OpenResult.Text -> { bom[file.path] = r.hadBom; EditorDoc.Text(file, r.text) }
                is OpenResult.Binary -> EditorDoc.Problem(file, "${file.name} is not UTF-8 text, so it is not opened here to avoid corrupting it.")
                is OpenResult.TooLarge -> EditorDoc.Problem(file, "${file.name} is ${r.bytes / 1024} KB. Files over ${r.limit / 1024 / 1024} MB are not opened, to keep the editor responsive.")
                is OpenResult.Failed -> EditorDoc.Problem(file, r.message)
            }
        }
    }

    fun setDirty(path: String, dirty: Boolean) = _dirty.update { if (dirty) it + path else it - path }
    fun setCursor(line: Int, col: Int) { _cursor.value = line to col }
    fun clearMessage() { _message.value = null }

    /** Writes the file; [onSaved] runs on the main thread only when the write succeeded. */
    fun save(path: String, text: String, onSaved: (String) -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { TextFiles.write(File(path), text, bom[path] == true) }
                onSaved(path)
            } catch (e: IOException) {
                _message.value = "Could not save ${File(path).name}: ${e.message}"
            }
        }
    }

    /** Asks the engine for uncommitted changes in the project (needs a git repo). */
    fun loadChanges(guestDirectory: String) {
        val client = engine.client
        if (client == null) { _changes.value = ChangesState.Failed("Start the engine to review changes."); return }
        _changes.value = ChangesState.Loading
        viewModelScope.launch {
            _changes.value = try {
                ChangesState.Loaded(client.workingChanges(guestDirectory).filter { it.more != true })
            } catch (e: IOException) {
                ChangesState.Failed("Could not read changes. The project may not be a git repository yet. (${e.message})")
            }
        }
    }

    /** Opens a side-by-side review of one changed file. Falls back to the raw patch if it no longer applies. */
    fun review(projectDir: File, change: FileDiffInfo) {
        _doc.value = EditorDoc.Loading
        viewModelScope.launch {
            val file = File(projectDir, change.file)
            val current = withContext(Dispatchers.IO) {
                if (change.status == "deleted" || !file.isFile) "" else (TextFiles.read(file) as? OpenResult.Text)?.text
            }
            val original = current?.let { UnifiedPatch.original(it, change.patch) }
            _doc.value = if (current != null && original != null) {
                EditorDoc.Diff("${change.file} (+${change.additions} -${change.deletions})", original, current, file.name)
            } else {
                EditorDoc.Patch(change.file, change.patch)
            }
        }
    }
}
