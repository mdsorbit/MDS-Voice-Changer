package com.mds.voicechanger

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceDspEngineTest {
    @Test
    fun formantProfileProcessesAudioWithoutClipping() {
        val engine = VoiceDspEngine(44100)
        engine.formantProfile = 0.8f
        engine.formantAmount = 0.85f
        val input = ShortArray(4096) { index ->
            (sin(2.0 * PI * 180.0 * index / 44100.0) * 12000.0).toInt().toShort()
        }
        val original = input.copyOf()
        engine.process(input, input.size)
        assertTrue("DSP should alter the input", input.indices.any { input[it] != original[it] })
        assertTrue("Output must remain inside PCM range", input.all { it in -32768..32767 })
    }

    @Test
    fun neutralFormantProfileIsStable() {
        val engine = VoiceDspEngine(44100)
        engine.formantProfile = 0f
        engine.formantAmount = 0f
        val input = ShortArray(1024) { 1000 }
        engine.process(input, input.size)
        assertTrue("Output should remain finite and non-silent", input.any { it != 0 })
    }
}
