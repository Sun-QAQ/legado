package io.legado.app.ui.book.agent

import android.os.SystemClock
import android.widget.CompoundButton
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.AiPersona
import io.legado.app.ui.widget.TitleBar
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiToolManageActivityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun masterAndIndividualSwitchesAreSavedForTheCurrentPersona() {
        val context = instrumentation.targetContext
        val prefs = context.defaultSharedPreferences
        val key = PreferKey.aiDisabledTools
        val previous = prefs.getStringSet(key, null)?.toSet()
        val personaId = -System.currentTimeMillis()
        val personaKey = "${PreferKey.aiPersonaDisabledTools}.$personaId"
        val otherId = personaId - 1L
        val otherKey = "${PreferKey.aiPersonaDisabledTools}.$otherId"
        val defaultTools = AgentToolPreferences.disabled(context, AiPersona.DEFAULT_ID)
        val personaName = "工具设置测试人格"
        val first = AgentTools.groupedInfos().first().tools.first().name
        val names = AgentTools.names
        val unknown = "unknown-test-tool"
        val legacy = setOf(first, unknown)
        try {
            prefs.edit().putStringSet(key, legacy).apply()
            val initialDefaultTools = AgentToolPreferences.disabled(context, AiPersona.DEFAULT_ID)
            val intent = AiToolManageActivity.intent(context, personaId, personaName)
            ActivityScenario.launch<AiToolManageActivity>(intent).use { scenario ->
                lateinit var activity: AiToolManageActivity
                scenario.onActivity {
                    activity = it
                    val master = it.findViewById<CompoundButton>(R.id.swt_all_tools)
                    assertEquals(personaName, it.findViewById<TitleBar>(R.id.title_bar).subtitle.toString())
                    assertFalse(master.isChecked)
                    assertEquals(
                        it.getString(R.string.agent_tools_all_partial, names.size - 1, names.size),
                        master.text.toString()
                    )

                    master.performClick()
                    assertTrue(master.isChecked)
                    assertEquals(setOf(unknown), AgentToolPreferences.disabled(it, personaId))
                    assertEquals(legacy, AgentToolPreferences.disabled(it, otherId))
                    assertEquals(initialDefaultTools, AgentToolPreferences.disabled(it, AiPersona.DEFAULT_ID))
                }
                awaitFirstSwitch(activity, checked = true)
                scenario.onActivity {
                    val master = it.findViewById<CompoundButton>(R.id.swt_all_tools)
                    master.performClick()
                    assertFalse(master.isChecked)
                    val disabled = AgentToolPreferences.disabled(it, personaId)
                    assertEquals(names + unknown, disabled)
                    assertEquals(0, AgentTools.toJsonArray(disabled).size())
                }
                awaitFirstSwitch(activity, checked = false)

                scenario.recreate()
                scenario.onActivity {
                    activity = it
                    assertFalse(it.findViewById<CompoundButton>(R.id.swt_all_tools).isChecked)
                    assertEquals(names + unknown, AgentToolPreferences.disabled(it, personaId))
                }
                awaitFirstSwitch(activity, checked = false)
                scenario.onActivity {
                    requireNotNull(firstSwitch(it)).performClick()
                    val master = it.findViewById<CompoundButton>(R.id.swt_all_tools)
                    assertFalse(master.isChecked)
                    assertEquals(it.getString(R.string.agent_tools_all_partial, 1, names.size), master.text.toString())
                    assertEquals((names - first) + unknown, AgentToolPreferences.disabled(it, personaId))
                }
                awaitFirstSwitch(activity, checked = true)
            }
            val otherIntent = AiToolManageActivity.intent(context, otherId, "第二个人格")
            ActivityScenario.launch<AiToolManageActivity>(otherIntent).use { scenario ->
                scenario.onActivity {
                    val master = it.findViewById<CompoundButton>(R.id.swt_all_tools)
                    assertFalse(master.isChecked)
                    assertEquals(legacy, AgentToolPreferences.disabled(it, otherId))
                    master.performClick()
                    assertTrue(master.isChecked)
                    assertEquals(setOf(unknown), AgentToolPreferences.disabled(it, otherId))
                    assertEquals((names - first) + unknown, AgentToolPreferences.disabled(it, personaId))
                    assertEquals(initialDefaultTools, AgentToolPreferences.disabled(it, AiPersona.DEFAULT_ID))
                    assertEquals(legacy, prefs.getStringSet(key, null))
                }
            }
        } finally {
            assertTrue(prefs.edit().putStringSet(key, previous).remove(personaKey).remove(otherKey).commit())
        }
        assertEquals(defaultTools, AgentToolPreferences.disabled(context, AiPersona.DEFAULT_ID))
    }

    private fun firstSwitch(activity: AiToolManageActivity): CompoundButton? =
        activity.findViewById<RecyclerView>(R.id.recycler_view).findViewHolderForAdapterPosition(1)
            ?.itemView?.findViewById(R.id.swt_enabled)

    private fun awaitFirstSwitch(activity: AiToolManageActivity, checked: Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            var ready = false
            instrumentation.runOnMainSync { ready = firstSwitch(activity)?.isChecked == checked }
            if (ready) return
            SystemClock.sleep(20)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("First tool switch did not reach checked=$checked")
    }
}
