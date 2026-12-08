package io.legado.app.ui.book.agent

import android.content.res.ColorStateList
import android.graphics.Paint
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.activity.viewModels
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityAgentSttProfileEditBinding
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.accentColor
import io.legado.app.utils.openUrl
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class AgentSttProfileEditActivity : BaseActivity<ActivityAgentSttProfileEditBinding>() {
    override val binding by viewBinding(ActivityAgentSttProfileEditBinding::inflate)
    private val draft by viewModels<AgentCallSettingsDraft>()
    private val profileId by lazy { intent.getStringExtra(EXTRA_PROFILE_ID) }
    private val presets by lazy {
        AgentSttPresets.list(
            getString(R.string.agent_stt_provider_dashscope),
            getString(R.string.ai_source_custom)
        )
    }
    private var currentKeyUrl: String = ""
    private var fetchingModels = false

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        val profile = profileId?.let { id ->
            runCatching { AgentSttStore.read(this).profiles.firstOrNull { it.id == id } }.getOrNull()
                ?: run {
                    toastOnUi(R.string.agent_stt_load_failed)
                    finish()
                    return
                }
        }
        binding.titleBar.setTitle(if (profile == null) R.string.agent_stt_add else R.string.agent_stt_edit)
        binding.sttFetchModels.imageTintList = ColorStateList.valueOf(accentColor)
        binding.sttFetchModels.setOnClickListener { fetchModels() }
        binding.sttKeyLink.setTextColor(accentColor)
        binding.sttKeyLink.paintFlags = binding.sttKeyLink.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        binding.sttKeyLink.setOnClickListener {
            currentKeyUrl.takeIf(String::isNotBlank)?.let(::openUrl)
        }
        binding.sttProvider.setOnClickListener {
            selector(getString(R.string.ai_source_supplier), presets.map { it.displayName }) { _, index ->
                applyPreset(index)
            }
        }
        val config = profile?.config ?: AgentCallTranscriptionConfig()
        if (savedInstanceState == null) {
            if (profile == null) {
                applyPreset(0)
            } else {
                binding.sttName.setText(profile.name)
                binding.sttEndpoint.setText(config.url)
                binding.sttModel.setText(config.model)
                val index = AgentSttPresets.detectIndex(presets, config, profile.name)
                binding.sttProvider.setText(presets[index].displayName)
                updateKeyLink(presets[index])
            }
        } else {
            val savedIndex = savedInstanceState.getInt(STATE_PRESET_INDEX, presets.lastIndex)
                .coerceIn(0, presets.lastIndex)
            updateKeyLink(presets[savedIndex])
        }
        binding.sttKey.setText(draft.key ?: config.key)
        binding.sttKey.doAfterTextChanged { draft.key = it?.toString().orEmpty() }

        binding.sttFormScroll.setOnApplyWindowInsetsListenerCompat { view, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()).bottom
            view.updatePadding(bottom = bottom)
            insets
        }
    }

    private fun applyPreset(index: Int) {
        val preset = presets[index]
        binding.sttProvider.setText(preset.displayName)
        binding.sttName.setText(preset.name)
        binding.sttEndpoint.setText(preset.url)
        binding.sttModel.setText(preset.model)
        updateKeyLink(preset)
    }

    private fun updateKeyLink(preset: AgentSttPreset) {
        currentKeyUrl = preset.apiKeyUrl
        binding.sttKeyLink.isVisible = currentKeyUrl.isNotBlank()
        if (currentKeyUrl.isNotBlank()) {
            binding.sttKeyLink.text = getString(R.string.agent_stt_get_api_key, currentKeyUrl)
        }
    }

    private fun fetchModels() {
        if (fetchingModels) return
        val endpoint = binding.sttEndpoint.text.toString().trim()
        val apiKey = binding.sttKey.text.toString().trim()
        if (endpoint.isEmpty()) {
            toastOnUi(R.string.input_base_url)
            return
        }
        if (apiKey.isEmpty()) {
            toastOnUi(R.string.agent_call_api_key)
            return
        }
        fetchingModels = true
        binding.sttFetchModels.isEnabled = false
        binding.sttFetchModels.alpha = 0.4f
        lifecycleScope.launch {
            try {
                val models = AgentSttModelFetcher.fetch(endpoint, apiKey)
                if (models.isEmpty()) {
                    toastOnUi(getString(R.string.fetch_models_fail, getString(R.string.empty)))
                } else {
                    toastOnUi(getString(R.string.fetch_models_success, models.size))
                    selector(getString(R.string.agent_call_asr_model), models) { _, index ->
                        binding.sttModel.setText(models[index])
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                toastOnUi(getString(R.string.fetch_models_fail, error.localizedMessage ?: error.javaClass.simpleName))
            } finally {
                fetchingModels = false
                binding.sttFetchModels.isEnabled = true
                binding.sttFetchModels.alpha = 1f
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val index = presets.indexOfFirst { it.displayName == binding.sttProvider.text?.toString() }
            .takeIf { it >= 0 } ?: presets.lastIndex
        outState.putInt(STATE_PRESET_INDEX, index)
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.save, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.menu_save) return super.onCompatOptionsItemSelected(item)
        val name = binding.sttName.text.toString().trim()
        val config = AgentCallTranscriptionConfig(
            binding.sttEndpoint.text.toString().trim(),
            binding.sttModel.text.toString().trim(),
            binding.sttKey.text.toString().trim()
        )
        when {
            name.isEmpty() -> binding.sttName.error = getString(R.string.agent_stt_name_required)
            !config.valid() -> toastOnUi(R.string.agent_call_settings_invalid)
            runCatching { AgentSttStore.update(this) { it.save(profileId, name, config) } }.isFailure ->
                toastOnUi(R.string.agent_call_settings_failed)
            else -> finish()
        }
        return true
    }

    companion object {
        internal const val EXTRA_PROFILE_ID = "profileId"
        private const val STATE_PRESET_INDEX = "presetIndex"
    }
}

// Keep an unsaved key across rotation without putting it in the saved view state.
internal class AgentCallSettingsDraft : ViewModel() {
    var key: String? = null
}
