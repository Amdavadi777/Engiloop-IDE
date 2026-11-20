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
