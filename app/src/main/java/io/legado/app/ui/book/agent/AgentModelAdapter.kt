package io.legado.app.ui.book.agent

import android.content.Context
import android.graphics.Typeface
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.entities.AiSource
import io.legado.app.databinding.ItemAgentModelBinding
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.secondaryTextColor
import kotlin.math.roundToInt

internal sealed interface AgentModelItem {
    data class Supplier(val source: AiSource) : AgentModelItem
    data class Model(val source: AiSource, val name: String) : AgentModelItem
    data class Hint(val text: String) : AgentModelItem
    data object Manage : AgentModelItem
}

/** 按供应商分组显示模型，长列表由 RecyclerView 按需加载。 */
internal class AgentModelAdapter(
    context: Context,
    private val select: (AiSource, String) -> Unit,
    private val manage: (() -> Unit)? = null
) : RecyclerAdapter<AgentModelItem, ItemAgentModelBinding>(context) {

    private var currentSource: AiSource? = null
    private var sources = emptyList<AiSource>()
    private val collapsedSupplierIds = mutableSetOf<Long>()

    fun currentGroupPosition(): Int = (0 until itemCount).firstOrNull {
        val supplier = getItem(it) as? AgentModelItem.Supplier
        supplier != null && supplier.source.id == currentSource?.id
    } ?: 0

    fun update(sources: List<AiSource>, selectedSource: AiSource?) {
        currentSource = selectedSource
        this.sources = sources.toList()
        collapsedSupplierIds.retainAll(sources.map { it.id }.toSet())
        renderGroups()
    }

    private fun renderGroups() {
        setItems(buildList {
            if (sources.isEmpty()) add(AgentModelItem.Hint(context.getString(R.string.agent_no_supplier)))
            sources.forEach { source ->
                add(AgentModelItem.Supplier(source))
                if (source.id in collapsedSupplierIds) return@forEach
                val selectedModel = currentSource?.takeIf { it.id == source.id }?.model
                val models = source.getConversationModels(source.getModelList() + listOfNotNull(selectedModel))
                if (models.isEmpty()) {
                    val hint = if (source.enabledModels == null) R.string.ai_source_no_models
                        else R.string.ai_model_config_none_checked
                    add(AgentModelItem.Hint(context.getString(hint)))
                }
                models.forEach { add(AgentModelItem.Model(source, it)) }
            }
            if (manage != null) add(AgentModelItem.Manage)
        })
    }

    override fun getViewBinding(parent: ViewGroup) = ItemAgentModelBinding.inflate(inflater, parent, false)

    override fun convert(
        holder: ItemViewHolder,
        binding: ItemAgentModelBinding,
        item: AgentModelItem,
        payloads: MutableList<Any>
    ) {
        val selected = item is AgentModelItem.Model && item.source.id == currentSource?.id &&
            item.name == currentSource?.model
        val heading = item is AgentModelItem.Supplier
        binding.tvName.text = when (item) {
            is AgentModelItem.Supplier -> item.source.name.ifBlank { context.getString(R.string.ai_source_supplier) }
            is AgentModelItem.Model -> item.name
            is AgentModelItem.Hint -> item.text
            AgentModelItem.Manage -> context.getString(R.string.ai_source_manage)
        }
        binding.tvName.textSize = if (item is AgentModelItem.Hint) 12f else 14f
        binding.tvName.setTypeface(null, if (heading) Typeface.BOLD else Typeface.NORMAL)
        // 使用两个全角空格的字宽缩进，不改变模型 ID 或无障碍朗读内容。
        binding.tvName.setPaddingRelative(
            if (item is AgentModelItem.Model) binding.tvName.paint.measureText("\u3000\u3000").roundToInt() else 0,
            0, 0, 0
        )
        binding.tvName.setTextColor(when {
            selected || item == AgentModelItem.Manage -> context.accentColor
            item is AgentModelItem.Hint -> context.secondaryTextColor
            else -> context.primaryTextColor
        })
        binding.ivSelected.isVisible = selected
        binding.ivExpand.isVisible = heading
        if (item is AgentModelItem.Supplier) {
            binding.ivExpand.setImageResource(
                if (item.source.id in collapsedSupplierIds) R.drawable.ic_expand_more else R.drawable.ic_expand_less
            )
        }
        binding.root.isSelected = selected
        binding.root.isClickable = heading || item is AgentModelItem.Model || item == AgentModelItem.Manage
        binding.root.isFocusable = binding.root.isClickable
        ViewCompat.setAccessibilityHeading(binding.root, heading)
        binding.root.contentDescription = when {
            item is AgentModelItem.Supplier -> context.getString(
                if (item.source.id in collapsedSupplierIds) R.string.agent_expand_model_group else R.string.agent_collapse_model_group,
                binding.tvName.text
            )
            selected -> "${binding.tvName.text}, ${context.getString(R.string.ai_source_current)}"
            else -> null
        }
    }

    override fun registerListener(holder: ItemViewHolder, binding: ItemAgentModelBinding) {
        binding.root.setOnClickListener {
            when (val item = getItem(holder.layoutPosition)) {
                is AgentModelItem.Supplier -> {
                    if (!collapsedSupplierIds.add(item.source.id)) collapsedSupplierIds.remove(item.source.id)
                    renderGroups()
                }
                is AgentModelItem.Model -> select(item.source, item.name)
                AgentModelItem.Manage -> manage?.invoke()
                else -> Unit
            }
        }
    }
}
