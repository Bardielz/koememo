package dev.koememo.phone.transcription.infrastructure

import dev.koememo.phone.transcription.infrastructure.offline.publishModel

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import dev.koememo.phone.transcription.infrastructure.offline.hex
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

class LiveModelDownload(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    companion object {
        const val WORK = "download-live-model-" + LiveModel.ID
        const val PERCENT = "percent"
        private const val SIZE = 133898007L
        private const val ARCHIVE_SHA = "8a6fca056e1a342546edd78be4d50274e2c01898e7b8ae8fc336f6410319c399"
        private const val ASSET = "https://api.github.com/repos/k2-fsa/sherpa-onnx/releases/assets/460927283"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequest.Builder(LiveModelDownload::class.java)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request)
        }
    }

    override fun doWork(): Result {
        val ctx = applicationContext
        val archive = File(ctx.cacheDir, WORK + ".tar.bz2")
        val stage = File(ctx.filesDir, WORK + ".partial")
        return try {
            if (!LiveModel.installed(ctx)) {
                try {
                    download(ASSET, archive)
                } catch (network: IOException) {
                    if (isStopped) throw network
                    download(LiveModel.DOWNLOAD, archive)
                }
                progress(100)
                stage.deleteRecursively()
                check(stage.mkdir())
                unpack(archive, stage)
                check(!isStopped)
                publishModel(stage, File(ctx.filesDir, LiveModel.ID), LiveModel.weights.keys)
            }
            check(ctx.getSharedPreferences(PhoneCaptureService.STATE, Context.MODE_PRIVATE)
                .edit().putBoolean(LiveModel.ENABLED, true).commit())
            Result.success()
        } catch (e: Exception) {
            android.util.Log.w("KoeMemoLiveASR", "Model setup failed", e)
            Result.failure()
        } finally {
            archive.delete()
            stage.deleteRecursively()
        }
    }

    private fun progress(percent: Int) {
        setProgressAsync(Data.Builder().putInt(PERCENT, percent).build()).get()
    }

    private fun download(url: String, archive: File) {
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.setRequestProperty("Accept", "application/octet-stream")
        try {
            if (connection.responseCode != 200) throw IOException("HTTP " + connection.responseCode)
            val hash = MessageDigest.getInstance("SHA-256")
            var count = 0L
            var reported = -1
            val buffer = ByteArray(64 * 1024)
            DigestInputStream(connection.inputStream.buffered(), hash).use { input ->
                archive.outputStream().buffered().use { out ->
                    while (true) {
                        if (isStopped) throw IOException("Download stopped")
                        val size = input.read(buffer)
                        if (size < 0) break
                        count += size
                        if (count > SIZE) throw IOException("Unexpected archive length")
                        out.write(buffer, 0, size)
                        val percent = (count * 100 / SIZE).toInt().coerceAtMost(99)
                        if (percent != reported) { progress(percent); reported = percent }
                    }
                }
            }
            if (count != SIZE || hash.digest().hex() != ARCHIVE_SHA) throw IOException("Invalid model archive")
        } finally {
            connection.disconnect()
        }
    }

    private fun unpack(archive: File, stage: File) {
        val remaining = LiveModel.weights.toMutableMap()
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
            while (remaining.isNotEmpty()) {
                check(!isStopped)
                val entry = tar.nextEntry ?: break
                if (!entry.isFile) continue
                val name = entry.name.substringAfterLast('/')
                val expected = remaining.remove(name) ?: continue
                val hash = MessageDigest.getInstance("SHA-256")
                File(stage, name).outputStream().buffered().use { output ->
                    DigestInputStream(tar, hash).copyTo(output, 64 * 1024)
                }
                check(hash.digest().hex() == expected)
            }
        }
        check(remaining.isEmpty())
    }
}
