package io.legado.app.ui.book.agent

import android.os.Bundle
import android.widget.CompoundButton
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityAiToolManageBinding
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.utils.viewbindingdelegate.viewBinding

class AiToolManageActivity : BaseActivity<ActivityAiToolManageBinding>() {

    override val binding by viewBinding(ActivityAiToolManageBinding::inflate)
    private val toggleAll = CompoundButton.OnCheckedChangeListener { _, enabled ->
        AgentToolPreferences.setAllEnabled(this, enabled)
        refreshTools()
    }
    private val adapter by lazy {
        AiToolAdapter(this) { name, enabled ->
            AgentToolPreferences.setEnabled(this, name, enabled)
            refreshTools()
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.recyclerView.addItemDecoration(VerticalDivider(this))
        binding.recyclerView.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refreshTools()
    }

    private fun refreshTools() {
        val tools = AgentTools.infos(AgentToolPreferences.disabled(this))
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
}
