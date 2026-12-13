package de.maxgraue.scarlettrecorder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import de.maxgraue.scarlettrecorder.audio.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var usb: UsbAudioManager
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        usb = UsbAudioManager(this).apply { start() }
        setContent { ScarlettRecorderApp(usb) }
    }
    override fun onDestroy() { usb.stop(); super.onDestroy() }
}

@Composable private fun ScarlettRecorderApp(usb: UsbAudioManager) {
    val context = LocalContext.current
    val recorder = RecordingService.recorder
    val scope = rememberCoroutineScope()
    val looper = remember { LooperEngine() }
    DisposableEffect(looper) { onDispose { looper.stop() } }
    val device by usb.device.collectAsState()
    val recording by RecordingService.recordingActive.collectAsState()
    val monitorOnly by RecordingService.monitoringActive.collectAsState()
    val monitorOn by recorder.monitorEnabled.collectAsState()
    val busy by RecordingService.busy.collectAsState()
    val loopActive by looper.active.collectAsState()
    val levels by recorder.levels.collectAsState()
    val seconds by recorder.elapsedSeconds.collectAsState()
    val error by recorder.error.collectAsState()
    val notice by recorder.notice.collectAsState()
    var page by rememberSaveable { mutableStateOf("Record") }
    var mode by rememberSaveable { mutableStateOf("Stereo") }
    var loopBusy by remember { mutableStateOf(false) }
    var uiMessage by remember { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        uiMessage = if (allowed) "Microphone ready. Tap again to start." else "Microphone access is required. You can enable it in Android Settings."
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) uiMessage = "Notification permission is off. You can still stop from the app."
    }
    fun hasMic(): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        permission.launch(Manifest.permission.RECORD_AUDIO)
        return false
    }
    fun command(action: String, monitor: Boolean = false) {
        if (action != RecordingService.STOP && !hasMic()) return
        uiMessage = ""
        val intent = Intent(context, RecordingService::class.java).setAction(action)
            .putExtra("mode", mode).putExtra("monitor", monitor)
        runCatching {
            if (action == RecordingService.STOP) context.startService(intent)
            else ContextCompat.startForegroundService(context, intent)
        }.onFailure { uiMessage = it.message ?: "Audio service could not start" }
    }
    fun requestLooper(slot: Int) {
        if (recording || monitorOnly || busy || loopBusy) { uiMessage = "Stop the recorder or USB monitor before starting a loop."; return }
        if (!hasMic()) return
        loopBusy = true; uiMessage = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val audio = context.getSystemService(AudioManager::class.java)
                    val input = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.isUsbAudio() }
                    looper.tap(context, slot, input, input?.let { audio.usbOutputFor(it) })
                }
            } catch (failure: Exception) { uiMessage = failure.message ?: "Loop could not start" }
            finally { loopBusy = false }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Ice, secondary = Mint, error = Ruby, background = DarkCanvas,
        surface = Panel, surfaceVariant = Color(0xFF202C43), onSurface = Bright, onSurfaceVariant = Quiet)) {
        GlassBackground {
            Scaffold(containerColor = Color.Transparent, bottomBar = {
                StudioNav(page) { page = it; uiMessage = "" }
            }) { padding ->
                key(page) {
                    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Spacer(Modifier.height(2.dp))
                        StudioTop(device, onRefresh = { usb.refresh() })
                        if (uiMessage.isNotEmpty()) MessagePanel(uiMessage)
                        when (page) {
                            "Record" -> RecorderPage(
                                device, recording, monitorOnly, monitorOn, busy || loopBusy, loopActive, levels, seconds, mode,
                                statusMessage = error.ifBlank { notice }, recorder = recorder,
                                onMode = { mode = it; if (monitorOnly) recorder.monitorMode.value = it },
                                onRecord = {
                                    if (recording) command(RecordingService.STOP)
                                    else command(RecordingService.RECORD, monitorOnly && monitorOn)
                                },
                                onMonitor = { enabled ->
                                    if (recording) recorder.monitorEnabled.value = enabled
                                    else command(if (enabled) RecordingService.MONITOR else RecordingService.STOP)
                                }
                            )
                            "Loops" -> LoopsPage(looper, busy || loopBusy, ::requestLooper)
                            "Mixer" -> MixerPage(looper)
                            "Effects" -> EffectsPage(recorder) {
                                if (android.os.Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            "Library" -> RecordingsPage(recording || busy)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable private fun StudioTop(device: UsbAudioDevice?, onRefresh: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).background(Brush.linearGradient(listOf(Color(0xFF755E9A), Color(0xFF323E68))), RoundedCornerShape(14.dp))
            .border(1.dp, GlassLine, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Glyph("Record", Bright, Modifier.size(23.dp))
        }
        Column(Modifier.weight(1f).padding(start = 11.dp)) {
            Text("Scarlett", color = Bright, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.65).sp)
            Eyebrow("PORTABLE STUDIO")
        }
        Surface(onClick = onRefresh, color = Color.Transparent, shape = CircleShape) {
            StatusPill(if (device != null) "USB online" else "USB offline", if (device != null) Mint else Ice)
        }
    }
}

@Composable private fun StudioNav(selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 9.dp)
        .background(Color(0xF0172136), RoundedCornerShape(25.dp)).border(1.dp, GlassLine, RoundedCornerShape(25.dp)).padding(5.dp),
        horizontalArrangement = Arrangement.SpaceEvenly) {
        for (page in listOf("Record", "Loops", "Mixer", "Effects", "Library")) {
            val chosen = selected == page
            val color = if (chosen) Ice else Quiet
            val pill = RoundedCornerShape(18.dp)
            Column(Modifier.weight(1f).clip(pill).background(if (chosen) Ice.copy(alpha = .17f) else Color.Transparent)
                .selectable(selected = chosen, onClick = { onSelect(page) }, role = Role.Tab).padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Glyph(page, color)
                Text(page, color = color, fontSize = 10.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

@Composable private fun MessagePanel(text: String) {
    GlassPanel(Modifier.fillMaxWidth(), padding = 12) { Text(text, color = Amber, fontSize = 13.sp) }
}

@Composable private fun RecorderPage(
    device: UsbAudioDevice?, recording: Boolean, monitorOnly: Boolean, monitorOn: Boolean, busy: Boolean, loopActive: Boolean,
    levels: Pair<Float, Float>, seconds: Long, mode: String, statusMessage: String, recorder: AudioRecorder,
    onMode: (String) -> Unit, onRecord: () -> Unit, onMonitor: (Boolean) -> Unit
) {
    var metro by remember { mutableStateOf(recorder.metronomeEnabled) }
    var bpm by remember { mutableFloatStateOf(recorder.bpm) }
    val canRecord = !busy && (recording || (device != null && !loopActive))
    GlassPanel(Modifier.fillMaxWidth(), highlight = true, padding = 16) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Eyebrow(if (monitorOnly && !recording) "01  /  MONITOR" else "01  /  RECORDER", Ice)
            StatusPill(if (busy) "Saving / starting" else if (recording) "Recording" else if (monitorOnly) "Monitoring" else "Standby",
                if (recording) Ruby else if (monitorOnly) Mint else Ice)
        }
        var showTransport by remember(monitorOnly) { mutableStateOf(false) }
        if (monitorOnly && !recording) {
            TextButton(onClick = { showTransport = !showTransport }, enabled = !busy) {
                Text(if (showTransport) "Hide recorder" else "Show recorder")
            }
        }
        if (!monitorOnly || recording || showTransport) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(String.format(Locale.ROOT, "%02d:%02d", if (recording) seconds / 60 else 0L, if (recording) seconds % 60 else 0L), fontSize = 65.sp,
                    lineHeight = 69.sp, fontWeight = FontWeight.Light, letterSpacing = (-4).sp, fontFamily = FontFamily.Monospace, color = Bright)
                Eyebrow("48 kHz   ·   PCM 16-BIT", Quiet)
            }
            Box(Modifier.fillMaxWidth().height(94.dp), contentAlignment = Alignment.Center) {
                val red = if (canRecord) Ruby else Color(0xFFBA7185)
                Canvas(Modifier.matchParentSize()) {
                    val center = Offset(size.width / 2, size.height / 2)
                    val radius = 46.dp.toPx()
                    drawCircle(Brush.radialGradient(listOf(red.copy(alpha = .27f), Color.Transparent), center, radius * 1.65f),
                        radius * 1.65f, center)
                    drawCircle(red.copy(alpha = .4f), radius, center, style = Stroke(1.dp.toPx()))
                }
                Surface(onClick = onRecord, enabled = canRecord, color = red.copy(alpha = .18f),
                    shape = CircleShape, modifier = Modifier.size(76.dp).border(1.dp, red.copy(alpha = .55f), CircleShape)
                        .semantics { contentDescription = if (recording) "Stop recording" else "Start recording" }) {
                    Box(contentAlignment = Alignment.Center) {
                        val size = if (recording) 26.dp else 30.dp
                        Box(Modifier.size(size).background(red, if (recording) RoundedCornerShape(6.dp) else CircleShape))
                    }
                }
            }
            Text(when {
                recording -> "Tap to finalize WAV"
                loopActive -> "Stop the looper to start recording"
                device == null -> "Connect a USB audio interface to record"
                else -> "Tap to record"
            }, color = Quiet, modifier = Modifier.align(Alignment.CenterHorizontally), fontSize = 12.sp)
        }
    }
    GlassPanel(Modifier.fillMaxWidth(), padding = 14) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Eyebrow("INPUT LEVELS", Ice)
            Text(device?.label ?: "No input", modifier = Modifier.widthIn(max = 170.dp), color = Quiet, fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            ChannelMeter("INPUT 1", levels.first, Modifier.weight(1f))
            ChannelMeter("INPUT 2", levels.second, Modifier.weight(1f))
        }
    }
    if (statusMessage.isNotEmpty()) MessagePanel(statusMessage)
    GlassPanel(Modifier.fillMaxWidth(), padding = 14) {
        Eyebrow("INPUT ROUTING", Ice)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((value, label) in listOf("Stereo" to "Stereo", "Mono 1" to "In 1", "Mono 2" to "In 2", "Getrennt" to "Split")) {
                val chosen = value == mode
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.weight(1f).clip(shape).background(if (chosen) Ice.copy(alpha = .19f) else DarkCanvas.copy(alpha = .42f))
                    .selectable(chosen, enabled = !busy && !recording, role = Role.RadioButton, onClick = { onMode(value) })
                    .padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(label, color = if (chosen) Ice else Quiet, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        HorizontalDivider(color = GlassLine)
        StudioToggle("USB monitor", if (device?.hasOutput == true) "Listen through your interface" else "USB output required", monitorOn,
            enabled = !busy && !loopActive && (device?.hasOutput == true || monitorOn), onToggle = onMonitor)
    }
    GlassPanel(Modifier.fillMaxWidth(), padding = 14) {
        StudioToggle("Metronome", "Monitor only · ${bpm.toInt()} BPM", metro, enabled = true) {
            metro = it; recorder.metronomeEnabled = it
        }
        if (metro) Slider(value = bpm, onValueChange = { bpm = it; recorder.bpm = it }, valueRange = 40f..240f)
    }
}

@Composable private fun StudioToggle(title: String, caption: String, checked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Bright, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(caption, color = Quiet, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onToggle, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title })
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun LoopsPage(looper: LooperEngine, blocked: Boolean, tap: (Int) -> Unit) {
    val slots by looper.slots.collectAsState()
    val running by looper.active.collectAsState()
    val progress by looper.progress.collectAsState()
    val error by looper.error.collectAsState()
    var bpm by remember { mutableFloatStateOf(looper.bpm) }
    var click by remember { mutableStateOf(looper.metronomeEnabled) }
    var confirm by remember { mutableStateOf(false) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Clear all loops?") },
        text = { Text("The four loop slots will be emptied.") },
        confirmButton = { TextButton(onClick = { looper.stop(); looper.clearAll(); confirm = false }) { Text("Clear all") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    GlassPanel(Modifier.fillMaxWidth(), highlight = true) {
        Eyebrow("02  /  LOOP LAB", Ice)
        Text("Live loops", color = Bright, fontSize = 31.sp, fontWeight = FontWeight.SemiBold)
        Text("Tap to record or finish · double-tap to overdub · hold to clear", color = Quiet, fontSize = 12.sp)
        for (row in 0..1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (col in 0..1) {
                val i = row * 2 + col
                val slot = slots[i]
                val color = when (slot.state) {
                    LoopTrackState.RECORDING -> Ruby
                    LoopTrackState.PLAYING -> Mint
                    LoopTrackState.OVERDUBBING -> Amber
                    else -> Ice
                }
                val status = when (slot.state) {
                    LoopTrackState.EMPTY -> "Empty"
                    LoopTrackState.RECORDING -> "Recording"
                    LoopTrackState.PLAYING -> if (running) "Playing" else "Ready"
                    LoopTrackState.OVERDUBBING -> "Overdub"
                }
                Box(Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                    .background(color.copy(alpha = .11f)).border(1.dp, color.copy(alpha = .27f), CircleShape)
                    .combinedClickable(enabled = !blocked, onClick = { tap(i) }, onDoubleClick = { looper.overdub(i) },
                        onLongClick = { looper.clear(i) }),
                    contentAlignment = Alignment.Center) {
                    if (running && slot.state == LoopTrackState.PLAYING) Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                        drawArc(color, -90f, progress * 360f, false,
                            style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("%02d".format(i + 1), color = color, fontSize = 30.sp, fontWeight = FontWeight.Light)
                        Eyebrow(status.uppercase(), color)
                        if (slot.seconds > 0f) Text("%.1f s".format(slot.seconds), color = Quiet, fontSize = 11.sp)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = { looper.stop() }, enabled = running) { Text("Stop transport") }
            TextButton(onClick = { confirm = true }) { Text("Clear all") }
        }
    }
    if (error.isNotEmpty()) MessagePanel(error)
    GlassPanel(Modifier.fillMaxWidth()) {
        StudioToggle("Click track", "${bpm.toInt()} BPM · 4/4", click, true) { click = it; looper.metronomeEnabled = it }
        Slider(value = bpm, onValueChange = { bpm = it; looper.bpm = it }, valueRange = 40f..220f)
    }
}

@Composable private fun MixerPage(looper: LooperEngine) {
    val slots by looper.slots.collectAsState()
    var master by remember { mutableFloatStateOf(looper.mixer.masterVolume) }
    GlassPanel(Modifier.fillMaxWidth(), highlight = true) {
        Eyebrow("03  /  OUTPUT DESK", Ice)
        Text("Loop mixer", color = Bright, fontSize = 31.sp, fontWeight = FontWeight.SemiBold)
        Text("Master · ${(master * 100).toInt()}%", color = Quiet, fontSize = 13.sp)
        Slider(value = master, onValueChange = { master = it; looper.mixer.masterVolume = it })
    }
    looper.mixer.tracks.forEachIndexed { i, track ->
        var gain by remember { mutableFloatStateOf(track.volume) }
        var muted by remember { mutableStateOf(track.muted) }
        var solo by remember { mutableStateOf(track.solo) }
        GlassPanel(Modifier.fillMaxWidth(), padding = 14) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("LOOP 0${i + 1}", Ice)
                    Text(if (slots[i].seconds > 0f) "%.1f s".format(slots[i].seconds) else "Empty", color = Quiet, fontSize = 12.sp)
                }
                FilterChip(selected = muted, onClick = { muted = !muted; track.muted = muted }, label = { Text("Mute") })
                Spacer(Modifier.width(6.dp))
                FilterChip(selected = solo, onClick = { solo = !solo; track.solo = solo }, label = { Text("Solo") })
            }
            Slider(value = gain, onValueChange = { gain = it; track.volume = it }, modifier = Modifier.semantics { contentDescription = "Loop ${i+1} volume" })
        }
    }
}

@Composable private fun EffectsPage(recorder: AudioRecorder, notifications: () -> Unit) {
    val fx by recorder.fx.collectAsState()
    GlassPanel(Modifier.fillMaxWidth(), highlight = true) {
        Eyebrow("04  /  MONITOR CHAIN", Ice)
        Text("Effects", color = Bright, fontSize = 31.sp, fontWeight = FontWeight.SemiBold)
        Text("Only the USB monitor signal is processed. Your WAV stays clean.", color = Quiet, fontSize = 13.sp)
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        Eyebrow("TONE", Ice)
        Text("${fx.tone.toInt()} dB · Tilt EQ", color = Bright, fontSize = 15.sp)
        Slider(value = fx.tone, onValueChange = { recorder.fx.value = fx.copy(tone = it) }, valueRange = -9f..9f, steps = 17)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Warm", fontSize = 12.sp, color = Quiet); Text("Bright", fontSize = 12.sp, color = Quiet)
        }
        StudioToggle("Compressor", "Gentle 3:1 control", fx.compressor, true) { recorder.fx.value = fx.copy(compressor = it) }
        TextButton(onClick = { recorder.fx.value = FxSettings() }) { Text("Reset effects") }
    }
    if (android.os.Build.VERSION.SDK_INT >= 33) TextButton(onClick = notifications) { Text("Enable recording notifications") }
}

private data class LibraryState(val files: List<File> = emptyList(), val loaded: Boolean = false)

@Composable private fun RecordingsPage(captureBusy: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var library by remember { mutableStateOf(LibraryState()) }
    var exporting by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playback by remember { mutableStateOf<String?>(null) }
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    fun stopPlayer() {
        val current = player
        player = null; playback = null
        runCatching { current?.release() }
    }
    DisposableEffect(Unit) { onDispose { runCatching { player?.release() } } }
    LaunchedEffect(revision, captureBusy) {
        val list = withContext(Dispatchers.IO) {
            val locations = listOfNotNull(context.getExternalFilesDir("recordings"), File(context.filesDir, "recordings"), context.filesDir)
            locations.flatMap { it.listFiles()?.toList().orEmpty() }
                .filter { it.isFile && it.extension in listOf("wav", "mp3") }.distinctBy { it.absolutePath }
                .sortedByDescending { it.lastModified() }
        }
        library = LibraryState(list, true)
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = pendingPath?.let(::File); pendingPath = null
        if (uri != null && file != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("No destination") }
                    .fold({ "Copy saved" }, { "Save failed: ${it.message}" })
            }
        }
    }
    GlassPanel(Modifier.fillMaxWidth(), highlight = true) {
        Eyebrow("05  /  TAKE LIBRARY", Ice)
        Text("Recordings", color = Bright, fontSize = 31.sp, fontWeight = FontWeight.SemiBold)
        Text(if (exporting) "Exporting MP3…" else "${library.files.size} saved takes · WAV / MP3", color = Quiet, fontSize = 13.sp)
    }
    if (message.isNotBlank()) MessagePanel(message)
    if (library.loaded && library.files.isEmpty()) {
        GlassPanel(Modifier.fillMaxWidth()) {
            Text("No saved takes yet", color = Bright, fontWeight = FontWeight.SemiBold)
            Text("Finished recordings will appear here.", color = Quiet, fontSize = 13.sp)
        }
    }
    var visibleCount by rememberSaveable { mutableIntStateOf(50) }
    library.files.take(visibleCount).forEach { file -> key(file.absolutePath) {
        GlassPanel(Modifier.fillMaxWidth(), padding = 12) {
            Text(file.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Eyebrow("${file.extension.uppercase()}  ·  ${file.length() / 1024} KB")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !captureBusy, onClick = {
                    val wasPlaying = playback == file.absolutePath
                    stopPlayer()
                    if (!wasPlaying) runCatching {
                        val fresh = MediaPlayer().also { player = it }
                        playback = file.absolutePath
                        fresh.setDataSource(file.absolutePath)
                        fresh.setOnPreparedListener { if (player === it) it.start() }
                        fresh.setOnCompletionListener { if (player === it) stopPlayer() }
                        fresh.setOnErrorListener { failed, _, _ -> if (player === failed) { stopPlayer(); message = "Playback failed" }; true }
                        fresh.prepareAsync()
                    }.onFailure { stopPlayer(); message = "Playback failed" }
                }) { Text(if (playback == file.absolutePath) "Stop" else "Play") }
                TextButton(onClick = {
                    runCatching {
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                        val intent = Intent(Intent.ACTION_SEND).setType(if (file.extension == "mp3") "audio/mpeg" else "audio/wav")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(intent, "Share recording"))
                    }.onFailure { message = "Share failed. Use Save copy instead." }
                }) { Text("Share") }
                TextButton(onClick = { pendingPath = file.absolutePath; save.launch(file.name) }) { Text("Save copy") }
            }
            if (file.extension == "wav") TextButton(enabled = !exporting && !captureBusy, onClick = {
                exporting = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            Mp3Exporter.export(file, File(file.parentFile, file.nameWithoutExtension + "-${System.currentTimeMillis()}.mp3"))
                        }
                        message = result.fold({ "MP3 saved · 192 kbps" }, { "MP3 export failed: ${it.message}" })
                        revision++
                    } finally { exporting = false }
                }
            }) { Text("Export MP3") }
        }
    } }
    if (library.files.size > visibleCount) {
        TextButton(onClick = { visibleCount += 50 }) { Text("Show older recordings") }
    }
}
