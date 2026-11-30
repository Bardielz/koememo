package dev.koememo.phone.playback.presentation

import android.content.res.ColorStateList
import android.media.MediaPlayer
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import com.google.android.material.button.MaterialButton
import dev.koememo.phone.R
import dev.koememo.phone.playback.domain.AudioPosition
import dev.koememo.phone.playback.domain.AudioTrack
import dev.koememo.phone.playback.domain.SessionPlayback
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.sessions.presentation.description
import dev.koememo.sync.ContextWindow
import dev.koememo.sync.PlaybackSpan
import dev.koememo.sync.sessionTimeline
import dev.koememo.sync.sha256
import java.io.File

/** One set of transport controls for a recording or a verified excerpt. */
internal class RecordingPlayer(activity: ComponentActivity, showSeekBar: Boolean = true) : LinearLayout(activity) {
    private val lifecycle = activity.lifecycle
    private val visibleOwner get() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    private val title = TextView(context)
    private val time = TextView(context)
    private val endTime = TextView(context)
    private val contextLabel = TextView(context)
    private val seek = SeekBar(context).apply { contentDescription = context.getString(R.string.playback_position) }
    private val toggle = MaterialButton(context, null, com.google.android.material.R.attr.materialIconButtonFilledStyle)
    private val backward = skipButton(R.string.skip_back_15_short, R.string.skip_back_15, -15000)
    private val forward = skipButton(R.string.skip_forward_15_short, R.string.skip_forward_15, 15000)
    private var queue = SessionPlayback(emptyList())
    private var index = 0
    private var offset = 0
    private var player: MediaPlayer? = null
    private var prepared = false
    private var ended = false
    private var dragging = false
    private var seeking = false
    private var localDuration = 0
    private var contextSpan: PlaybackSpan? = null
    private var shownWindow: ContextWindow? = null
    private var session = false
    private val total get() = queue.totalMs ?: localDuration.toLong()
    var onPosition: ((File?, Int) -> Long?)? = null
    private var updateDelay = 500L
    val currentFile get() = queue.tracks.getOrNull(index)?.file
    val currentOffset get() = if (prepared && !seeking) player?.currentPosition ?: offset else offset
    private val update = object : Runnable {
        override fun run() {
            val current = player ?: return
            if (!prepared) return
            if (!dragging && !seeking) render(current.currentPosition)
            if (current.isPlaying && isShown) postDelayed(this, updateDelay)
        }
    }

