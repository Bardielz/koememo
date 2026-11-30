package dev.koememo.phone.presentation

import android.content.res.Resources
import androidx.annotation.ArrayRes

internal fun Resources.phoneColors(@ArrayRes resource: Int): IntArray {
    val colors = obtainTypedArray(resource)
    try {
        return IntArray(colors.length()) { index -> colors.getColor(index, 0) }
    } finally {
        colors.recycle()
    }
}
