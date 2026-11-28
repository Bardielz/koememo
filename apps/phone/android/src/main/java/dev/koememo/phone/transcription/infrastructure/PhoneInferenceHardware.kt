package dev.koememo.phone.transcription.infrastructure

import android.os.Build
import android.os.Process

internal object PhoneInferenceHardware {
    val isTestedSnapdragon: Boolean
        get() = Build.VERSION.SDK_INT >= 31 && Process.is64Bit() &&
            Build.SOC_MODEL.equals("SM8650", ignoreCase = true) &&
            Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a"
}
