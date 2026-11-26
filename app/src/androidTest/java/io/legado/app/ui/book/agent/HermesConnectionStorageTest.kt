package io.legado.app.ui.book.agent

import android.app.Application
import android.content.ContextWrapper
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.constant.PreferKey
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HermesConnectionStorageTest {
    @Test
    fun remembersTheSelectedAgentWhenRestartingWithoutMessages() = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = target.defaultSharedPreferences
        val oldConversation = preferences.getString(PreferKey.aiConversationId, null)
        val oldConnection = preferences.getString(PreferKey.aiHermesConnectionId, null)
        val fixture = HermesConnection.create(
            "https://hermes-selection.example/", "test-selection", HermesProtocol.RESPONSES, null,
            name = "选择记忆测试"
        )
        try {
            HermesConnectionStore.save(target, fixture, previousId = null)
            preferences.edit {
                putString(PreferKey.aiConversationId, "")
                remove(PreferKey.aiHermesConnectionId)
            }

            val initial = restoreAgent(target.applicationContext as Application)
            withContext(Dispatchers.Main) { initial.switchAgent(fixture.id) }
            assertEquals(fixture.id, preferences.getString(PreferKey.aiHermesConnectionId, null))
            assertNull(initial.currentConversationId.value)
            assertEquals(emptyList<AgentMessage>(), initial.messages.value)

            val restarted = restoreAgent(target.applicationContext as Application)
            assertEquals(fixture.id, restarted.hermes.value?.connectionId)
            assertEquals(HermesProtocol.RESPONSES, restarted.hermes.value?.protocol)
            assertNull(restarted.currentConversationId.value)

            withContext(Dispatchers.Main) { restarted.switchAgent(null) }
            assertNull(restoreAgent(target.applicationContext as Application).hermes.value)

            preferences.edit { putString(PreferKey.aiHermesConnectionId, fixture.id) }
            HermesConnectionStore.delete(target, fixture.id)
            assertNull(restoreAgent(target.applicationContext as Application).hermes.value)
            assertNull(preferences.getString(PreferKey.aiHermesConnectionId, null))
        } finally {
            preferences.edit {
                putString(PreferKey.aiConversationId, oldConversation)
                putString(PreferKey.aiHermesConnectionId, oldConnection)
            }
            if (HermesConnectionStore.read(target, fixture.id) != null) {
                HermesConnectionStore.delete(target, fixture.id)
            }
        }
    }

    private suspend fun restoreAgent(application: Application) = AgentViewModel(
        application, restoreLatestConversation = false
    ).also { it.startConversationHistory()?.join() }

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
