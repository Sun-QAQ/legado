package io.legado.app.ui.book.agent

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.DatabaseMigrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiModelConfigMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migrationPreservesLegacyModelsAndAllowsExplicitEmptySelection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "ai-model-config-migration-test"
        context.deleteDatabase(databaseName)
        try {
            helper.createDatabase(databaseName, 90).use {
                it.execSQL("""
                    INSERT INTO aiSources (id, name, baseUrl, apiKey, model, enabled, models, lastUpdateTime, modelThinking)
                    VALUES (1, 'test', '', '', 'default', 1, '["alternate"]', 1, '{"alternate":{"mode":"disabled"}}')
                """.trimIndent())
            }
            val database = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
                .addMigrations(*DatabaseMigrations.migrations).build()
            try {
                val dao = database.aiSourceDao
                val source = requireNotNull(dao.get(1L))
                assertNull(source.enabledModels)
                assertEquals(listOf("default", "alternate"), source.getConversationModels())
                assertEquals("disabled", source.getModelThinking("alternate").mode)
                dao.update(source.copy(enabledModels = "[]"))
                assertEquals(emptyList<String>(), dao.get(1L)?.getConversationModels())
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(databaseName)
        }
    }
}
