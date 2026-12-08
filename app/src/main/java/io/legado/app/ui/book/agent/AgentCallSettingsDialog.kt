package io.legado.app.ui.book.agent

import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import io.legado.app.R
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi

class AgentCallSettingsDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val config = AgentCallTranscriptionConfig.read(context)
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dpToPx(), 12.dpToPx(), 24.dpToPx(), 6.dpToPx())
            addView(TextView(context).apply { setText(R.string.agent_call_settings_message) })
        }
        fun field(label: Int, value: String, type: Int): EditText {
            val input = EditText(context).apply {
                id = android.view.View.generateViewId()
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or type
                setText(value)
            }
            fields.addView(TextView(context).apply {
                setPadding(0, 12.dpToPx(), 0, 0)
                setText(label)
                labelFor = input.id
            })
            fields.addView(input)
            return input
        }
        val url = field(R.string.agent_call_endpoint, config.url, InputType.TYPE_TEXT_VARIATION_URI)
        val model = field(R.string.agent_call_asr_model, config.model, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val key = field(R.string.agent_call_api_key, config.key, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val scroll = ScrollView(context).apply { addView(fields) }
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.agent_call_settings)
            .setView(scroll)
            .setPositiveButton(R.string.action_save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val updated = AgentCallTranscriptionConfig(url.text.toString().trim(),
                    model.text.toString().trim(), key.text.toString().trim())
                if (!updated.valid()) {
                    toastOnUi(R.string.agent_call_settings_invalid)
                } else if (runCatching { updated.save(context) }.isFailure) {
                    toastOnUi(R.string.agent_call_settings_failed)
                } else dismiss()
            }
        }
        return dialog
    }
}
