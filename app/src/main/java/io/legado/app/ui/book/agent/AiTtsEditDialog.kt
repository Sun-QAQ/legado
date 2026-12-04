package io.legado.app.ui.book.agent

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.data.entities.AiTtsVoice
import io.legado.app.databinding.DialogAiTtsEditBinding
import io.legado.app.databinding.ItemAiTtsSourceBinding
import io.legado.app.utils.GSON
import io.legado.app.utils.applyRoundedWindowBackground
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.Request

class AiTtsEditDialog : DialogFragment() {

    private var initialized = false
    private var voices = emptyList<AiTtsVoice>()
    private var defaultVoiceId: String? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = AlertDialog.Builder(requireContext())
        val binding = DialogAiTtsEditBinding.inflate(LayoutInflater.from(builder.context))
        val type = requireArguments().getString("type", AiTtsSource.TYPE_FISH)
        val id = requireArguments().getString("id")
        val fish = type == AiTtsSource.TYPE_FISH
        binding.ttsFishFields.isVisible = fish
        binding.ttsCustomFields.isVisible = !fish
        binding.ttsUrlField.isVisible = !fish
        if (!fish) binding.ttsKeyField.hint = getString(R.string.ai_tts_secret_optional)

        initialized = savedInstanceState?.getBoolean("initialized") == true
        voices = GSON.fromJsonArray<AiTtsVoice>(savedInstanceState?.getString("voices")).getOrDefault(emptyList())
        defaultVoiceId = savedInstanceState?.getString("defaultVoiceId")
        binding.ttsAddVoice.setOnClickListener { editVoice() }
        childFragmentManager.setFragmentResultListener(AiTtsVoiceEditDialog.RESULT, this) { _, result ->
            val voice = AiTtsVoice(
                requireNotNull(result.getString("id")),
                requireNotNull(result.getString("name")),
                requireNotNull(result.getString("referenceId"))
            )
            voices = if (voices.any { it.id == voice.id }) {
                voices.map { if (it.id == voice.id) voice else it }
            } else voices + voice
            renderVoices(binding)
        }

        val dialog = builder
            .setTitle(if (id == null) R.string.ai_tts_add else R.string.ai_tts_edit)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.applyRoundedWindowBackground()
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener { save(binding, id, type, save) }
            if (initialized && fish) renderVoices(binding)
            if (!initialized) {
                save.isEnabled = false
                binding.ttsAddVoice.isEnabled = false
                lifecycleScope.launch {
                    val source = if (id == null) {
                        AiTtsSource(type = type, name = if (fish) getString(R.string.ai_tts_fish) else "")
                    } else appDb.aiTtsSourceDao.get(id)
                    if (source == null) {
                        dismiss()
                    } else {
                        binding.ttsName.setText(source.name)
                        binding.ttsKey.setText(source.apiKey)
                        binding.ttsModel.setText(source.model)
                        if (fish) {
                            voices = source.fishVoices()
                            defaultVoiceId = voices.firstOrNull { it.referenceId == source.referenceId }?.id
                            renderVoices(binding)
                            binding.ttsAddVoice.isEnabled = true
                        }
                        binding.ttsUrl.setText(source.url)
                        binding.ttsHeaders.setText(source.headers)
                        binding.ttsBody.setText(source.body)
                        initialized = true
                        save.isEnabled = true
                    }
                }
            }
        }
        return dialog
    }

    private fun renderVoices(binding: DialogAiTtsEditBinding) {
        val list = binding.ttsVoiceList
        val inflater = LayoutInflater.from(list.context)
        list.removeAllViews()
        val service = ItemAiTtsSourceBinding.inflate(inflater, list, false)
        service.selectSource.setText(R.string.ai_tts_service_voice)
        service.selectSource.isChecked = defaultVoiceId == null
        service.sourceOptions.isVisible = false
        service.selectSource.setOnClickListener {
            defaultVoiceId = null
            renderVoices(binding)
        }
        list.addView(service.root)

        voices.forEach { voice ->
            val row = ItemAiTtsSourceBinding.inflate(inflater, list, false)
            val name = requireContext().ttsVoiceName(voice)
            row.selectSource.text = name
            row.sourceOptions.contentDescription = getString(R.string.ai_tts_voice_options, name)
            row.selectSource.isChecked = voice.id == defaultVoiceId
            row.selectSource.setOnClickListener {
                defaultVoiceId = voice.id
                renderVoices(binding)
            }
            row.sourceOptions.setOnClickListener { anchor ->
                PopupMenu(requireContext(), anchor).apply {
                    menu.add(R.string.edit).setOnMenuItemClickListener {
                        editVoice(voice)
                        true
                    }
                    menu.add(R.string.delete).setOnMenuItemClickListener {
                        voices = voices.filterNot { it.id == voice.id }
                        if (defaultVoiceId == voice.id) defaultVoiceId = null
                        renderVoices(binding)
                        true
                    }
                    show()
                }
            }
            list.addView(row.root)
        }
    }

    private fun editVoice(voice: AiTtsVoice? = null) {
        val existing = voices.filter { it.id != voice?.id }.map { it.referenceId }
        AiTtsVoiceEditDialog.newInstance(voice, existing).show(childFragmentManager, "tts-voice-edit")
    }

    private fun save(binding: DialogAiTtsEditBinding, id: String?, type: String, button: View) {
        val name = binding.ttsName.text.toString().trim()
        val key = binding.ttsKey.text.toString().trim()
        val model = binding.ttsModel.text.toString().trim()
        if (name.isBlank()) {
            binding.ttsName.error = getString(R.string.ai_tts_name_required)
            return
        }
        if (type == AiTtsSource.TYPE_FISH && key.isBlank()) {
            binding.ttsKey.error = getString(R.string.ai_tts_key_required)
            return
        }
        if (type == AiTtsSource.TYPE_FISH && model.isBlank()) {
            binding.ttsModel.error = getString(R.string.ai_tts_model_required)
            return
        }

        val source = AiTtsSource(
            name = name,
            type = type,
            apiKey = key,
            model = model,
            referenceId = voices.firstOrNull { it.id == defaultVoiceId }?.referenceId.orEmpty(),
            url = binding.ttsUrl.text.toString().trim(),
            headers = binding.ttsHeaders.text.toString().trim(),
            body = binding.ttsBody.text.toString().trim(),
            voices = voices.toList().takeIf { type == AiTtsSource.TYPE_FISH }
        ).let { if (id == null) it else it.copy(id = id) }
        val context = requireContext().applicationContext
        button.isEnabled = false
        lifecycleScope.launch {
            try {
                AiTtsClient.configure(source, "test", Request.Builder())
            } catch (_: RuntimeException) {
                context.toastOnUi(R.string.ai_tts_invalid)
                button.isEnabled = true
                return@launch
            }
            try {
                val first = AiTtsPreferences.active(context) == null
                appDb.aiTtsSourceDao.save(source)
                if (first) AiTtsPreferences.select(context, source)
                dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                context.toastOnUi(R.string.ai_tts_save_error)
                button.isEnabled = true
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("initialized", initialized)
        outState.putString("voices", GSON.toJson(voices))
        outState.putString("defaultVoiceId", defaultVoiceId)
    }
}
