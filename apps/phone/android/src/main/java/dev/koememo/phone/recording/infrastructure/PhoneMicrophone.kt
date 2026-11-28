package dev.koememo.phone.recording.infrastructure

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import dev.koememo.phone.R

/** Input IDs and communication endpoint IDs are separate Android namespaces. */
internal data class PhoneMicrophone(val id: Int, val communication: Boolean, val headset: String? = null) {
    fun label(context: Context) = context.inputLabel(headset)
    companion object {
        internal fun bluetooth(type: Int) = type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET

        fun available(manager: AudioManager): List<PhoneMicrophone> {
            val inputs = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val builtin = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            val headsets = if (Build.VERSION.SDK_INT >= 31)
                manager.availableCommunicationDevices.filter { bluetooth(it.type) }
            else inputs.filter { bluetooth(it.type) }
            return listOfNotNull(builtin?.let { PhoneMicrophone(it.id, false) }) +
                headsets.map { PhoneMicrophone(it.id, Build.VERSION.SDK_INT >= 31, it.productName.toString()) }
        }
    }
}

internal fun Context.inputLabel(headset: String?) = if (headset == null) getString(R.string.record_mic)
    else getString(R.string.record_headset, headset)

@Suppress("DEPRECATION")
internal fun <T> Context.withPhoneInput(manager: AudioManager, choice: PhoneMicrophone, stopping: () -> Boolean,
    record: (AudioDeviceInfo) -> T): T {
    fun inputs() = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
    val endpoint = if (choice.communication && Build.VERSION.SDK_INT >= 31)
        manager.availableCommunicationDevices.firstOrNull { it.id == choice.id && PhoneMicrophone.bluetooth(it.type) }
    else inputs().firstOrNull { it.id == choice.id }
    checkNotNull(endpoint) { getString(R.string.record_missing) }
    if (!PhoneMicrophone.bluetooth(endpoint.type)) {
        check(endpoint.isSource && endpoint.type == AudioDeviceInfo.TYPE_BUILTIN_MIC)
        return record(endpoint)
    }
    check(manager.mode == AudioManager.MODE_NORMAL) { getString(R.string.record_busy) }
    manager.mode = AudioManager.MODE_IN_COMMUNICATION
    try {
        if (Build.VERSION.SDK_INT >= 31) {
            check(manager.setCommunicationDevice(endpoint)) { getString(R.string.record_rejected) }
        } else {
            manager.startBluetoothSco()
            manager.isBluetoothScoOn = true
        }
        val deadline = SystemClock.elapsedRealtime() + 12000
        while (!stopping() && SystemClock.elapsedRealtime() < deadline) {
            val routed = Build.VERSION.SDK_INT < 31 || manager.communicationDevice?.id == endpoint.id
            if (routed) {
                val candidates = inputs().filter { it.type == endpoint.type }
                val input = candidates.firstOrNull { it.id == endpoint.id } ?:
                    candidates.singleOrNull { endpoint.address.isNotEmpty() && it.address == endpoint.address } ?:
                    candidates.singleOrNull()?.takeIf { endpoint.address.isEmpty() || it.address.isEmpty() }
                if (input != null) return record(input)
            }
            SystemClock.sleep(80)
        }
        error(getString(if (stopping()) R.string.record_cancelled else R.string.record_route_timeout))
    } finally {
        if (Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice()
        else { manager.isBluetoothScoOn = false; manager.stopBluetoothSco() }
        manager.mode = AudioManager.MODE_NORMAL
    }
}
