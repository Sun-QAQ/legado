package io.legado.app.ui.book.agent

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.databinding.DialogAiPersonaEditBinding
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.utils.applyTint
import io.legado.app.utils.setLayout
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.launch

/**
 * AI 人格编辑
 */
class AiPersonaEditDialog() : BaseDialogFragment(R.layout.dialog_ai_persona_edit, true) {

    constructor(id: Long) : this() {
        arguments = Bundle().apply {
            putLong("id", id)
        }
    }

    private val binding by viewBinding(DialogAiPersonaEditBinding::bind)
    private val viewModel by viewModels<AiPersonaEditViewModel>()
    private var fieldsInitialized = false
    private val pickAvatar = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !childFragmentManager.isStateSaved) {
            AiPersonaAvatarCropDialog.newInstance(uri).show(childFragmentManager, AiPersonaAvatarCropDialog.REQUEST_KEY)
        }
    }

    override fun onStart() {
        super.onStart()
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        fieldsInitialized = savedInstanceState?.getBoolean("fieldsInitialized") == true
        binding.toolBar.setBackgroundColor(backgroundColor)
        binding.toolBar.inflateMenu(R.menu.ai_persona_edit)
        binding.toolBar.menu.applyTint(requireContext())
        binding.toolBar.setOnMenuItemClickListener {
            if (it.itemId == R.id.menu_save) save()
            true
        }
        binding.personaName.isVisible = !viewModel.isDefault
        binding.personaPrompt.isVisible = !viewModel.isDefault && !viewModel.isHermes
        if (viewModel.isDefault) binding.toolBar.setTitle(R.string.agent_persona_default)
        if (viewModel.isHermes) {
            binding.tvName.filters = arrayOf(InputFilter.LengthFilter(HermesConnection.MAX_NAME_LENGTH))
        }
        childFragmentManager.setFragmentResultListener(
            AiPersonaAvatarCropDialog.REQUEST_KEY, viewLifecycleOwner
        ) { _, result ->
            val uri = result.getString(AiPersonaAvatarCropDialog.URI_KEY) ?: return@setFragmentResultListener
            val crop = PersonaAvatarCrop.fromArray(result.getFloatArray(AiPersonaAvatarCropDialog.CROP_KEY))
                ?: return@setFragmentResultListener
            viewModel.selectAvatar(Uri.parse(uri), crop)
        }
        binding.chooseAvatar.setOnClickListener {
            try {
                pickAvatar.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: ActivityNotFoundException) {
                toastOnUi(R.string.ai_persona_avatar_read_error)
            }
        }
        binding.removeAvatar.setOnClickListener { viewModel.removeAvatar() }
        binding.tvName.doAfterTextChanged { renderAvatar(viewModel.state.value) }
        render(viewModel.state.value)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
    }

    private fun render(state: AiPersonaEditorState) {
        if (state.saved) {
            toastOnUi(R.string.action_save)
            dismissAllowingStateLoss()
            return
        }
        state.persona?.let { persona ->
            if (!fieldsInitialized) {
                fieldsInitialized = true
                binding.tvName.setText(persona.name)
                binding.tvPrompt.setText(persona.prompt)
            }
        }
        val ready = state.persona != null && !state.busy
        binding.toolBar.menu.findItem(R.id.menu_save).isEnabled = ready
        listOf(binding.chooseAvatar, binding.removeAvatar).forEach {
            it.isEnabled = ready
            it.alpha = if (ready) 1f else 0.5f
        }
        binding.removeAvatar.isVisible = state.avatar != null
        binding.tvName.isEnabled = state.persona != null
        binding.tvPrompt.isEnabled = state.persona != null
        renderAvatar(state)
    }

    private fun renderAvatar(state: AiPersonaEditorState) {
        if (state.persona == null) return
        val name = if (viewModel.isDefault) getString(R.string.agent_persona_default)
        else binding.tvName.text?.toString().orEmpty()
        binding.avatarPreview.bind(viewModel.contactKey, name, state.avatar)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("fieldsInitialized", fieldsInitialized)
    }

    private fun save() {
        val name = binding.tvName.text?.toString()?.trim().orEmpty()
        val prompt = binding.tvPrompt.text?.toString()?.trim().orEmpty()
        if (viewModel.isHermes) {
            if (name.isEmpty()) {
                toastOnUi(R.string.agent_hermes_name_required)
                return
            }
            viewModel.save(name, "")
            return
        }
        if (!viewModel.isDefault && name.isEmpty()) {
            toastOnUi(R.string.ai_persona_name)
            return
        }
        if (!viewModel.isDefault && prompt.isEmpty()) {
            toastOnUi(R.string.ai_persona_prompt)
            return
        }
        viewModel.save(name, prompt)
    }

    companion object {
        fun forHermes(hermesId: String) = AiPersonaEditDialog().apply {
            arguments = Bundle().apply {
                putString("hermesId", hermesId)
            }
        }
    }

}
