package dev.koememo.phone.transcription.infrastructure.offline

import io.github.bardielz.fieldsignalkit.runtime.verifyWeights
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.koememo.phone.R
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest

internal object AsrModel {
    const val ID = "sensevoice-20240717-int8"
    val files = mapOf(
        "model.int8.onnx" to "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
        "tokens.txt" to "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"
    )
    fun directory(context: Context) = File(context.filesDir, ID)
}

// Existing sideloaded models have no receipt. Never hash multi-GB files on the UI thread.
private const val RECEIPT = ".verified-sizes"
private fun sizes(dir: File, names: Set<String>) =
    names.sorted().joinToString("\n") { "$it=${File(dir, it).length()}" }

internal fun modelReady(dir: File, names: Set<String>): Boolean {
    if (!dir.exists()) synchronized(publication) {
        val backup = File(dir.parentFile, dir.name + ".previous")
        if (!dir.exists() && backup.isDirectory) backup.renameTo(dir)
    }
    if (!names.all { File(dir, it).let { f -> f.isFile && f.length() > 0 } }) return false
    val receipt = File(dir, RECEIPT)
    return !receipt.exists() || runCatching { receipt.readText() == sizes(dir, names) }.getOrDefault(false)
}

// Only publish a complete, SHA-verified stage. Restore the prior directory if publication fails.
private val publication = Any()
internal fun publishModel(stage: File, destination: File, names: Set<String>) = synchronized(publication) {
    check(modelReady(stage, names))
    File(stage, RECEIPT).writeText(sizes(stage, names))
    val backup = File(destination.parentFile, destination.name + ".previous")
    if (backup.exists() && !destination.exists()) check(backup.renameTo(destination))
    if (destination.exists()) {
        check(!backup.exists() || backup.deleteRecursively())
        check(destination.renameTo(backup))
    }
    if (!stage.renameTo(destination)) {
        if (backup.exists()) check(backup.renameTo(destination))
        error("Cannot publish model")
    }
    backup.deleteRecursively()
}

@Synchronized internal fun importModel(context: Context, tree: Uri, id: String, files: Map<String, String>) {
    val destination = File(context.filesDir, id)
    val stage = File(context.filesDir, "$id.import")
    stage.deleteRecursively()
    check(stage.mkdir())
    try {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { rows ->
            while (rows.moveToNext()) {
                val name = rows.getString(1)
                val hash = files[name] ?: continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0))
                val digest = MessageDigest.getInstance("SHA-256")
                val source = requireNotNull(context.contentResolver.openInputStream(uri))
                DigestInputStream(source, digest).use { input -> File(stage, name).outputStream().use { input.copyTo(it) } }
                check(digest.digest().hex() == hash) { context.getString(R.string.model_bad_hash, name) }
            }
        }
        check(files.keys.all { File(stage, it).isFile }) { context.getString(R.string.model_missing, files.keys.joinToString(", ")) }
        publishModel(stage, destination, files.keys)
        TranscriptionQueue.published(context, model = id)
    } finally { stage.deleteRecursively() }
}
internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }


// Process-local cache for immutable private weights. Replacing an import changes inode even
// when the file sizes are identical. A cold process always verifies the bytes before use.
private val loadLocks = Array(16) { Any() }
private val verified = java.util.concurrent.ConcurrentHashMap<String, List<Any>>()
internal fun verifyForLoad(dir: File, weights: Map<String, String>, cancelled: () -> Boolean = { false }) {
    val key = dir.canonicalPath
    fun stamp() = weights.flatMap { (name, hash) ->
        val stat = android.system.Os.stat(File(dir, name).path)
        listOf(name, hash, stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime, stat.st_ctime)
    }
    synchronized(loadLocks[key.hashCode() and 15]) {
        if (cancelled()) throw java.util.concurrent.CancellationException()
        val before = stamp()
        if (verified[key] != before) {
            verifyWeights(dir, weights, cancelled)
            check(before == stamp()) { "Model changed during verification" }
            verified[key] = before
        }
    }
}
