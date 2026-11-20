package ai.engiloop.app.ui.projects

import ai.engiloop.app.EngiLoopApplication
import ai.engiloop.app.data.ProjectEntity
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProjectsViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as EngiLoopApplication).container
    private val repo = c.projects

    val active: StateFlow<List<ProjectEntity>> = repo.observe(false).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val archived: StateFlow<List<ProjectEntity>> = repo.observe(true).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val current: StateFlow<ProjectEntity?> = combine(c.preferences.currentProjectId, active) { id, list -> list.firstOrNull { it.id == id } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _busy = MutableStateFlow<String?>(null)
    /** A description of the running operation, e.g. "Cloning…", or null. */
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init { viewModelScope.launch { runCatching { repo.syncWithDisk() } } }

    fun dirOf(p: ProjectEntity) = repo.dirOf(p)
    fun guestPathOf(p: ProjectEntity) = repo.guestPathOf(p)

    fun open(p: ProjectEntity) = viewModelScope.launch { repo.markOpened(p); c.preferences.setCurrentProject(p.id) }
    fun create(name: String) = run("Creating…") { checkPlan(); open(repo.create(name)) }
    fun importZip(uri: Uri, name: String) = run("Importing ZIP…") { checkPlan(); open(repo.importZip(uri, name)) }
    fun clone(url: String) = run("Cloning…") { checkPlan(); open(repo.clone(url)) }

    private fun checkPlan() = ai.engiloop.app.billing.PlanGate.projects(active.value.size + archived.value.size, c.account.tier.value)
    fun rename(p: ProjectEntity, name: String) = run(null) { repo.rename(p, name) }
    fun setArchived(p: ProjectEntity, archived: Boolean) = run(null) {
        repo.setArchived(p, archived)
        if (archived && current.value?.id == p.id) c.preferences.setCurrentProject(null)
    }
    fun delete(p: ProjectEntity) = run("Deleting…") {
        if (current.value?.id == p.id) c.preferences.setCurrentProject(null)
        repo.delete(p)
    }
    fun clearError() { _error.value = null }

    private fun run(label: String?, block: suspend () -> Unit) = viewModelScope.launch {
        _busy.value = label
        runCatching { block() }.onFailure { _error.value = it.message ?: it.javaClass.simpleName }
        _busy.value = null
    }
}
