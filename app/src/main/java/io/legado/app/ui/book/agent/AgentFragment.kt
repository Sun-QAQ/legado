package io.legado.app.ui.book.agent

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ArrayAdapter
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppConst
import io.legado.app.base.BaseFragment
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiSource
import io.legado.app.data.entities.AiModelThinking
import io.legado.app.data.entities.AiPersona
import io.legado.app.data.entities.SearchBook
import io.legado.app.databinding.FragmentAgentBinding
import io.legado.app.databinding.DialogHermesConnectionBinding
import io.legado.app.databinding.ItemAgentAttachmentBinding
import io.legado.app.databinding.ItemAgentThinkingOptionBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.filletBackground
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.association.ImportBookSourceDialog
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.utils.applyTint
import io.legado.app.utils.dpToPx
import io.legado.app.utils.imeHeight
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Agent 对话
 */
class AgentFragment() : BaseFragment(R.layout.fragment_agent), MainFragmentInterface {

    constructor(position: Int) : this() {
        arguments = Bundle().apply {
            putInt("position", position)
        }
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentAgentBinding::bind)
    private val viewModel by viewModels<AgentViewModel>()
    private val supplierViewModel by viewModels<AiSourceManageViewModel>()
    private val thinkingViewModel by viewModels<AiSourceEditViewModel>()
    private var currentThinkingSource: AiSource? = null
    private var personaOptions = emptyList<AiPersona>()
    private val thinkingEfforts = listOf("", "minimal", "low", "medium", "high", "xhigh", "max")
    private var modelListBackCallback: OnBackPressedCallback? = null
    private val modelAdapter by lazy {
        AgentModelAdapter(requireContext(), select = { source, model ->
            if (binding.tvSupplierModel.isEnabled) {
                supplierViewModel.select(source, model)
                setModelListExpanded(false)
            }
        }, manage = {
            setModelListExpanded(false)
            startActivity<AiSourceManageActivity>()
        })
    }
    private var autoScroll: AgentAutoScroll? = null
    private var pendingCameraPath: String? = null
    private val selectPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { viewModel.addDraftAttachment(it) }
    }
    private val selectFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.addDraftAttachment(it) }
    }
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingCameraPath?.let(::File)
        pendingCameraPath = null
        if (success && file != null) {
            val uri = FileProvider.getUriForFile(requireContext(), AppConst.authority, file)
            viewModel.addDraftAttachment(uri, temporaryFile = file)
        } else {
            file?.delete()
        }
    }
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else toastOnUi(R.string.agent_attachment_camera_denied)
    }
    private val adapter by lazy { AgentAdapter(requireContext(), object : AgentAdapter.CallBack {
        override fun openBook(book: SearchBook) {
            openBookInfo(book)
        }
        override fun onLoadMore() {
            viewModel.continueSearch()
        }
        override fun importBookSource(source: SourceRepositoryItem) {
            showDialogFragment(ImportBookSourceDialog(source.jsonUrl))
        }
        override fun openGeneratedImage(path: String) {
            showDialogFragment(PhotoDialog(path))
        }
        override fun onMessageLongClick(message: AgentMessage, anchor: View) {
            val id = message.id ?: return
            if (!viewModel.canModifyMessages()) {
                toastOnUi(R.string.agent_message_busy)
                return
            }
            PopupMenu(requireContext(), anchor).apply {
                menu.add(0, R.id.menu_edit, 0, R.string.agent_message_edit)
                menu.add(0, R.id.menu_del, 1, R.string.delete)
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        R.id.menu_edit -> showDialogFragment(AgentMessageEditDialog(id))
                        R.id.menu_del -> if (!viewModel.deleteMessage(id) && viewModel.canModifyMessages()) {
                            toastOnUi(R.string.agent_message_missing)
                        }
                    }
                    true
                }
            }.show()
        }
    }) }

    @OptIn(FlowPreview::class)
    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        pendingCameraPath = savedInstanceState?.getString("agentCameraPath")
        setSupportToolbar(binding.titleBar.toolbar)
        val agentSwitchView = binding.titleBar.toolbar.findViewById<TextView>(R.id.tv_agent_backend)
        val personaTitleView = binding.titleBar.toolbar.findViewById<TextView>(R.id.tv_agent_persona)
        val personaAdapter = ArrayAdapter<String>(requireContext(), R.layout.item_agent_persona_option)
        binding.personaList.adapter = personaAdapter
        personaTitleView?.setOnClickListener {
            if (it.isEnabled && personaOptions.isNotEmpty()) setPersonaListExpanded(!binding.personaList.isVisible)
        }
        binding.personaList.setOnItemClickListener { _, _, index, _ ->
            if (personaTitleView?.isEnabled != true) return@setOnItemClickListener
            val persona = personaOptions.getOrNull(index) ?: return@setOnItemClickListener
            if (persona.id == 0L) viewModel.selectDefaultPersona()
            else viewModel.selectPersona(persona.id, persona.name, persona.prompt)
            closeInputPanels()
        }
        viewModel.startConversationHistory()
        binding.btnSend.backgroundTintList = ColorStateList.valueOf(requireContext().accentColor)
        binding.llInput.applyAgentInputInsets()
        binding.recyclerView.layoutManager = LinearLayoutManager(requireContext()).apply {
            // 键盘改变列表高度时，以底部消息为锚点，保持最新对话可见。
            stackFromEnd = true
        }
        binding.recyclerView.addItemDecoration(VerticalDivider(requireContext()))
        // 流式回复持续改变高度，默认 change 动画会反复交叉淡入并造成跳动。
        binding.recyclerView.itemAnimator = null
        binding.recyclerView.adapter = adapter
        autoScroll = AgentAutoScroll(binding.recyclerView)
        binding.btnSend.setOnClickListener {
            sendInput()
        }
        binding.btnUpload.setOnClickListener { showUploadOptions() }
        binding.modelList.layoutManager = LinearLayoutManager(requireContext())
        binding.modelList.adapter = modelAdapter
        modelListBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = closeInputPanels()
        }.also { requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, it) }
        binding.tvSupplierModel.setOnClickListener {
            if (viewModel.isHermes) showHermesConnections()
            else if (binding.tvSupplierModel.isEnabled) setModelListExpanded(!binding.modelList.isVisible)
        }
        agentSwitchView.setOnClickListener { showAgentPicker(it) }
        binding.btnThinking.setOnClickListener {
            if (binding.btnThinking.isEnabled) setThinkingExpanded(!binding.thinkingPanel.isVisible)
        }
        binding.recyclerView.setOnTouchListener { _, _ ->
            closeInputPanels()
            false
        }
        binding.etInput.setOnTouchListener { _, _ ->
            closeInputPanels()
            false
        }
        binding.etInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                sendInput()
                true
            } else {
                false
            }
        }
        binding.etInput.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                // 按下时仅发送一次，并消费抬起和长按事件，避免换行或重复发送。
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    sendInput()
                }
                true
            } else {
                false
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.messages.collect {
                    adapter.setItems(it)
                    autoScroll?.requestScroll()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // 合并密集的 token 更新；最终全文由 messages 立即补齐，不会丢字。
                viewModel.streamingText.sample(50).collect {
                    it?.let { text -> adapter.updateLastText(text) }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { HermesConnectionStore.readAll(requireContext().applicationContext) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(
                    viewModel.waiting, viewModel.hermes, viewModel.hermesNotice, viewModel.hermesStopping,
                    HermesConnectionStore.names
                ) { waiting, hermes, notice, stopping, connectionNames ->
                    val action = when {
                        waiting && hermes?.protocol == HermesProtocol.RESPONSES -> R.string.agent_hermes_stop_receiving
                        waiting -> R.string.agent_interrupt
                        hermes?.pending != null -> R.string.agent_hermes_resume
                        else -> R.string.agent_send
                    }
                    val icon = when {
                        waiting -> R.drawable.ic_stop_black_24dp
                        hermes?.pending != null -> R.drawable.ic_refresh_black_24dp
                        else -> R.drawable.ic_send
                    }
                    binding.btnSend.setImageResource(icon)
                    binding.btnSend.contentDescription = getString(action)
                    agentSwitchView.text = if (hermes == null) getString(R.string.agent_local) else {
                        connectionNames[hermes.connectionId] ?: getString(R.string.agent_cloud_hermes)
                    }
                    agentSwitchView.contentDescription = getString(
                        R.string.agent_switch_backend, agentSwitchView.text
                    )
                    binding.tvHermesNotice.text = if (stopping) getString(R.string.agent_hermes_stopping) else notice
                    binding.tvHermesNotice.isVisible = !binding.tvHermesNotice.text.isNullOrBlank()
                }.collect {
                    updateSupplierControl()
                    updateAttachmentControls()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.draftAttachments.collect { attachments ->
                        binding.attachmentScroll.visibility = if (attachments.isEmpty()) View.GONE else View.VISIBLE
                        binding.llAttachments.removeAllViews()
                        attachments.forEachIndexed { index, attachment ->
                            val item = ItemAgentAttachmentBinding.inflate(layoutInflater, binding.llAttachments, false)
                            item.tvName.text = attachment.name
                            item.btnRemove.contentDescription = getString(R.string.agent_attachment_remove) + ": " + attachment.name
                            item.btnRemove.setOnClickListener { viewModel.removeDraftAttachment(index) }
                            if (attachment.mimeType.startsWith("image/")) {
                                Glide.with(this@AgentFragment).load(attachment.bytes)
                                    .error(R.drawable.image_loading_error).into(item.ivPreview)
                            }
                            binding.llAttachments.addView(item.root)
                        }
                        updateAttachmentControls()
                    }
                }
                launch {
                    viewModel.attachmentBusy.collect { updateAttachmentControls() }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.currentPersonaName.collect { name ->
                    personaTitleView?.text = name
                    personaTitleView?.contentDescription = getString(R.string.agent_change_persona, name)
                }
            }
        }
        observeSuppliers()
        observePersonas(personaAdapter)
    }

    private fun observeSuppliers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(
                    appDb.aiSourceDao.observeAll().catch {
                        AppLog.put("获取AI供应商列表失败", it)
                    }.flowOn(Dispatchers.IO),
                    viewModel.currentSupplierId
                ) { sources, _ -> sources.filter { it.enabled } }.collect { sources ->
                    viewModel.restoreSupplier(sources)
                    modelAdapter.update(sources, viewModel.currentSupplierId.value)
                    val source = sources.firstOrNull { it.id == viewModel.currentSupplierId.value }
                    if (currentThinkingSource?.id != source?.id || currentThinkingSource?.model != source?.model) {
                        setThinkingExpanded(false)
                    }
                    currentThinkingSource = source
                    updateSupplierControl()
                    updateThinkingControl()
                    updateAttachmentControls()
                }
            }
        }
    }

    private fun updateSupplierControl() {
        val hermes = viewModel.hermes.value
        val source = currentThinkingSource
        binding.tvSupplierModel.text = when {
            hermes != null -> hermes.protocol.label
            source == null -> getString(R.string.ai_source_select_use)
            else -> getString(
                R.string.agent_supplier_model,
                source.name.ifBlank { getString(R.string.ai_source_supplier) },
                source.model.ifBlank { getString(R.string.agent_model_not_selected) }
            )
        }
        binding.tvSupplierModel.contentDescription = if (hermes != null) {
            getString(R.string.agent_hermes_connection)
        } else {
            getString(R.string.agent_change_supplier_model, binding.tvSupplierModel.text)
        }
    }

    private fun setModelListExpanded(expanded: Boolean) {
        if (expanded) {
            setThinkingExpanded(false)
            setPersonaListExpanded(false)
        }
        binding.modelList.isVisible = expanded
        if (expanded) binding.modelList.scrollToPosition(modelAdapter.currentGroupPosition())
        updatePanelBackCallback()
    }

    private fun setThinkingExpanded(expanded: Boolean) {
        if (expanded) {
            setModelListExpanded(false)
            setPersonaListExpanded(false)
            renderThinkingOptions()
            binding.thinkingPanel.scrollTo(0, 0)
        }
        binding.thinkingPanel.isVisible = expanded
        binding.btnThinking.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0, 0, if (expanded) R.drawable.ic_arrow_drop_down else R.drawable.ic_arrow_drop_up, 0
        )
        updatePanelBackCallback()
    }

    private fun closeInputPanels() {
        if (binding.modelList.isVisible) setModelListExpanded(false)
        if (binding.thinkingPanel.isVisible) setThinkingExpanded(false)
        if (binding.personaList.isVisible) setPersonaListExpanded(false)
    }

    private fun setPersonaListExpanded(expanded: Boolean) {
        if (expanded) {
            setModelListExpanded(false)
            setThinkingExpanded(false)
        }
        binding.personaList.isVisible = expanded
        if (expanded) binding.personaList.setSelection(binding.personaList.checkedItemPosition.coerceAtLeast(0))
        updatePanelBackCallback()
    }

    private fun updatePanelBackCallback() {
        modelListBackCallback?.isEnabled = binding.modelList.isVisible || binding.thinkingPanel.isVisible || binding.personaList.isVisible
    }

    private fun thinkingLabel(config: AiModelThinking): String = when (config.mode) {
        "disabled" -> resources.getStringArray(R.array.ai_thinking_modes)[2]
        "enabled" -> {
            val index = thinkingEfforts.indexOf(config.effort)
            if (index > 0) resources.getStringArray(R.array.ai_thinking_efforts)[index]
            else getString(R.string.ai_thinking_default_short)
        }
        else -> getString(R.string.ai_thinking_default_short)
    }

    private fun updateThinkingControl() {
        val source = currentThinkingSource
        val label = thinkingLabel(source?.getModelThinking() ?: AiModelThinking())
        binding.btnThinking.text = getString(R.string.ai_thinking_level_short, label)
        binding.btnThinking.setTextColor(requireContext().accentColor)
        binding.btnThinking.contentDescription = if (source == null) getString(R.string.ai_model_thinking)
            else getString(R.string.ai_thinking_for_model, source.model, label)
        if (binding.thinkingPanel.isVisible) renderThinkingOptions()
    }

    private fun renderThinkingOptions() {
        binding.thinkingOptions.removeAllViews()
        val source = currentThinkingSource ?: return
        val config = source.getModelThinking()
        val options = listOf(config.copy(mode = "disabled"), config.copy(mode = "default")) +
            thinkingEfforts.drop(1).map { config.copy(mode = "enabled", effort = it) }
        options.forEach { option ->
            binding.thinkingOptions.addView(ItemAgentThinkingOptionBinding.inflate(
                layoutInflater, binding.thinkingOptions, false
            ).root.apply {
                id = View.generateViewId()
                text = thinkingLabel(option)
                // 旧配置中仅开启、未指定等级的情况，显示为默认，不改写已保存设置。
                isChecked = if (config.mode == "enabled" && config.effort.isBlank()) {
                    option.mode == "default"
                } else {
                    option.mode == config.mode &&
                        (option.mode != "enabled" || option.effort == config.effort)
                }
                setOnClickListener {
                    if (binding.btnThinking.isEnabled && currentThinkingSource?.id == source.id &&
                        currentThinkingSource?.model == source.model) {
                        thinkingViewModel.saveModelThinking(source.id, source.model, option,
                            success = {},
                            error = { toastOnUi(it.localizedMessage ?: getString(R.string.ai_thinking_save_failed)) }
                        )
                    }
                    setThinkingExpanded(false)
                }
            })
        }
    }

    private fun observePersonas(adapter: ArrayAdapter<String>) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(
                    appDb.aiPersonaDao.observeAll().catch {
                        AppLog.put("获取AI人格列表失败", it)
                    }.flowOn(Dispatchers.IO),
                    viewModel.currentPersonaId
                ) { personas, _ -> personas }.collect { personas ->
                    viewModel.restorePersona(personas)
                    personaOptions = listOf(AiPersona(id = 0L, name = getString(R.string.agent_persona_default))) + personas
                    adapter.setNotifyOnChange(false)
                    adapter.clear()
                    adapter.addAll(personaOptions.map { it.name })
                    adapter.notifyDataSetChanged()
                    binding.personaList.clearChoices()
                    binding.personaList.setItemChecked(
                        personaOptions.indexOfFirst { it.id == viewModel.currentPersonaId.value }.coerceAtLeast(0), true
                    )
                }
            }
        }
    }

    private fun sendInput() {
        closeInputPanels()
        if (viewModel.waiting.value) {
            viewModel.cancel()
            return
        }
        if (viewModel.hermes.value?.pending != null) {
            autoScroll?.followLatest()
            viewModel.resumeHermes()
            return
        }
        val text = binding.etInput.text?.toString()?.trim().orEmpty()
        if (viewModel.attachmentBusy.value) return
        if (viewModel.draftAttachments.value.isNotEmpty()) {
            autoScroll?.followLatest()
            viewLifecycleOwner.lifecycleScope.launch {
                if (viewModel.sendDraftAttachments(text) && binding.etInput.text?.toString()?.trim() == text) {
                    binding.etInput.setText("")
                }
            }
            return
        }
        if (text.isEmpty()) return
        autoScroll?.followLatest()
        binding.etInput.setText("")
        viewModel.send(text)
    }

    private fun updateAttachmentControls() {
        val busy = viewModel.attachmentBusy.value
        val cloud = viewModel.isHermes
        val waiting = viewModel.waiting.value
        binding.btnUpload.isVisible = !cloud
        binding.btnUpload.isEnabled = !busy && !waiting
        binding.btnUpload.alpha = if (binding.btnUpload.isEnabled) 1f else 0.4f
        binding.btnSend.isEnabled = (!busy || waiting) && !viewModel.hermesStopping.value
        binding.titleBar.toolbar.findViewById<View>(R.id.tv_agent_backend).apply {
            isEnabled = !busy && !waiting
            alpha = if (isEnabled) 1f else 0.4f
        }
        binding.tvSupplierModel.isEnabled = !busy && !waiting
        binding.tvSupplierModel.alpha = if (binding.tvSupplierModel.isEnabled) 1f else 0.4f
        binding.titleBar.toolbar.findViewById<TextView>(R.id.tv_agent_persona)?.apply {
            isVisible = !cloud
            isEnabled = !cloud && binding.tvSupplierModel.isEnabled
            alpha = if (isEnabled) 1f else 0.4f
        }
        binding.btnThinking.isVisible = !cloud
        binding.btnThinking.isEnabled = !cloud && binding.tvSupplierModel.isEnabled && !currentThinkingSource?.model.isNullOrBlank()
        binding.btnThinking.alpha = if (binding.btnThinking.isEnabled) 1f else 0.4f
        if (cloud || !binding.tvSupplierModel.isEnabled) closeInputPanels()
        else if (!binding.btnThinking.isEnabled) setThinkingExpanded(false)
        for (index in 0 until binding.llAttachments.childCount) {
            binding.llAttachments.getChildAt(index).findViewById<View>(R.id.btn_remove).isEnabled = !busy
        }
    }

    private fun showAgentPicker(anchor: View) {
        viewLifecycleOwner.lifecycleScope.launch {
            val connections = loadHermesConnections() ?: return@launch
            if (!anchor.isEnabled || !anchor.isAttachedToWindow) return@launch
            val selectedId = viewModel.hermes.value?.connectionId
            val popup = PopupMenu(requireContext(), anchor)
            popup.menu.add(0, 1, 0, R.string.agent_local)
            if (connections.isEmpty()) {
                popup.menu.add(0, 2, 1, R.string.agent_cloud_hermes)
            }
            connections.forEachIndexed { index, connection ->
                popup.menu.add(0, index + 2, index + 1, connection.name)
            }
            popup.menu.setGroupCheckable(0, true, true)
            val selectedItem = if (selectedId == null) 1 else {
                connections.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 }?.plus(2)
            }
            selectedItem?.let { popup.menu.findItem(it).isChecked = true }
            popup.setOnMenuItemClickListener { item ->
                if (item.itemId == 1) {
                    selectAgent(null)
                } else if (connections.isEmpty()) {
                    showHermesConnectionEditor(null, selectOnSave = true)
                } else {
                    selectAgent(connections[item.itemId - 2].id)
                }
                true
            }
            popup.show()
        }
    }

    private fun selectAgent(connectionId: String?) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                switchAgent(connectionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toastOnUi(e.localizedMessage.orEmpty())
            }
        }
    }

    private suspend fun switchAgent(connectionId: String?) {
        val previous = viewModel.hermes.value?.connectionId
        viewModel.switchAgent(connectionId)
        if (previous != connectionId && viewModel.hermes.value?.connectionId == connectionId) {
            binding.etInput.setText("")
            autoScroll?.followLatest()
        }
    }

    private suspend fun loadHermesConnections(): List<HermesConnection>? {
        val appContext = requireContext().applicationContext
        return try {
            withContext(Dispatchers.IO) { HermesConnectionStore.readAll(appContext) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toastOnUi(getString(R.string.agent_hermes_connections_load_failed))
            null
        }
    }

    private fun showHermesConnections() {
        viewLifecycleOwner.lifecycleScope.launch {
            val connections = loadHermesConnections() ?: return@launch
            val dialog = AlertDialog.Builder(requireContext())
                .setTitle(R.string.agent_hermes_connection)
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.agent_hermes_add_connection) { _, _ ->
                    showHermesConnectionEditor(null, backToList = true)
                }
            if (connections.isEmpty()) {
                dialog.setMessage(R.string.agent_hermes_no_connections)
            } else {
                val adapter = object : ArrayAdapter<HermesConnection>(
                    requireContext(), android.R.layout.simple_list_item_2, android.R.id.text1, connections
                ) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val row = super.getView(position, convertView, parent)
                        val connection = connections[position]
                        row.findViewById<TextView>(android.R.id.text1).text = connection.name
                        row.findViewById<TextView>(android.R.id.text2).text =
                            getString(R.string.agent_hermes_connection_detail, connection.protocol.label, connection.url)
                        return row
                    }
                }
                dialog.setAdapter(adapter) { _, position ->
                    showHermesConnectionEditor(connections[position], backToList = true)
                }
            }
            dialog.create().showRoundedHermesDialog()
        }
    }

    private fun showHermesConnectionEditor(
        existing: HermesConnection?,
        selectOnSave: Boolean = false,
        backToList: Boolean = false
    ) {
        val owner = viewLifecycleOwner
        val appContext = requireContext().applicationContext
        val form = DialogHermesConnectionBinding.inflate(layoutInflater)
        form.hermesName.filters = arrayOf(InputFilter.LengthFilter(HermesConnection.MAX_NAME_LENGTH))
        form.hermesName.setText(existing?.name)
        form.hermesAddress.setText(existing?.url?.toString())
        form.hermesKey.setText(existing?.token)
        form.hermesProtocol.check(if (existing?.protocol == HermesProtocol.RESPONSES) R.id.hermes_responses else R.id.hermes_runs)
        form.hermesWebAccess.isChecked = existing?.webKey != null
        form.hermesCopyWebKey.isVisible = existing?.webKey != null
        form.hermesWebAccess.setOnCheckedChangeListener { _, checked ->
            form.hermesCopyWebKey.isVisible = checked && existing?.webKey != null
        }
        form.hermesCopyWebKey.setOnClickListener {
            val key = existing?.webKey ?: return@setOnClickListener
            val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Hermes", key)
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
            clipboard.setPrimaryClip(clip)
            toastOnUi(R.string.agent_hermes_web_key_copied)
        }
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(if (existing == null) R.string.agent_hermes_add_connection else R.string.agent_hermes_edit_connection)
            .setView(form.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (existing == null) R.string.agent_hermes_test_save else R.string.action_save, null)
            .apply { if (existing != null) setNeutralButton(R.string.delete, null) }
            .create()
        var saveJob: kotlinx.coroutines.Job? = null
        dialog.setOnDismissListener {
            saveJob?.cancel()
            if (backToList && isAdded && view != null) showHermesConnections()
        }
        dialog.showRoundedHermesDialog()
        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val deleteButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        if (existing != null) {
            deleteButton.setOnClickListener {
                alert(R.string.delete) {
                    setMessage(getString(R.string.agent_hermes_delete_confirm, existing.name))
                    noButton()
                    yesButton {
                        button.isEnabled = false
                        deleteButton.isEnabled = false
                        saveJob = owner.lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { HermesConnectionStore.delete(appContext, existing.id) }
                                dialog.dismiss()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                toastOnUi(e.localizedMessage.orEmpty())
                                button.isEnabled = true
                                deleteButton.isEnabled = true
                            }
                        }
                    }
                }
            }
        }
        button.setOnClickListener {
            val protocol = if (form.hermesProtocol.checkedRadioButtonId == R.id.hermes_responses) {
                HermesProtocol.RESPONSES
            } else {
                HermesProtocol.RUNS
            }
            val address = form.hermesAddress.text.toString()
            val key = form.hermesKey.text.toString().trim()
            val name = form.hermesName.text.toString().trim()
            if (name.isEmpty()) {
                form.hermesName.error = getString(R.string.agent_hermes_name_required)
                form.hermesName.requestFocus()
                return@setOnClickListener
            }
            val allowWeb = form.hermesWebAccess.isChecked
            button.isEnabled = false
            deleteButton?.isEnabled = false
            form.hermesConnectionStatus.isVisible = false
            saveJob = owner.lifecycleScope.launch {
                try {
                    val connection = HermesConnection.create(address, key, protocol, existing, allowWeb, name)
                    if (existing == null || connection.credentialId != existing.credentialId || protocol != existing.protocol) {
                        form.hermesConnectionStatus.isVisible = true
                        form.hermesConnectionStatus.setText(R.string.agent_hermes_testing)
                        check(HermesClient(connection).supports(protocol)) {
                            getString(R.string.agent_hermes_unsupported, protocol.label)
                        }
                    }
                    withContext(Dispatchers.IO) {
                        HermesConnectionStore.save(appContext, connection, previousId = existing?.id)
                    }
                    if (selectOnSave) {
                        selectAgent(connection.id)
                    } else if (existing != null) {
                        viewModel.applyHermesConnection(existing.id, connection)
                    }
                    toastOnUi(R.string.agent_hermes_saved)
                    dialog.dismiss()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    form.hermesConnectionStatus.isVisible = true
                    form.hermesConnectionStatus.text = e.localizedMessage
                    button.isEnabled = true
                    deleteButton?.isEnabled = true
                }
            }
        }
    }

    private fun AlertDialog.showRoundedHermesDialog() {
        show()
        window?.apply {
            val padding = Rect()
            decorView.background?.getPadding(padding)
            setBackgroundDrawable(
                InsetDrawable(context.filletBackground, padding.left, padding.top, padding.right, padding.bottom)
            )
        }
    }

    private fun showUploadOptions() {
        if (viewModel.attachmentBusy.value || viewModel.waiting.value) return
        if (viewModel.draftAttachments.value.size >= AgentAttachments.MAX_COUNT) {
            toastOnUi(R.string.agent_attachment_limit)
            return
        }
        alert(R.string.agent_upload) {
            items(listOf(
                getString(R.string.agent_upload_camera),
                getString(R.string.agent_upload_album),
                getString(R.string.agent_upload_file)
            )) { _, index ->
                try {
                    when (index) {
                        0 -> {
                            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                launchCamera()
                            } else {
                                cameraPermission.launch(Manifest.permission.CAMERA)
                            }
                        }
                        1 -> selectPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        2 -> selectFile.launch(arrayOf("*/*"))
                    }
                } catch (e: Exception) {
                    AppLog.put("打开 AI 附件选择器失败", e)
                    toastOnUi(R.string.agent_attachment_picker_failed)
                }
            }
        }
    }

    private fun launchCamera() {
        try {
            val file = File.createTempFile("ai-photo-", ".jpg", requireContext().cacheDir)
            pendingCameraPath = file.absolutePath
            takePhoto.launch(FileProvider.getUriForFile(requireContext(), AppConst.authority, file))
        } catch (e: Exception) {
            pendingCameraPath?.let { File(it).delete() }
            pendingCameraPath = null
            AppLog.put("打开 AI 拍照失败", e)
            toastOnUi(R.string.agent_attachment_picker_failed)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("agentCameraPath", pendingCameraPath)
    }

    override fun onDestroyView() {
        personaOptions = emptyList()
        binding.personaList.adapter = null
        currentThinkingSource = null
        modelListBackCallback = null
        binding.modelList.adapter = null
        autoScroll?.dispose()
        autoScroll = null
        binding.recyclerView.adapter = null
        super.onDestroyView()
    }

    override fun onCompatCreateOptionsMenu(menu: Menu) {
        menuInflater.inflate(R.menu.ai_agent, menu)
        menu.applyTint(requireContext())
    }

    override fun onCompatOptionsItemSelected(item: MenuItem) {
        if (!viewModel.canChangeConversation() && item.itemId in listOf(
                R.id.menu_new_chat, R.id.menu_chat_history, R.id.menu_clear_chat
            )) return
        when (item.itemId) {
            R.id.menu_new_chat -> {
                if (viewModel.isNewConversation()) {
                    toastOnUi(R.string.agent_already_new_chat)
                } else {
                    autoScroll?.followLatest()
                    viewModel.newConversation()
                }
            }
            R.id.menu_chat_history -> {
                autoScroll?.followLatest()
                showDialogFragment<AgentConversationHistoryDialog>()
            }
            R.id.menu_hermes_connection -> showHermesConnections()
            R.id.menu_manage_supplier -> startActivity<AiSourceManageActivity>()
            R.id.menu_manage_image_source -> startActivity<AiImageSourceManageActivity>()
            R.id.menu_manage_search_source -> startActivity<AiSearchSourceManageActivity>()
            R.id.menu_manage_persona -> startActivity<AiPersonaManageActivity>()
            R.id.menu_manage_presets -> startActivity<AiPresetManageActivity>()
            R.id.menu_manage_tools -> startActivity<AiToolManageActivity>()
            R.id.menu_clear_chat -> {
                alert(R.string.agent_clear_chat) {
                    setMessage(R.string.agent_clear_chat_confirm)
                    noButton()
                    yesButton {
                        viewModel.clearChat()
                        toastOnUi(R.string.agent_clear_chat)
                    }
                }
            }
            R.id.menu_log -> showDialogFragment<AppLogDialog>()
        }
    }

    private fun openBookInfo(book: SearchBook) {
        startActivity<BookInfoActivity> {
            putExtra("name", book.name)
            putExtra("author", book.author)
            putExtra("bookUrl", book.bookUrl)
        }
    }

}

internal fun View.applyAgentInputInsets() {
    val bottomBarOffset = 72.dpToPx()
    val keyboardGap = 10.dpToPx()
    setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
        view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            bottomMargin = resolveAgentInputBottomMargin(
                imeHeight = windowInsets.imeHeight,
                navigationBarHeight = windowInsets.getInsetsIgnoringVisibility(
                    WindowInsetsCompat.Type.navigationBars()
                ).bottom,
                bottomBarOffset = bottomBarOffset,
                keyboardGap = keyboardGap
            )
        }
        windowInsets
    }
}

internal fun resolveAgentInputBottomMargin(
    imeHeight: Int,
    navigationBarHeight: Int,
    bottomBarOffset: Int,
    keyboardGap: Int
): Int {
    // 电脑控制等场景中，窗口可能因输入而重排，但 IME Insets 会暂时为 0 或较小值。
    // 始终保留主界面底部导航栏的空间，再根据实际 IME 高度向上避让。
    return maxOf(
        navigationBarHeight + bottomBarOffset,
        imeHeight + keyboardGap
    )
}
