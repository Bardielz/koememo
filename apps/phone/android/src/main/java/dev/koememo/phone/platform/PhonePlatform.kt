package dev.koememo.phone.platform

import android.os.Build

/** A layout hint only. Brand does not confer any OEM service permissions. */
internal data class PhonePlatform(val brand: String, val sdk: Int) {
    val colorFamily = listOf("OnePlus", "OPPO", "realme").any { it.equals(brand.trim(), true) }
    val titleCaptions = colorFamily && sdk >= 36

    companion object {
        val current by lazy { PhonePlatform(Build.BRAND, Build.VERSION.SDK_INT) }
    }
}
