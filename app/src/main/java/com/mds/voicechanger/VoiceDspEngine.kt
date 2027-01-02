package com.mds.voicechanger

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Real-time mono PCM voice DSP.
 * Pitch shifting is performed by a dual-head modulated delay. Formant shaping
 * is a separate three-band resonant spectral-envelope approximation; it is
 * not LPC/phase-vocoder formant-preserving pitch shifting.
 */
internal class VoiceDspEngine(sampleRate: Int = 44100) {
    @Volatile var pitchRatio: Float = 1f
    @Volatile var tone: Float = 0f
    @Volatile var robotAmount: Float = 0f
    @Volatile var cartoonAmount: Float = 0f
    /** -1 = masculine resonance profile, 0 = neutral, +1 = feminine profile. */
    @Volatile var formantProfile: Float = 0f
    @Volatile var formantAmount: Float = 0f

    private val size = 4096
    private val ring = FloatArray(size)
    private var write = 0
    private var phase = 0.0
    private var phase2 = 0.5
    private var low = 0f
    private var lfo = 0.0
    private val lfoStep = 2.0 * PI * 30.0 / sampleRate
    private val maxDelay = size - 4
    private val formants = Array(3) { PeakingFilter(sampleRate.toFloat()) }
    private var lastProfile = 999f

    fun reset() {
        ring.fill(0f)
        write = 0
        phase = 0.0
        phase2 = 0.5
        low = 0f
        lfo = 0.0
        formants.forEach { it.reset() }
        lastProfile = 999f
    }

    fun process(samples: ShortArray, count: Int) {
        val ratio = pitchRatio.coerceIn(0.65f, 1.8f)
        val bright = tone.coerceIn(-0.8f, 0.8f)
        val robot = robotAmount.coerceIn(0f, 1f)
        val cartoon = cartoonAmount.coerceIn(0f, 1f)
        val profile = formantProfile.coerceIn(-1f, 1f)
        val amount = formantAmount.coerceIn(0f, 1f)

        if (kotlin.math.abs(profile - lastProfile) > 0.015f) {
            val f = profile
            // Resonance centers move independently of the pitch-shifter.
            val centers = floatArrayOf(
                550f + 130f * f,
                1450f + 280f * f,
                2500f + 300f * f
            )
            val gains = floatArrayOf(
                2.0f + 1.5f * f,
                1.5f + 1.8f * f,
                0.8f + 1.0f * f
            )
            for (n in 0..2) formants[n].configure(centers[n], 1.0f, gains[n])
            lastProfile = profile
        }

        val sweep = (maxDelay * 0.42).coerceAtLeast(64.0)
        val center = maxDelay * 0.52
        val inc = (1.0 - ratio.toDouble()).coerceIn(-0.8, 0.8)
        val alpha = if (bright >= 0f) 0.12f else 0.38f
        val ringStep = lfoStep * (1.0 + cartoon * 0.8)

        for (i in 0 until count) {
            val input = samples[i] / 32768f
            ring[write] = input
            val p1 = phase
            val p2 = phase2
            val a = readDelay(center + p1 * sweep)
            val b = readDelay(center + p2 * sweep)
            val w1 = (0.5 - 0.5 * cos(2.0 * PI * p1)).toFloat()
            val w2 = (0.5 - 0.5 * cos(2.0 * PI * p2)).toFloat()
            var out = (a * w1 + b * w2) / (w1 + w2).coerceAtLeast(0.001f)
            phase += inc / sweep
            phase2 += inc / sweep
            if (phase >= 1.0) phase -= 1.0
            if (phase < 0.0) phase += 1.0
            if (phase2 >= 1.0) phase2 -= 1.0
            if (phase2 < 0.0) phase2 += 1.0

            // Independent resonant formant-envelope shaping.
            if (amount > 0f) {
                var shaped = out
                for (filter in formants) shaped = filter.process(shaped)
                out += (shaped - out) * amount * 0.72f
            }

            low += alpha * (out - low)
            val high = out - low
            out = if (bright >= 0f) out + high * bright * 1.7f
                  else out * (1f + bright * 0.35f)
            lfo += ringStep
            if (lfo >= 2.0 * PI) lfo -= 2.0 * PI
            if (robot > 0f) {
                val carrier = sin(lfo * 7.0).toFloat()
                out = out * (1f - robot) + out * carrier * robot
            }
            val drive = 1f + cartoon * 1.8f
            out = (out * drive).coerceIn(-1.5f, 1.5f)
            out = (out / (1f + 0.35f * kotlin.math.abs(out))) * 1.35f
            samples[i] = (out.coerceIn(-0.98f, 0.98f) * 32767f).roundToInt().toShort()
            write = (write + 1) and (size - 1)
        }
    }

    private fun readDelay(delay: Double): Float {
        val d = delay.coerceIn(1.0, maxDelay.toDouble())
        val pos = write - d
        val base = kotlin.math.floor(pos).toInt()
        val frac = (pos - base).toFloat()
        val i0 = base and (size - 1)
        val i1 = (i0 + 1) and (size - 1)
        return ring[i0] * (1f - frac) + ring[i1] * frac
    }

    /** RBJ peaking-EQ biquad with state retained between audio frames. */
    private class PeakingFilter(private val sampleRate: Float) {
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
        private var a1 = 0f; private var a2 = 0f
        private var x1 = 0f; private var x2 = 0f
        private var y1 = 0f; private var y2 = 0f

        fun configure(freq: Float, q: Float, gainDb: Float) {
            val f = freq.coerceIn(100f, sampleRate * 0.42f)
            val a = 10.0.pow(gainDb.toDouble() / 40.0).toFloat()
            val w = 2f * PI.toFloat() * f / sampleRate
            val c = cos(w)
            val alpha = sin(w) / (2f * q.coerceAtLeast(0.2f))
            val a0 = 1f + alpha / a
            b0 = (1f + alpha * a) / a0
            b1 = (-2f * c) / a0
            b2 = (1f - alpha * a) / a0
            a1 = (-2f * c) / a0
            a2 = (1f - alpha / a) / a0
        }

        fun process(x: Float): Float {
            val y = b0*x + b1*x1 + b2*x2 - a1*y1 - a2*y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }

        fun reset() { x1=0f; x2=0f; y1=0f; y2=0f }
    }
}
