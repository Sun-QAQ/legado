package io.legado.app.ui.book.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.lib.dialogs.alert
import io.legado.app.service.McpService
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.toastOnUi
import io.legado.app.web.mcp.McpHttpServer
import kotlinx.coroutines.launch
import java.net.Inet4Address

internal fun Fragment.showMcpServiceDialog() {
    val context = requireContext()
    val dialog = context.alert(R.string.agent_mcp_service) {
        setMessage(R.string.agent_mcp_description)
        negativeButton(R.string.close)
        positiveButton(R.string.agent_mcp_start)
        neutralButton(R.string.agent_mcp_copy)
    }
    val toggle = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    val copy = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
    val stateJob = viewLifecycleOwner.lifecycleScope.launch {
        McpService.state.collect { state ->
            val running = state is McpService.State.Running
            toggle.setText(if (running) R.string.agent_mcp_stop else R.string.agent_mcp_start)
            toggle.isEnabled = state != McpService.State.Starting
            copy.isVisible = running
            dialog.setMessage(when (state) {
                McpService.State.Stopped -> getString(R.string.agent_mcp_description)
                McpService.State.Starting -> getString(R.string.service_starting)
                is McpService.State.Running -> getString(R.string.agent_mcp_running, mcpAddress())
            })
        }
    }
    dialog.setOnDismissListener { stateJob.cancel() }
    toggle.setOnClickListener {
        if (McpService.state.value is McpService.State.Running) {
            McpService.stop(context)
        } else {
            runCatching { McpService.start(context) }
                .onFailure { toastOnUi(R.string.agent_mcp_start_failed) }
        }
    }
    copy.setOnClickListener {
        val running = McpService.state.value as? McpService.State.Running ?: return@setOnClickListener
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

private fun mcpAddress(): String {
    val addresses = NetworkUtils.getLocalIPAddress()
    val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
    val host = NetworkUtils.formatUrlHost(address?.hostAddress ?: "127.0.0.1")
    return "http://$host:${McpService.PORT}${McpHttpServer.PATH}"
}
