package io.legado.app.ui.book.agent

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.data.entities.AiModelThinking
import io.legado.app.databinding.DialogAiModelThinkingBinding
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.utils.applyDialogRoundedBackground
import io.legado.app.utils.applyTint
import io.legado.app.utils.setLayout
import io.legado.app.utils.viewbindingdelegate.viewBinding

class AiModelThinkingDialog() : BaseDialogFragment(R.layout.dialog_ai_model_thinking) {
    constructor(model: String, config: AiModelThinking) : this() {
        arguments = configBundle(model, config)
    }

    private val binding by viewBinding(DialogAiModelThinkingBinding::bind)
    private val modes = listOf("default", "enabled", "disabled")
    private val efforts = listOf("", "minimal", "low", "medium", "high", "xhigh", "max")
    private val formats = listOf("auto", "openai", "thinking", "qwen")
    private var modeIndex = 0
    private var effortIndex = 0
    private var formatIndex = 0

    override fun onStart() {
        super.onStart()
        dialog?.window?.setBackgroundDrawableResource(R.color.transparent)
        setLayout(0.9f, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        view.applyDialogRoundedBackground()
        val model = arguments?.getString("model").orEmpty()
        binding.toolBar.setBackgroundColor(backgroundColor)
        binding.toolBar.subtitle = model
        binding.toolBar.inflateMenu(R.menu.save)
        binding.toolBar.menu.applyTint(requireContext())
        binding.toolBar.setOnMenuItemClickListener {
            if (it.itemId != R.id.menu_save) return@setOnMenuItemClickListener false
            val config = AiModelThinking(modes[modeIndex], efforts[effortIndex], formats[formatIndex])
            parentFragmentManager.setFragmentResult(RESULT, configBundle(model, config))
            dismissAllowingStateLoss()
            true
        }
        binding.tvMode.setOnClickListener {
            selector(R.string.ai_thinking_mode, R.array.ai_thinking_modes) { index ->
                modeIndex = index
                updateFields()
            }
        }
        binding.tvEffort.setOnClickListener {
            selector(R.string.ai_thinking_effort, R.array.ai_thinking_efforts) { index ->
                effortIndex = index
                updateFields()
            }
        }
        binding.tvFormat.setOnClickListener {
            selector(R.string.ai_thinking_format, R.array.ai_thinking_formats) { index ->
                formatIndex = index
                updateFields()
            }
        }
        val config = readConfig(requireArguments())
        modeIndex = modes.indexOf(config.mode).coerceAtLeast(0)
        effortIndex = efforts.indexOf(config.effort).coerceAtLeast(0)
        formatIndex = formats.indexOf(config.format).coerceAtLeast(0)
        savedInstanceState?.let {
            modeIndex = it.getInt("modeIndex", modeIndex).coerceIn(modes.indices)
            effortIndex = it.getInt("effortIndex", effortIndex).coerceIn(efforts.indices)
            formatIndex = it.getInt("formatIndex", formatIndex).coerceIn(formats.indices)
        }
        updateFields()
    }

    private fun selector(title: Int, options: Int, onSelected: (Int) -> Unit) {
        requireContext().selector(getString(title), resources.getStringArray(options).toList()) { _, index ->
            onSelected(index)
        }
    }

    private fun updateFields() {
        binding.tvMode.setText(resources.getStringArray(R.array.ai_thinking_modes)[modeIndex])
        binding.tvEffort.setText(resources.getStringArray(R.array.ai_thinking_efforts)[effortIndex])
        binding.tvFormat.setText(resources.getStringArray(R.array.ai_thinking_formats)[formatIndex])
        binding.tvEffort.isEnabled = modes[modeIndex] == "enabled"
        binding.tvHint.setText(if (formats[formatIndex] == "qwen")
            R.string.ai_thinking_qwen_hint else R.string.ai_thinking_hint)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("modeIndex", modeIndex)
        outState.putInt("effortIndex", effortIndex)
        outState.putInt("formatIndex", formatIndex)
    }

    companion object {
        const val RESULT = "aiModelThinking"

        fun readConfig(bundle: Bundle) = AiModelThinking(
            bundle.getString("mode", "default"), bundle.getString("effort", ""), bundle.getString("format", "auto")
        )

        private fun configBundle(model: String, config: AiModelThinking) = Bundle().apply {
            putString("model", model)
            putString("mode", config.mode)
            putString("effort", config.effort)
            putString("format", config.format)
        }
    }
}
