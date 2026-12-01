package io.legado.app

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.DatabaseMigrations
import io.legado.app.data.entities.AiPersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiPersonaAvatarMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        AppDatabase::class.java.canonicalName,
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrationPreservesPersonasAndTheirNewAvatarsCanBeBackedUp() {
        val context = instrumentation.targetContext
        val dbName = "ai-persona-avatar-migration"
        context.deleteDatabase(dbName)
        try {
            helper.createDatabase(dbName, 87).use {
                it.execSQL("INSERT INTO aiPersonas (id, name, prompt, lastUpdateTime) VALUES (1, 'Original', 'Prompt', 123)")
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                .addMigrations(*DatabaseMigrations.migrations)
                .build()
            try {
                val dao = db.aiPersonaDao
                val existing = requireNotNull(dao.get(1))
                assertEquals("Original", existing.name)
                assertEquals("Prompt", existing.prompt)
                assertEquals(123L, existing.lastUpdateTime)
                assertNull(existing.avatar)

                dao.insert(existing.copy(avatar = "custom-thumbnail"))
                dao.insert(AiPersona(id = AiPersona.DEFAULT_ID, avatar = "built-in-thumbnail"))
                assertEquals(listOf(1L), dao.all.map { it.id })
                assertEquals(
                    mapOf(0L to "built-in-thumbnail", 1L to "custom-thumbnail"),
                    dao.allForBackup().associate { it.id to it.avatar }
                )
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }
}
