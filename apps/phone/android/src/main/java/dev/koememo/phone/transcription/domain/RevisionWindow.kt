package dev.koememo.phone.transcription.domain

import io.github.bardielz.fieldsignalkit.runtime.revisionKey

/** Mirrors the exact neighboring text consumed by reviewPrompts and automatic correction. */
internal fun reviewWindow(original: String, before: List<String>, after: List<String>, contextual: Boolean): String {
    if (!contextual) return revisionKey(original)
    // Before the target the manual prompt uses the suffix, automatic review the prefix.
    val left = before.takeLast(3).map { revisionKey(it.take(80), it.takeLast(80)) }
    val right = after.take(3).map { it.take(80) }
    return revisionKey(original, revisionKey(*left.toTypedArray()), revisionKey(*right.toTypedArray()))
}
