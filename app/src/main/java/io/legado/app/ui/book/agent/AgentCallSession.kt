package io.legado.app.ui.book.agent

import android.content.Context
import io.legado.app.R
import io.legado.app.data.entities.AiTtsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal class AgentCallSession(
    context: Context,
    config: AgentCallTranscriptionConfig,
    private val voice: AiTtsSource,
    private val agent: AgentViewModel,
    private val connected: () -> Unit,
    private val renderCaptions: (List<AgentCallCaptionItem>) -> Unit,
    private val renderControls: (muted: Boolean, speaker: Boolean) -> Unit,
    private val onProblem: (Int, Boolean) -> Unit
) {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val transcript = AgentCallTranscript()
    private val audio = AgentCallAudio(context, {
        scope.launch { fail(R.string.agent_call_audio_lost) }
    }) { speaker -> renderControls(muted.value, speaker) }
    private val transcriber = AgentCallTranscriber(scope, config, { partial ->
        if (!closed) renderCaptions(transcript.updateUserPartial(partial))
    }, ::submit) {
        fail(R.string.agent_call_connection_failed)
    }
    private val muted = MutableStateFlow(false)
    private var assistantTurnId = 0L
    private var request: Job? = null
    private var submission: Job? = null
    private var recognitionTimeout: Job? = null
    private var active = false
    private var closed = false

    fun start() {
        scope.launch {
            try {
                transcriber.connect()
            } catch (_: TimeoutCancellationException) {
                fail(R.string.agent_call_connection_failed)
                return@launch
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                fail(R.string.agent_call_connection_failed)
                return@launch
            }
            try {
                audio.start()
                muted.collectLatest { isMuted ->
                    if (!isMuted) {
                        val detector = AgentCallSpeech()
                        audio.capture({
                            if (!active) {
                                active = true
                                connected()
                                renderControls(false, audio.speaker)
                            }
                        }) { frame ->
                            if (!closed && !muted.value && recognitionTimeout == null) {
                                detector.accept(frame, audio.playing)?.let(::speech)
                            }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                fail(R.string.agent_call_audio_lost)
            }
        }
    }

    private fun speech(event: AgentCallSpeech.Event) {
        when (event) {
            is AgentCallSpeech.Event.Started -> {
                interrupt()
                renderCaptions(transcript.onUserSpeechStarted())
                transcriber.begin()
                event.frames.forEach(transcriber::audio)
            }
            is AgentCallSpeech.Event.Audio -> transcriber.audio(event.frame)
            is AgentCallSpeech.Event.Ended -> {
                transcriber.audio(event.frame)
                recognitionTimeout = scope.launch {
                    delay(12_000)
                    fail(R.string.agent_call_connection_failed)
                }
                transcriber.commit()
            }
        }
    }

    private fun submit(text: String) {
        recognitionTimeout?.cancel()
        recognitionTimeout = null
        if (closed) return
        renderCaptions(transcript.commitUser(text))
        if (text.isBlank()) return
        val previous = request
        val turnId = ++assistantTurnId
        submission = scope.launch {
            previous?.join()
            val job = agent.startCallTurn(text, AgentCallReply(voice, play = { bytes, caption ->
                audio.play(bytes) {
                    if (!closed) renderCaptions(transcript.appendAssistantSentence(turnId, caption))
                }
            }, onFailure = { message -> onProblem(message, false) }))
            request = job
            if (job == null) {
                onProblem(R.string.agent_message_busy, false)
            } else {
                job.invokeOnCompletion {
                    scope.launch {
                        if (!closed) renderCaptions(transcript.finishAssistant(turnId))
                    }
                }
            }
        }
    }

    fun toggleMute() {
        if (!active || closed) return
        muted.value = !muted.value
        if (muted.value) {
            transcriber.clearRecording()
            renderCaptions(transcript.cancelUserDraft())
        }
        renderControls(muted.value, audio.speaker)
    }

    fun toggleSpeaker() {
        if (!active || closed) return
        val speaker = runCatching { audio.route(!audio.speaker) }.getOrElse {
            onProblem(R.string.agent_call_audio_lost, false)
            return
        }
        renderControls(muted.value, speaker)
    }

    private fun interrupt() {
        audio.stopPlayback()
        submission?.cancel()
        request?.cancel()
    }

    private fun fail(message: Int) {
        if (closed) return
        close()
        onProblem(message, true)
    }

    fun close() {
        if (closed) return
        closed = true
        interrupt()
        transcriber.close()
        scope.cancel()
        audio.close()
    }
}
