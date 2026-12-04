package de.maxgraue.scarlettrecorder.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class UsbAudioDevice(val label: String, val inputChannels: Int, val hasOutput: Boolean)

fun AudioDeviceInfo.isUsbAudio(): Boolean =
    type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET ||
        type == AudioDeviceInfo.TYPE_USB_ACCESSORY

fun AudioManager.usbOutputFor(input: AudioDeviceInfo): AudioDeviceInfo? {
    val outputs = getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.isUsbAudio() }
    return outputs.firstOrNull { it.address.isNotBlank() && it.address == input.address }
        ?: outputs.firstOrNull { it.productName == input.productName }
}

class UsbAudioManager(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val _device = MutableStateFlow<UsbAudioDevice?>(null)
    val device: StateFlow<UsbAudioDevice?> = _device
    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = refresh()
    }
    fun start() { audio.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())); refresh() }
    fun stop() { audio.unregisterAudioDeviceCallback(callback) }
    fun refresh() {
        val input = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.isUsbAudio() }
        _device.value = input?.let { UsbAudioDevice(it.productName.toString(), it.channelCounts.maxOrNull() ?: 0, audio.usbOutputFor(it) != null) }
    }
}
