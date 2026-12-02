package io.legado.app.ui.book.agent

import android.app.Application
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.NoMatchingViewException
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiPreset
import io.legado.app.data.entities.AiSource
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiPersonaPresetTest {
    @Test
    fun eachPersonaSelectsAndUsesItsOwnPresetAcrossActivityRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val previousPreset = prefs.getLong(PreferKey.aiPresetId, 0L)
        val previousPersona = prefs.getLong(PreferKey.aiPersonaId, 0L)
        val hadPreset = prefs.contains(PreferKey.aiPresetId)
        val hadPersona = prefs.contains(PreferKey.aiPersonaId)
        val first = -44201L
        val second = -44202L
        val firstCopy = AiPreset(-44203L, "甲的原预设", "甲的原预设词", personaId = first)
        val secondCopy = firstCopy.copy(name = "乙的原预设", prompt = "乙的原预设词", personaId = second)
        val alternate = AiPreset(-44204L, "甲的新预设", "甲的新预设词", personaId = first)
        val dao = appDb.aiPresetDao
        val agent = AgentViewModel(context.applicationContext as Application, restoreLatestConversation = false)
        val build = AgentViewModel::class.java.getDeclaredMethod(
            "buildChatRequest", AiSource::class.java, List::class.java
        ).apply { isAccessible = true }
        fun systemPrompt(personaId: Long): String {
            agent.selectPersona(personaId, "测试人格", "测试人格词")
            val request = build.invoke(agent, AiSource(model = "synthetic-test"), emptyList<AgentChatTurn>()) as JsonObject
            return request.getAsJsonArray("messages")[0].asJsonObject.get("content").asString
        }
        fun selected(name: String) = "[${context.getString(R.string.ai_source_current)}] $name"

        try {
            prefs.edit().putLong(PreferKey.aiPresetId, firstCopy.id).apply()
            dao.insert(firstCopy, secondCopy, alternate)
            assertTrue(systemPrompt(first).startsWith(firstCopy.prompt))
            assertTrue(systemPrompt(second).startsWith(secondCopy.prompt))

            ActivityScenario.launch<AiPresetManageActivity>(
                AiPresetManageActivity.intent(context, first, "人格甲")
            ).use { scenario ->
                awaitText(selected(firstCopy.name))
                onView(withText(secondCopy.name)).check(doesNotExist())
                onView(withText(alternate.name)).perform(click())
                scenario.recreate()
                awaitText(selected(alternate.name))
            }
            assertEquals(alternate.id, AgentPresetPreferences.currentId(context, first))
            assertTrue(systemPrompt(first).startsWith(alternate.prompt))
            assertTrue(systemPrompt(second).startsWith(secondCopy.prompt))

            ActivityScenario.launch<AiPresetManageActivity>(
                AiPresetManageActivity.intent(context, second, "人格乙")
            ).use { scenario ->
                awaitText(selected(secondCopy.name))
                onView(withText(alternate.name)).check(doesNotExist())
                onView(withText(R.string.agent_preset_default)).perform(click())
                scenario.recreate()
                awaitText(selected(context.getString(R.string.agent_preset_default)))
            }
            assertEquals(0L, AgentPresetPreferences.currentId(context, second))
            assertFalse(systemPrompt(second).contains(secondCopy.prompt))
            assertEquals(firstCopy.id, prefs.getLong(PreferKey.aiPresetId, 0L))

            val edited = alternate.copy(prompt = "甲编辑后的预设词")
            dao.insert(edited)
            assertTrue(systemPrompt(first).startsWith(edited.prompt))
            assertFalse(systemPrompt(second).contains(edited.prompt))
        } finally {
            listOf(firstCopy, secondCopy, alternate).forEach { dao.delete(it.personaId, it.id) }
            prefs.edit().apply {
                remove("${PreferKey.aiPersonaPresetId}.$first")
                remove("${PreferKey.aiPersonaPresetId}.$second")
                if (hadPreset) putLong(PreferKey.aiPresetId, previousPreset) else remove(PreferKey.aiPresetId)
                if (hadPersona) putLong(PreferKey.aiPersonaId, previousPersona) else remove(PreferKey.aiPersonaId)
            }.apply()
        }
    }

    private fun awaitText(text: String) {
        val deadline = SystemClock.uptimeMillis() + 5000
        val view = onView(withText(text))
        while (true) {
            try {
                view.check(matches(isDisplayed()))
                return
            } catch (error: NoMatchingViewException) {
                if (SystemClock.uptimeMillis() >= deadline) throw error
                SystemClock.sleep(20)
            }
        }
    }
}
