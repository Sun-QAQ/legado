package io.legado.app.ui.book.agent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDialog
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import io.legado.app.R
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.databinding.DialogAgentCallBinding
import io.legado.app.databinding.ItemAgentCallCaptionBinding
import io.legado.app.databinding.ViewAgentCallControlBinding
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.utils.dpToPx
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.toastOnUi

internal class AgentCallDialog(
    context: Context,
    private val contact: AgentContactKey,
    private val name: String,
    private val avatar: String?,
    config: AgentCallTranscriptionConfig,
    voice: AiTtsSource,
    agent: AgentViewModel
) : AppCompatDialog(context, R.style.Theme_Legado_AgentCall) {
    private val palette = ThemePalette(context)
    private lateinit var binding: DialogAgentCallBinding
    private lateinit var captionAdapter: CaptionAdapter
    private var followLatest = true
    private val session = AgentCallSession(context, config, voice, agent, ::onConnected, ::renderCaptions, ::controls) { res, ending ->
        context.toastOnUi(res)
        if (ending) dismiss()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = DialogAgentCallBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.setBackgroundColor(palette.background)
        val gutters = 24.dpToPx()
        binding.root.setOnApplyWindowInsetsListenerCompat { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = gutters + bars.left, top = bars.top, right = gutters + bars.right, bottom = bars.bottom)
            insets
        }
        binding.contactAvatar.bind(contact, name, avatar)
        binding.contactName.text = name
        binding.contactName.setTextColor(palette.text)
        binding.callTimer.setTextColor(palette.secondaryText)
        binding.callTimer.setText(R.string.agent_call_connecting)
        setupCaptionList()
        control(binding.mute, R.string.agent_call_mute, R.drawable.ic_agent_call_mute, session::toggleMute)
        control(binding.speaker, R.string.agent_call_speaker, R.drawable.ic_volume_up, session::toggleSpeaker)
        control(binding.hangUp, R.string.agent_call_hang_up, R.drawable.ic_agent_call_end, ::end)
        controls(muted = false, speaker = false)
        binding.mute.root.isEnabled = false
        binding.speaker.root.isEnabled = false
        setCanceledOnTouchOutside(false)
    }

    override fun onStart() {
        super.onStart()
        window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            val light = ColorUtils.calculateLuminance(palette.background) > 0.45
            WindowCompat.getInsetsController(this, decorView).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
        ViewCompat.requestApplyInsets(binding.root)
        session.start()
    }

    override fun onStop() {
        session.close()
        binding.callTimer.stop()
        super.onStop()
    }

    fun end() {
        session.close()
        dismiss()
    }

    private fun setupCaptionList() {
        captionAdapter = CaptionAdapter(
            palette = palette,
            userLabel = context.getString(R.string.agent_call_caption_user),
            assistantLabel = name
        )
        val layoutManager = LinearLayoutManager(context).apply {
            stackFromEnd = true
        }
        binding.captionList.layoutManager = layoutManager
        binding.captionList.adapter = captionAdapter
        (binding.captionList.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.captionList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    followLatest = isAtBottom()
                    updateJumpButton()
                } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    followLatest = isAtBottom()
                    updateJumpButton()
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy < 0 && !isAtBottom()) {
                    followLatest = false
                    updateJumpButton()
                } else if (dy > 0 && isAtBottom()) {
                    followLatest = true
                    updateJumpButton()
                }
            }
        })
        binding.scrollToBottom.setTextColor(palette.text)
        binding.scrollToBottom.background = GradientDrawable().apply {
            cornerRadius = 16.dpToPx().toFloat()
            setColor(palette.surface)
            setStroke(1.dpToPx(), palette.divider)
        }
        binding.scrollToBottom.setOnClickListener {
            followLatest = true
            updateJumpButton()
            scrollToLatest(smooth = true)
        }
    }

    private fun onConnected() {
        binding.callTimer.base = SystemClock.elapsedRealtime()
        binding.callTimer.start()
        binding.mute.root.isEnabled = true
        binding.speaker.root.isEnabled = true
    }

    private fun renderCaptions(items: List<AgentCallCaptionItem>) {
        val shouldFollow = followLatest || isAtBottom()
        captionAdapter.submitList(items) {
            if (shouldFollow && items.isNotEmpty()) {
                followLatest = true
                scrollToLatest(smooth = false)
            }
            updateJumpButton()
        }
    }

    private fun isAtBottom(): Boolean = !binding.captionList.canScrollVertically(1)

    private fun scrollToLatest(smooth: Boolean) {
        val lastIndex = captionAdapter.itemCount - 1
        if (lastIndex < 0) return
        if (smooth) {
            binding.captionList.smoothScrollToPosition(lastIndex)
        } else {
            val layoutManager = binding.captionList.layoutManager as? LinearLayoutManager
            layoutManager?.scrollToPositionWithOffset(lastIndex, Int.MIN_VALUE)
                ?: binding.captionList.scrollToPosition(lastIndex)
        }
    }

    private fun updateJumpButton() {
        val show = !followLatest && captionAdapter.itemCount > 0 && !isAtBottom()
        binding.scrollToBottom.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun control(control: ViewAgentCallControlBinding, @StringRes text: Int, @DrawableRes icon: Int, click: () -> Unit) {
        control.label.setText(text)
        control.label.setTextColor(palette.text)
        control.icon.setImageResource(icon)
        control.root.contentDescription = context.getString(text)
        control.root.setOnClickListener { click() }
    }

    private fun controls(muted: Boolean, speaker: Boolean) {
        tint(binding.mute, if (muted) palette.accentContainerPressed else palette.agentMessageBackground, palette.text)
        tint(binding.speaker, if (speaker) palette.accentContainerPressed else palette.agentMessageBackground, palette.text)
        tint(binding.hangUp, 0xffbd3341.toInt(), Color.WHITE)
        selected(binding.mute.root, muted)
        selected(binding.speaker.root, speaker)
    }

    private fun tint(control: ViewAgentCallControlBinding, background: Int, foreground: Int) {
        control.icon.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(background)
        }
        control.icon.imageTintList = ColorStateList.valueOf(foreground)
    }

    private fun selected(view: View, enabled: Boolean) {
        view.isSelected = enabled
        ViewCompat.setStateDescription(view,
            context.getString(if (enabled) R.string.agent_call_state_on else R.string.agent_call_state_off))
    }

    private class CaptionAdapter(
        private val palette: ThemePalette,
        private val userLabel: String,
        private val assistantLabel: String
    ) : ListAdapter<AgentCallCaptionItem, CaptionAdapter.ViewHolder>(DIFF) {
        private val cornerRadiusPx = 16.dpToPx().toFloat()
        private val sideMarginPx = 36.dpToPx()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemAgentCallCaptionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = getItem(position)
            val isUser = item.role == AgentCallCaptionItem.Role.USER
            holder.binding.captionItemRoot.gravity = if (isUser) Gravity.END else Gravity.START
            holder.binding.captionItemRoot.setPaddingRelative(
                if (isUser) sideMarginPx else 0,
                holder.binding.captionItemRoot.paddingTop,
                if (isUser) 0 else sideMarginPx,
                holder.binding.captionItemRoot.paddingBottom
            )
            holder.binding.captionSpeaker.text = if (isUser) userLabel else assistantLabel
            holder.binding.captionSpeaker.setTextColor(palette.secondaryText)
            holder.binding.captionBody.text = item.text
            holder.binding.captionBody.setTextColor(palette.text)
            holder.binding.captionBody.background = GradientDrawable().apply {
                cornerRadius = cornerRadiusPx
                setColor(if (isUser) palette.accentContainer else palette.agentMessageBackground)
            }
        }

        class ViewHolder(val binding: ItemAgentCallCaptionBinding) : RecyclerView.ViewHolder(binding.root)

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<AgentCallCaptionItem>() {
                override fun areItemsTheSame(oldItem: AgentCallCaptionItem, newItem: AgentCallCaptionItem): Boolean =
                    oldItem.id == newItem.id

                override fun areContentsTheSame(oldItem: AgentCallCaptionItem, newItem: AgentCallCaptionItem): Boolean =
                    oldItem == newItem
            }
        }
    }
}
