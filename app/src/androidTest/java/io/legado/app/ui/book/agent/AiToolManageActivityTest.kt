package io.legado.app.ui.book.agent

import android.os.SystemClock
import android.widget.CompoundButton
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import io.legado.app.constant.PreferKey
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
    fun masterSwitchUpdatesAllToolsAndTracksIndividualChangesAfterRecreation() {
        val context = instrumentation.targetContext
        val prefs = context.defaultSharedPreferences
        val key = PreferKey.aiDisabledTools
        val previous = prefs.getStringSet(key, null)?.toSet()
        val first = AgentTools.infos().first().name
        val names = AgentTools.names
        val unknown = "unknown-test-tool"
        try {
            prefs.edit().putStringSet(key, setOf(first, unknown)).apply()
            ActivityScenario.launch(AiToolManageActivity::class.java).use { scenario ->
                lateinit var activity: AiToolManageActivity
                scenario.onActivity {
                    activity = it
                    val master = it.findViewById<CompoundButton>(R.id.swt_all_tools)
                    assertFalse(master.isChecked)
                    assertEquals(
                        it.getString(R.string.agent_tools_all_partial, names.size - 1, names.size),
                        master.text.toString()
                    )

                    assertTrue(master.performClick())
                    assertTrue(master.isChecked)
                    assertEquals(setOf(unknown), AgentToolPreferences.disabled(it))
                }
                awaitFirstSwitch(activity, checked = true)
                scenario.onActivity {
                    val master = it.findViewById<CompoundButton>(R.id.swt_all_tools)
                    assertTrue(master.performClick())
                    assertFalse(master.isChecked)
                    val disabled = AgentToolPreferences.disabled(it)
                    assertEquals(names + unknown, disabled)
                    assertEquals(0, AgentTools.toJsonArray(disabled).size())
                }
                awaitFirstSwitch(activity, checked = false)

                scenario.recreate()
                scenario.onActivity {
                    activity = it
                    assertFalse(it.findViewById<CompoundButton>(R.id.swt_all_tools).isChecked)
                    assertEquals(names + unknown, AgentToolPreferences.disabled(it))
                }
                awaitFirstSwitch(activity, checked = false)
                scenario.onActivity {
                    assertTrue(requireNotNull(firstSwitch(it)).performClick())
                    val master = it.findViewById<CompoundButton>(R.id.swt_all_tools)
                    assertFalse(master.isChecked)
                    assertEquals(it.getString(R.string.agent_tools_all_partial, 1, names.size), master.text.toString())
                    assertEquals((names - first) + unknown, AgentToolPreferences.disabled(it))
                }
                awaitFirstSwitch(activity, checked = true)
            }
        } finally {
            prefs.edit().putStringSet(key, previous).apply()
        }
    }

    private fun firstSwitch(activity: AiToolManageActivity): CompoundButton? =
        activity.findViewById<RecyclerView>(R.id.recycler_view).findViewHolderForAdapterPosition(0)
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
