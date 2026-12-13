package de.maxgraue.scarlettrecorder.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow

data class LoopSlot(val state: LoopTrackState = LoopTrackState.EMPTY, val seconds: Float = 0f)
class LooperEngine(private val rate: Int = 48_000) {
    val slots = MutableStateFlow(List(4) { LoopSlot() })
    val progress = MutableStateFlow(0f)
    val error = MutableStateFlow("")
    val active = MutableStateFlow(false)
    val mixer = MultiTrackLooper(4)
    private val controls = Any()
    private val running = AtomicBoolean(false)
    @Volatile private var thread: Thread? = null
    @Volatile private var input: AudioRecord? = null
    @Volatile private var output: AudioTrack? = null
    @Volatile var bpm = 120f
    @Volatile var metronomeEnabled = false
    private var recordingSlot: Int? = null
    private var recordingOrigin = 0
    private var overdubSlot: Int? = null

    private fun publish() {
        slots.value = mixer.tracks.map { LoopSlot(it.state, it.sampleCount / (rate * 2f)) }
    }

    fun tap(context: Context, slot: Int, device: AudioDeviceInfo?, target: AudioDeviceInfo?) {
        check(slot in mixer.tracks.indices)
        synchronized(controls) {
            val track = mixer.tracks[slot]
            when (track.state) {
                LoopTrackState.EMPTY -> {
                    check(recordingSlot == null) { "Finish the current loop first" }
                    if (!running.get()) {
                        require(device != null && target != null) { "Connect USB audio input and output first" }
                        startAudio(context, device, target)
                    }
                    recordingOrigin = mixer.transportPosition
                    track.beginRecording()
                    recordingSlot = slot
                }
                LoopTrackState.RECORDING -> finish(slot)
                LoopTrackState.PLAYING, LoopTrackState.OVERDUBBING -> {
                    if (!running.get()) {
                        require(device != null && target != null) { "Connect USB audio input and output first" }
                        startAudio(context, device, target)
                    }
                }
            }
            publish()
        }
    }

    fun finish(slot: Int) = synchronized(controls) {
        if (recordingSlot == slot) {
            val track = mixer.tracks[slot]
            track.finishRecording()
            recordingSlot = null
            if (track.sampleCount > 0) {
                if (mixer.masterLength == 0) {
                    mixer.masterLength = AudioTiming.quantizedSamples(track.sampleCount, rate, bpm, 2)
                    mixer.transportPosition = 0
                }
                track.resizeTo(mixer.masterLength)
                track.rotateTo(recordingOrigin)
            }
            publish()
        }
    }

    fun overdub(slot: Int) = synchronized(controls) {
        val track = mixer.tracks[slot]
        if (running.get() && (track.state == LoopTrackState.PLAYING || track.state == LoopTrackState.OVERDUBBING)) {
            if (overdubSlot != null && overdubSlot != slot) mixer.tracks[overdubSlot!!].toggleOverdub()
            track.toggleOverdub()
            overdubSlot = if (track.state == LoopTrackState.OVERDUBBING) slot else null
            publish()
        }
    }

    fun clear(slot: Int) = synchronized(controls) {
        mixer.tracks[slot].clear()
        if (recordingSlot == slot) recordingSlot = null
        if (overdubSlot == slot) overdubSlot = null
        if (mixer.tracks.all { it.sampleCount == 0 } && recordingSlot == null) {
            mixer.masterLength = 0; mixer.transportPosition = 0
        }
        publish()
    }

    fun clearAll() = synchronized(controls) {
        mixer.clearAll(); recordingSlot = null; overdubSlot = null; publish()
    }

    fun stop() {
        val (oldInput, oldOutput) = synchronized(controls) {
            running.set(false)
            input to output
        }
        // Unblock a pending read/write without joining on the UI thread.
        Thread({
            runCatching { oldInput?.stop() }
            runCatching { oldOutput?.pause() }
        }, "scarlett-looper-stop").start()
    }

    private fun startAudio(context: Context, device: AudioDeviceInfo, target: AudioDeviceInfo) {
        check(thread?.isAlive != true) { "Looper is stopping; try again shortly" }
        val mask = AudioFormat.CHANNEL_IN_STEREO
        val size = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        check(size > 0) { "USB stereo format not supported" }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Allow microphone access first")
        }
        val record = AudioRecord(MediaRecorder.AudioSource.DEFAULT, rate, mask, AudioFormat.ENCODING_PCM_16BIT, size * 2)
        var pending: AudioTrack? = null
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED && record.setPreferredDevice(device)) { "USB input unavailable" }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(maxOf(size * 2, AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build().also { pending = it }
            check(track.setPreferredDevice(target)) { "USB output unavailable" }
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "USB capture could not start" }
            track.play()
            input = record; output = track; error.value = ""; active.value = true; running.set(true)
            thread = Thread({
                val length = (size / 4).coerceIn(240, 2048) * 2
                val pcm = ShortArray(length); val out = ShortArray(length); val sum = IntArray(length)
                val click = StereoClick(rate)
                var lastRoute = System.nanoTime()
                var blocks = 0
                try {
                    while (running.get()) {
                        val n = record.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                        if (!running.get()) break
                        check(n > 0 && n % 2 == 0) { "USB capture interrupted" }
                        val inRoute = record.routedDevice
                        val outRoute = track.routedDevice
                        if (inRoute == null || outRoute == null) {
                            check(System.nanoTime() - lastRoute < 1_000_000_000L) { "USB route lost" }
                            java.util.Arrays.fill(out, 0, n, 0.toShort())
                            check(track.write(out, 0, n, AudioTrack.WRITE_NON_BLOCKING) >= 0) { "USB output interrupted" }
                            continue
                        }
                        check(inRoute.id == device.id && outRoute.id == target.id) { "USB audio disconnected" }
                        lastRoute = System.nanoTime()
                        synchronized(controls) {
                            recordingSlot?.let { mixer.tracks[it].append(pcm, n) }
                            mixer.mixInto(pcm, out, sum, n, overdubSlot)
                            if (++blocks % 8 == 0) {
                                publish()
                                progress.value = if (mixer.masterLength > 0) mixer.transportPosition / mixer.masterLength.toFloat() else 0f
                            }
                        }
                        if (metronomeEnabled) click.mix(out, n, bpm)
                        var written = 0
                        while (written < n && running.get()) {
                            val result = track.write(out, written, n - written, AudioTrack.WRITE_BLOCKING)
                            if (!running.get()) break
                            check(result > 0) { "USB output interrupted" }
                            written += result
                        }
                    }
                } catch (failure: Exception) {
                    if (running.get()) error.value = failure.message ?: "Looper stopped unexpectedly"
                } finally {
                    runCatching { record.stop() }; runCatching { track.stop() }
                    runCatching { record.release() }; runCatching { track.release() }
                    synchronized(controls) {
                        recordingSlot?.let { finish(it) }
                        overdubSlot?.let { mixer.tracks[it].toggleOverdub() }; overdubSlot = null
                        input = null; output = null; running.set(false); active.value = false; publish()
                    }
                }
            }, "scarlett-looper").also { it.start() }
        } catch (failure: Exception) {
            running.set(false); active.value = false
            runCatching { record.stop() }; runCatching { record.release() }; runCatching { pending?.release() }
            input = null; output = null
            throw failure
        }
    }
}
