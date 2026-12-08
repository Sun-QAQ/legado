package io.legado.app.ui.book.agent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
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
import io.legado.app.R
import io.legado.app.data.entities.AiTtsSource
import io.legado.app.databinding.DialogAgentCallBinding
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
    private val session = AgentCallSession(context, config, voice, agent, ::onConnected, ::caption, ::controls) { res, ending ->
        context.toastOnUi(res)
        if (ending) dismiss()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = DialogAgentCallBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(ColorUtils.blendARGB(palette.background, palette.accent, 0.12f), palette.background))
        binding.root.background = background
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
        binding.caption.setTextColor(palette.text)
        binding.caption.background = GradientDrawable().apply {
            cornerRadius = 18.dpToPx().toFloat()
            setColor(palette.agentMessageBackground)
        }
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

    private fun onConnected() {
        binding.callTimer.base = SystemClock.elapsedRealtime()
        binding.callTimer.start()
        binding.mute.root.isEnabled = true
        binding.speaker.root.isEnabled = true
    }

    private fun caption(text: String) {
        val start = text.offsetByCodePoints(0, (text.codePointCount(0, text.length) - 140).coerceAtLeast(0))
        binding.caption.text = text.substring(start)
        binding.caption.visibility = if (text.isBlank()) View.INVISIBLE else View.VISIBLE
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
}
