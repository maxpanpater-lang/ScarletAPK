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
import java.io.File
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs

class AudioRecorder(private val sampleRate: Int = 48_000) {
    val levels = MutableStateFlow(0f to 0f)
    val error = MutableStateFlow("")
    val notice = MutableStateFlow("")
    val elapsedSeconds = MutableStateFlow(0L)
    val monitorEnabled = MutableStateFlow(false)
    val monitorMode = MutableStateFlow("Stereo")
    val fx = MutableStateFlow(FxSettings())
    @Volatile var metronomeEnabled = false
    @Volatile var bpm = 120f
    @Volatile private var record: AudioRecord? = null
    @Volatile private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    fun start(context: Context, file: File?, device: AudioDeviceInfo, mode: String, output: AudioDeviceInfo?, onEnded: () -> Unit) {
        check(thread?.isAlive != true) { "Previous recording is still being saved" }
        error.value = ""; notice.value = ""; elapsedSeconds.value = 0
        val mask = AudioFormat.CHANNEL_IN_STEREO
        val minBytes = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        check(minBytes > 0) { "48 kHz stereo input is not supported" }
        val count = (minBytes / 4).coerceIn(240, 2048) * 2
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Allow microphone access first")
        }
        val r = AudioRecord(MediaRecorder.AudioSource.DEFAULT, sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT, minBytes * 2)
        var first: PcmWriteQueue? = null
        var second: PcmWriteQueue? = null
        try {
            check(r.state == AudioRecord.STATE_INITIALIZED && r.setPreferredDevice(device)) { "USB input unavailable" }
            r.startRecording()
            check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Android did not start USB capture" }
            first = file?.let { PcmWriteQueue(WavWriter(it, sampleRate, if (mode == "Stereo") 2 else 1)) }
            second = if (file != null && mode == "Getrennt") PcmWriteQueue(WavWriter(File(file.parentFile, file.nameWithoutExtension + "-input2.wav"), sampleRate, 1)) else null
            val leftQueue = first
            val rightQueue = second
            record = r
            running.set(true)
            thread = Thread({
                val pcm = ShortArray(count)
                val left = ShortArray(count / 2)
                val right = ShortArray(count / 2)
                val click = StereoClick(sampleRate)
                val processor = MonitorFx(sampleRate)
                var frames = 0L
                var monitor: AudioTrack? = null
                var monitorRouteSince = 0L
                var unroutedSince = System.nanoTime()
                fun closeMonitor() {
                    val current = monitor
                    monitor = null
                    runCatching { current?.stop() }
                    runCatching { current?.release() }
                }
                fun monitorFailed(message: String) {
                    if (file == null) kotlin.error(message)
                    notice.value = message
                    monitorEnabled.value = false
                    closeMonitor()
                }
                try {
                    while (running.get()) {
                        val n = r.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                        if (!running.get()) break
                        leftQueue?.checkFailure(); rightQueue?.checkFailure()
                        check(n > 0 && n % 2 == 0) { "USB capture interrupted (code $n)" }
                        val routed = r.routedDevice
                        if (routed == null) {
                            check(System.nanoTime() - unroutedSince < 1_000_000_000L) { "USB input route lost" }
                            continue
                        }
                        check(routed.id == device.id) { "USB input disconnected" }
                        unroutedSince = System.nanoTime()
                        var pl = 0; var pr = 0
                        for (i in 0 until n / 2) {
                            left[i] = pcm[2 * i]; right[i] = pcm[2 * i + 1]
                            pl = maxOf(pl, abs(left[i].toInt())); pr = maxOf(pr, abs(right[i].toInt()))
                        }
                        levels.value = pl / 32768f to pr / 32768f
                        when (mode) {
                            "Stereo" -> leftQueue?.offer(pcm, n)
                            "Mono 2" -> leftQueue?.offer(right, n / 2)
                            else -> leftQueue?.offer(left, n / 2)
                        }
                        rightQueue?.offer(right, n / 2)
                        if (!monitorEnabled.value) closeMonitor()
                        else if (output == null) monitorFailed("No USB monitoring output")
                        else try {
                            if (monitor == null) {
                                monitor = AudioTrack.Builder()
                                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                                    .setBufferSizeInBytes(maxOf(count * 4, AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)))
                                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                                    .build()
                                check(monitor!!.setPreferredDevice(output)) { "USB monitor unavailable" }
                                monitor!!.play()
                                monitorRouteSince = System.nanoTime()
                                notice.value = ""
                            }
                            val track = monitor!!
                            val route = track.routedDevice
                            check(route == null || route.id == output.id) { "USB monitoring output disconnected" }
                            if (route != null) {
                                monitorRouteSince = System.nanoTime()
                                val monitorRoute = monitorMode.value
                                if (monitorRoute == "Mono 1" || monitorRoute == "Mono 2") {
                                    val mono = if (monitorRoute == "Mono 1") left else right
                                    for (i in 0 until n / 2) { pcm[2 * i] = mono[i]; pcm[2 * i + 1] = mono[i] }
                                }
                                processor.process(pcm, n, fx.value)
                                if (metronomeEnabled) click.mix(pcm, n, bpm)
                                // Monitor buffer pressure must never delay writing the recording.
                                check(track.write(pcm, 0, n, AudioTrack.WRITE_NON_BLOCKING) >= 0) { "USB monitor write failed" }
                            } else {
                                check(System.nanoTime() - monitorRouteSince < 1_000_000_000L) { "USB monitor route lost" }
                                java.util.Arrays.fill(pcm, 0, n, 0.toShort())
                                check(track.write(pcm, 0, n, AudioTrack.WRITE_NON_BLOCKING) >= 0) { "USB monitor write failed" }
                            }
                        } catch (failure: Exception) { monitorFailed(failure.message ?: "USB monitor stopped") }
                        if (file != null) {
                            frames += n / 2
                            elapsedSeconds.value = frames / sampleRate
                        }
                    }
                } catch (failure: Exception) {
                    error.value = failure.message ?: "Recording stopped unexpectedly"
                } finally {
                    val unexpected = running.getAndSet(false)
                    runCatching { r.stop() }; runCatching { r.release() }
                    closeMonitor()
                    listOfNotNull(leftQueue, rightQueue).forEach {
                        runCatching { it.close() }.onFailure { failure ->
                            error.value = "WAV not saved completely: ${failure.message ?: "storage error"}"
                        }
                    }
                    levels.value = 0f to 0f
                    if (unexpected) onEnded()
                }
            }, "scarlett-recorder").also { it.start() }
        } catch (failure: Exception) {
            running.set(false)
            runCatching { r.stop() }; runCatching { r.release() }
            runCatching { first?.close() }; runCatching { second?.close() }
            record = null
            throw failure
        }
    }

    /** Caller runs this off Android's UI thread. */
    fun stop() {
        running.set(false)
        runCatching { record?.stop() }
        val current = thread ?: return
        current.join(17000)
        if (current.isAlive) throw TimeoutException("Recording is still being saved")
        thread = null
        record = null
    }
}
