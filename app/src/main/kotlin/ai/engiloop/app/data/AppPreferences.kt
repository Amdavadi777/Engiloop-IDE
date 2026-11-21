package ai.engiloop.app.data

import ai.engiloop.core.compat.PerformanceMode
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("engiloop")

/**
 * Small settings live in DataStore. Room arrives with project and session metadata in
 * phase 5, when there is relational data to store.
 */
class AppPreferences(private val context: Context) {
    private val onboardingDone = booleanPreferencesKey("onboarding_done")
    private val mode = stringPreferencesKey("performance_mode")
    private val currentProject = longPreferencesKey("current_project")
    private val model = stringPreferencesKey("default_model")
    private val askCommands = booleanPreferencesKey("ask_before_commands")

    /** Safe mode: the agent asks before shell commands, .env reads and files outside the project. On by default. */
    val askBeforeCommands: Flow<Boolean> = context.dataStore.data.map { it[askCommands] ?: true }
    suspend fun setAskBeforeCommands(on: Boolean) = context.dataStore.edit { it[askCommands] = on }
    suspend fun setPerformanceMode(m: PerformanceMode) = context.dataStore.edit { it[mode] = m.name }

    /** The model new sessions use, as "provider/model". Null lets the engine pick its default. */
    val defaultModel: Flow<String?> = context.dataStore.data.map { it[model] }

    suspend fun setDefaultModel(key: String?) = context.dataStore.edit {
        if (key == null) it.remove(model) else it[model] = key
    }

    val currentProjectId: Flow<Long?> = context.dataStore.data.map { it[currentProject] }

    suspend fun setCurrentProject(id: Long?) = context.dataStore.edit {
        if (id == null) it.remove(currentProject) else it[currentProject] = id
    }

    val onboardingComplete: Flow<Boolean> = context.dataStore.data.map { it[onboardingDone] ?: false }
    val performanceMode: Flow<PerformanceMode?> =
        context.dataStore.data.map { p -> p[mode]?.let { runCatching { PerformanceMode.valueOf(it) }.getOrNull() } }

    suspend fun completeOnboarding(selected: PerformanceMode) = context.dataStore.edit {
        it[onboardingDone] = true
        it[mode] = selected.name
    }
}
