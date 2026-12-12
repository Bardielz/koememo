package dev.koememo.phone.playback.presentation

import android.animation.ValueAnimator
import androidx.core.animation.doOnEnd
import dev.koememo.phone.presentation.SWITCH_MILLIS
import dev.koememo.phone.presentation.canAnimateSwitch
import dev.koememo.phone.presentation.revealSwitch
import dev.koememo.phone.presentation.switchCurve
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import io.github.bardielz.fieldsignalkit.android.playback.PlaybackEngine
import android.text.format.DateUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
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
    private fun createEndMark() = View(context).apply {
        setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val startMark = createEndMark()
    private val endMark = createEndMark()
    private val seekWindow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(startMark, LayoutParams(dp(1), dp(9)))
        addView(seek, LayoutParams(0, -1, 1f))
        addView(endMark, LayoutParams(dp(1), dp(9)))
    }
    private var showBand = false
    private var artworkWords = BandText(emptyList())
    private var band: LayerDrawable? = null
    private var artworkFade: ValueAnimator? = null
    private val toggle = ImageButton(context)
    private val times = LinearLayout(context)
    private val transport = LinearLayout(context)
    private val leading = LinearLayout(context).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
    private val trailing = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    private val largeText = resources.configuration.screenWidthDp / resources.configuration.fontScale < 360
    private val backward = skipButton(R.drawable.ic_replay_15, R.string.skip_back_15, -15000)
    private val forward = skipButton(R.drawable.ic_forward_15, R.string.skip_forward_15, 15000)
    private val fold = plainButton(R.drawable.ic_expand_captions)
    private var showTimeline = showSeekBar
    private var collapsible = false
    private var folded = false
    val isCollapsed get() = folded
    var onCollapsedChanged: ((Boolean) -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var queue = SessionPlayback(emptyList())
    private var index = 0
    private var offset = 0
    private var player: PlaybackEngine? = null
    private var prepared = false
    private var ended = false
    private var dragging = false
        set(value) {
            field = value
            time.isActivated = value
        }
    private var seeking = false
    private var localDuration = 0
    private var contextSpan: PlaybackSpan? = null
    private var shownWindow: ContextWindow? = null
    private var session = false
    private val total get() = queue.totalMs ?: localDuration.toLong()
    var onPosition: ((File?, Int) -> Long?)? = null
    private var updateDelay = 500L
    val currentFile get() = queue.tracks.getOrNull(index)?.file
    val preparedFile get() = currentFile.takeIf { prepared && !ended }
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
        outlineAmbientShadowColor = context.getColor(R.color.koe_shadow)
        outlineSpotShadowColor = outlineAmbientShadowColor
        contextLabel.setTextAppearance(MaterialR.style.TextAppearance_Material3_BodySmall)
        contextLabel.setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        title.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        for (label in listOf(time, endTime)) {
            label.setTextAppearance(R.style.KoeClock)
            label.setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        }
        endTime.gravity = Gravity.END
        visibility = View.GONE
        addView(title)
        addView(contextLabel)
        val accent = ColorStateList.valueOf(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
        seek.progressTintList = accent
        val active = intArrayOf(android.R.attr.state_activated)
        time.setTextColor(ColorStateList(arrayOf(active, intArrayOf()),
            intArrayOf(accent.defaultColor, time.currentTextColor)))
        // Keep the thumb's bounds fixed as the pressed halo appears, so a drag
        // never changes the mapping between finger position and playback time.
        fun dot(color: Int, size: Int = 28) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize(dp(size), dp(size))
        }
        val halo = androidx.core.graphics.ColorUtils.setAlphaComponent(accent.defaultColor, 48)
        seek.thumbTintList = null
        seek.thumb = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), LayerDrawable(arrayOf(
                dot(halo), InsetDrawable(dot(accent.defaultColor, 14), dp(7)))))
            addState(intArrayOf(), LayerDrawable(arrayOf(
                dot(android.graphics.Color.TRANSPARENT), InsetDrawable(dot(accent.defaultColor, 10), dp(9)))))
        }
        seek.thumbOffset = dp(14)
        seek.splitTrack = false
        seek.progressBackgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOutline))
        if (largeText) addView(seekWindow, LayoutParams(-1, dp(48)))
        seek.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.stateDescription = listOf(time.text, endTime.text).filter { it.isNotEmpty() }.joinToString(" / ")
            }
        }
        times.gravity = Gravity.CENTER_VERTICAL
        if (!largeText) times.addView(seekWindow, LayoutParams(0, dp(48), 1f))
        else times.addView(View(context), LayoutParams(0, 1, 1f))
        addView(times)
        toggle.apply {
            scaleType = ImageView.ScaleType.CENTER
            val fill = ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerHigh), accent.defaultColor)
            )
            background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(MaterialColors.getColor(this, android.R.attr.colorControlHighlight)),
                GradientDrawable().apply { shape = GradientDrawable.OVAL; color = fill }, null), dp(4))
            setPadding(0, 0, 0, 0)
            imageTintList = ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant), MaterialColors.getColor(this, MaterialR.attr.colorOnPrimary))
            )
        }
        addView(transport.apply {
            gravity = Gravity.CENTER
            addView(leading, LayoutParams(0, -2, 1f))
            addView(backward, iconSize())
            addView(toggle, iconSize())
            addView(forward, iconSize())
            addView(trailing, LayoutParams(0, -2, 1f))
        })
        trailing.addView(fold, iconSize())
        fold.setOnClickListener { toggleFold() }
        renderLayout()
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

    fun setSeekBarVisible(visible: Boolean) {
        if (visible == showTimeline) return
        showTimeline = visible
        renderLayout()
    }

    fun setRecordingBand(enabled: Boolean) {
        if (showBand == enabled) return
        showBand = enabled
        renderLayout()
    }

    fun setArtworkWords(words: BandText) {
        if (artworkWords == words) return
        artworkFade?.end()
        val previous = band
        artworkWords = words
        band = null
        if (!showBand || isCollapsed) return
        renderLayout()
        val next = band ?: return
        if (previous == null || !canAnimateSwitch()) return
        // Keep the controls interactive. Blend only the two cached backgrounds.
        val layers = LayerDrawable(arrayOf(previous, next))
        next.alpha = 0
        background = layers
        val fade = ValueAnimator.ofInt(0, 255).apply {
            duration = SWITCH_MILLIS
            interpolator = switchCurve
            addUpdateListener { next.alpha = it.animatedValue as Int }
            doOnEnd {
                next.alpha = 255
                if (background === layers) background = next
                artworkFade = null
            }
        }
        artworkFade = fade
        fade.start()
    }

    fun setCollapsible(enabled: Boolean) {
        if (enabled == collapsible) return
        collapsible = enabled
        if (!enabled && isCollapsed) setCollapsed(false) else renderLayout()
    }

    fun setCollapsed(collapsed: Boolean) {
        if (isCollapsed == collapsed || (collapsed && !collapsible)) return
        folded = collapsed
        renderLayout()
        onCollapsedChanged?.invoke(collapsed)
    }

    private fun toggleFold() {
        setCollapsed(!isCollapsed)
        revealSwitch(offsetY = dp(8) * if (isCollapsed) -1f else 1f)
    }

    override fun onDetachedFromWindow() {
        artworkFade?.end()
        animate().cancel()
        alpha = 1f
        translationY = 0f
        super.onDetachedFromWindow()
    }

    private fun iconSize() = LayoutParams(dp(48), dp(48))

    private fun renderLayout() {
        artworkFade?.end()
        val inlineClocks = isCollapsed || (!showTimeline && !largeText)
        val start = if (inlineClocks) leading else times
        val end = if (inlineClocks) trailing else times
        if (time.parent !== start) {
            (time.parent as? LinearLayout)?.removeView(time)
            (endTime.parent as? LinearLayout)?.removeView(endTime)
            start.addView(time, 0)
            end.addView(endTime, if (inlineClocks) 0 else end.childCount)
        }
        for (view in listOf(backward, forward, endTime)) view.visibility = if (isCollapsed) GONE else VISIBLE
        leading.layoutParams = if (isCollapsed) LayoutParams(-2, -2) else LayoutParams(0, -2, 1f)
        trailing.layoutParams = if (isCollapsed) iconSize() else LayoutParams(0, -2, 1f)
        val buttonSize = if (showBand && !isCollapsed) dp(56) else dp(48)
        if (toggle.layoutParams.width != buttonSize) toggle.layoutParams = LayoutParams(buttonSize, buttonSize)
        fold.visibility = if (collapsible) VISIBLE else GONE
        fold.rotation = if (isCollapsed) 0f else 180f
        fold.contentDescription = context.getString(if (isCollapsed) R.string.expand_player else R.string.collapse_player)
        seekWindow.visibility = if (showTimeline && !isCollapsed) VISIBLE else GONE
        val expandedBand = showBand && !isCollapsed
        startMark.visibility = if (expandedBand) VISIBLE else GONE
        endMark.visibility = startMark.visibility
        val clockGap = if (expandedBand && !largeText) dp(8) else 0
        time.setPaddingRelative(if (isCollapsed) dp(12) else 0, 0, if (isCollapsed) dp(4) else clockGap, 0)
        endTime.setPaddingRelative(clockGap, 0, 0, 0)
        times.visibility = if (inlineClocks || isCollapsed) GONE else VISIBLE
        title.visibility = if (!isCollapsed && !session && title.text.isNotEmpty()) VISIBLE else GONE
        contextLabel.visibility = if (!isCollapsed && !contextSpan?.windows.isNullOrEmpty()) VISIBLE else GONE
        elevation = if (isCollapsed) dp(2).toFloat() else 0f
        background = if (isCollapsed) GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(MaterialColors.getColor(this@RecordingPlayer, MaterialR.attr.colorSurfaceContainerHigh))
        } else if (expandedBand) band ?: recordingBand(artworkWords).also { band = it } else null
        val inset = when { isCollapsed -> 0; expandedBand -> dp(16); else -> dp(8) }
        val rim = if (expandedBand) dp(RECORDING_BAND_INSET_DP + 4) else 0
        setPaddingRelative(inset, rim, inset, rim)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (!collapsible) return super.onInterceptTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { downX = event.x; downY = event.y }
        if (event.actionMasked == MotionEvent.ACTION_MOVE && foldSwipe(event)) return true
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!collapsible) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && foldSwipe(event)) toggleFold()
        return true
    }

    private fun foldSwipe(event: MotionEvent): Boolean {
        val dy = event.y - downY
        return (if (isCollapsed) -dy else dy) > slop * 2 && kotlin.math.abs(dy) > kotlin.math.abs(event.x - downX)
    }

    private fun plainButton(icon: Int) = ImageButton(context).apply {
        val selectable = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, selectable, true)
        setBackgroundResource(selectable.resourceId)
        setPadding(0, 0, 0, 0)
        scaleType = ImageView.ScaleType.CENTER
        setImageResource(icon)
        imageTintList = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(MaterialColors.getColor(this, MaterialR.attr.colorOutline), MaterialColors.getColor(this, MaterialR.attr.colorOnSurface))
        )
    }

    private fun skipButton(icon: Int, description: Int, deltaMs: Int) =
        plainButton(icon).apply {
            contentDescription = context.getString(description)
            setOnClickListener {
                val at = if (ended) offset else currentOffset
                val elapsed = if (queue.totalMs != null) queue.elapsed(index, at) else at.toLong()
                move((elapsed + deltaMs).coerceIn(0, total))
            }
        }

    /** Expand the verified queue around the active decoder without interrupting playback. */
    fun updateQueue(playlist: SessionPlayback): Boolean {
        if (!session || player == null || ended) return false
        val position = playlist.tracks.indexOfFirst { it.file == currentFile }
        if (position < 0) return false
        queue = playlist
        index = position
        if (prepared) {
            configureSeek()
            render(currentOffset)
        }
        return true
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
        title.visibility = if (isCollapsed) GONE else VISIBLE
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
        val current = PlaybackEngine.forFile(context, track.file)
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
        current.onPrepared = prepared@{
            if (player !== current) return@prepared
            prepared = true
            localDuration = current.duration.coerceAtLeast(0)
            configureSeek()
            toggle.isEnabled = true
            if (startMs > 0) seekLocal(startMs)
            if (autoplay) current.start()
            render(offset)
            refreshControls(current)
        }
        current.onSeekComplete = {
            if (player === current) {
                seeking = false
                if (!dragging) render(current.currentPosition)
            }
        }
        current.onCompletion = {
            if (player === current) {
                if (index < queue.tracks.lastIndex) open(index + 1, 0, true)
                else {
                    ended = true
                    removeCallbacks(update)
                    render(localDuration)
                    transportLabel(R.string.replay)
                }
            }
        }
        current.onError = { if (player === current) showError() }
        runCatching { current.prepare(track.file) }.onFailure { showError() }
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
        player?.seekTo(offset)
    }

    private fun refreshControls(current: PlaybackEngine) {
        transportLabel(if (current.isPlaying) R.string.pause_playback else R.string.resume_playback)
        removeCallbacks(update)
        update.run()
    }
    private fun transportLabel(label: Int) {
        toggle.contentDescription = context.getString(label)
        val icon = if (label == R.string.pause_playback) R.drawable.ic_pause else R.drawable.ic_play
        if (toggle.tag == icon) return
        val animateChange = toggle.tag != null && toggle.canAnimateSwitch()
        toggle.tag = icon
        toggle.setImageResource(icon)
        if (animateChange) {
            toggle.animate().cancel()
            toggle.scaleX = 0.92f
            toggle.scaleY = 0.92f
            toggle.animate().scaleX(1f).scaleY(1f).setDuration(140).setInterpolator(switchCurve).start()
        }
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
        if (!seeking) updateDelay = onPosition?.invoke(preparedFile, ms)?.coerceIn(40L, 500L) ?: 500L
        val elapsed = if (queue.totalMs != null) queue.elapsed(index, ms).coerceAtMost(total) else ms.toLong()
        seek.progress = if (total > Int.MAX_VALUE) (elapsed.toDouble() / total * seek.max).toInt() else elapsed.toInt()
        renderTimes(elapsed)
        val span = contextSpan ?: return
        val window = span.contextAt(ms)
        if (shownWindow != window) {
            shownWindow = window
            contextLabel.text = window?.description(context) ?: context.getString(R.string.no_sensor_sample)
        }
    }
    private fun setContext(span: PlaybackSpan, ms: Int) {
        if (span.windows.isEmpty()) return
        contextSpan = span
        contextLabel.visibility = if (isCollapsed) GONE else VISIBLE
        shownWindow = span.contextAt(ms)
        contextLabel.text = shownWindow?.description(context) ?: context.getString(R.string.no_sensor_sample)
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
