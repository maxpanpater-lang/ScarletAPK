package de.maxgraue.scarlettrecorder.audio

enum class LoopTrackState { EMPTY, RECORDING, PLAYING, OVERDUBBING }

class LoopTrack {
    @Volatile var state: LoopTrackState = LoopTrackState.EMPTY
        private set
    @Volatile var volume: Float = 1f
    @Volatile var muted: Boolean = false
    @Volatile var solo: Boolean = false
    private var data = ShortArray(0)
    private var used = 0
    var position = 0
        private set
    val sampleCount: Int get() = synchronized(this) { used }
    /** A copy for tests/export; the mixer never allocates a copy to get the length. */
    val samples: ShortArray get() = synchronized(this) { data.copyOf(used) }

    @Synchronized fun beginRecording() {
        data = ShortArray(8192); used = 0; position = 0; state = LoopTrackState.RECORDING
    }

    @Synchronized fun append(input: ShortArray, count: Int) {
        if (state != LoopTrackState.RECORDING || count <= 0) return
        val next = used + count
        check(next <= 48_000 * 2 * 120) { "Loop limit: two minutes" }
        if (next > data.size) data = data.copyOf(maxOf(next, data.size * 2))
        input.copyInto(data, used, 0, count)
        used = next
    }

    @Synchronized fun finishRecording() {
        if (state != LoopTrackState.RECORDING) return
        if (used == 0) clear()
        else { position = 0; state = LoopTrackState.PLAYING }
    }

    @Synchronized fun resizeTo(length: Int) {
        if (length <= 0 || used == 0) return
        if (length > data.size) data = data.copyOf(length)
        else if (length > used) java.util.Arrays.fill(data, used, length, 0.toShort())
        used = length
        position %= used
    }

    /** Place a newly recorded loop at the master phase where capture started. */
    @Synchronized fun rotateTo(phase: Int) {
        if (used == 0) return
        val start = phase.mod(used)
        if (start == 0) return
        val aligned = ShortArray(used)
        data.copyInto(aligned, start, 0, used - start)
        data.copyInto(aligned, 0, used - start, used)
        data = aligned
    }

    @Synchronized fun toggleOverdub() {
        state = when (state) {
            LoopTrackState.PLAYING -> LoopTrackState.OVERDUBBING
            LoopTrackState.OVERDUBBING -> LoopTrackState.PLAYING
            else -> state
        }
    }

    @Synchronized fun clear() {
        data = ShortArray(0); used = 0; position = 0; state = LoopTrackState.EMPTY
    }

    @Synchronized fun mixInto(output: IntArray, input: ShortArray, count: Int, transport: Int, overdub: Boolean, audible: Boolean) {
        if (used == 0 || state == LoopTrackState.RECORDING) return
        var index = transport.mod(used)
        val addInput = overdub && state == LoopTrackState.OVERDUBBING
        for (i in 0 until count) {
            val value = (data[index].toInt() + if (addInput) input[i].toInt() / 2 else 0).coerceIn(-32768, 32767)
            if (addInput) data[index] = value.toShort()
            if (audible && !muted) output[i] += (value * volume).toInt()
            index = if (index + 1 == used) 0 else index + 1
        }
        position = index
    }
}
