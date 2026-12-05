package io.legado.app.ui.book.agent

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.databinding.DialogAgentTtsConfigBinding
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.Selector
import io.legado.app.lib.theme.accentColor
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applyRoundedWindowBackground
import io.legado.app.utils.startActivity
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class AgentTtsConfigDialog : DialogFragment() {
    private var sources = emptyList<AiTtsSource>()
    private var choice: AiTtsContactChoice? = null
    private val contactKey by lazy {
        AgentContactKey(requireArguments().getLong("personaId"), requireArguments().getString("hermesId"))
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        choice = if (savedInstanceState == null) {
            AiTtsPreferences.readContact(requireContext(), contactKey)
        } else {
            savedInstanceState.getString("sourceId")?.let {
                AiTtsContactChoice(it, savedInstanceState.getString("voiceId"))
            }
        }
        val builder = AlertDialog.Builder(requireContext())
        val binding = DialogAgentTtsConfigBinding.inflate(LayoutInflater.from(builder.context))
        binding.contactTtsSource.isEnabled = false
        binding.contactTtsSource.setOnClickListener { selectSource(binding) }
        binding.contactTtsVoice.setOnClickListener { selectVoice(binding) }
        val dialog = builder.setTitle(R.string.ai_voice_config)
            .setView(binding.root)
            .setNeutralButton(R.string.ai_tts_manage, null)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.applyRoundedWindowBackground()
            val accent = dialog.context.accentColor
            val buttonColors = Selector.colorBuild()
                .setDefaultColor(accent)
                .setPressedColor(ColorUtils.darkenColor(accent))
                .setDisabledColor(ColorUtils.adjustAlpha(accent, 0.38f))
                .create()
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(buttonColors)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).apply {
                setTextColor(buttonColors)
                setOnClickListener { startActivity<AiTtsManageActivity>() }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                setTextColor(buttonColors)
                isEnabled = false
                setOnClickListener {
                    AiTtsPreferences.saveContact(requireContext(), contactKey, choice)
                    dismiss()
                }
            }
            refresh(binding, dialog)
        }
        return dialog
    }

    private fun refresh(binding: DialogAgentTtsConfigBinding, dialog: AlertDialog) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appDb.aiTtsSourceDao.observeAll()
                    .catch { AppLog.put("读取助手的 TTS 供应商列表失败", it) }
                    .collect { current ->
                        sources = current
                        val source = selectedSource()
                        if (source == null) {
                            choice = null
                        } else if (voiceOptions(source).none { it.first == choice?.voiceId }) {
                            choice = AiTtsContactChoice(source.id)
                        }
                        bindChoice(binding)
                        binding.contactTtsSource.isEnabled = true
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    }
            }
        }
    }

    private fun selectedSource() = sources.firstOrNull { it.id == choice?.sourceId }

    private fun bindChoice(binding: DialogAgentTtsConfigBinding) {
        val source = selectedSource()
        binding.contactTtsSource.setText(source?.name ?: getString(R.string.ai_tts_follow_global))
        binding.contactTtsVoiceField.isVisible = source?.isFish == true
        if (source?.isFish == true) {
            binding.contactTtsVoice.setText(voiceOptions(source).first { it.first == choice?.voiceId }.second)
        }
    }

    private fun selectSource(binding: DialogAgentTtsConfigBinding) {
        val options = sources
        val names = listOf(getString(R.string.ai_tts_follow_global)) + options.map { it.name }
        requireContext().selector(R.string.ai_tts_supplier, names) { _, index ->
            val source = options.getOrNull(index - 1)
            if (source?.id != choice?.sourceId) {
                choice = sources.firstOrNull { it.id == source?.id }?.let { AiTtsContactChoice(it.id) }
            }
            bindChoice(binding)
        }
    }

    private fun voiceOptions(source: AiTtsSource): List<Pair<String?, String>> =
        listOf<String?>(null, "").zip(listOf(
            getString(R.string.ai_tts_follow_provider), getString(R.string.ai_tts_service_voice)
        )) + source.fishVoices().map { it.id to requireContext().ttsVoiceName(it) }

    private fun selectVoice(binding: DialogAgentTtsConfigBinding) {
        val source = selectedSource()?.takeIf { it.isFish } ?: return
        val options = voiceOptions(source)
        requireContext().selector(R.string.ai_tts_voice, options.map { it.second }) { _, index ->
            val current = selectedSource() ?: return@selector
            val voiceId = options[index].first
            if (current.id == source.id && voiceOptions(current).any { it.first == voiceId }) {
                choice = AiTtsContactChoice(source.id, voiceId)
                bindChoice(binding)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("sourceId", choice?.sourceId)
        outState.putString("voiceId", choice?.voiceId)
    }
}
