package dev.koememo.phone.speakers.domain

import kotlin.math.sqrt

internal data class SpeakerTurn(val start: Int, val end: Int, val id: Int)

/** Stable IDs are scoped to a recording. Zero means there was too little clean speech. */
internal class SpeakerProfiles(val voices: MutableList<FloatArray>) {
    fun assign(samples: Map<Int, FloatArray>): Map<Int, Int> {
        val normalized = samples.mapNotNull { (local, vector) ->
            val norm = sqrt(vector.sumOf { it.toDouble() * it }).toFloat()
            if (norm.isFinite() && norm > 0) local to FloatArray(vector.size) { vector[it] / norm } else null
        }.toMap()
        val result = mutableMapOf<Int, Int>()
        val used = mutableSetOf<Int>()
        // Two voices distinguished in one batch must keep distinct identities.
        val candidates = normalized.mapNotNull { (local, v) ->
            val ranked = voices.mapIndexedNotNull { i, ref ->
                if (v.size != ref.size) null else i to v.indices.sumOf { v[it].toDouble() * ref[it] }
            }.sortedByDescending { it.second }
            ranked.firstOrNull()?.takeIf { it.second >= 0.55 && it.second - (ranked.getOrNull(1)?.second ?: -1.0) >= 0.05 }
                ?.let { Triple(local, it.first, it.second) }
        }
        for ((local, ref) in candidates.sortedByDescending { it.third }) {
            if (used.add(ref)) result[local] = ref + 1
        }
        for ((local, v) in normalized) if (local !in result) {
            voices.add(v)
            result[local] = voices.size
        }
        return result
    }
}
