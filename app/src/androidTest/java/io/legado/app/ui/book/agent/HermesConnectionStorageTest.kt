package io.legado.app.ui.book.agent

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HermesConnectionStorageTest {
    @Test
    fun existingConnectionCanBeRenamedAndKeepsItsIdentityBesideAnotherConnection() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(target.cacheDir, "hermes-storage-${UUID.randomUUID()}")
        check(directory.mkdir())
        val context = object : ContextWrapper(target) {
            override fun getNoBackupFilesDir(): File = directory
        }
        val file = File(directory, "hermes-connection.json")
        try {
            file.writeText("""
                {"url":"https://legacy.example/","token":"test-legacy","protocol":"RUNS",
                "credentialId":"legacy-credential","webKey":"eeeabb2c-3df0-4af2-84ae-6c28d3cebe50"}
            """.trimIndent())
            val original = HermesConnectionStore.readAll(context).single()
            val named = HermesConnection.create(
                original.url.toString(), original.token, original.protocol, original, true, "工作"
            )
            HermesConnectionStore.save(context, named, original.id)
            val added = HermesConnection.create(
                "https://personal.example/", "test-personal", HermesProtocol.RESPONSES, null, true, "私人"
            )
            HermesConnectionStore.save(context, added, previousId = null)

            assertEquals(listOf("工作", "私人"), HermesConnectionStore.readAll(context).map { it.name })
            assertEquals("工作", HermesConnectionStore.read(context, original.id)?.name)
            assertEquals(original.id, HermesConnectionStore.webConnectionId(context, original.webKey))
            assertEquals(added.id, HermesConnectionStore.webConnectionId(context, added.webKey))

            HermesConnectionStore.delete(context, original.id)
            assertNull(HermesConnectionStore.read(context, original.id))
            assertNull(HermesConnectionStore.webConnectionId(context, original.webKey))
            assertEquals(added.id, HermesConnectionStore.readAll(context).single().id)
        } finally {
            file.delete()
            directory.delete()
        }
    }
}
