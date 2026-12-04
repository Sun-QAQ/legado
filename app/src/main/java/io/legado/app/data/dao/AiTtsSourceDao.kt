package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import io.legado.app.data.entities.AiTtsSource
import kotlinx.coroutines.flow.Flow

@Dao
interface AiTtsSourceDao {

    @Query("SELECT * FROM aiTtsSources ORDER BY name COLLATE NOCASE, id")
    fun observeAll(): Flow<List<AiTtsSource>>

    @Query("SELECT * FROM aiTtsSources ORDER BY name COLLATE NOCASE, id")
    fun all(): List<AiTtsSource>

    @Query("SELECT * FROM aiTtsSources WHERE id = :id")
    suspend fun get(id: String): AiTtsSource?

    @Query("SELECT * FROM aiTtsSources ORDER BY (id = :preferredId) DESC, name COLLATE NOCASE, id LIMIT 1")
    suspend fun active(preferredId: String): AiTtsSource?

    @Upsert
    suspend fun save(source: AiTtsSource)

    @Upsert
    fun restore(sources: List<AiTtsSource>)

    @Delete
    suspend fun delete(source: AiTtsSource)
}
