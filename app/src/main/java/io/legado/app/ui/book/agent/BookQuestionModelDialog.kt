package io.legado.app.ui.book.agent

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiModelThinking
import io.legado.app.data.entities.AiSource
import io.legado.app.databinding.DialogBookQuestionModelBinding
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.utils.applyTint
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class BookQuestionModelDialog : DialogFragment() {
    private val viewModel by viewModels<AgentViewModel>({ requireParentFragment() })
    private val thinkingViewModel by viewModels<AiSourceEditViewModel>({ requireParentFragment() })
    private var currentSource: AiSource? = null
    private var currentOptions: List<AiModelThinking> = emptyList()
    private var trackingThinking = false
    private var updatingSeekBar = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = AlertDialog.Builder(requireContext())
        val dialogContext = builder.context
        val binding = DialogBookQuestionModelBinding.inflate(LayoutInflater.from(dialogContext))
        val palette = ThemePalette(dialogContext)
        binding.thinkingDivider.setBackgroundColor(palette.divider)
        binding.tvThinkingValue.setTextColor(palette.accent)
        val defaultOptions = AgentThinkingOptions.options(AiModelThinking())
        binding.seekThinking.max = defaultOptions.lastIndex
        binding.tvThinkingMin.text = AgentThinkingOptions.label(resources, defaultOptions.first())
        binding.tvThinkingMax.text = AgentThinkingOptions.label(resources, defaultOptions.last())
        binding.seekThinking.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSeekBar) return
                val source = currentSource ?: return
                val option = currentOptions.getOrNull(progress) ?: return
                updateThinkingLabel(binding, dialogContext, source, option)
                if (fromUser && !trackingThinking) {
                    saveThinking(binding, dialogContext, source, option)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                trackingThinking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                trackingThinking = false
                val source = currentSource ?: return
                val option = currentOptions.getOrNull(seekBar.progress) ?: return
                saveThinking(binding, dialogContext, source, option)
            }
        })
        val models = AgentModelAdapter(dialogContext, select = { source, model ->
            viewModel.selectModel(source, model)
        })
        binding.modelList.apply {
            layoutManager = LinearLayoutManager(dialogContext)
            adapter = models
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    appDb.aiSourceDao.observeAll()
                        .catch { AppLog.put("获取问书 AI 模型失败", it) },
                    viewModel.selectedSource
                ) { sources, _ -> sources }.collect { sources ->
                    val enabled = sources.filter { it.enabled }
                    val firstLoad = models.itemCount == 0
                    val selected = viewModel.restoreSupplier(enabled)
                    currentSource = selected
                    models.update(enabled, selected)
                    renderThinkingSection(binding, dialogContext, selected)
                    if (firstLoad) binding.modelList.scrollToPosition(models.currentGroupPosition())
                }
            }
        }
        return builder.setTitle(R.string.book_question_model)
            .setView(binding.root)
            .setPositiveButton(R.string.ok, null)
            .create().also { dialog -> dialog.setOnShowListener { dialog.applyTint() } }
    }

    private fun renderThinkingSection(
        binding: DialogBookQuestionModelBinding,
        dialogContext: Context,
        source: AiSource?
    ) {
        if (source == null || source.model.isBlank()) {
            currentOptions = emptyList()
            binding.thinkingSection.isVisible = false
            return
        }
        val config = source.getModelThinking()
        currentOptions = AgentThinkingOptions.options(config)
        binding.thinkingSection.isVisible = true
        binding.seekThinking.max = currentOptions.lastIndex
        if (trackingThinking) return
        val index = AgentThinkingOptions.selectedIndex(config)
        updatingSeekBar = true
        binding.seekThinking.progress = index
        updatingSeekBar = false
        updateThinkingLabel(binding, dialogContext, source, currentOptions[index])
    }

    private fun updateThinkingLabel(
        binding: DialogBookQuestionModelBinding,
        dialogContext: Context,
        source: AiSource,
        option: AiModelThinking
    ) {
        val label = AgentThinkingOptions.label(resources, option)
        binding.tvThinkingValue.text = label
        binding.seekThinking.contentDescription =
            dialogContext.getString(R.string.ai_thinking_for_model, source.model, label)
    }

    private fun saveThinking(
        binding: DialogBookQuestionModelBinding,
        dialogContext: Context,
        source: AiSource,
        option: AiModelThinking
    ) {
        if (AgentThinkingOptions.isSelected(source.getModelThinking(), option)) return
        thinkingViewModel.saveModelThinking(
            sourceId = source.id,
            model = source.model,
            config = option,
            success = {},
            error = {
                if (isAdded) {
                    toastOnUi(it.localizedMessage ?: dialogContext.getString(R.string.ai_thinking_save_failed))
                    renderThinkingSection(binding, dialogContext, currentSource)
                }
            }
        )
    }
}
