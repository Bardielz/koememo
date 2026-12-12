package dev.koememo.phone.transcription.infrastructure.offline

import dev.koememo.phone.sessions.infrastructure.RecordingNames
import android.content.Context
import dev.koememo.phone.sessions.domain.SessionClip
import java.io.File

internal fun versionPreference(path: String, run: String?) = "version:" + transcriptionScope(path, run)

internal fun Context.rememberTranscript(path: String, run: String?, choice: AsrChoice) {
    val prefs = getSharedPreferences("asr-model", Context.MODE_PRIVATE)
    val key = versionPreference(path, run)
    val previous = prefs.getString(key, null)
    if (previous != choice.key) {
        prefs.edit().putString(key, choice.key).apply()
        if (previous != null && AsrChoice.known(previous)?.family != choice.family) {
            val file = File(path)
            RecordingNames(this).invalidate(if (file.isDirectory) file else requireNotNull(file.parentFile), run)
        }
    }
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
    val streams = files.mapNotNull { it.stream("").parentFile }.distinct().associateWith { it.list()?.toHashSet().orEmpty() }
    val edits = files.mapNotNull { it.edits("").parentFile }.distinct().associateWith { it.list()?.toHashSet().orEmpty() }
    val legacy = File(root, "transcripts").list()?.toHashSet().orEmpty()
    val choices = (listOf(preferred) + AsrChoice.choices).distinct()
    for (stream in listOf(true, false)) {
        var best: AsrChoice? = null
        var bestEdited = 0
        var bestCount = 0
        for (choice in choices) {
            var edited = 0
            var count = 0
            val keys = listOf(choice.family.modelId, choice.key).distinct()
            for (file in files) {
                val version = keys.firstOrNull { key ->
                    if (stream) file.stream(key).let { it.name in streams[it.parentFile].orEmpty() }
                    else file.legacy(key).name in legacy
                } ?: continue
                count++
                if (file.edits(version).let { it.name in edits[it.parentFile].orEmpty() }) edited++
            }
            if (edited > bestEdited || (edited == bestEdited && count > bestCount)) {
                best = choice
                bestCount = count
                bestEdited = edited
            }
        }
        if (best != null) return best
    }
    return null
}
