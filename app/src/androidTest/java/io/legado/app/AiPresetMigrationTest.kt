package io.legado.app

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.DatabaseMigrations
import io.legado.app.data.entities.AiPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiPresetMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java.canonicalName,
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrationPreservesPersonaAndSupportsPresetPersistence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "ai-preset-migration-test"
        context.deleteDatabase(dbName)
        helper.createDatabase(dbName, 83).apply {
            execSQL("INSERT INTO aiPersonas (id, name, prompt, lastUpdateTime) VALUES (101, '原人格', '原系统提示词', 1)")
            close()
        }
        try {
            withDatabase(dbName) { db ->
                assertEquals("原系统提示词", db.aiPersonaDao.get(101)?.prompt)
                assertEquals(emptyList<AiPreset>(), db.aiPresetDao.all)
                db.aiPresetDao.insert(AiPreset(201, "简洁", "简洁回答", 2))
            }
            withDatabase(dbName) { db ->
                assertEquals("简洁回答", db.aiPresetDao.get(0, 201)?.prompt)
                db.aiPresetDao.insert(AiPreset(201, "简洁", "三句话回答", 3))
                assertEquals(1, db.aiPresetDao.all.size)
                assertEquals("三句话回答", db.aiPresetDao.get(0, 201)?.prompt)
                db.aiPresetDao.delete(0, 201)
                assertNull(db.aiPresetDao.get(0, 201))
                assertEquals("原系统提示词", db.aiPersonaDao.get(101)?.prompt)
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun copiesSharedPresetsToEachExistingPersonaAndKeepsTheirCopiesIndependent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "ai-persona-preset-migration-test"
        context.deleteDatabase(dbName)
        try {
            helper.createDatabase(dbName, 88).use { db ->
                db.execSQL("INSERT INTO aiPersonas (id, name, prompt, lastUpdateTime) VALUES (101, '甲', '人格甲', 1), (102, '乙', '人格乙', 2)")
                db.execSQL("INSERT INTO aiPresets (id, name, prompt, lastUpdateTime) VALUES (201, '简洁', '简洁回答', 3)")
            }
            withDatabase(dbName) { db ->
                val dao = db.aiPresetDao
                assertEquals(setOf(0L, 101L, 102L), dao.all.map { it.personaId }.toSet())
                assertEquals("简洁回答", dao.get(0, 201)?.prompt)
                assertEquals("简洁回答", dao.get(101, 201)?.prompt)
                assertEquals("简洁回答", dao.get(102, 201)?.prompt)
                assertNull(dao.get(103, 201))

                dao.insert(checkNotNull(dao.get(101, 201)).copy(prompt = "用三句话回答"))
                dao.delete(102, 201)
                assertEquals("用三句话回答", dao.get(101, 201)?.prompt)
                assertEquals("简洁回答", dao.get(0, 201)?.prompt)
                assertNull(dao.get(102, 201))
                assertEquals("人格乙", db.aiPersonaDao.get(102)?.prompt)
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    private fun withDatabase(name: String, block: (AppDatabase) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*DatabaseMigrations.migrations)
            .build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }
}
