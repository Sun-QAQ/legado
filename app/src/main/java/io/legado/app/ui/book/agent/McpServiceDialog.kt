package io.legado.app.ui.book.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.databinding.DialogMcpRelayBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.service.McpService
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.toastOnUi
import io.legado.app.web.mcp.McpHttpServer
import io.legado.app.web.mcp.McpRelayClient
import io.legado.app.web.mcp.McpRelayConfig
import io.legado.app.web.mcp.McpRelayConfigStore
import kotlinx.coroutines.launch
import java.net.Inet4Address

internal fun Fragment.showMcpServiceDialog() {
    val context = requireContext()
    val dialog = context.alert(R.string.agent_mcp_service) {
        setMessage(R.string.agent_mcp_description)
        negativeButton(R.string.close)
        positiveButton(R.string.agent_mcp_start)
        neutralButton(R.string.agent_mcp_relay)
    }
    val toggle = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    val secondary = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
    val stateJob = viewLifecycleOwner.lifecycleScope.launch {
        McpService.state.collect { state ->
            val running = state is McpService.State.Running || state is McpService.State.Relay
            toggle.setText(if (running) R.string.agent_mcp_stop else R.string.agent_mcp_start)
            toggle.isEnabled = state != McpService.State.Starting
            secondary.isVisible = state is McpService.State.Running || state == McpService.State.Stopped
            secondary.setText(if (state is McpService.State.Running) R.string.agent_mcp_copy else R.string.agent_mcp_relay)
            dialog.setMessage(when (state) {
                McpService.State.Stopped -> getString(R.string.agent_mcp_description)
                McpService.State.Starting -> getString(R.string.service_starting)
                is McpService.State.Running -> getString(R.string.agent_mcp_running, mcpAddress())
                is McpService.State.Relay -> getString(when (state.status) {
                    McpRelayClient.Status.CONNECTING -> R.string.agent_mcp_relay_connecting
                    McpRelayClient.Status.CONNECTED -> R.string.agent_mcp_relay_connected
                    McpRelayClient.Status.RECONNECTING -> R.string.agent_mcp_relay_reconnecting
                    McpRelayClient.Status.REJECTED -> R.string.agent_mcp_relay_rejected
                })
            })
        }
    }
    dialog.setOnDismissListener { stateJob.cancel() }
    toggle.setOnClickListener {
        when (McpService.state.value) {
            is McpService.State.Running, is McpService.State.Relay -> McpService.stop(context)
            McpService.State.Stopped -> runCatching { McpService.start(context) }
                .onFailure { toastOnUi(R.string.agent_mcp_start_failed) }
            McpService.State.Starting -> Unit
        }
    }
    secondary.setOnClickListener {
        val state = McpService.state.value
        if (state == McpService.State.Stopped) {
            showMcpRelayEditor()
            return@setOnClickListener
        }
        val running = state as? McpService.State.Running ?: return@setOnClickListener
        val configuration = """
            mcp_servers:
              legado:
                url: "${mcpAddress()}"
                headers:
                  Authorization: "Bearer ${running.token}"
        """.trimIndent()
        val clip = ClipData.newPlainText("Legado MCP", configuration)
        if (Build.VERSION.SDK_INT >= 24) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(clip)
        toastOnUi(R.string.agent_mcp_copied)
    }
}

private fun Fragment.showMcpRelayEditor() {
    val context = requireContext()
    val form = DialogMcpRelayBinding.inflate(layoutInflater)
    runCatching { McpRelayConfigStore.read(context) }.getOrNull()?.let { config ->
        form.relayAddress.setText(config.address)
        form.relayToken.setText(config.token)
    }
    form.relayAddress.doAfterTextChanged { form.relayAddressLayout.error = null }
    form.relayToken.doAfterTextChanged { form.relayTokenLayout.error = null }
    val dialog = context.alert(R.string.agent_mcp_relay) {
        setCustomView(form.root)
        negativeButton(android.R.string.cancel)
        positiveButton(R.string.agent_mcp_relay_connect)
    }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val url = McpRelayConfig.parseAddress(form.relayAddress.text.toString())
        if (url == null) {
            form.relayAddressLayout.error = getString(R.string.agent_mcp_relay_invalid_address)
            return@setOnClickListener
        }
        val token = form.relayToken.text.toString().trim()
        if (!McpRelayConfig.validToken(token)) {
            form.relayTokenLayout.error = getString(R.string.agent_mcp_relay_invalid_token)
            return@setOnClickListener
        }
        runCatching {
            McpRelayConfigStore.save(context, McpRelayConfig.create(url, token))
            McpService.start(context, relay = true)
        }.onSuccess {
            dialog.dismiss()
        }.onFailure {
            toastOnUi(R.string.agent_mcp_relay_start_failed)
        }
    }
}

private fun mcpAddress(): String {
    val addresses = NetworkUtils.getLocalIPAddress()
    val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
    val host = NetworkUtils.formatUrlHost(address?.hostAddress ?: "127.0.0.1")
    return "http://$host:${McpService.PORT}${McpHttpServer.PATH}"
}
