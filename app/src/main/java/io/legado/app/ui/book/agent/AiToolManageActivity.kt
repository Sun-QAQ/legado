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
    private val collapsedGroups = mutableSetOf<AgentToolGroup>()
    private val toggleAll = CompoundButton.OnCheckedChangeListener { _, enabled ->
        AgentToolPreferences.setAllEnabled(this, personaId, enabled)
        refreshTools()
    }
    private val adapter by lazy {
        AiToolAdapter(this, object : AiToolAdapter.CallBack {
            override fun setToolEnabled(name: String, enabled: Boolean) {
                AgentToolPreferences.setEnabled(this@AiToolManageActivity, personaId, name, enabled)
                refreshTools()
            }

            override fun setGroupEnabled(group: AgentToolGroup, enabled: Boolean) {
                AgentToolPreferences.setGroupEnabled(this@AiToolManageActivity, personaId, group, enabled)
                refreshTools()
            }

            override fun toggleGroupExpanded(group: AgentToolGroup) {
                if (!collapsedGroups.add(group)) {
                    collapsedGroups.remove(group)
                }
                refreshTools()
            }
        })
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        savedInstanceState?.getStringArrayList(STATE_COLLAPSED_GROUPS)?.forEach { name ->
            AgentToolGroup.entries.firstOrNull { it.name == name }?.let(collapsedGroups::add)
        }
        binding.titleBar.subtitle = intent.getStringExtra(EXTRA_PERSONA_NAME)
            .orEmpty().ifBlank { getString(R.string.agent_persona_default) }
        binding.recyclerView.addItemDecoration(VerticalDivider(this))
        binding.recyclerView.adapter = adapter
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(
            STATE_COLLAPSED_GROUPS,
            ArrayList(collapsedGroups.map { it.name })
        )
    }

    override fun onResume() {
        super.onResume()
        refreshTools()
    }

    private fun refreshTools() {
        val groups = AgentTools.groupedInfos(AgentToolPreferences.disabled(this, personaId))
        val totalCount = groups.sumOf { it.tools.size }
        val enabledCount = groups.sumOf { it.enabledCount }
        binding.swtAllTools.apply {
            setOnCheckedChangeListener(null)
            isEnabled = totalCount > 0
            isChecked = totalCount > 0 && enabledCount == totalCount
            text = if (enabledCount in 1 until totalCount) {
                getString(R.string.agent_tools_all_partial, enabledCount, totalCount)
            } else {
                getString(R.string.agent_tools_all)
            }
            setOnCheckedChangeListener(toggleAll)
        }
        val listItems = buildList {
            groups.forEach { groupInfo ->
                val expanded = groupInfo.group !in collapsedGroups
                add(
                    AiToolListItem.GroupHeader(
                        group = groupInfo.group,
                        enabledCount = groupInfo.enabledCount,
                        totalCount = groupInfo.tools.size,
                        expanded = expanded
                    )
                )
                if (expanded) {
                    groupInfo.tools.forEach { add(AiToolListItem.ToolItem(it)) }
                }
            }
        }
        adapter.submitItems(listItems)
    }

    companion object {
        private const val EXTRA_PERSONA_ID = "personaId"
        private const val EXTRA_PERSONA_NAME = "personaName"
        private const val STATE_COLLAPSED_GROUPS = "collapsedGroups"

        internal fun intent(context: Context, personaId: Long, personaName: String) =
            Intent(context, AiToolManageActivity::class.java)
                .putExtra(EXTRA_PERSONA_ID, personaId)
                .putExtra(EXTRA_PERSONA_NAME, personaName)
    }
}
