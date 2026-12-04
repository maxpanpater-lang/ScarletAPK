package de.maxgraue.scarlettrecorder.audio

object AudioTiming {
    fun beatFrames(sampleRate: Int, bpm: Float): Int =
        (sampleRate * 60f / bpm.coerceIn(40f, 240f)).toInt().coerceAtLeast(1)

    fun quantizedSamples(samples: Int, sampleRate: Int, bpm: Float, channels: Int): Int {
        val bar = beatFrames(sampleRate, bpm) * 4 * channels
        return (((samples.toLong() + bar / 2) / bar).coerceAtLeast(1) * bar)
            .coerceAtMost((Int.MAX_VALUE / bar * bar).toLong()).toInt()
    }
}

class StereoClick(private val rate: Int) {
    private var frame = 0L
    fun mix(out: ShortArray, samples: Int, bpm: Float) {
        val beat = AudioTiming.beatFrames(rate, bpm)
        val length = (rate / 180).coerceAtLeast(1)
        for (i in 0 until samples / 2) {
            val pos = frame % beat
            if (pos < length) {
                val amp = if ((frame / beat) % 4 == 0L) 10500f else 6500f
                val click = ((1f - pos.toFloat() / length) * amp).toInt()
                for (ch in 0..1) {
                    val ix = i * 2 + ch
                    out[ix] = (out[ix] + click).coerceIn(-32768, 32767).toShort()
                }
            }
            frame++
        }
    }
}
