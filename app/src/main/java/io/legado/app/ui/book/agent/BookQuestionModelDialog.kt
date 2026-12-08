package io.legado.app.ui.book.agent

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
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
import io.legado.app.data.entities.AiSource
import io.legado.app.databinding.DialogBookQuestionModelBinding
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.utils.applyTint
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class BookQuestionModelDialog : DialogFragment() {
    private val viewModel by viewModels<AgentViewModel>({ requireParentFragment() })
    private val thinkingViewModel by viewModels<AiSourceEditViewModel>({ requireParentFragment() })
    private var savingThinking = false
    private var currentSource: AiSource? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = AlertDialog.Builder(requireContext())
        val dialogContext = builder.context
        val binding = DialogBookQuestionModelBinding.inflate(LayoutInflater.from(dialogContext))
        val palette = ThemePalette(dialogContext)
        binding.thinkingDivider.setBackgroundColor(palette.divider)
        val models = AgentModelAdapter(dialogContext, select = { source, model ->
            viewModel.selectModel(source, model)
            dismiss()
        })
        binding.modelList.apply {
            layoutManager = LinearLayoutManager(dialogContext)
            adapter = models
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appDb.aiSourceDao.observeAll()
                    .catch { AppLog.put("获取问书 AI 模型失败", it) }
                    .collect { sources ->
                        val enabled = sources.filter { it.enabled }
                        val firstLoad = models.itemCount == 0
                        val selected = viewModel.restoreSupplier(enabled)
                        val modelChanged = currentSource?.id != selected?.id || currentSource?.model != selected?.model
                        currentSource = selected
                        models.update(enabled, selected)
                        renderThinkingSection(binding, dialogContext, palette, selected, firstLoad || modelChanged)
                        if (firstLoad) binding.modelList.scrollToPosition(models.currentGroupPosition())
                    }
            }
        }
        return builder.setTitle(R.string.book_question_model)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .create().also { dialog -> dialog.setOnShowListener { dialog.applyTint() } }
    }

    private fun renderThinkingSection(
        binding: DialogBookQuestionModelBinding,
        dialogContext: Context,
        palette: ThemePalette,
        source: AiSource?,
        scrollToSelected: Boolean
    ) {
        if (source == null || source.model.isBlank()) {
            binding.thinkingSection.isVisible = false
            return
        }
        binding.thinkingSection.isVisible = true
        binding.tvThinkingModel.text = source.model
        binding.thinkingOptions.removeAllViews()
        val config = source.getModelThinking()
        var selectedChip: View? = null
        AgentThinkingOptions.options(config).forEachIndexed { index, option ->
            val selected = AgentThinkingOptions.isSelected(config, option)
            val label = AgentThinkingOptions.label(resources, option)
            val chip = TextView(dialogContext).apply {
                id = View.generateViewId()
                text = label
                textSize = 13f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) palette.accent else palette.text)
                gravity = Gravity.CENTER
                minWidth = 48.dpToPx()
                minHeight = 36.dpToPx()
                setPadding(12.dpToPx(), 6.dpToPx(), 12.dpToPx(), 6.dpToPx())
                background = RippleDrawable(
                    ColorStateList.valueOf(palette.accentContainerPressed),
                    rounded(
                        color = if (selected) palette.accentContainer else palette.surface,
                        stroke = if (selected) palette.accent else palette.divider
                    ),
                    rounded(color = Color.WHITE)
                )
                isSelected = selected
                isClickable = true
                isFocusable = true
                contentDescription = if (selected) {
                    "$label, ${getString(R.string.ai_source_current)}"
                } else {
                    label
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index > 0) marginStart = 8.dpToPx()
                }
                setOnClickListener {
                    if (savingThinking || selected) return@setOnClickListener
                    if (currentSource?.id != source.id || currentSource?.model != source.model) return@setOnClickListener
                    savingThinking = true
                    thinkingViewModel.saveModelThinking(
                        sourceId = source.id,
                        model = source.model,
                        config = option,
                        success = { savingThinking = false },
                        error = {
                            savingThinking = false
                            if (isAdded) {
                                toastOnUi(it.localizedMessage ?: dialogContext.getString(R.string.ai_thinking_save_failed))
                            }
                        }
                    )
                }
            }
            if (selected) selectedChip = chip
            binding.thinkingOptions.addView(chip)
        }
        if (scrollToSelected) {
            selectedChip?.let { chip ->
                binding.thinkingScroll.post {
                    val target = (chip.left - 16.dpToPx()).coerceAtLeast(0)
                    binding.thinkingScroll.scrollTo(target, 0)
                }
            }
        }
    }

    private fun rounded(color: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 18.dpToPx().toFloat()
        stroke?.let { setStroke(1.dpToPx(), it) }
    }
}
