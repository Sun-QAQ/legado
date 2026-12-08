package io.legado.app.ui.book.agent

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.databinding.ActivityAiSourceBinding
import io.legado.app.databinding.ItemAiTtsSourceBinding
import io.legado.app.lib.dialogs.selector
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class AiTtsManageActivity : BaseActivity<ActivityAiSourceBinding>() {
    override val binding by viewBinding(ActivityAiSourceBinding::inflate)
    private val adapter by lazy { SourceAdapter() }
    private var sources = emptyList<AiTtsSource>()

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.titleBar.setTitle(R.string.ai_tts_config)
        binding.emptyState.setText(R.string.ai_tts_empty)
        binding.recyclerView.addItemDecoration(VerticalDivider(this))
        binding.recyclerView.adapter = adapter
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appDb.aiTtsSourceDao.observeAll()
                    .catch { AppLog.put("读取 TTS 配置列表失败", it) }
                    .collect { sources ->
                        this@AiTtsManageActivity.sources = sources
                        renderSources()
                    }
            }
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.ai_tts_manage, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.menu_add_ai_tts_source) return super.onCompatOptionsItemSelected(item)
        val types = listOf(AiTtsSource.TYPE_FISH, AiTtsSource.TYPE_CUSTOM)
        selector(R.string.ai_tts_add, types.map(::typeLabel)) { _, index ->
            edit(types[index])
        }
        return true
    }

    private fun renderSources() {
        val preferredId = AiTtsPreferences.selectedId(this)
        val selectedId = sources.firstOrNull { it.id == preferredId }?.id ?: sources.firstOrNull()?.id
        binding.emptyState.isVisible = sources.isEmpty()
        adapter.setItems(sources.map { SourceRow(it, it.id == selectedId) }, sourceDiff)
    }

    private fun typeLabel(type: String): String =
        getString(if (type == AiTtsSource.TYPE_FISH) R.string.ai_tts_fish else R.string.ai_tts_custom)

    private fun showOptions(anchor: View, source: AiTtsSource) {
        PopupMenu(this, anchor).apply {
            menu.add(R.string.edit).setOnMenuItemClickListener {
                edit(source.type, source.id)
                true
            }
            menu.add(R.string.delete).setOnMenuItemClickListener {
                confirmDelete(source)
                true
            }
            show()
        }
    }

    private fun edit(type: String, id: String? = null) = startActivity<AiTtsEditActivity> {
        putExtra(AiTtsEditActivity.EXTRA_TYPE, type)
        putExtra(AiTtsEditActivity.EXTRA_ID, id)
    }

    private fun confirmDelete(source: AiTtsSource) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.ai_tts_delete_prompt, source.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    try {
                        appDb.aiTtsSourceDao.delete(source)
                        if (AiTtsPreferences.selectedId(this@AiTtsManageActivity) == source.id) {
                            AiTtsPreferences.active(this@AiTtsManageActivity)
                                ?.let { AiTtsPreferences.select(this@AiTtsManageActivity, it) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        toastOnUi(R.string.ai_tts_delete_error)
                    }
                }
            }.show()
    }

    private data class SourceRow(val source: AiTtsSource, val selected: Boolean)

    private val sourceDiff = object : DiffUtil.ItemCallback<SourceRow>() {
        override fun areItemsTheSame(oldItem: SourceRow, newItem: SourceRow) =
            oldItem.source.id == newItem.source.id

        override fun areContentsTheSame(oldItem: SourceRow, newItem: SourceRow) = oldItem == newItem
    }

    private inner class SourceAdapter :
        RecyclerAdapter<SourceRow, ItemAiTtsSourceBinding>(this@AiTtsManageActivity) {
        override fun getViewBinding(parent: ViewGroup) = ItemAiTtsSourceBinding.inflate(inflater, parent, false)

        override fun convert(
            holder: ItemViewHolder, binding: ItemAiTtsSourceBinding, item: SourceRow, payloads: MutableList<Any>
        ) {
            val source = item.source
            val type = typeLabel(source.type)
            binding.selectSource.text = if (source.name == type) type
                else getString(R.string.ai_tts_source_label, source.name, type)
            binding.selectSource.isChecked = item.selected
            binding.sourceOptions.contentDescription = getString(R.string.ai_tts_source_options, source.name)
        }

        override fun registerListener(holder: ItemViewHolder, binding: ItemAiTtsSourceBinding) {
            binding.selectSource.setOnClickListener {
                val source = getItem(holder.bindingAdapterPosition)?.source ?: return@setOnClickListener
                AiTtsPreferences.select(context, source)
                renderSources()
            }
            binding.sourceOptions.setOnClickListener { anchor ->
                getItem(holder.bindingAdapterPosition)?.source?.let { showOptions(anchor, it) }
            }
        }
    }
}