    init {
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) pauseWhenHidden()
        })
        orientation = VERTICAL
        setPaddingRelative(dp(8), dp(4), dp(8), dp(4))
        contextLabel.setTextAppearance(MaterialR.style.TextAppearance_Material3_BodySmall)
        contextLabel.setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        title.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        for (label in listOf(time, endTime)) {
            label.setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelMedium)
            label.setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
            label.fontFeatureSettings = "tnum"
        }
        endTime.gravity = Gravity.END
        visibility = View.GONE
        addView(title)
        addView(contextLabel)
        val stackTimes = resources.configuration.screenWidthDp / resources.configuration.fontScale < 320
        val accent = ColorStateList.valueOf(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
        seek.progressTintList = accent
        seek.thumbTintList = accent
        seek.progressBackgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant))
        if (showSeekBar && stackTimes) addView(seek, LayoutParams(-1, dp(48)))
        seek.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.stateDescription = listOf(time.text, endTime.text).filter { it.isNotEmpty() }.joinToString(" / ")
            }
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(time)
            if (showSeekBar && !stackTimes) addView(seek, LayoutParams(0, dp(48), 1f))
            else addView(View(context), LayoutParams(0, 1, 1f))
            addView(endTime)
        })
        toggle.apply {
            insetTop = 0
            insetBottom = 0
            setPadding(0, 0, 0, 0)
            iconSize = dp(24)
            iconPadding = 0
            cornerRadius = dp(28)
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(backward)
            addView(toggle, LayoutParams(dp(56), dp(56)).apply { setMargins(dp(8), dp(2), dp(8), dp(2)) })
            addView(forward)
        })
        toggle.setOnClickListener {
            val current = player
            when {
                ended -> open(0, 0, true)
                current == null -> open(index, offset, true)
                prepared -> {
                    if (current.isPlaying) current.pause() else current.start()
                    refreshControls(current)
                }
            }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                move(fromProgress(bar.progress))
            }
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                val ms = fromProgress(value)
                renderTimes(ms)
                if (!dragging) move(ms)
            }
        })
    }

    private fun skipButton(shortLabel: Int, description: Int, deltaMs: Int) =
        MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            minWidth = dp(48)
            minHeight = dp(48)
            isAllCaps = false
            setPaddingRelative(dp(12), 0, dp(12), 0)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(24)
            setText(shortLabel)
            contentDescription = context.getString(description)
            setOnClickListener {
                val at = if (ended) offset else currentOffset
                val elapsed = if (queue.totalMs != null) queue.elapsed(index, at) else at.toLong()
                move((elapsed + deltaMs).coerceIn(0, total))
            }
        }

    fun bind(playlist: SessionPlayback, resumeFile: File? = null, resumeMs: Int = 0) {
        release()
        queue = playlist
        if (queue.tracks.isEmpty()) { visibility = View.GONE; return }
        session = true
        index = queue.tracks.indexOfFirst { it.file == resumeFile }.coerceAtLeast(0)
        offset = if (currentFile == resumeFile) resumeMs.coerceAtLeast(0) else 0
        title.visibility = View.GONE
        localDuration = queue.tracks[index].durationMs?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
        transportLabel(if (offset > 0 || index > 0) R.string.resume_playback else R.string.play_audio)
        toggle.isEnabled = true
        visibility = View.VISIBLE
        configureSeek()
        render(offset)
    }

    fun play(file: File, startMs: Int = 0, verifiedSpan: PlaybackSpan? = null, label: String = file.name) {
        if (!visibleOwner) return
        release()
        session = false
        queue = SessionPlayback(listOf(AudioTrack(file, null, verifiedSpan)))
        title.text = label
        title.visibility = View.VISIBLE
        visibility = View.VISIBLE
        open(0, startMs, true)
    }

    fun playFrom(file: File, startMs: Int): Boolean {
        val target = queue.tracks.indexOfFirst { it.file == file }
        if (!visibleOwner || !session || target < 0) return false
        open(target, startMs, true)
        return true
    }

    private fun open(target: Int, startMs: Int, autoplay: Boolean) {
        if (!visibleOwner) return
        val track = queue.tracks[target]
        closeDecoder()
        ended = false
        index = target
        offset = startMs
        toggle.isEnabled = false
        seek.isEnabled = false
        backward.isEnabled = false
        forward.isEnabled = false
        time.text = context.getString(R.string.loading)
        endTime.text = ""
        val current = MediaPlayer()
        player = current
        track.span?.let { setContext(it, offset) }
        if (!session && track.span == null) Thread {
            val span = runCatching {
                sessionTimeline(track.file).firstNotNullOfOrNull { run ->
                    run.spans.find { it.file == track.file.name && it.windows.isNotEmpty() }
                }?.takeIf { track.file.sha256() == it.hash }
            }.getOrNull()
            post { if (player === current && span != null) setContext(span, currentOffset) }
        }.start()
        current.setOnPreparedListener {
            if (player !== it) return@setOnPreparedListener
            prepared = true
            localDuration = it.duration.coerceAtLeast(0)
            configureSeek()
            toggle.isEnabled = true
            if (startMs > 0) seekLocal(startMs)
            if (autoplay) it.start()
            render(offset)
            refreshControls(it)
        }
        current.setOnSeekCompleteListener {
            if (player === it) {
                seeking = false
                if (!dragging) render(it.currentPosition)
            }
        }
        current.setOnCompletionListener {
            if (player === it) {
                if (index < queue.tracks.lastIndex) open(index + 1, 0, true)
                else {
                    ended = true
                    removeCallbacks(update)
                    render(localDuration)
                    transportLabel(R.string.replay)
                }
            }
        }
        current.setOnErrorListener { failed, _, _ -> if (player === failed) showError(); true }
        runCatching { current.setDataSource(track.file.path); current.prepareAsync() }.onFailure { showError() }
    }

    private fun fromProgress(value: Int) = if (total > Int.MAX_VALUE)
        (value.toDouble() * total / seek.max).toLong() else value.toLong()

    private fun configureSeek() {
        seek.max = total.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
        seek.isEnabled = total > 0
        backward.isEnabled = seek.isEnabled
        forward.isEnabled = seek.isEnabled
    }

    private fun move(ms: Long) {
        if (queue.tracks.isEmpty()) return
        val pos = queue.locate(ms) ?: AudioPosition(index, ms.toInt())
        val playing = prepared && player?.isPlaying == true
        ended = false
        if (pos.index != index || !prepared) open(pos.index, pos.offsetMs, playing)
        else { seekLocal(pos.offsetMs); refreshControls(checkNotNull(player)) }
    }

    private fun seekLocal(ms: Int) {
        offset = ms.coerceIn(0, localDuration)
        seeking = true
        player?.seekTo(offset.toLong(), MediaPlayer.SEEK_CLOSEST)
    }

    private fun refreshControls(current: MediaPlayer) {
        transportLabel(if (current.isPlaying) R.string.pause_playback else R.string.resume_playback)
        removeCallbacks(update)
        update.run()
    }
    private fun transportLabel(label: Int) {
        toggle.contentDescription = context.getString(label)
        toggle.setIconResource(if (label == R.string.pause_playback) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun pauseWhenHidden() {
        if (player == null) return
        val position = currentOffset
        val duration = localDuration
        closeDecoder()
        localDuration = duration
        render(position)
        configureSeek()
        transportLabel(if (ended) R.string.replay else R.string.resume_playback)
        toggle.isEnabled = true
    }

    fun pauseForNavigation() {
        val current = player ?: return
        if (!prepared) { val file = currentFile; if (session) bind(queue, file, offset) else release(); return }
        if (current.isPlaying) { current.pause(); refreshControls(current) }
    }

    private fun render(ms: Int) {
        offset = ms
        if (!seeking) updateDelay = onPosition?.invoke(currentFile.takeIf { prepared && !ended }, ms)?.coerceIn(40L, 500L) ?: 500L
        val elapsed = if (queue.totalMs != null) queue.elapsed(index, ms).coerceAtMost(total) else ms.toLong()
        seek.progress = if (total > Int.MAX_VALUE) (elapsed.toDouble() / total * seek.max).toInt() else elapsed.toInt()
        renderTimes(elapsed)
        val span = contextSpan ?: return
        val window = span.contextAt(ms)
        if (shownWindow != window) {
            shownWindow = window
            contextLabel.text = window?.description() ?: context.getString(R.string.no_sensor_sample)
        }
    }
    private fun setContext(span: PlaybackSpan, ms: Int) {
        if (span.windows.isEmpty()) return
        contextSpan = span
        contextLabel.visibility = View.VISIBLE
        shownWindow = span.contextAt(ms)
        contextLabel.text = shownWindow?.description() ?: context.getString(R.string.no_sensor_sample)
    }
    private fun renderTimes(ms: Long) {
        val elapsed = DateUtils.formatElapsedTime(ms / 1000)
        time.text = if (session && queue.totalMs == null) context.getString(R.string.current_clip_time, elapsed) else elapsed
        endTime.text = if (total > 0) DateUtils.formatElapsedTime(total / 1000) else "--:--"
    }

    private fun showError() {
        closeDecoder()
        time.text = context.getString(R.string.playback_error)
        endTime.text = ""
        transportLabel(R.string.retry_playback)
        toggle.isEnabled = true
        configureSeek()
    }
    private fun closeDecoder() {
        onPosition?.invoke(null, 0)
        removeCallbacks(update)
        val old = player
        player = null
        old?.release()
        prepared = false
        seeking = false
        dragging = false
        contextSpan = null
        shownWindow = null
        contextLabel.visibility = View.GONE
        localDuration = 0
    }
    fun release() {
        closeDecoder()
        queue = SessionPlayback(emptyList())
        index = 0; offset = 0; ended = false
        visibility = View.GONE
    }
}
