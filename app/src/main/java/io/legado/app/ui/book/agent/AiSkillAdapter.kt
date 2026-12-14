package io.legado.app.ui.book.agent

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.databinding.ItemAiSkillBinding

internal data class AiSkillListItem(
    val skill: AgentSkill,
    val enabled: Boolean
)

internal class AiSkillAdapter(
    private val context: Context,
    private val showToggle: Boolean,
    private val allowDelete: Boolean,
    private val callBack: CallBack
) : ListAdapter<AiSkillListItem, AiSkillAdapter.ViewHolder>(DIFF_CALLBACK) {

    interface CallBack {
        fun setSkillEnabled(skill: AgentSkill, enabled: Boolean)
        fun viewSkill(skill: AgentSkill)
        fun deleteSkill(skill: AgentSkill)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAiSkillBinding.inflate(LayoutInflater.from(context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        val skill = item.skill
        with(holder.binding) {
            tvName.text = skill.name
            tvDescription.text = skill.description
            tvMeta.text = context.getString(R.string.agent_skill_file_count, skill.files.size)
            swtEnabled.isVisible = showToggle
            swtEnabled.setOnCheckedChangeListener(null)
            if (showToggle) {
                swtEnabled.isChecked = item.enabled
                swtEnabled.setOnCheckedChangeListener { _, isChecked ->
                    callBack.setSkillEnabled(skill, isChecked)
                }
            }
            root.setOnClickListener {
                callBack.viewSkill(skill)
            }
            ivMenuMore.isVisible = allowDelete
            if (allowDelete) {
                ivMenuMore.setOnClickListener { anchor ->
                    PopupMenu(context, anchor).apply {
                        menu.add(0, MENU_VIEW, 0, R.string.agent_skill_view)
                        menu.add(0, MENU_DELETE, 1, R.string.delete)
                        setOnMenuItemClickListener { menuItem ->
                            when (menuItem.itemId) {
                                MENU_VIEW -> callBack.viewSkill(skill)
                                MENU_DELETE -> callBack.deleteSkill(skill)
                            }
                            true
                        }
                        show()
                    }
                }
            } else {
                ivMenuMore.setOnClickListener(null)
            }
        }
    }

    class ViewHolder(val binding: ItemAiSkillBinding) : RecyclerView.ViewHolder(binding.root)

    companion object {
        private const val MENU_VIEW = 1
        private const val MENU_DELETE = 2

        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<AiSkillListItem>() {
            override fun areItemsTheSame(oldItem: AiSkillListItem, newItem: AiSkillListItem): Boolean =
                oldItem.skill.id == newItem.skill.id

            override fun areContentsTheSame(oldItem: AiSkillListItem, newItem: AiSkillListItem): Boolean =
                oldItem == newItem
        }
    }
}
