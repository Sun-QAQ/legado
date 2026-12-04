package io.legado.app.ui.book.agent

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.DatabaseMigrations
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.data.entities.AiTtsVoice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiTtsMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migrationPreservesTheOldVoiceAndAllowsAddingNamedVoices() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "ai-tts-voices-migration-test"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 92).use {
                it.execSQL("""
                    INSERT INTO aiTtsSources (id, name, type, apiKey, model, referenceId, url, headers, body)
                    VALUES ('legacy', 'Old Fish', 'fish', 'mock', 's3-pro', 'old-voice', '', '', '')
                """.trimIndent())
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(*DatabaseMigrations.migrations).build()
            try {
                val source = requireNotNull(db.aiTtsSourceDao.get("legacy"))
                assertNull(source.voices)
                val old = source.fishVoices().single()
                assertEquals("old-voice", old.referenceId)
                assertEquals(old.referenceId, source.referenceId)
                val updated = source.copy(voices = listOf(
                    old.copy(name = "Original voice"), AiTtsVoice("new", "Narrator", "new-voice")
                ))
                db.aiTtsSourceDao.save(updated)
                assertEquals(updated, db.aiTtsSourceDao.get("legacy"))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrationKeepsExistingSuppliersAndCreatesEmptyTtsTable() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "ai-tts-migration-test"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 91).use {
                it.execSQL("""
                    INSERT INTO aiSources (id, name, baseUrl, apiKey, model, enabled, models, lastUpdateTime)
                    VALUES (1, 'existing', '', '', 'previous-model', 1, '[]', 1)
                """.trimIndent())
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(*DatabaseMigrations.migrations).build()
            try {
                assertEquals("previous-model", db.aiSourceDao.get(1L)?.model)
                val dao = db.aiTtsSourceDao
                assertNull(dao.active(""))
                val first = AiTtsSource(name = "Alpha")
                val second = AiTtsSource(name = "Bravo", type = AiTtsSource.TYPE_CUSTOM)
                dao.save(first)
                dao.save(second)
                assertEquals(first, dao.active("missing"))
                assertEquals(second, dao.active(second.id))
                dao.delete(second)
                assertEquals(first, dao.active(second.id))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
