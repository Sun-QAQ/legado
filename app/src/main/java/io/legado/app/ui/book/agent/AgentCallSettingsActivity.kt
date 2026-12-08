package io.legado.app.ui.book.agent

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.activity.viewModels
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModel
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityAgentCallSettingsBinding
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding

class AgentCallSettingsActivity : BaseActivity<ActivityAgentCallSettingsBinding>() {
    override val binding by viewBinding(ActivityAgentCallSettingsBinding::inflate)
    private val draft by viewModels<AgentCallSettingsDraft>()

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        val config = AgentCallTranscriptionConfig.read(this)
        binding.sttEndpoint.setText(config.url)
        binding.sttModel.setText(config.model)
        binding.sttKey.setText(draft.key ?: config.key)
        binding.sttKey.doAfterTextChanged { draft.key = it?.toString().orEmpty() }

        binding.sttFormScroll.setOnApplyWindowInsetsListenerCompat { view, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()).bottom
            view.updatePadding(bottom = bottom)
            insets
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.save, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.menu_save) return super.onCompatOptionsItemSelected(item)
        val config = AgentCallTranscriptionConfig(
            binding.sttEndpoint.text.toString().trim(),
            binding.sttModel.text.toString().trim(),
            binding.sttKey.text.toString().trim()
        )
        when {
            !config.valid() -> toastOnUi(R.string.agent_call_settings_invalid)
            runCatching { config.save(this) }.isFailure -> toastOnUi(R.string.agent_call_settings_failed)
            else -> finish()
        }
        return true
    }
}

// Keep an unsaved key across rotation without putting it in the saved view state.
internal class AgentCallSettingsDraft : ViewModel() {
    var key: String? = null
}
