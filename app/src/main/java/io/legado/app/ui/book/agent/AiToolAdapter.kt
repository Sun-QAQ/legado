package io.legado.app.ui.book.agent

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.databinding.ItemAiToolBinding
import io.legado.app.databinding.ItemAiToolGroupBinding

internal sealed interface AiToolListItem {
    data class GroupHeader(
        val group: AgentToolGroup,
        val enabledCount: Int,
        val totalCount: Int,
        val expanded: Boolean
    ) : AiToolListItem

    data class ToolItem(
        val info: AgentTools.Info
    ) : AiToolListItem
}

class AiToolAdapter(
    private val context: Context,
    private val callBack: CallBack
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val inflater = LayoutInflater.from(context)
    private var items: List<AiToolListItem> = emptyList()

    internal fun submitItems(newItems: List<AiToolListItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is AiToolListItem.GroupHeader -> TYPE_GROUP
        is AiToolListItem.ToolItem -> TYPE_TOOL
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            TYPE_GROUP -> GroupHolder(ItemAiToolGroupBinding.inflate(inflater, parent, false)).also { holder ->
                holder.binding.root.setOnClickListener {
                    val item = items.getOrNull(holder.bindingAdapterPosition) as? AiToolListItem.GroupHeader
                        ?: return@setOnClickListener
                    callBack.toggleGroupExpanded(item.group)
                }
                holder.binding.swtGroupEnabled.setOnUserCheckedChangeListener { enabled ->
                    val item = items.getOrNull(holder.bindingAdapterPosition) as? AiToolListItem.GroupHeader
                        ?: return@setOnUserCheckedChangeListener
                    callBack.setGroupEnabled(item.group, enabled)
                }
            }

            else -> ToolHolder(ItemAiToolBinding.inflate(inflater, parent, false)).also { holder ->
                holder.binding.swtEnabled.setOnUserCheckedChangeListener { enabled ->
                    val item = items.getOrNull(holder.bindingAdapterPosition) as? AiToolListItem.ToolItem
                        ?: return@setOnUserCheckedChangeListener
                    callBack.setToolEnabled(item.info.name, enabled)
                }
            }
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is AiToolListItem.GroupHeader -> {
                val binding = (holder as GroupHolder).binding
                val title = context.getString(item.group.titleRes)
                binding.tvGroupName.text = title
                binding.tvGroupCount.text =
                    context.getString(R.string.agent_tool_group_count, item.enabledCount, item.totalCount)
                binding.ivExpand.setImageResource(
                    if (item.expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more
                )
                binding.swtGroupEnabled.isChecked = item.totalCount > 0 && item.enabledCount == item.totalCount
                binding.swtGroupEnabled.contentDescription = title
                ViewCompat.setAccessibilityHeading(binding.root, true)
                binding.root.contentDescription = context.getString(
                    if (item.expanded) R.string.agent_collapse_tool_group else R.string.agent_expand_tool_group,
                    title
                )
            }

            is AiToolListItem.ToolItem -> {
                val binding = (holder as ToolHolder).binding
                binding.tvName.text = item.info.name
                binding.tvDescription.text = item.info.description
                binding.swtEnabled.isChecked = item.info.enabled
            }
        }
    }

    private class GroupHolder(val binding: ItemAiToolGroupBinding) : RecyclerView.ViewHolder(binding.root)

    private class ToolHolder(val binding: ItemAiToolBinding) : RecyclerView.ViewHolder(binding.root)

    interface CallBack {
        fun setToolEnabled(name: String, enabled: Boolean)
        fun setGroupEnabled(group: AgentToolGroup, enabled: Boolean)
        fun toggleGroupExpanded(group: AgentToolGroup)
    }

    companion object {
        private const val TYPE_GROUP = 0
        private const val TYPE_TOOL = 1
    }
}
