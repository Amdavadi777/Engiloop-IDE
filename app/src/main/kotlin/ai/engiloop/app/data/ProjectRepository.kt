package ai.engiloop.app.data

import ai.engiloop.app.engine.EngineController
import ai.engiloop.app.runtime.RuntimePaths
import ai.engiloop.core.engine.EngineLaunchSpec
import ai.engiloop.core.project.GitUrls
import ai.engiloop.core.project.ProjectNames
import ai.engiloop.core.project.ZipImport
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Local project management (spec 18). Every operation acts on real folders; nothing is
 * deleted without the caller having confirmed it, and app updates never touch this folder.
 */
class ProjectRepository(
    private val context: Context,
    private val paths: RuntimePaths,
    private val dao: ProjectDao,
    private val engine: EngineController,
) {
    fun observe(archived: Boolean = false) = dao.observe(archived)

    fun dirOf(p: ProjectEntity) = File(paths.projects, p.folder)
    fun guestPathOf(p: ProjectEntity) = "${EngineLaunchSpec.GUEST_WORKSPACE}/${p.folder}"

    /** Registers folders that exist on disk but not in the database (e.g. created by the agent). */
    suspend fun syncWithDisk() = withContext(Dispatchers.IO) {
        paths.projects.mkdirs()
        val known = dao.folders().toSet()
        paths.projects.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty()
            .filter { it.name !in known }
            .forEach { dao.insert(entity(it.name, it.name, ProjectSource.FOUND)) }
    }

    suspend fun create(name: String): ProjectEntity = withContext(Dispatchers.IO) {
        val folder = ProjectNames.uniqueFolder(paths.projects, name)
        if (!File(paths.projects, folder).mkdirs()) throw IOException("Could not create the project folder.")
        insert(entity(name.trim(), folder, ProjectSource.CREATED))
    }

    suspend fun importZip(uri: Uri, name: String): ProjectEntity = withContext(Dispatchers.IO) {
        val folder = ProjectNames.uniqueFolder(paths.projects, name)
        val dir = File(paths.projects, folder)
        try {
            context.contentResolver.openInputStream(uri)?.use { ZipImport.extract(it, dir) }
                ?: throw IOException("Could not open the ZIP file.")
            ZipImport.flattenSingleRoot(dir)
        } catch (e: Exception) {
            dir.deleteRecursively() // only the half-written new folder, never an existing project
            throw e
        }
        insert(entity(name.trim(), folder, ProjectSource.ZIP))
    }

    /** Clones with the userland's git, so it needs the runtime installed. */
    suspend fun clone(url: String): ProjectEntity {
        if (!GitUrls.isAllowed(url)) throw IOException("Use a plain https:// Git URL without credentials.")
        val folder = withContext(Dispatchers.IO) { ProjectNames.uniqueFolder(paths.projects, GitUrls.folderName(url)) }
        val r = engine.runGuest(listOf("/usr/bin/git", "clone", "--", url.trim(), "${EngineLaunchSpec.GUEST_WORKSPACE}/$folder"), timeoutMs = 15 * 60_000)
        if (r.exitCode != 0) {
            withContext(Dispatchers.IO) { File(paths.projects, folder).deleteRecursively() }
            throw IOException("git clone failed: ${r.output.lines().takeLast(3).joinToString(" ")}")
        }
        return insert(entity(GitUrls.folderName(url), folder, ProjectSource.GIT, url.trim()))
    }

    /** Renames the display name only; the folder keeps its name so agent sessions keep working. */
    suspend fun rename(p: ProjectEntity, name: String) = dao.update(p.copy(name = name.trim()))

    suspend fun setArchived(p: ProjectEntity, archived: Boolean) = dao.update(p.copy(archived = archived))

    suspend fun markOpened(p: ProjectEntity) = dao.update(p.copy(lastOpenedAt = System.currentTimeMillis()))

    /** Deletes the folder and its record. Callers must confirm with the user first. */
    suspend fun delete(p: ProjectEntity) = withContext(Dispatchers.IO) {
        dirOf(p).deleteRecursively()
        dao.delete(p.id)
    }

    suspend fun get(id: Long) = dao.get(id)

    private suspend fun insert(e: ProjectEntity) = e.copy(id = dao.insert(e))

    private fun entity(name: String, folder: String, source: ProjectSource, url: String? = null): ProjectEntity {
        val now = System.currentTimeMillis()
        return ProjectEntity(name = name, folder = folder, source = source, remoteUrl = url, createdAt = now, lastOpenedAt = now)
    }
}
