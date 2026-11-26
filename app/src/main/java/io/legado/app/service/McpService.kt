package io.legado.app.service

import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.ui.book.agent.AgentToolPreferences
import io.legado.app.ui.book.agent.ReadingTools
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.startForegroundServiceCompat
import io.legado.app.utils.toastOnUi
import io.legado.app.web.mcp.McpHttpServer
import io.legado.app.web.mcp.McpProtocol
import io.legado.app.web.mcp.McpRelayClient
import io.legado.app.web.mcp.McpRelayConfigStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

class McpService : BaseService() {
    private var server: McpHttpServer? = null
    private var relayJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == IntentAction.stop) {
            stopSelf()
        } else if (server == null && relayJob == null) {
            val protocol = McpProtocol(
                ReadingTools(applicationContext, shelfOnly = true),
                { AgentToolPreferences.disabled(applicationContext) },
                BuildConfig.VERSION_NAME
            )
            val useRelay = intent?.action == ACTION_RELAY
            try {
                if (useRelay) {
                    val config = checkNotNull(McpRelayConfigStore.read(this))
                    relayJob = lifecycleScope.launch {
                        McpRelayClient(config, protocol).run { status ->
                            if (status == McpRelayClient.Status.REJECTED) {
                                toastOnUi(R.string.agent_mcp_relay_rejected)
                                stopSelf()
                            } else {
                                _state.value = State.Relay(status)
                            }
                        }
                    }
                } else {
                    val token = readOrCreateToken()
                    val listener = McpHttpServer("::", PORT, token, protocol)
                    server = listener
                    listener.start()
                    _state.value = State.Running(token)
                }
            } catch (_: Exception) {
                toastOnUi(if (useRelay) R.string.agent_mcp_relay_start_failed else R.string.agent_mcp_start_failed)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        relayJob?.cancel()
        relayJob = null
        server?.stop()
        server = null
        _state.value = State.Stopped
        super.onDestroy()
    }

    override fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdWeb)
            .setSmallIcon(R.drawable.ic_web_service_noti)
            .setContentTitle(getString(R.string.agent_mcp_service))
            .setContentText(getString(R.string.agent_mcp_read_only))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .addAction(
                R.drawable.ic_stop_black_24dp,
                getString(R.string.agent_mcp_stop),
                servicePendingIntent<McpService>(IntentAction.stop)
            )
            .build()
        startForeground(NotificationId.McpService, notification)
    }

    private fun readOrCreateToken(): String {
        val file = AtomicFile(File(noBackupFilesDir, "mcp-access-token"))
        try {
            return file.readFully().toString(Charsets.UTF_8).also {
                check(it.length == 36)
            }
        } catch (_: FileNotFoundException) {
            val token = UUID.randomUUID().toString()
            val output = file.startWrite()
            try {
                output.write(token.toByteArray(Charsets.UTF_8))
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
            return token
        }
    }

    internal sealed interface State {
        data object Stopped : State
        data object Starting : State
        class Running(val token: String) : State
        data class Relay(val status: McpRelayClient.Status) : State
    }

    companion object {
        internal const val PORT = 1124
        private const val ACTION_RELAY = "io.legado.app.mcp.RELAY"
        private val _state = MutableStateFlow<State>(State.Stopped)
        internal val state = _state.asStateFlow()

        internal fun start(context: Context, relay: Boolean = false) {
            if (!_state.compareAndSet(State.Stopped, State.Starting)) return
            try {
                val intent = Intent(context, McpService::class.java)
                if (relay) intent.action = ACTION_RELAY
                context.startForegroundServiceCompat(intent)
            } catch (e: Exception) {
                _state.value = State.Stopped
                throw e
            }
        }

        internal fun stop(context: Context) {
            context.stopService(Intent(context, McpService::class.java))
        }
    }
}
