package io.legado.app.ui.book.agent

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiSource
import io.legado.app.databinding.DialogAiModelConfigBinding
import io.legado.app.databinding.ItemAiModelConfigBinding
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.utils.applyDialogRoundedBackground
import io.legado.app.utils.applyTint
import io.legado.app.utils.setLayout
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AiModelConfigDialog() : BaseDialogFragment(R.layout.dialog_ai_model_config) {
    constructor(sourceId: Long) : this() {
        arguments = Bundle().apply { putLong("sourceId", sourceId) }
    }

    private val binding by viewBinding(DialogAiModelConfigBinding::bind)
    private val viewModel by viewModels<AiModelConfigViewModel>()
    private val sourceId get() = requireArguments().getLong("sourceId")
    private var busy = false
    private lateinit var adapter: ModelAdapter

    override fun onStart() {
        super.onStart()
        dialog?.window?.setBackgroundDrawableResource(R.color.transparent)
        setLayout(0.94f, 0.78f)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        view.applyDialogRoundedBackground()
        val palette = ThemePalette(view.context)
        val actionTextColors = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(palette.secondaryText, palette.text)
        )
        binding.btnFetch.setTextColor(actionTextColors)
        binding.btnCheckAll.setTextColor(actionTextColors)
        binding.btnUncheckAll.setTextColor(actionTextColors)
        adapter = ModelAdapter()
        binding.recyclerView.adapter = adapter
        binding.toolBar.inflateMenu(R.menu.save)
        binding.toolBar.menu.applyTint(requireContext())
        binding.toolBar.setOnMenuItemClickListener {
            if (it.itemId != R.id.menu_save) return@setOnMenuItemClickListener false
            if (!busy) save()
            true
        }
        binding.btnFetch.setOnClickListener { if (!busy) fetchModels() }
        binding.btnCheckAll.setOnClickListener { setAllChecked(true) }
        binding.btnUncheckAll.setOnClickListener { setAllChecked(false) }
        childFragmentManager.setFragmentResultListener(AiModelThinkingDialog.RESULT, viewLifecycleOwner) { _, result ->
            val model = result.getString("model") ?: return@setFragmentResultListener
            viewModel.draft?.setThinking(model, AiModelThinkingDialog.readConfig(result))
        }

        render()
        runOperation(R.string.ai_model_config_source_missing) {
            if (viewModel.draft == null) {
                val source = withContext(Dispatchers.IO) { loadSource() }
                viewModel.draft = AiModelConfigDraft(source)
                viewModel.sourceName = source.name
            }
            binding.toolBar.subtitle = viewModel.sourceName
            render()
        }
    }

    private fun loadSource(): AiSource = appDb.aiSourceDao.get(sourceId)
        ?: error(getString(R.string.ai_model_config_source_missing))

    private fun setAllChecked(enabled: Boolean) {
        if (busy) return
        val draft = viewModel.draft ?: return
        draft.setAllChecked(enabled)
        adapter.notifyItemRangeChanged(0, adapter.itemCount, enabled)
    }

    private fun fetchModels() = runOperation(R.string.fetch_models_fail) {
        val draft = viewModel.draft ?: return@runOperation
        val models = withContext(Dispatchers.IO) { AiSourceHelper.fetchModels(loadSource()) }
        if (models.isEmpty()) {
            toastOnUi(R.string.ai_model_config_empty_result)
            return@runOperation
        }
        draft.replaceCatalog(models)
        render()
    }

    private fun save() = runOperation(R.string.ai_model_config_save_failed) {
        val draft = viewModel.draft ?: return@runOperation
        withContext(Dispatchers.IO) {
            appDb.runInTransaction { appDb.aiSourceDao.update(draft.applyTo(loadSource())) }
        }
        toastOnUi(R.string.action_save)
        dismissAllowingStateLoss()
    }

    private fun runOperation(errorMessage: Int, block: suspend () -> Unit) {
        viewLifecycleOwner.lifecycleScope.launch {
            busy = true
            updateControls()
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toastOnUi(
                    if (errorMessage == R.string.fetch_models_fail) {
                        getString(errorMessage, e.localizedMessage.orEmpty())
                    } else {
                        getString(errorMessage)
                    }
                )
            } finally {
                busy = false
                if (isActive) updateControls()
            }
        }
    }

    private fun render() {
        adapter.setItems(viewModel.draft?.models.orEmpty())
        updateControls()
    }

    private fun updateControls() {
        val ready = viewModel.draft != null
        val hasModels = adapter.itemCount > 0
        binding.progress.isVisible = busy
        binding.btnFetch.isEnabled = ready && !busy
        binding.btnCheckAll.isEnabled = ready && !busy && hasModels
        binding.btnUncheckAll.isEnabled = ready && !busy && hasModels
        binding.toolBar.menu.findItem(R.id.menu_save).isEnabled = ready && !busy
        binding.tvEmpty.isVisible = ready && !busy && !hasModels
    }

    private inner class ModelAdapter : RecyclerAdapter<String, ItemAiModelConfigBinding>(requireContext()) {
        override fun getViewBinding(parent: ViewGroup) = ItemAiModelConfigBinding.inflate(inflater, parent, false)

        override fun convert(
            holder: ItemViewHolder, binding: ItemAiModelConfigBinding, item: String, payloads: MutableList<Any>
        ) {
            binding.cbModel.isChecked = viewModel.draft?.isChecked(item) == true
            if (payloads.isNotEmpty()) return
            binding.cbModel.text = item
            binding.btnThinking.contentDescription = context.getString(R.string.ai_model_config_thinking_for, item)
        }

        override fun registerListener(holder: ItemViewHolder, binding: ItemAiModelConfigBinding) {
            binding.cbModel.setOnClickListener {
                val item = getItem(holder.bindingAdapterPosition) ?: return@setOnClickListener
                val draft = viewModel.draft ?: return@setOnClickListener
                if (busy) binding.cbModel.isChecked = draft.isChecked(item)
                else draft.setChecked(item, binding.cbModel.isChecked)
            }
            binding.btnThinking.setOnClickListener {
                val item = getItem(holder.bindingAdapterPosition) ?: return@setOnClickListener
                val draft = viewModel.draft ?: return@setOnClickListener
                if (!busy) AiModelThinkingDialog(item, draft.thinking(item)).show(childFragmentManager, "thinking")
            }
        }
    }
}

internal class AiModelConfigViewModel : ViewModel() {
    var draft: AiModelConfigDraft? = null
    var sourceName: String = ""
}
