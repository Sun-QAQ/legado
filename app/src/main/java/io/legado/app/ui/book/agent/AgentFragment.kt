package io.legado.app.ui.book.agent

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.appcompat.widget.PopupMenu
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiConversationPreview
import io.legado.app.databinding.FragmentAgentContactsBinding
import io.legado.app.databinding.ItemAgentContactBinding
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.utils.applyNavigationBarPadding
import io.legado.app.utils.hideSoftInput
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

class AgentFragment() : BaseFragment(R.layout.fragment_agent_contacts), MainFragmentInterface {

    constructor(position: Int) : this() {
        arguments = Bundle().apply { putInt("position", position) }
    }

    override val position: Int? get() = arguments?.getInt("position")
    private val binding by viewBinding(FragmentAgentContactsBinding::bind)
    private var contacts = emptyList<AgentContact>()
    private val adapter = AgentContactAdapter(
        open = { contact ->
            binding.contactSearch.hideSoftInput()
            binding.contactSearch.clearFocus()
            (requireActivity() as MainActivity).openAgentChat(contact)
        },
        showOptions = ::showContactOptions
    )

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val palette = ThemePalette(requireContext())
        view.setBackgroundColor(palette.background)
        binding.searchBar.backgroundTintList = ColorStateList.valueOf(
            ColorUtils.blendARGB(palette.background, palette.text, 0.06f)
        )
        setSupportToolbar(binding.titleBar.toolbar)
        binding.contacts.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@AgentFragment.adapter
            applyNavigationBarPadding(withInitialPadding = true)
        }
        binding.contactSearch.doAfterTextChanged { filterContacts(resetScroll = true) }
        binding.contactSearch.setOnEditorActionListener { field, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            field.hideSoftInput()
            field.clearFocus()
            true
        }
        binding.clearSearch.setOnClickListener { binding.contactSearch.text?.clear() }

        val defaultName = getString(R.string.agent_persona_default)
        val hermesName = getString(R.string.agent_cloud_hermes)
        val appContext = requireContext().applicationContext
        val legacyPreviews = mutableMapOf<Pair<String, Long>, AiConversationPreview>()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch(Dispatchers.IO) {
                    runCatching { HermesConnectionStore.readAll(appContext) }
                        .onFailure { AppLog.put("读取 Hermes 联系人失败", it) }
                }
                combine(
                    appDb.aiPersonaDao.observeAll(),
                    HermesConnectionStore.profiles,
                    appDb.aiConversationDao.observeAll(),
                    AgentContactPreferences.observe(appContext)
                ) { personas, profiles, conversations, preferences ->
                    agentContacts(
                        defaultName, hermesName, personas,
                        profiles.mapValues { it.value.name },
                        conversations,
                        preferences.currentIds, preferences.pinnedPersonaIds,
                        hermesAvatars = profiles.mapValues { it.value.avatar }
                    )
                        .map { contact ->
                            val current = contact.current
                            if (current == null || contact.preview != null) return@map contact
                            val cacheKey = current.id to current.updatedAt
                            val preview = legacyPreviews[cacheKey] ?: AgentConversationCodec.preview(
                                AgentConversationCodec.decodeMessages(appDb.aiConversationDao.readMessages(current.id))
                            )?.also { legacyPreviews[cacheKey] = it }
                            contact.copy(preview = preview)
                        }
                }.flowOn(Dispatchers.IO).catch {
                    AppLog.put("读取 AI 联系人失败", it)
                    binding.contactsEmpty.setText(R.string.agent_contacts_load_failed)
                    binding.contactsEmpty.isVisible = true
                }.collect {
                    contacts = it
                    filterContacts()
                }
            }
        }
    }

    private fun filterContacts(resetScroll: Boolean = false) {
        val query = binding.contactSearch.text?.toString().orEmpty().trim()
        val visible = contacts.filter { it.name.contains(query, ignoreCase = true) }
        val list = binding.contacts
        adapter.submitList(visible) {
            if (resetScroll) list.scrollToPosition(0)
        }
        binding.clearSearch.isVisible = query.isNotEmpty()
        binding.contactsEmpty.isVisible = contacts.isNotEmpty() && visible.isEmpty()
        if (binding.contactsEmpty.isVisible) binding.contactsEmpty.setText(R.string.agent_contacts_no_results)
    }

    private fun showContactOptions(contact: AgentContact, anchor: View) {
        PopupMenu(requireContext(), anchor, Gravity.END).apply {
            menu.add(if (contact.pinned) R.string.agent_contact_unpin else R.string.agent_contact_pin)
                .setOnMenuItemClickListener {
                    AgentContactPreferences.setPinned(anchor.context, contact.key.personaId, !contact.pinned)
                    true
                }
            show()
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu) {
        menuInflater.inflate(R.menu.ai_contacts, menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem) {
        when (item.itemId) {
            R.id.menu_add_ai_persona -> showDialogFragment<AiPersonaEditDialog>()
            R.id.menu_manage_persona -> startActivity<AiPersonaManageActivity>()
            R.id.menu_hermes_connection -> showHermesConnections()
            R.id.menu_manage_supplier -> startActivity<AiSourceManageActivity>()
            R.id.menu_manage_image_source -> startActivity<AiImageSourceManageActivity>()
            R.id.menu_manage_search_source -> startActivity<AiSearchSourceManageActivity>()
            R.id.menu_manage_skills -> startActivity(AiSkillManageActivity.intentForLibrary(requireContext()))
            R.id.menu_manage_tts -> startActivity<AiTtsManageActivity>()
            R.id.menu_call_config -> startActivity<AgentCallSettingsActivity>()
        }
    }

    override fun onDestroyView() {
        binding.contacts.adapter = null
        super.onDestroyView()
    }
}

private class AgentContactAdapter(
    private val open: (AgentContact) -> Unit,
    private val showOptions: (AgentContact, View) -> Unit
) :
    ListAdapter<AgentContact, AgentContactAdapter.Holder>(object : DiffUtil.ItemCallback<AgentContact>() {
        override fun areItemsTheSame(oldItem: AgentContact, newItem: AgentContact) = oldItem.key == newItem.key
        override fun areContentsTheSame(oldItem: AgentContact, newItem: AgentContact) = oldItem == newItem
    }) {

    class Holder(val binding: ItemAgentContactBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemAgentContactBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding).also { holder ->
            binding.root.setOnClickListener {
                val position = holder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) open(getItem(position))
            }
            binding.root.setOnLongClickListener { anchor ->
                val contact = currentList.getOrNull(holder.bindingAdapterPosition)
                if (contact?.canPin != true) return@setOnLongClickListener false
                showOptions(contact, anchor)
                true
            }
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
        val contact = getItem(position)
        val context = root.context
        avatar.bind(contact.key, contact.name, contact.avatar)
        contactName.text = contact.name
        contactPin.isVisible = contact.pinned
        root.isLongClickable = contact.canPin
        val preview = when (contact.preview?.kind) {
            AiConversationPreview.Kind.TEXT -> contact.preview.text.orEmpty()
            AiConversationPreview.Kind.VOICE -> context.getString(R.string.agent_voice_message)
            AiConversationPreview.Kind.IMAGE -> context.getString(R.string.agent_contact_preview_image)
            AiConversationPreview.Kind.ATTACHMENT -> context.getString(R.string.agent_contact_preview_attachment)
            AiConversationPreview.Kind.BOOKS -> context.getString(R.string.agent_contact_preview_books)
            AiConversationPreview.Kind.SOURCES -> context.getString(R.string.agent_contact_preview_sources)
            null -> context.getString(R.string.agent_contact_no_messages)
        }
        contactPreview.text = if (contact.archived && contact.preview != null) {
            context.getString(R.string.agent_contact_archived_preview, preview)
        } else preview
        val updatedAt = contact.current?.updatedAt
        contactTime.isVisible = updatedAt != null
        contactTime.text = updatedAt?.let {
            if (DateUtils.isToday(it)) DateFormat.getTimeFormat(context).format(Date(it))
            else DateUtils.formatDateTime(context, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
        }
    }
}
