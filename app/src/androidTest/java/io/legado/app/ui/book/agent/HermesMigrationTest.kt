package io.legado.app.ui.book.agent

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.DatabaseMigrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HermesMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test
    fun migrationKeepsOlderChatsLocalAndPersistsHermesMetadata() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "hermes-migration-test"
        context.deleteDatabase(name)
        try {
            helper.createDatabase(name, 86).use {
                it.execSQL("""
                    insert into aiConversations
                    (id, title, messagesJson, turnsJson, supplierId, personaId, personaName, personaPrompt, createdAt, updatedAt)
                    values ('legacy', '旧会话', '[]', '[]', 4, 0, '', '原提示词', 1, 2)
                """.trimIndent())
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(*DatabaseMigrations.migrations).build()
            try {
                val dao = db.aiConversationDao
                val legacy = checkNotNull(dao.get("legacy"))
                assertEquals("原提示词", legacy.personaPrompt)
                assertNull(legacy.hermesStateJson)
                assertFalse(checkNotNull(dao.summary("legacy")).isHermes)
                val metadata = """{"protocol":"RUNS","sessionId":"session-1"}"""
                dao.saveSnapshot(legacy.copy(id = "cloud", hermesStateJson = metadata))
                assertEquals(metadata, dao.get("cloud")?.hermesStateJson)
                assertTrue(checkNotNull(dao.summary("cloud")).isHermes)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
