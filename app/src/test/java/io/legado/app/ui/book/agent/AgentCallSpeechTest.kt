package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class AgentCallSpeechTest {
    private val quiet = ShortArray(AgentCallSpeech.FRAME_SAMPLES)
    private val voiced = ShortArray(AgentCallSpeech.FRAME_SAMPLES) {
        (1400 * sin(2 * PI * 160 * it / AgentCallSpeech.SAMPLE_RATE)).toInt().toShort()
    }

    @Test
    fun `opening words are retained when barge in is confirmed`() {
        val detector = AgentCallSpeech()
        repeat(20) { assertNull(detector.accept(quiet, playing = true)) }
        val opening = voiced.copyOf()
        assertNull(detector.accept(voiced, playing = true))
        voiced.fill(0)
        repeat(3) { assertNull(detector.accept(opening, playing = true)) }
        val event = detector.accept(opening, playing = true) as AgentCallSpeech.Event.Started
        assertEquals(12, event.frames.size)
        assertTrue(event.frames[7].contentEquals(opening))
    }

    @Test
    fun `short sounds do not interrupt speech playback`() {
        val detector = AgentCallSpeech()
        repeat(4) { assertNull(detector.accept(voiced, playing = true)) }
        repeat(10) { assertNull(detector.accept(quiet, playing = true)) }
        val random = Random(14)
        repeat(15) {
            val noise = ShortArray(AgentCallSpeech.FRAME_SAMPLES) { random.nextInt(-2200, 2200).toShort() }
            assertNull(detector.accept(noise, playing = true))
        }
    }

    @Test
    fun `speech commits only after the full silence window`() {
        val detector = AgentCallSpeech()
        repeat(2) { assertNull(detector.accept(voiced, playing = false)) }
        assertNotNull(detector.accept(voiced, playing = false) as? AgentCallSpeech.Event.Started)
        repeat(AgentCallSpeech.END_SILENCE_FRAMES - 2) {
            assertTrue(detector.accept(quiet, playing = false) is AgentCallSpeech.Event.Audio)
        }
        assertTrue(detector.accept(voiced, playing = false) is AgentCallSpeech.Event.Audio)
        repeat(AgentCallSpeech.END_SILENCE_FRAMES - 1) {
            assertTrue(detector.accept(quiet, playing = false) is AgentCallSpeech.Event.Audio)
        }
        assertTrue(detector.accept(quiet, playing = false) is AgentCallSpeech.Event.Ended)
        assertNull(detector.accept(quiet, playing = false))
    }
}
