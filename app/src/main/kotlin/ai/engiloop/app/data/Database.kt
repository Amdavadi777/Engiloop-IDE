package ai.engiloop.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** How a project came to exist; shown in the project list. */
enum class ProjectSource { CREATED, ZIP, GIT, FOUND }

/**
 * Project metadata only. Source files live on disk under the projects folder and are
 * never stored in the database (spec 18, 24).
 */
@Entity(tableName = "projects", indices = [Index(value = ["folder"], unique = true)])
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Folder under the projects root; also the path inside the guest: /workspace/<folder>. */
    val folder: String,
    val source: ProjectSource,
    val remoteUrl: String? = null,
    val createdAt: Long,
    val lastOpenedAt: Long,
    val archived: Boolean = false,
)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects WHERE archived = :archived ORDER BY lastOpenedAt DESC")
    fun observe(archived: Boolean): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: Long): ProjectEntity?

    @Query("SELECT folder FROM projects")
    suspend fun folders(): List<String>

    @Insert
    suspend fun insert(project: ProjectEntity): Long

    @Update
    suspend fun update(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [ProjectEntity::class], version = 1, exportSchema = true)
abstract class EngiLoopDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao

    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, EngiLoopDatabase::class.java, "engiloop.db").build()
    }
}
