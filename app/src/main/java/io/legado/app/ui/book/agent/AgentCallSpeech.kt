package io.legado.app.ui.book.agent

import kotlin.math.sqrt

/** 20 ms PCM frames. Keep the lead-in locally until consecutive voiced frames confirm speech. */
internal class AgentCallSpeech {
    sealed interface Event {
        data class Started(val frames: List<ShortArray>) : Event
        data class Audio(val frame: ShortArray) : Event
        data class Ended(val frame: ShortArray) : Event
    }

    private val leadIn = ArrayDeque<ShortArray>()
    private var noise = 65.0
    private var onset = 0
    private var silence = 0
    private var length = 0

    fun accept(frame: ShortArray, playing: Boolean): Event? {
        val rms = sqrt(frame.sumOf { it.toDouble() * it } / frame.size)
        val loud = rms > maxOf(if (playing) 330.0 else 190.0, noise * if (playing) 4.0 else 2.8)
        if (length > 0) {
            length++
            silence = if (loud) 0 else silence + 1
            if (silence >= END_SILENCE_FRAMES || length >= 1_500) {
                length = 0
                silence = 0
                return Event.Ended(frame)
            }
            return Event.Audio(frame)
        }

        if (leadIn.size == 12) leadIn.removeFirst()
        leadIn.addLast(frame.copyOf())
        val voiced = loud && isVoiced(frame)
        if (!voiced && !playing) noise = noise * 0.98 + rms.coerceAtMost(260.0) * 0.02
        onset = if (voiced) onset + 1 else (onset - 1).coerceAtLeast(0)
        if (onset < if (playing) 5 else 3) return null
        onset = 0
        length = 1
        return Event.Started(leadIn.toList().also { leadIn.clear() })
    }

    private fun isVoiced(frame: ShortArray): Boolean {
        // Look for periodicity in the normal human pitch range, after echo cancellation.
        for (lag in 48..300 step 6) {
            var cross = 0.0
            var first = 1.0
            var second = 1.0
            for (index in lag until frame.size step 4) {
                val a = frame[index].toDouble()
                val b = frame[index - lag].toDouble()
                cross += a * b
                first += a * a
                second += b * b
            }
            if (cross > 0 && cross * cross > first * second * 0.53) return true
        }
        return false
    }

    companion object {
        const val SAMPLE_RATE = 24_000
        const val FRAME_SAMPLES = SAMPLE_RATE / 50
        const val END_SILENCE_FRAMES = 22
    }
}
