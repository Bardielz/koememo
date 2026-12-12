package dev.koememo.phone.bootstrap

import android.content.Context
import android.os.Build
import android.os.Process
import dev.koememo.phone.transcription.infrastructure.InferenceBackends
import dev.koememo.phone.transcription.infrastructure.InferenceCapabilities
import dev.koememo.phone.transcription.infrastructure.InferenceProvider
import dev.koememo.phone.transcription.infrastructure.PortableInference
import dev.koememo.phone.transcription.infrastructure.qualcomm.SnapdragonInference

internal object PhoneInference {
    private val providers by lazy {
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else ""
        val vendor = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else Build.HARDWARE
        buildList<InferenceProvider> {
            val arm64 = Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a"
            if (arm64 && (vendor.equals("qcom", true) || vendor.equals("QTI", true) ||
                vendor.contains("qualcomm", true) || soc.startsWith("SM", true))) add(SnapdragonInference(soc))
            if (arm64) add(PortableInference)
        }
    }
    fun backends(context: Context) = InferenceBackends(providers, context.applicationInfo.nativeLibraryDir)
    fun capabilities(context: Context): InferenceCapabilities = backends(context)
}
