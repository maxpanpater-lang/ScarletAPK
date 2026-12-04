package de.maxgraue.scarlettrecorder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.IBinder
import android.os.PowerManager
import de.maxgraue.scarlettrecorder.audio.AudioRecorder
import de.maxgraue.scarlettrecorder.audio.isUsbAudio
import de.maxgraue.scarlettrecorder.audio.usbOutputFor
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow

class RecordingService : Service() {
    companion object {
        const val RECORD = "RECORD"
        const val MONITOR = "MONITOR"
        const val STOP = "STOP"
        val recorder = AudioRecorder()
        val recordingActive = MutableStateFlow(false)
        val monitoringActive = MutableStateFlow(false)
        val busy = MutableStateFlow(false)
    }
    private val io = Executors.newSingleThreadExecutor()
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var destroying = false
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: RECORD
        if (action == STOP) {
            busy.value = true
            io.execute {
                stopCapture()
                stopSelfResult(startId)
            }
            return START_NOT_STICKY
        }
        try {
            check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "Allow microphone access first" }
            val title = if (action == MONITOR) "USB monitoring" else "Scarlett recording"
            startForeground(1, notification(title))
        } catch (failure: Exception) {
            recorder.error.value = failure.message ?: "Microphone service could not start"
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        busy.value = true
        io.execute {
            try {
                if (destroying || (recordingActive.value && action == RECORD)) return@execute
                recorder.stop()
                val monitorOnly = action == MONITOR
                val audio = getSystemService(AudioManager::class.java)
                val input = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.isUsbAudio() }
                    ?: error("Connect a USB audio input")
                val output = audio.usbOutputFor(input)
                check(!monitorOnly || output != null) { "No matching USB monitoring output" }
                val dir = getExternalFilesDir("recordings") ?: File(filesDir, "recordings")
                check(dir.exists() || dir.mkdirs()) { "Recording folder unavailable" }
                val file = if (monitorOnly) null else File(dir, "recording-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}.wav")
                recorder.monitorMode.value = intent?.getStringExtra("mode") ?: "Stereo"
                recorder.monitorEnabled.value = monitorOnly || intent?.getBooleanExtra("monitor", false) == true
                if (wakeLock?.isHeld != true) {
                    wakeLock = getSystemService(PowerManager::class.java)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ScarlettRecorder:Recording")
                        .apply { acquire(16 * 60 * 60 * 1000L) }
                }
                recorder.start(this, file, input, intent?.getStringExtra("mode") ?: "Stereo", output) {
                    if (!destroying) stopSelfResult(startId)
                }
                recordingActive.value = !monitorOnly
                monitoringActive.value = monitorOnly
            } catch (failure: Exception) {
                recorder.error.value = failure.message ?: "Recording could not start"
                stopCapture()
                stopSelfResult(startId)
            } finally { busy.value = false }
        }
        return START_NOT_STICKY
    }

    private fun notification(title: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("recording", "Recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, RecordingService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "recording")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle(title)
            .setContentText("Tap Stop to finish").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }

    private fun stopCapture() {
        runCatching { recorder.stop() }.onFailure { recorder.error.value = it.message ?: "Could not finish saving" }
        recorder.monitorEnabled.value = false
        recordingActive.value = false
        monitoringActive.value = false
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        busy.value = false
    }

    override fun onDestroy() {
        destroying = true
        busy.value = true
        io.execute { stopCapture() }
        io.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
