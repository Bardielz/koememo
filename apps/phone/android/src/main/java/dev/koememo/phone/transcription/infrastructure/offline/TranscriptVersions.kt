package dev.koememo.phone.transcription.infrastructure.offline

import android.content.Context
import dev.koememo.phone.sessions.domain.SessionClip
import java.io.File

internal fun versionPreference(path: String, run: String?) = "version:" + transcriptionScope(path, run)

internal fun Context.rememberTranscript(path: String, run: String?, choice: AsrChoice) {
    val prefs = getSharedPreferences("asr-model", Context.MODE_PRIVATE)
    val key = versionPreference(path, run)
    if (prefs.getString(key, null) != choice.key) prefs.edit().putString(key, choice.key).apply()
}

// Keep the global preference readable by releases that predate Youdao.
internal fun Context.defaultAsr(): AsrChoice {
    val prefs = getSharedPreferences("asr-model", Context.MODE_PRIVATE)
    val key = prefs.getString("selected_v2", null) ?: prefs.getString("selected", null)
    val choice = AsrChoice.from(key)
    if (!prefs.contains("selected_v2") && choice.family == AsrFamily.YOUDAO) {
        prefs.edit().remove("selected").putString("selected_v2", choice.key).apply()
    }
    return choice
}

/** Never combine checkpoints or edits from two legacy backend-specific versions. */
internal class TranscriptFiles(private val root: File, val source: String, private val hash: String) {
    fun stream(key: String) = File(root, "transcripts/stream-v1/$source.$hash.$key.json")
    fun legacy(key: String) = File(root, "transcripts/$key-15s-v1-$hash.json")
    fun edits(key: String) = File(root, "transcript-edits/$source.$hash.$key-15s-v1.json")
    fun review(key: String) = File(root, "transcript-review/$source.$hash.$key.json")

    // Prefer source-specific checkpoints over old hash-only files. New writes use the family ID.
    fun version(choice: AsrChoice): String {
        val family = choice.family
        val keys = listOf(family.modelId, choice.key) +
            AsrChoice.choices.filter { it.family == family }.map { it.key }
        val candidates = keys.distinct()
        return candidates.firstOrNull { stream(it).isFile }
            ?: candidates.firstOrNull { legacy(it).isFile }
            ?: family.modelId
    }

    companion object {
        fun forClip(root: File, clip: SessionClip): TranscriptFiles {
            val path = clip.file.canonicalFile.toPath()
            val audio = File(root, "audio").canonicalFile.toPath()
            require(path.startsWith(audio)) { "找不到原音来源" }
            return TranscriptFiles(root, audio.relativize(path).toString(), clip.hash)
        }
    }
}

// One-time discovery for recordings predating per-recording selection. Index filenames once
// instead of probing every backend on disk for each clip in a long watch archive.
internal fun savedChoice(root: File, clips: List<SessionClip>, preferred: AsrChoice): AsrChoice? {
    if (clips.isEmpty()) return null
    val files = clips.map { TranscriptFiles.forClip(root, it) }
    val streams = files.first().stream("").parentFile?.list()?.toHashSet().orEmpty()
    val legacy = File(root, "transcripts").list()?.toHashSet().orEmpty()
    val choices = (listOf(preferred) + AsrChoice.choices).distinct()
    for (stream in listOf(true, false)) {
        if ((if (stream) streams else legacy).isEmpty()) continue
        for (choice in choices) {
            val keys = listOf(choice.family.modelId, choice.key)
            if (files.any { file -> keys.any { key ->
                    if (stream) file.stream(key).name in streams else file.legacy(key).name in legacy
                } }) return choice
        }
    }
    return null
}
