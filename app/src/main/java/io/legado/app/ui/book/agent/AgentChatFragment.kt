package io.legado.app.ui.book.agent

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.appcompat.widget.PopupMenu
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.os.bundleOf
import androidx.core.view.doOnAttach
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
import io.legado.app.data.entities.AiPersona
import io.legado.app.data.entities.AiSource
import io.legado.app.data.entities.AiModelThinking
import io.legado.app.data.entities.SearchBook
import io.legado.app.databinding.FragmentAgentBinding
import io.legado.app.databinding.ItemAgentAttachmentBinding
import io.legado.app.databinding.ItemAgentThinkingOptionBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.association.ImportBookSourceDialog
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.utils.applyTint
import io.legado.app.utils.dpToPx
import io.legado.app.utils.hideSoftInput
import io.legado.app.utils.imeHeight
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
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
class AgentChatFragment : BaseFragment(R.layout.fragment_agent) {

    private val contactKey by lazy {
        AgentContactKey(requireArguments().getLong("personaId"), requireArguments().getString("hermesId"))
    }
    private val contactName by lazy { requireArguments().getString("name").orEmpty() }
    private var contactAvailable = false
    private var contactAvatar: String? = null

    private val binding by viewBinding(FragmentAgentBinding::bind)
    private val viewModel by viewModels<AgentViewModel>()
    private val thinkingViewModel by viewModels<AiSourceEditViewModel>()
    private var currentThinkingSource: AiSource? = null
    private val thinkingEfforts = listOf("", "minimal", "low", "medium", "high", "xhigh", "max")
    private var modelListBackCallback: OnBackPressedCallback? = null
    private val modelAdapter by lazy {
        AgentModelAdapter(requireContext(), select = { source, model ->
            if (binding.tvSupplierModel.isEnabled) {
                viewModel.selectModel(source, model)
                setModelListExpanded(false)
            }
        }, manage = {
            setModelListExpanded(false)
            startActivity<AiSourceManageActivity>()
        })
    }
    private var autoScroll: AgentAutoScroll? = null
    private var voicePlayback: AgentVoicePlayback? = null
    private var voiceCall: AgentCallDialog? = null
    private var callOpening: Job? = null
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceCall() else toastOnUi(R.string.agent_call_permission)
    }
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
    private val adapter: AgentAdapter by lazy { AgentAdapter(requireContext(), object : AgentAdapter.CallBack {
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
        override fun onVoiceClick(message: AgentMessage) {
            val messageId = message.id ?: return
            val replyId = message.voiceReplyId ?: return
            val playback = voicePlayback ?: AgentVoicePlayback(
                requireContext().applicationContext,
                adapter::setPlayingVoice,
                { toastOnUi(R.string.ai_voice_error) }
            ).also { voicePlayback = it }
            val messages = viewModel.messages.value
            val tracks = if (playback.messageId == messageId) emptyList() else {
                voiceTracks(messages, replyId, messageId)
            }
            try {
                playback.toggle(messageId, replyId, tracks, pendingVoice(messages, replyId))
            } catch (_: RuntimeException) {
                playback.release()
                toastOnUi(R.string.ai_voice_error)
            }
        }
        override fun onMessageLongClick(message: AgentMessage, anchor: View) {
            val id = message.id ?: return
            if (!viewModel.canModifyMessages()) {
                toastOnUi(R.string.agent_message_busy)
                return
            }
            PopupMenu(requireContext(), anchor).apply {
                if (message.voice == null) menu.add(0, R.id.menu_edit, 0, R.string.agent_message_edit)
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
        if (savedInstanceState != null) pendingCameraPath = savedInstanceState.getString("agentCameraPath")
        val header = binding.agentChatHeader
        header.agentBackToContacts.setOnClickListener {
            (requireActivity() as MainActivity).closeAgentChat()
        }
        header.agentChatOptions.setOnClickListener(::showChatOptions)
        header.agentStartCall.setOnClickListener { startVoiceCall() }
        header.agentPersonaHeader.setOnClickListener {
            editContactPersona()
        }
        val messages = binding.recyclerView
        header.root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            messages.setHeaderHeight(bottom - top)
        }
        binding.root.setOnApplyWindowInsetsListenerCompat { root, insets ->
            root.updatePadding(top = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top)
            insets
        }
        binding.root.doOnAttach { it.requestApplyInsets() }
        val palette = ThemePalette(requireContext())
        binding.root.setBackgroundColor(palette.background)
        binding.composer.backgroundTintList = ColorStateList.valueOf(palette.surface)
        renderContact(contactName)
        viewModel.startContactConversation(contactKey, contactName)
        binding.btnSend.backgroundTintList = ColorStateList.valueOf(palette.accent)
        val sendIconColor = if (ColorUtils.calculateLuminance(palette.accent) > 0.18) Color.BLACK else Color.WHITE
        binding.btnSend.imageTintList = ColorStateList.valueOf(sendIconColor)
        binding.llInput.applyAgentInputInsets()
        binding.recyclerView.layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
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
            if (binding.tvSupplierModel.isEnabled) setModelListExpanded(!binding.modelList.isVisible)
        }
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
                viewModel.messages.collect { messages ->
                    adapter.setItems(messages)
                    updateVoicePlayback(messages)
                    updateEmptyState()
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
        contactKey.hermesId?.let { id ->
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val connection = withContext(Dispatchers.IO) {
                    runCatching { HermesConnectionStore.read(appContext, id) }
                        .onFailure { AppLog.put("读取 Hermes 联系人失败", it) }.getOrNull()
                }
                if (connection != null && viewModel.hermes.value?.protocol != connection.protocol) {
                    viewModel.applyHermesConnection(id, connection)
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(
                    viewModel.waiting, viewModel.hermes, viewModel.hermesNotice, viewModel.hermesStopping
                ) { waiting, hermes, notice, stopping ->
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
                    binding.tvHermesNotice.text = if (stopping) getString(R.string.agent_hermes_stopping) else notice
                    binding.tvHermesNotice.isVisible = !binding.tvHermesNotice.text.isNullOrBlank()
                }.collect {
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
                                Glide.with(this@AgentChatFragment).load(attachment.bytes)
                                    .error(R.drawable.image_loading_error).into(item.ivPreview)
                            }
                            binding.llAttachments.addView(item.root)
                        }
                        updateAttachmentControls()
                    }
                }
                launch {
                    combine(viewModel.attachmentBusy, viewModel.changingConversation) { attaching, changing ->
                        attaching || changing
                    }.collect { updateAttachmentControls() }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.currentPersonaName.collect { name ->
                    if (contactKey.hermesId == null) renderContact(name)
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.contactReady.collect {
                        updateAttachmentControls()
                        updateEmptyState()
                    }
                }
                val hermesId = contactKey.hermesId
                when {
                    hermesId != null -> HermesConnectionStore.names.collect { names ->
                        val name = names[hermesId]
                        contactAvailable = name != null
                        renderContact(name ?: contactName)
                        updateAttachmentControls()
                        updateEmptyState()
                    }
                    else -> appDb.aiPersonaDao.observe(contactKey.personaId).collect { persona ->
                        val isDefault = contactKey.personaId == AiPersona.DEFAULT_ID
                        if (!isDefault) viewModel.updateContactPersona(persona)
                        contactAvailable = isDefault || persona != null
                        contactAvatar = persona?.avatar
                        renderContact(viewModel.currentPersonaName.value)
                        updateAttachmentControls()
                        updateEmptyState()
                    }
                }
            }
        }
        observeSuppliers()
    }

    private fun voiceTracks(
        messages: List<AgentMessage>, replyId: String, firstMessageId: String
    ): List<AgentVoiceTrack> {
        val conversationId = viewModel.currentConversationId.value ?: return emptyList()
        return messages.dropWhile { it.id != firstMessageId }.mapNotNull { message ->
            val id = message.id ?: return@mapNotNull null
            val voice = message.voice ?: return@mapNotNull null
            if (message.streaming || voice.parts <= 0 || message.voiceReplyId != replyId) return@mapNotNull null
            val clips = AgentVoiceStorage.clips(requireContext(), conversationId, id, voice.parts)
            if (clips.isEmpty()) null else AgentVoiceTrack(id, clips)
        }
    }

    private fun pendingVoice(messages: List<AgentMessage>, replyId: String): Boolean =
        messages.any { it.streaming && it.voiceReplyId == replyId }

    private fun updateVoicePlayback(messages: List<AgentMessage>) {
        val playback = voicePlayback ?: return
        val replyId = playback.replyId ?: return
        val firstId = playback.firstMessageId ?: return
        playback.update(voiceTracks(messages, replyId, firstId), pendingVoice(messages, replyId))
    }

    private fun renderContact(name: String) {
        val header = binding.agentChatHeader
        header.agentPersonaHeader.apply {
            val editable = canEditContactPersona()
            isClickable = editable
            isFocusable = editable
            contentDescription = if (editable) getString(R.string.agent_edit_chat_persona, name) else null
        }
        header.tvAgentPersona.text = name
        header.agentTitleAvatar.bind(contactKey, name, contactAvatar)
        binding.etInput.hint = getString(R.string.agent_message_contact, name)
    }

    private fun canEditContactPersona(): Boolean = contactKey.hermesId == null && contactAvailable

    private fun editContactPersona() {
        if (!canEditContactPersona() || childFragmentManager.isStateSaved) return
        val tag = AiPersonaEditDialog::class.simpleName
        if (childFragmentManager.findFragmentByTag(tag) == null) {
            AiPersonaEditDialog(contactKey.personaId).showNow(childFragmentManager, tag)
        }
    }

    private fun updateEmptyState() {
        binding.agentEmpty.isVisible =
            viewModel.contactReady.value && contactAvailable && viewModel.messages.value.isEmpty()
    }

    private fun observeSuppliers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(
                    appDb.aiSourceDao.observeAll().catch {
                        AppLog.put("获取AI供应商列表失败", it)
                    }.flowOn(Dispatchers.IO),
                    viewModel.currentPersonaId,
                    viewModel.selectedSource
                ) { sources, _, _ -> sources.filter { it.enabled } }.collect { sources ->
                    val source = viewModel.restoreSupplier(sources)
                    modelAdapter.update(sources, source)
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
        val source = currentThinkingSource
        binding.tvSupplierModel.text = if (source == null) {
            getString(R.string.ai_source_select_use)
        } else {
            getString(
                R.string.agent_supplier_model,
                source.name.ifBlank { getString(R.string.ai_source_supplier) },
                source.model.ifBlank { getString(R.string.agent_model_not_selected) }
            )
        }
        binding.tvSupplierModel.contentDescription =
            getString(R.string.agent_change_supplier_model, binding.tvSupplierModel.text)
    }

    private fun setModelListExpanded(expanded: Boolean) {
        if (expanded) {
            setThinkingExpanded(false)
        }
        binding.modelList.isVisible = expanded
        if (expanded) binding.modelList.scrollToPosition(modelAdapter.currentGroupPosition())
        updatePanelBackCallback()
    }

    private fun setThinkingExpanded(expanded: Boolean) {
        if (expanded) {
            setModelListExpanded(false)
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
    }

    private fun updatePanelBackCallback() {
        modelListBackCallback?.isEnabled = binding.modelList.isVisible || binding.thinkingPanel.isVisible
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

    private fun sendInput() {
        if (!viewModel.contactReady.value || !contactAvailable || viewModel.changingConversation.value) return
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
        val changing = viewModel.changingConversation.value
        val busy = viewModel.attachmentBusy.value || changing
        val cloud = contactKey.hermesId != null
        val waiting = viewModel.waiting.value
        val ready = viewModel.contactReady.value && contactAvailable
        val callButton = binding.agentChatHeader.agentStartCall
        if (callButton.isVisible != (ready && !cloud)) {
            callButton.isVisible = ready && !cloud
            binding.agentChatHeader.agentPersonaHeader.updateLayoutParams<ConstraintLayout.LayoutParams> {
                marginStart = (if (callButton.isVisible) 100 else 56).dpToPx()
                marginEnd = marginStart
            }
        }
        callButton.isEnabled = !busy && !waiting && callOpening?.isActive != true
        callButton.alpha = if (callButton.isEnabled) 1f else 0.4f
        binding.btnUpload.isVisible = !cloud
        binding.btnUpload.isEnabled = ready && !busy && !waiting
        binding.btnUpload.alpha = if (binding.btnUpload.isEnabled) 1f else 0.4f
        binding.btnSend.isEnabled = ready && !changing && (!busy || waiting) && !viewModel.hermesStopping.value
        binding.btnSend.alpha = if (binding.btnSend.isEnabled) 1f else 0.4f
        binding.composer.isVisible = !viewModel.contactReady.value || contactAvailable
        binding.agentArchivedNotice.isVisible = viewModel.contactReady.value && !contactAvailable
        binding.localModelControls.isVisible = ready && !cloud
        binding.tvSupplierModel.isEnabled = ready && !cloud && !busy && !waiting
        binding.tvSupplierModel.alpha = if (binding.tvSupplierModel.isEnabled) 1f else 0.4f
        binding.btnThinking.isEnabled = binding.tvSupplierModel.isEnabled && !currentThinkingSource?.model.isNullOrBlank()
        binding.btnThinking.alpha = if (binding.btnThinking.isEnabled) 1f else 0.4f
        if (!binding.tvSupplierModel.isEnabled) closeInputPanels()
        else if (!binding.btnThinking.isEnabled) setThinkingExpanded(false)
        for (index in 0 until binding.llAttachments.childCount) {
            binding.llAttachments.getChildAt(index).findViewById<View>(R.id.btn_remove).isEnabled = !busy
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

    override fun onPause() {
        callOpening?.cancel()
        voiceCall?.end()
        voiceCall = null
        voicePlayback?.release()
        super.onPause()
    }

    override fun onDestroyView() {
        callOpening?.cancel()
        voiceCall?.end()
        voiceCall = null
        voicePlayback?.release()
        voicePlayback = null
        currentThinkingSource = null
        modelListBackCallback = null
        binding.modelList.adapter = null
        autoScroll?.dispose()
        autoScroll = null
        binding.recyclerView.adapter = null
        super.onDestroyView()
    }

    private fun startVoiceCall() {
        if (contactKey.hermesId != null || !contactAvailable || !viewModel.contactReady.value ||
            viewModel.waiting.value || viewModel.changingConversation.value || viewModel.attachmentBusy.value ||
            callOpening?.isActive == true || voiceCall?.isShowing == true || childFragmentManager.isStateSaved) return
        val context = requireContext()
        val config = AgentCallTranscriptionConfig.read(context)
        if (!config.valid()) {
            showDialogFragment<AgentCallSettingsDialog>()
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        callOpening = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val suppliers = withContext(Dispatchers.IO) { appDb.aiSourceDao.allEnabled }
                if (viewModel.restoreSupplier(suppliers)?.model.isNullOrBlank()) {
                    toastOnUi(R.string.ai_not_configured)
                    return@launch
                }
                val source = AiTtsPreferences.active(context, contactKey)
                if (source == null) {
                    toastOnUi(R.string.agent_call_tts_required)
                    showCallVoiceConfig()
                    return@launch
                }
                if (viewModel.waiting.value || viewModel.changingConversation.value || !contactAvailable) return@launch
                binding.etInput.hideSoftInput()
                voicePlayback?.release()
                val name = binding.agentChatHeader.tvAgentPersona.text.toString()
                val dialog = AgentCallDialog(context, contactKey, name, contactAvatar, config, source, viewModel)
                voiceCall = dialog
                dialog.setOnDismissListener { if (voiceCall === dialog) voiceCall = null }
                dialog.show()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.put("打开 AI 语音通话失败", error)
                voiceCall?.end()
                voiceCall = null
                toastOnUi(R.string.agent_call_audio_lost)
            } finally {
                callOpening = null
                if (view != null) updateAttachmentControls()
            }
        }
    }

    private fun showCallVoiceConfig() = showDialogFragment<AgentTtsConfigDialog> {
        arguments = bundleOf("personaId" to contactKey.personaId, "hermesId" to contactKey.hermesId)
    }

    private fun showChatOptions(anchor: View) {
        PopupMenu(requireContext(), anchor, Gravity.END).apply {
            inflate(R.menu.ai_agent)
            menu.findItem(R.id.menu_new_chat).isVisible = viewModel.contactReady.value && contactAvailable
            menu.findItem(R.id.menu_manage_tools).isVisible = contactKey.hermesId == null
            menu.findItem(R.id.menu_manage_presets).isVisible = contactKey.hermesId == null
            menu.findItem(R.id.menu_call_config).isVisible = contactKey.hermesId == null
            menu.findItem(R.id.menu_voice_reply).isChecked = viewModel.voiceRepliesEnabled
            menu.applyTint(requireContext())
            setOnMenuItemClickListener {
                onChatOptionSelected(it.itemId)
                true
            }
            show()
        }
    }

    private fun onChatOptionSelected(option: Int) {
        if ((!viewModel.canChangeConversation() || !viewModel.contactReady.value) && option in listOf(
                R.id.menu_new_chat, R.id.menu_chat_history, R.id.menu_clear_chat
            )) return
        when (option) {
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
            R.id.menu_manage_presets -> startActivity(
                AiPresetManageActivity.intent(requireContext(), contactKey.personaId, viewModel.currentPersonaName.value)
            )
            R.id.menu_manage_tools -> startActivity(
                AiToolManageActivity.intent(requireContext(), contactKey.personaId, viewModel.currentPersonaName.value)
            )
            R.id.menu_voice_reply -> toggleVoiceReplies()
            R.id.menu_call_config -> showDialogFragment<AgentCallSettingsDialog>()
            R.id.menu_voice_config -> showDialogFragment<AgentTtsConfigDialog> {
                putLong("personaId", contactKey.personaId)
                putString("hermesId", contactKey.hermesId)
            }
            R.id.menu_clear_chat -> {
                alert(R.string.agent_clear_chat) {
                    setMessage(R.string.agent_clear_chat_confirm)
                    noButton()
                    yesButton {
                        if (viewModel.clearChat() != null) toastOnUi(R.string.agent_clear_chat)
                    }
                }
            }
            R.id.menu_log -> showDialogFragment<AppLogDialog>()
        }
    }

    private fun toggleVoiceReplies() {
        if (viewModel.voiceRepliesEnabled) {
            viewModel.setVoiceRepliesEnabled(false)
            toastOnUi(R.string.ai_voice_disabled)
        } else {
            viewLifecycleOwner.lifecycleScope.launch {
                if (!viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                val source = try {
                    AiTtsPreferences.active(requireContext(), contactKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    toastOnUi(R.string.ai_voice_error)
                    return@launch
                }
                if (!viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                if (source == null) {
                    startActivity<AiTtsManageActivity>()
                } else {
                    viewModel.setVoiceRepliesEnabled(true)
                    toastOnUi(R.string.ai_voice_enabled)
                }
            }
        }
    }

    private fun openBookInfo(book: SearchBook) {
        startActivity<BookInfoActivity> {
            putExtra("name", book.name)
            putExtra("author", book.author)
            putExtra("bookUrl", book.bookUrl)
        }
    }

    companion object {
        internal fun newInstance(contact: AgentContact) = AgentChatFragment().apply {
            arguments = bundleOf(
                "personaId" to contact.key.personaId,
                "hermesId" to contact.key.hermesId,
                "name" to contact.name
            )
        }
    }

}

internal fun View.applyAgentInputInsets() {
    val keyboardGap = 10.dpToPx()
    setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
        view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            bottomMargin = resolveAgentInputBottomMargin(
                imeHeight = windowInsets.imeHeight,
                navigationBarHeight = windowInsets.getInsetsIgnoringVisibility(
                    WindowInsetsCompat.Type.navigationBars()
                ).bottom,
                bottomBarOffset = keyboardGap,
                keyboardGap = keyboardGap
            )
        }
        windowInsets
    }
    doOnAttach { it.requestApplyInsets() }
}

internal fun resolveAgentInputBottomMargin(
    imeHeight: Int,
    navigationBarHeight: Int,
    bottomBarOffset: Int,
    keyboardGap: Int
): Int {
    // 保持系统导航栏和输入法避让距离，兼容 IME Insets 暂时为 0 的场景。
    return maxOf(
        navigationBarHeight + bottomBarOffset,
        imeHeight + keyboardGap
    )
}
