package de.maxgraue.scarlettrecorder.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/** Stereo tone and dynamics, processing only the monitor signal after the WAV copy. */
data class FxSettings(val tone: Float = 0f, val compressor: Boolean = false)
class MonitorFx(rate: Int) {
    private val alpha = (1.0 - exp(-2.0 * PI * 800.0 / rate)).toFloat()
    private val low = FloatArray(2)
    private var gain = 1f
    fun process(samples: ShortArray, count: Int, settings: FxSettings) {
        if (settings.tone == 0f && !settings.compressor) { gain = 1f; low.fill(0f); return }
        val highGain = 10f.pow(settings.tone / 20f)
        val lowGain = 10f.pow(-settings.tone / 20f)
        for (i in 0 until count / 2) {
            val l = samples[i * 2].toFloat()
            val r = samples[i * 2 + 1].toFloat()
            low[0] += alpha * (l - low[0])
            low[1] += alpha * (r - low[1])
            val left = low[0] * lowGain + (l - low[0]) * highGain
            val right = low[1] * lowGain + (r - low[1]) * highGain
            val peak = maxOf(abs(left), abs(right))
            if (settings.compressor) {
                val target = if (peak > 12000f) (12000f + (peak - 12000f) / 3f) / peak else 1f
                gain += (target - gain) * if (target < gain) 0.02f else 0.001f
            } else gain = 1f
            samples[2 * i] = (left * gain).toInt().coerceIn(-32768, 32767).toShort()
            samples[2 * i + 1] = (right * gain).toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
