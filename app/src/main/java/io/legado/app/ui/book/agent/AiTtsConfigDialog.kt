package io.legado.app.ui.book.agent

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.databinding.DialogAiTtsConfigBinding
import io.legado.app.databinding.DialogAiTtsEditBinding
import io.legado.app.databinding.ItemAiTtsSourceBinding
import io.legado.app.lib.dialogs.selector
import io.legado.app.utils.applyRoundedWindowBackground
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.Request

class AiTtsConfigDialog : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = AlertDialog.Builder(requireContext())
        val binding = DialogAiTtsConfigBinding.inflate(LayoutInflater.from(builder.context))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appDb.aiTtsSourceDao.observeAll().collect { sources -> render(binding, sources) }
            }
        }
        return builder.setTitle(R.string.ai_tts_config)
            .setView(binding.root)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.add, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        val dialog = requireDialog() as AlertDialog
        dialog.applyRoundedWindowBackground()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            requireContext().selector(R.string.ai_tts_add, listOf(
                getString(R.string.ai_tts_fish), getString(R.string.ai_tts_custom)
            )) { _, index ->
                edit(if (index == 0) AiTtsSource.TYPE_FISH else AiTtsSource.TYPE_CUSTOM)
            }
        }
    }

    private fun render(binding: DialogAiTtsConfigBinding, sources: List<AiTtsSource>) {
        val preferredId = AiTtsPreferences.selectedId(requireContext())
        val selectedId = sources.firstOrNull { it.id == preferredId }?.id ?: sources.firstOrNull()?.id
        binding.empty.isVisible = sources.isEmpty()
        binding.sources.removeAllViews()
        val inflater = LayoutInflater.from(binding.root.context)
        sources.forEach { source ->
            val row = ItemAiTtsSourceBinding.inflate(inflater, binding.sources, false)
            val type = getString(if (source.isFish) R.string.ai_tts_fish else R.string.ai_tts_custom)
            row.selectSource.text = if (source.name == type) type
                else getString(R.string.ai_tts_source_label, source.name, type)
            row.selectSource.isChecked = source.id == selectedId
            row.selectSource.setOnClickListener {
                AiTtsPreferences.select(requireContext(), source)
                render(binding, sources)
            }
            row.sourceOptions.contentDescription = getString(R.string.ai_tts_source_options, source.name)
            row.sourceOptions.setOnClickListener { showOptions(it, source) }
            binding.sources.addView(row.root)
        }
    }

    private fun showOptions(anchor: View, source: AiTtsSource) {
        PopupMenu(requireContext(), anchor).apply {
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

    private fun edit(type: String, id: String? = null) {
        AiTtsEditDialog().apply { arguments = bundleOf("type" to type, "id" to id) }
            .show(childFragmentManager, "ai-tts-edit")
    }

    private fun confirmDelete(source: AiTtsSource) {
        AlertDialog.Builder(requireContext())
            .setMessage(getString(R.string.ai_tts_delete_prompt, source.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                val context = requireContext().applicationContext
                lifecycleScope.launch {
                    try {
                        appDb.aiTtsSourceDao.delete(source)
                        if (AiTtsPreferences.selectedId(context) == source.id) {
                            AiTtsPreferences.active(context)?.let { AiTtsPreferences.select(context, it) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        context.toastOnUi(R.string.ai_tts_delete_error)
                    }
                }
            }.show()
    }
}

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
        binding.ttsModel.setOnClickListener {
            requireContext().selector(R.string.ai_tts_model, AiTtsClient.fishModels) { _, index ->
                binding.ttsModel.setText(AiTtsClient.fishModels[index])
            }
        }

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
        if (name.isBlank()) {
            binding.ttsName.error = getString(R.string.ai_tts_name_required)
            return
        }
        if (type == AiTtsSource.TYPE_FISH && key.isBlank()) {
            binding.ttsKey.error = getString(R.string.ai_tts_key_required)
            return
        }

        val source = AiTtsSource(
            name = name,
            type = type,
            apiKey = key,
            model = binding.ttsModel.text.toString(),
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
