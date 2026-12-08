package io.legado.app.ui.book.agent

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.databinding.ActivityAiSourceBinding
import io.legado.app.databinding.ItemAiTtsSourceBinding
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.utils.applyNavigationBarPadding
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding

class AgentCallSettingsActivity : BaseActivity<ActivityAiSourceBinding>() {
    override val binding by viewBinding(ActivityAiSourceBinding::inflate)
    private val adapter by lazy { ProfileAdapter() }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.titleBar.setTitle(R.string.agent_call_settings)
        binding.recyclerView.addItemDecoration(VerticalDivider(this))
        binding.recyclerView.applyNavigationBarPadding()
        binding.recyclerView.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.ai_stt_manage, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.menu_add_stt_profile) return super.onCompatOptionsItemSelected(item)
        edit()
        return true
    }

    private fun refresh() {
        runCatching { AgentSttStore.read(this) }
            .onSuccess(::render)
            .onFailure {
                adapter.setItems(emptyList(), profileDiff)
                binding.emptyState.setText(R.string.agent_stt_load_failed)
                binding.emptyState.isVisible = true
            }
    }

    private fun update(change: (AgentSttProfiles) -> AgentSttProfiles) {
        runCatching { AgentSttStore.update(this, change) }
            .onSuccess(::render)
            .onFailure {
                toastOnUi(R.string.agent_call_settings_failed)
                refresh()
            }
    }

    private fun render(settings: AgentSttProfiles) {
        val active = settings.active?.id
        binding.emptyState.setText(R.string.agent_stt_empty)
        binding.emptyState.isVisible = settings.profiles.isEmpty()
        adapter.setItems(settings.profiles.map { ProfileRow(it.id, it.name, it.id == active) }, profileDiff)
    }

    private fun edit(id: String? = null) = startActivity<AgentSttProfileEditActivity> {
        putExtra(AgentSttProfileEditActivity.EXTRA_PROFILE_ID, id)
    }

    private fun showOptions(anchor: View, profile: ProfileRow) {
        PopupMenu(this, anchor).apply {
            menu.add(R.string.edit).setOnMenuItemClickListener {
                edit(profile.id)
                true
            }
            menu.add(R.string.delete).setOnMenuItemClickListener {
                AlertDialog.Builder(this@AgentCallSettingsActivity)
                    .setMessage(getString(R.string.agent_stt_delete_prompt, profile.name))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.delete) { _, _ -> update { it.delete(profile.id) } }
                    .show()
                true
            }
            show()
        }
    }

    private data class ProfileRow(val id: String, val name: String, val selected: Boolean)

    private val profileDiff = object : DiffUtil.ItemCallback<ProfileRow>() {
        override fun areItemsTheSame(oldItem: ProfileRow, newItem: ProfileRow) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: ProfileRow, newItem: ProfileRow) = oldItem == newItem
    }

    private inner class ProfileAdapter : RecyclerAdapter<ProfileRow, ItemAiTtsSourceBinding>(this@AgentCallSettingsActivity) {
        override fun getViewBinding(parent: ViewGroup) = ItemAiTtsSourceBinding.inflate(inflater, parent, false)

        override fun convert(
            holder: ItemViewHolder, binding: ItemAiTtsSourceBinding, item: ProfileRow, payloads: MutableList<Any>
        ) {
            binding.selectSource.text = item.name
            binding.selectSource.isChecked = item.selected
            binding.sourceOptions.contentDescription = getString(R.string.agent_stt_profile_options, item.name)
        }

        override fun registerListener(holder: ItemViewHolder, binding: ItemAiTtsSourceBinding) {
            binding.selectSource.setOnClickListener {
                val profile = getItem(holder.bindingAdapterPosition) ?: return@setOnClickListener
                binding.selectSource.isChecked = profile.selected
                if (!profile.selected) update { it.select(profile.id) }
            }
            binding.sourceOptions.setOnClickListener { anchor ->
                getItem(holder.bindingAdapterPosition)?.let { showOptions(anchor, it) }
            }
        }
    }
}
