package de.maxgraue.scarlettrecorder.audio

class MultiTrackLooper(trackCount: Int = 4) {
    val tracks: List<LoopTrack> = List(trackCount) { LoopTrack() }
    @Volatile var masterVolume: Float = 1f
    @Volatile var transportPosition: Int = 0
    @Volatile var masterLength: Int = 0

    @Synchronized fun mixInto(input: ShortArray, output: ShortArray, sum: IntArray, count: Int, overdubTrack: Int? = null) {
        java.util.Arrays.fill(sum, 0, count, 0)
        val hasSolo = tracks.any { it.solo && it.sampleCount > 0 }
        val position = transportPosition
        tracks.forEachIndexed { index, track ->
            track.mixInto(sum, input, count, position, overdubTrack == index, !hasSolo || track.solo)
        }
        val gain = masterVolume
        for (i in 0 until count) output[i] = (sum[i] * gain).toInt().coerceIn(-32768, 32767).toShort()
        if (masterLength > 0) transportPosition = (position + count) % masterLength
    }

    fun mix(input: ShortArray, count: Int, overdubTrack: Int? = null): ShortArray =
        ShortArray(count).also { mixInto(input, it, IntArray(count), count, overdubTrack) }

    @Synchronized fun clearAll() {
        tracks.forEach { it.clear() }; transportPosition = 0; masterLength = 0
    }
}
