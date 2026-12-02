package io.legado.app.ui.book.agent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.CompoundButton
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.data.entities.AiPersona
import io.legado.app.databinding.ActivityAiToolManageBinding
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.utils.viewbindingdelegate.viewBinding

class AiToolManageActivity : BaseActivity<ActivityAiToolManageBinding>() {

    override val binding by viewBinding(ActivityAiToolManageBinding::inflate)
    private val personaId by lazy { intent.getLongExtra(EXTRA_PERSONA_ID, AiPersona.DEFAULT_ID) }
    private val toggleAll = CompoundButton.OnCheckedChangeListener { _, enabled ->
        AgentToolPreferences.setAllEnabled(this, personaId, enabled)
        refreshTools()
    }
    private val adapter by lazy {
        AiToolAdapter(this) { name, enabled ->
            AgentToolPreferences.setEnabled(this, personaId, name, enabled)
            refreshTools()
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.titleBar.subtitle = intent.getStringExtra(EXTRA_PERSONA_NAME)
            .orEmpty().ifBlank { getString(R.string.agent_persona_default) }
        binding.recyclerView.addItemDecoration(VerticalDivider(this))
        binding.recyclerView.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refreshTools()
    }

    private fun refreshTools() {
        val tools = AgentTools.infos(AgentToolPreferences.disabled(this, personaId))
        val enabledCount = tools.count { it.enabled }
        binding.swtAllTools.apply {
            setOnCheckedChangeListener(null)
            isEnabled = tools.isNotEmpty()
            isChecked = tools.isNotEmpty() && enabledCount == tools.size
            text = if (enabledCount in 1 until tools.size) {
                getString(R.string.agent_tools_all_partial, enabledCount, tools.size)
            } else {
                getString(R.string.agent_tools_all)
            }
            setOnCheckedChangeListener(toggleAll)
        }
        adapter.setItems(tools)
    }

    companion object {
        private const val EXTRA_PERSONA_ID = "personaId"
        private const val EXTRA_PERSONA_NAME = "personaName"

        internal fun intent(context: Context, personaId: Long, personaName: String) =
            Intent(context, AiToolManageActivity::class.java)
                .putExtra(EXTRA_PERSONA_ID, personaId)
                .putExtra(EXTRA_PERSONA_NAME, personaName)
    }
}
