package dev.watchmemory.recording.infrastructure.samsung

import android.hardware.SensorManager
import dev.watchmemory.recording.infrastructure.android.AndroidWearSignal

internal fun samsungOffBodySignal(sensors: SensorManager) =
    AndroidWearSignal(sensors, "com.samsung.sensor.low_power_offbody_detector", "三星")
