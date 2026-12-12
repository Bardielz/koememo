package dev.koememo.phone

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import io.github.bardielz.fieldsignalkit.android.inference.InsufficientModelMemory
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.AsrFamily
import dev.koememo.phone.transcription.infrastructure.offline.openRecognizer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Opt-in foreground device acceptance with a public 16 kHz PCM fixture and its reference text. */
@RunWith(Parameterized::class)
class ProcessorTranscriptionTest(private val engineKey: String) {
    private var activity: Activity? = null
    private var session: File? = null

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun cases() = AsrChoice.choices.filter { it.family != AsrFamily.SENSE }.map { it.key }
    }

    @Before fun openTestSession() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Provide a public reference transcript and 16 kHz fixture", !args.getString("reference").isNullOrBlank())
        val filter = args.getString("engine")
        assumeTrue(filter == null || filter == engineKey)
        val model = args.getString("model")
        assumeTrue(model == null || model == AsrChoice.from(engineKey).family.modelId)
        if (args.getString("foreground") != "true") return

        // AndroidJUnitRunner finishes activities after each case, including parameterized cases.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val root = File(context.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "asr-acceptance-").toFile()
        session = dir
        val screen = instrumentation.startActivitySync(Intent(context, LibraryActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            .putExtra("segments", dir.path).putExtra("files", true))
        activity = screen
        instrumentation.runOnMainSync { screen.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (!screen.hasWindowFocus() && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(50)
        }
        check(screen.hasWindowFocus()) { "Unlock the phone and foreground the verification app before benchmarking" }
    }

    @After fun closeTestSession() {
        activity?.let { screen -> InstrumentationRegistry.getInstrumentation().runOnMainSync { screen.finishAndRemoveTask() } }
        session?.delete()
    }

    @Test fun transcribesOnRequestedProcessor() {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val choice = AsrChoice.from(engineKey)
        if (args.getString("expectInsufficientMemory") == "true") {
            assertThrows(InsufficientModelMemory::class.java) { openRecognizer(context, choice).close() }
            return
        }
        val fixture = File(context.cacheDir, "asr-smoke.pcm")
        require(fixture.length() in 2..480000 && fixture.length() % 2 == 0L)
        val input = ByteBuffer.wrap(fixture.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = FloatArray(input.remaining()) { input.get() / 32768f }
        val from = SystemClock.elapsedRealtime()
        openRecognizer(context, choice).use { recognizer ->
            val loaded = SystemClock.elapsedRealtime()
            val result = recognizer.transcribe(samples, 16000)
            val elapsed = SystemClock.elapsedRealtime() - loaded
            check(activity?.hasWindowFocus() != false) { "Foreground was lost during inference; discard this measurement" }
            Log.i("KoeMemoASR", "engine=$engineKey loadMs=${loaded - from} inferMs=$elapsed samples=${samples.size}")
            fun normalize(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
            assertEquals(normalize(requireNotNull(args.getString("reference"))), normalize(result))
        }
    }
}
