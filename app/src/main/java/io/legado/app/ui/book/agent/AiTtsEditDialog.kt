package io.legado.app.ui.book.agent

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.databinding.DialogAiTtsEditBinding
import io.legado.app.utils.applyRoundedWindowBackground
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.Request

class AiTtsEditDialog : DialogFragment() {

    private var initialized = false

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

        val dialog = builder
            .setTitle(if (id == null) R.string.ai_tts_add else R.string.ai_tts_edit)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()
        initialized = savedInstanceState?.getBoolean("initialized") == true
        dialog.setOnShowListener {
            dialog.applyRoundedWindowBackground()
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener { save(binding, id, type, save) }
            if (!initialized) {
                save.isEnabled = false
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
                        binding.ttsReference.setText(source.referenceId)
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
            referenceId = binding.ttsReference.text.toString().trim(),
            url = binding.ttsUrl.text.toString().trim(),
            headers = binding.ttsHeaders.text.toString().trim(),
            body = binding.ttsBody.text.toString().trim()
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
    }
}
