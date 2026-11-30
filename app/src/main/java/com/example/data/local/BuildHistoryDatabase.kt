package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.domain.model.BuildRecord
import com.example.domain.model.ImportedProjectRecord
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "build_records")
data class BuildRecordEntity(
    @PrimaryKey val id: String,
    val createdAtEpochMs: Long,
    val stageName: String,
    val isActive: Boolean,
    val payloadJson: String,
)

@Entity(tableName = "imported_projects")
data class ImportedProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val zipSha256: String,
    val importedAtEpochMs: Long,
    val lastAnalyzedAtEpochMs: Long,
    val payloadJson: String,
)

@Dao
interface BuildRecordDao {
    @Query("SELECT * FROM build_records ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<BuildRecordEntity>>

    @Query("SELECT * FROM build_records WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<BuildRecordEntity?>

    @Query("SELECT * FROM build_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BuildRecordEntity?

    @Query("SELECT * FROM build_records WHERE isActive = 1 ORDER BY createdAtEpochMs DESC LIMIT 1")
    suspend fun getLatestActive(): BuildRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BuildRecordEntity)

    @Query("DELETE FROM build_records WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM build_records")
    suspend fun clearAll()
}

@Dao
interface ImportedProjectDao {
    @Query("SELECT * FROM imported_projects ORDER BY lastAnalyzedAtEpochMs DESC")
    fun observeAll(): Flow<List<ImportedProjectEntity>>

    @Query("SELECT * FROM imported_projects WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<ImportedProjectEntity?>

    @Query("SELECT * FROM imported_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ImportedProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ImportedProjectEntity)

    @Query("DELETE FROM imported_projects WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM imported_projects")
    suspend fun clearAll()
}

@Database(
    entities = [BuildRecordEntity::class, ImportedProjectEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class BuildHistoryDatabase : RoomDatabase() {
    abstract fun buildRecordDao(): BuildRecordDao
    abstract fun importedProjectDao(): ImportedProjectDao

    companion object {
        @Volatile
        private var instance: BuildHistoryDatabase? = null

        fun getInstance(context: Context): BuildHistoryDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    BuildHistoryDatabase::class.java,
                    "cloud_apk_builder_history.db",
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}

class BuildHistoryRepository(context: Context) {

    private val dao = BuildHistoryDatabase.getInstance(context).buildRecordDao()
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(BuildRecord::class.java)

    val allBuildsFlow: Flow<List<BuildRecord>> = dao.observeAll().map { entities ->
        entities.mapNotNull { decode(it.payloadJson) }
    }

    fun observeBuild(id: String): Flow<BuildRecord?> = dao.observeById(id).map { entity ->
        entity?.let { decode(it.payloadJson) }
    }

    suspend fun getBuild(id: String): BuildRecord? = dao.getById(id)?.let { decode(it.payloadJson) }

    suspend fun getLatestActiveBuild(): BuildRecord? = dao.getLatestActive()?.let { decode(it.payloadJson) }

    suspend fun saveBuild(record: BuildRecord) {
        val active = record.stage.name in setOf("PREPARING", "QUEUED", "BUILDING", "DOWNLOADING")
        val json = adapter.toJson(record)
        dao.upsert(
            BuildRecordEntity(
                id = record.id,
                createdAtEpochMs = record.createdAtEpochMs,
                stageName = record.stage.name,
                isActive = active,
                payloadJson = json,
            ),
        )
    }

    suspend fun deleteBuild(id: String) = dao.deleteById(id)

    suspend fun clearAll() = dao.clearAll()

    private fun decode(json: String): BuildRecord? = runCatching { adapter.fromJson(json) }.getOrNull()
}

class ProjectRepository(context: Context) {

    private val dao = BuildHistoryDatabase.getInstance(context).importedProjectDao()
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(ImportedProjectRecord::class.java)

    val allProjectsFlow: Flow<List<ImportedProjectRecord>> = dao.observeAll().map { entities ->
        entities.mapNotNull { decode(it.payloadJson) }
    }

    fun observeProject(id: String): Flow<ImportedProjectRecord?> = dao.observeById(id).map { entity ->
        entity?.let { decode(it.payloadJson) }
    }

    suspend fun getProject(id: String): ImportedProjectRecord? = dao.getById(id)?.let { decode(it.payloadJson) }

    suspend fun saveProject(project: ImportedProjectRecord) {
        dao.upsert(
            ImportedProjectEntity(
                id = project.id,
                name = project.name,
                zipSha256 = project.zipSha256,
                importedAtEpochMs = project.importedAtEpochMs,
                lastAnalyzedAtEpochMs = project.lastAnalyzedAtEpochMs,
                payloadJson = adapter.toJson(project),
            ),
        )
    }

    suspend fun deleteProject(id: String) = dao.deleteById(id)

    suspend fun clearAll() = dao.clearAll()

    private fun decode(json: String): ImportedProjectRecord? = runCatching { adapter.fromJson(json) }.getOrNull()
}
