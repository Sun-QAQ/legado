package io.legado.app.ui.book.agent

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import io.legado.app.R
import io.legado.app.data.entities.AiTtsVoice
import io.legado.app.databinding.DialogAiTtsVoiceEditBinding
import io.legado.app.utils.applyRoundedWindowBackground
import java.util.UUID

class AiTtsVoiceEditDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = requireArguments()
        val id = args.getString("id")
        val builder = AlertDialog.Builder(requireContext())
        val binding = DialogAiTtsVoiceEditBinding.inflate(LayoutInflater.from(builder.context))
        binding.ttsVoiceName.setText(args.getString("name"))
        binding.ttsVoiceReference.setText(args.getString("referenceId"))
        val dialog = builder.setTitle(if (id == null) R.string.ai_tts_add_voice else R.string.ai_tts_edit_voice)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.applyRoundedWindowBackground()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = binding.ttsVoiceName.text.toString().trim()
                val referenceId = binding.ttsVoiceReference.text.toString().trim()
                when {
                    name.isBlank() -> binding.ttsVoiceName.error = getString(R.string.ai_tts_voice_name_required)
                    referenceId.isBlank() -> binding.ttsVoiceReference.error = getString(R.string.ai_tts_voice_id_required)
                    referenceId in args.getStringArrayList("existing").orEmpty() ->
                        binding.ttsVoiceReference.error = getString(R.string.ai_tts_voice_id_duplicate)
                    else -> {
                        parentFragmentManager.setFragmentResult(RESULT, bundleOf(
                            "id" to (id ?: UUID.randomUUID().toString()),
                            "name" to name,
                            "referenceId" to referenceId
                        ))
                        dismiss()
                    }
                }
            }
        }
        return dialog
    }

    companion object {
        internal const val RESULT = "ai-tts-voice-result"

        internal fun newInstance(voice: AiTtsVoice?, existing: List<String>) = AiTtsVoiceEditDialog().apply {
            arguments = bundleOf(
                "id" to voice?.id,
                "name" to voice?.name,
                "referenceId" to voice?.referenceId,
                "existing" to ArrayList(existing)
            )
        }
    }
}
