package io.legado.app.ui.book.agent

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.data.entities.AiTtsVoice
import io.legado.app.databinding.ActivityAiTtsEditBinding
import io.legado.app.databinding.ItemAiTtsSourceBinding
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.Request

class AiTtsEditActivity : BaseActivity<ActivityAiTtsEditBinding>() {
    override val binding by viewBinding(ActivityAiTtsEditBinding::inflate)
    private val sourceType by lazy { intent.getStringExtra(EXTRA_TYPE) ?: AiTtsSource.TYPE_FISH }
    private val sourceId by lazy { intent.getStringExtra(EXTRA_ID) }
    private val isFish get() = sourceType == AiTtsSource.TYPE_FISH

    private var initialized = false
    private var saving = false
    private var voices = emptyList<AiTtsVoice>()
    private var defaultVoiceId: String? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.titleBar.setTitle(if (sourceId == null) R.string.ai_tts_add else R.string.ai_tts_edit)
        binding.ttsFishFields.isVisible = isFish
        binding.ttsCustomFields.isVisible = !isFish
        binding.ttsUrlField.isVisible = !isFish
        if (!isFish) binding.ttsKeyField.hint = getString(R.string.ai_tts_secret_optional)

        binding.ttsFormScroll.setOnApplyWindowInsetsListenerCompat { view, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()).bottom
            view.updatePadding(bottom = bottom)
            insets
        }

        initialized = savedInstanceState?.getBoolean(STATE_INITIALIZED) == true
        voices = GSON.fromJsonArray<AiTtsVoice>(savedInstanceState?.getString(STATE_VOICES)).getOrDefault(emptyList())
        defaultVoiceId = savedInstanceState?.getString(STATE_DEFAULT_VOICE_ID)

        binding.ttsAddVoice.setOnClickListener { editVoice() }
        supportFragmentManager.setFragmentResultListener(AiTtsVoiceEditDialog.RESULT, this) { _, result ->
            val voice = AiTtsVoice(
                requireNotNull(result.getString("id")),
                requireNotNull(result.getString("name")),
                requireNotNull(result.getString("referenceId"))
            )
            voices = if (voices.any { it.id == voice.id }) {
                voices.map { if (it.id == voice.id) voice else it }
            } else voices + voice
            renderVoices()
        }

        if (initialized) {
            if (isFish) renderVoices()
            return
        }

        binding.ttsAddVoice.isEnabled = false
        invalidateOptionsMenu()
        lifecycleScope.launch {
            val id = sourceId
            val source = if (id == null) {
                AiTtsSource(type = sourceType, name = if (isFish) getString(R.string.ai_tts_fish) else "")
            } else {
                appDb.aiTtsSourceDao.get(id)
            }
            if (source == null) {
                finish()
                return@launch
            }
            binding.ttsName.setText(source.name)
            binding.ttsKey.setText(source.apiKey)
            binding.ttsModel.setText(source.model)
            if (isFish) {
                voices = source.fishVoices()
                defaultVoiceId = voices.firstOrNull { it.referenceId == source.referenceId }?.id
                renderVoices()
                binding.ttsAddVoice.isEnabled = true
            }
            binding.ttsUrl.setText(source.url)
            binding.ttsHeaders.setText(source.headers)
            binding.ttsBody.setText(source.body)
            initialized = true
            invalidateOptionsMenu()
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.save, menu)
        menu.findItem(R.id.menu_save)?.isEnabled = initialized && !saving
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.menu_save) return super.onCompatOptionsItemSelected(item)
        if (initialized && !saving) save()
        return true
    }

    private fun renderVoices() {
        val list = binding.ttsVoiceList
        val inflater = LayoutInflater.from(list.context)
        list.removeAllViews()
        val service = ItemAiTtsSourceBinding.inflate(inflater, list, false)
        service.selectSource.setText(R.string.ai_tts_service_voice)
        service.selectSource.isChecked = defaultVoiceId == null
        service.sourceOptions.isVisible = false
        service.selectSource.setOnClickListener {
            defaultVoiceId = null
            renderVoices()
        }
        list.addView(service.root)

        voices.forEach { voice ->
            val row = ItemAiTtsSourceBinding.inflate(inflater, list, false)
            val name = ttsVoiceName(voice)
            row.selectSource.text = name
            row.sourceOptions.contentDescription = getString(R.string.ai_tts_voice_options, name)
            row.selectSource.isChecked = voice.id == defaultVoiceId
            row.selectSource.setOnClickListener {
                defaultVoiceId = voice.id
                renderVoices()
            }
            row.sourceOptions.setOnClickListener { anchor ->
                PopupMenu(this, anchor).apply {
                    menu.add(R.string.edit).setOnMenuItemClickListener {
                        editVoice(voice)
                        true
                    }
                    menu.add(R.string.delete).setOnMenuItemClickListener {
                        voices = voices.filterNot { it.id == voice.id }
                        if (defaultVoiceId == voice.id) defaultVoiceId = null
                        renderVoices()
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
        AiTtsVoiceEditDialog.newInstance(voice, existing).show(supportFragmentManager, "tts-voice-edit")
    }

    private fun save() {
        val name = binding.ttsName.text.toString().trim()
        val key = binding.ttsKey.text.toString().trim()
        val model = binding.ttsModel.text.toString().trim()
        if (name.isBlank()) {
            binding.ttsName.error = getString(R.string.ai_tts_name_required)
            return
        }
        if (isFish && key.isBlank()) {
            binding.ttsKey.error = getString(R.string.ai_tts_key_required)
            return
        }
        if (isFish && model.isBlank()) {
            binding.ttsModel.error = getString(R.string.ai_tts_model_required)
            return
        }

        val id = sourceId
        val source = AiTtsSource(
            name = name,
            type = sourceType,
            apiKey = key,
            model = model,
            referenceId = voices.firstOrNull { it.id == defaultVoiceId }?.referenceId.orEmpty(),
            url = binding.ttsUrl.text.toString().trim(),
            headers = binding.ttsHeaders.text.toString().trim(),
            body = binding.ttsBody.text.toString().trim(),
            voices = voices.toList().takeIf { isFish }
        ).let { if (id == null) it else it.copy(id = id) }

        val appContext = applicationContext
        saving = true
        invalidateOptionsMenu()
        lifecycleScope.launch {
            try {
                AiTtsClient.configure(source, "test", Request.Builder())
            } catch (_: RuntimeException) {
                appContext.toastOnUi(R.string.ai_tts_invalid)
                saving = false
                invalidateOptionsMenu()
                return@launch
            }
            try {
                val first = AiTtsPreferences.active(appContext) == null
                appDb.aiTtsSourceDao.save(source)
                if (first) AiTtsPreferences.select(appContext, source)
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                appContext.toastOnUi(R.string.ai_tts_save_error)
                saving = false
                invalidateOptionsMenu()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_INITIALIZED, initialized)
        outState.putString(STATE_VOICES, GSON.toJson(voices))
        outState.putString(STATE_DEFAULT_VOICE_ID, defaultVoiceId)
    }

    companion object {
        internal const val EXTRA_TYPE = "type"
        internal const val EXTRA_ID = "id"
        private const val STATE_INITIALIZED = "initialized"
        private const val STATE_VOICES = "voices"
        private const val STATE_DEFAULT_VOICE_ID = "defaultVoiceId"
    }
}
