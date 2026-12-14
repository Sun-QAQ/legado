package io.legado.app.ui.book.agent

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.MenuItem
import android.widget.CompoundButton
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.data.entities.AiPersona
import io.legado.app.databinding.ActivityAiSkillManageBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.secondaryTextColor
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AI Skill 管理：支持上传 Skill 压缩包，并针对当前人格独立启用或禁用。
 */
class AiSkillManageActivity : BaseActivity<ActivityAiSkillManageBinding>() {

    override val binding by viewBinding(ActivityAiSkillManageBinding::inflate)
    private val isLibraryMode by lazy { intent.getBooleanExtra(EXTRA_LIBRARY_MODE, false) }
    private val personaId by lazy { intent.getLongExtra(EXTRA_PERSONA_ID, AiPersona.DEFAULT_ID) }
    private var currentSkills: List<AgentSkill> = emptyList()

    private val pickSkillZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importSkillArchive(uri)
        }
    }

    private val toggleAll = CompoundButton.OnCheckedChangeListener { _, enabled ->
        val allIds = currentSkills.map { it.id }
        AgentSkillPreferences.setAllEnabled(this, personaId, allIds, enabled)
        refreshSkills()
    }

    private val adapter by lazy {
        AiSkillAdapter(
            context = this,
            showToggle = !isLibraryMode,
            allowDelete = isLibraryMode,
            callBack = object : AiSkillAdapter.CallBack {
                override fun setSkillEnabled(skill: AgentSkill, enabled: Boolean) {
                    if (isLibraryMode) return
                    AgentSkillPreferences.setEnabled(this@AiSkillManageActivity, personaId, skill.id, enabled)
                    refreshSkills()
                }

                override fun viewSkill(skill: AgentSkill) {
                    showSkillDetail(skill)
                }

                override fun deleteSkill(skill: AgentSkill) {
                    if (!isLibraryMode) return
                    confirmDeleteSkill(skill)
                }
            }
        )
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        if (!isLibraryMode) {
            binding.titleBar.subtitle = intent.getStringExtra(EXTRA_PERSONA_NAME)
                .orEmpty().ifBlank { getString(R.string.agent_persona_default) }
        }
        binding.tvUsage.setText(
            if (isLibraryMode) R.string.agent_skill_usage_library else R.string.agent_skill_usage
        )
        binding.tvEmpty.setText(
            if (isLibraryMode) R.string.agent_skill_empty else R.string.agent_skill_empty_persona
        )
        binding.swtAllSkills.isVisible = !isLibraryMode
        binding.dividerAllSkills.isVisible = !isLibraryMode
        binding.tvUsage.setTextColor(secondaryTextColor)
        binding.tvEmpty.setTextColor(secondaryTextColor)
        binding.recyclerView.addItemDecoration(VerticalDivider(this))
        binding.recyclerView.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refreshSkills()
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        if (isLibraryMode) {
            menuInflater.inflate(R.menu.ai_skill_manage, menu)
        }
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_upload_skill -> if (isLibraryMode) launchZipPicker()
        }
        return super.onCompatOptionsItemSelected(item)
    }

    private fun launchZipPicker() {
        try {
            pickSkillZip.launch(
                arrayOf(
                    "application/zip",
                    "application/x-zip-compressed",
                    "application/octet-stream",
                    "*/*"
                )
            )
        } catch (_: ActivityNotFoundException) {
            toastOnUi(getString(R.string.agent_skill_upload_failed, "未找到可用的文件选择器"))
        }
    }

    private fun importSkillArchive(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = resolveDisplayName(uri)
                    val inputStream = contentResolver.openInputStream(uri)
                        ?: throw IllegalArgumentException("无法读取所选文件")
                    inputStream.use { stream ->
                        AgentSkills.storage(this@AiSkillManageActivity).importZip(stream, fileName)
                    }
                }
            }
            result.onSuccess { skill ->
                toastOnUi(getString(R.string.agent_skill_upload_success, skill.name))
                refreshSkills()
            }.onFailure { error ->
                val message = error.localizedMessage ?: error.message ?: "未知错误"
                toastOnUi(getString(R.string.agent_skill_upload_failed, message))
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) {
                return cursor.getString(index).orEmpty()
            }
        }
        return uri.lastPathSegment.orEmpty()
    }

    private fun refreshSkills() {
        lifecycleScope.launch {
            val skills = withContext(Dispatchers.IO) {
                AgentSkills.list(this@AiSkillManageActivity)
            }
            currentSkills = skills
            val enabledIds = if (isLibraryMode) {
                emptySet()
            } else {
                AgentSkillPreferences.enabledIds(this@AiSkillManageActivity, personaId)
            }
            if (!isLibraryMode) {
                val totalCount = skills.size
                val enabledCount = skills.count { it.id in enabledIds }
                binding.swtAllSkills.apply {
                    setOnCheckedChangeListener(null)
                    isEnabled = totalCount > 0
                    isChecked = totalCount > 0 && enabledCount == totalCount
                    text = if (enabledCount in 1 until totalCount) {
                        getString(R.string.agent_skills_all_partial, enabledCount, totalCount)
                    } else {
                        getString(R.string.agent_skills_all)
                    }
                    setOnCheckedChangeListener(toggleAll)
                }
            }

            binding.tvEmpty.isVisible = skills.isEmpty()
            adapter.submitList(skills.map { AiSkillListItem(it, it.id in enabledIds) })
        }
    }

    private fun showSkillDetail(skill: AgentSkill) {
        lifecycleScope.launch {
            val contentResult = withContext(Dispatchers.IO) {
                runCatching {
                    AgentSkills.storage(this@AiSkillManageActivity).readFile(skill.id, maxChars = 8000)
                }
            }
            contentResult.onSuccess { content ->
                alert(title = skill.name) {
                    setMessage(content)
                    positiveButton(R.string.ok)
                }
            }.onFailure { error ->
                val message = error.localizedMessage ?: error.message ?: "未知错误"
                toastOnUi(getString(R.string.agent_skill_read_failed, message))
            }
        }
    }

    private fun confirmDeleteSkill(skill: AgentSkill) {
        alert(R.string.draw) {
            setMessage(getString(R.string.agent_skill_delete_confirm, skill.name))
            noButton()
            yesButton {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        AgentSkills.storage(this@AiSkillManageActivity).delete(skill.id)
                    }
                    toastOnUi(R.string.delete)
                    refreshSkills()
                }
            }
        }
    }

    companion object {
        private const val EXTRA_LIBRARY_MODE = "libraryMode"
        private const val EXTRA_PERSONA_ID = "personaId"
        private const val EXTRA_PERSONA_NAME = "personaName"

        internal fun intentForLibrary(context: Context) =
            Intent(context, AiSkillManageActivity::class.java)
                .putExtra(EXTRA_LIBRARY_MODE, true)

        internal fun intent(context: Context, personaId: Long, personaName: String) =
            Intent(context, AiSkillManageActivity::class.java)
                .putExtra(EXTRA_LIBRARY_MODE, false)
                .putExtra(EXTRA_PERSONA_ID, personaId)
                .putExtra(EXTRA_PERSONA_NAME, personaName)
    }
}
