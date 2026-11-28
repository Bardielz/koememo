package dev.koememo.phone

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock

/** Input IDs and communication endpoint IDs are separate Android namespaces. */
internal data class PhoneMicrophone(val id: Int, val communication: Boolean, val label: String) {
    companion object {
        internal fun bluetooth(type: Int) = type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET

        fun available(manager: AudioManager): List<PhoneMicrophone> {
            val inputs = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val builtin = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            val headsets = if (Build.VERSION.SDK_INT >= 31)
                manager.availableCommunicationDevices.filter { bluetooth(it.type) }
            else inputs.filter { bluetooth(it.type) }
            return listOfNotNull(builtin?.let { PhoneMicrophone(it.id, false, "手机麦克风") }) +
                headsets.map { PhoneMicrophone(it.id, Build.VERSION.SDK_INT >= 31, "蓝牙耳机 · ${it.productName}") }
        }
    }
}

@Suppress("DEPRECATION")
internal fun <T> withPhoneInput(manager: AudioManager, choice: PhoneMicrophone, stopping: () -> Boolean,
    record: (AudioDeviceInfo) -> T): T {
    fun inputs() = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
    val endpoint = if (choice.communication && Build.VERSION.SDK_INT >= 31)
        manager.availableCommunicationDevices.firstOrNull { it.id == choice.id && PhoneMicrophone.bluetooth(it.type) }
    else inputs().firstOrNull { it.id == choice.id }
    checkNotNull(endpoint) { "所选麦克风已不可用" }
    if (!PhoneMicrophone.bluetooth(endpoint.type)) {
        check(endpoint.isSource && endpoint.type == AudioDeviceInfo.TYPE_BUILTIN_MIC)
        return record(endpoint)
    }
    check(manager.mode == AudioManager.MODE_NORMAL) { "通话或其他应用正在使用通信音频" }
    manager.mode = AudioManager.MODE_IN_COMMUNICATION
    try {
        if (Build.VERSION.SDK_INT >= 31) {
            check(manager.setCommunicationDevice(endpoint)) { "系统未接受蓝牙耳机" }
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
        error(if (stopping()) "已取消" else "耳机未建立麦克风通道")
    } finally {
        if (Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice()
        else { manager.isBluetoothScoOn = false; manager.stopBluetoothSco() }
        manager.mode = AudioManager.MODE_NORMAL
    }
}
