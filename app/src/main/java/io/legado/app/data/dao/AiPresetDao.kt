package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.legado.app.data.entities.AiPreset
import kotlinx.coroutines.flow.Flow

@Dao
interface AiPresetDao {
    @Query("select * from aiPresets where personaId = :personaId order by lastUpdateTime desc, id desc")
    fun observeAll(personaId: Long): Flow<List<AiPreset>>

    @get:Query("select * from aiPresets order by lastUpdateTime desc, id desc, personaId")
    val all: List<AiPreset>

    @Query("select * from aiPresets where personaId = :personaId and id = :id")
    fun get(personaId: Long, id: Long): AiPreset?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg preset: AiPreset)

    @Query("delete from aiPresets where personaId = :personaId and id = :id")
    fun delete(personaId: Long, id: Long)
}
