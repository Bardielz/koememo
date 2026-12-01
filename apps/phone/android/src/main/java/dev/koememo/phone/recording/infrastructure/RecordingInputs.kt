package dev.koememo.phone.recording.infrastructure

import android.content.Context
import android.media.AudioManager
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import dev.watchmemory.transfer.LiveAudio

/** Keep discovery off the record-button path, including on phones without Wear services. */
internal class RecordingInputs(private val context: Context, private val changed: () -> Unit) {
    private val prefs = context.getSharedPreferences("recording_inputs", Context.MODE_PRIVATE)
    private var listener: CapabilityClient.OnCapabilityChangedListener? = null
    var watches = emptyMap<String, String>()
        private set
    private var discovering = true
    var onWatchListChanged: (() -> Unit)? = null
    val waitingForSelectedWatch get() = discovering && prefs.contains("watch")
    fun local() = PhoneMicrophone.available(context.getSystemService(AudioManager::class.java))
    val watch get() = prefs.getString("watch", null)?.takeIf { it in watches }
    fun microphone(inputs: List<PhoneMicrophone>): PhoneMicrophone? {
        if (!prefs.getBoolean("phone", true) && watch != null) return null
        val id = prefs.getInt("microphone", -1)
        val headset = prefs.getString("headset", null)
        return inputs.firstOrNull { it.id == id && it.headset == headset }
            ?: inputs.singleOrNull { headset != null && it.headset == headset }
            ?: inputs.firstOrNull { it.headset == null }
    }
    fun save(mic: PhoneMicrophone?, node: String?) {
        prefs.edit().putBoolean("phone", mic != null).putInt("microphone", mic?.id ?: -1)
            .putString("headset", mic?.headset).putString("watch", node).apply()
    }
    fun start() {
        val client = Wearable.getCapabilityClient(context)
        var generation = 0
        val callback = object : CapabilityClient.OnCapabilityChangedListener {
            override fun onCapabilityChanged(info: com.google.android.gms.wearable.CapabilityInfo) {
                if (listener !== this) return
                generation++
                discovering = false
                watches = info.nodes.associate { it.id to it.displayName }
                changed()
                onWatchListChanged?.invoke()
            }
        }
        listener = callback
        client.addListener(callback, LiveAudio.CAPABILITY)
        client.getCapability(LiveAudio.CAPABILITY, CapabilityClient.FILTER_REACHABLE).addOnCompleteListener {
            if (listener === callback) {
                discovering = false
                if (generation == 0 && it.isSuccessful) callback.onCapabilityChanged(it.result)
                else changed()
            }
        }
    }
    fun stop() {
        listener?.let { Wearable.getCapabilityClient(context).removeListener(it, LiveAudio.CAPABILITY) }
        listener = null
        discovering = true
        watches = emptyMap()
    }
}
