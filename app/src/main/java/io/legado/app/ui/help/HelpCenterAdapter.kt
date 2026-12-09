package io.legado.app.ui.help

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.databinding.ItemHelpCategoryBinding
import io.legado.app.databinding.ItemHelpDocBinding
import io.legado.app.lib.theme.accentColor

class HelpCenterAdapter(
    private val onDocClick: (HelpDocItem) -> Unit
) : ListAdapter<HelpListEntry, RecyclerView.ViewHolder>(DIFF_CALLBACK) {

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is HelpListEntry.Header -> VIEW_TYPE_HEADER
            is HelpListEntry.Doc -> VIEW_TYPE_DOC
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> HeaderViewHolder(
                ItemHelpCategoryBinding.inflate(inflater, parent, false)
            )

            else -> DocViewHolder(
                ItemHelpDocBinding.inflate(inflater, parent, false),
                onDocClick
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = getItem(position)) {
            is HelpListEntry.Header -> (holder as HeaderViewHolder).bind(entry)
            is HelpListEntry.Doc -> (holder as DocViewHolder).bind(entry.item)
        }
    }

    private class HeaderViewHolder(
        private val binding: ItemHelpCategoryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: HelpListEntry.Header) {
            val context = binding.root.context
            binding.tvCategoryTitle.setText(entry.category.titleRes)
            binding.tvCategoryTitle.setTextColor(context.accentColor)
            binding.tvCategoryCount.text = context.getString(R.string.help_category_count, entry.count)
        }
    }

    private class DocViewHolder(
        private val binding: ItemHelpDocBinding,
        private val onDocClick: (HelpDocItem) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: HelpDocItem) {
            binding.tvTitle.text = item.title
            binding.tvSummary.text = item.summary
            binding.root.setOnClickListener { onDocClick(item) }
        }
    }

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_DOC = 1

        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<HelpListEntry>() {
            override fun areItemsTheSame(oldItem: HelpListEntry, newItem: HelpListEntry): Boolean {
                return when {
                    oldItem is HelpListEntry.Header && newItem is HelpListEntry.Header ->
                        oldItem.category == newItem.category

                    oldItem is HelpListEntry.Doc && newItem is HelpListEntry.Doc ->
                        oldItem.item.id == newItem.item.id

                    else -> false
                }
            }

            override fun areContentsTheSame(oldItem: HelpListEntry, newItem: HelpListEntry): Boolean {
                return oldItem == newItem
            }
        }
    }
}
