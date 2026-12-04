package com.greeatt.minimalandroidplayer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

class PlayerActivity : Activity() {

    private lateinit var playerView: PlayerView
    private lateinit var controlsOverlay: FrameLayout
    private lateinit var btnExit: ImageButton
    private lateinit var btnRewind: ImageButton
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var timecode: TextView

    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { hideControls() }
    private val timelineRunnable = object : Runnable {
        override fun run() {
            updateTimeline()
            uiHandler.postDelayed(this, TIMELINE_UPDATE_MS)
        }
    }

    private var player: ExoPlayer? = null
    private var streamUri: Uri? = null
    private var resumeStore: ResumeStore? = null
    private var isUserSeeking = false
    private var exitHandled = false

    companion object {
        private const val RESULT_ACTION = "com.mxtech.intent.result.VIEW"
        private const val CONTROL_TIMEOUT_MS = 3_500L
        private const val TIMELINE_UPDATE_MS = 500L
        private const val SEEK_INTERVAL_MS = 10_000L
        private const val FINE_SEEK_INTERVAL_MS = 500L
        private const val COMPLETION_THRESHOLD_MS = 5_000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }

        streamUri = uri
        resumeStore = ResumeStore(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.playerView)
        controlsOverlay = findViewById(R.id.controlsOverlay)
        btnExit = findViewById(R.id.btnExit)
        btnRewind = findViewById(R.id.btnRewind)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnForward = findViewById(R.id.btnForward)
        seekBar = findViewById(R.id.seekBar)
        timecode = findViewById(R.id.timecode)

        configureImmersiveMode()
        configureControls()
        initializePlayer(uri, intent)
        uiHandler.post(timelineRunnable)
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        val uri = newIntent.data
        if (uri == null) {
            finish()
            return
        }

        streamUri?.let { oldUri ->
            player?.let { oldPlayer ->
                resumeStore?.save(oldUri, oldPlayer.currentPosition.coerceAtLeast(0L))
            }
        }
        uiHandler.removeCallbacks(hideControlsRunnable)
        playerView.player = null
        player?.release()
        player = null
        exitHandled = false
        isUserSeeking = false
        streamUri = uri
        controlsOverlay.visibility = View.GONE
        initializePlayer(uri, newIntent)
    }

    private fun configureImmersiveMode() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun configureControls() {
        controlsOverlay.visibility = View.GONE
        findViewById<View>(R.id.playerRoot).requestFocus()
        playerView.setOnClickListener { toggleControls() }
        controlsOverlay.setOnClickListener { toggleControls() }

        btnExit.setOnClickListener { finishWithResult("user") }
        btnRewind.setOnClickListener {
            seekBy(-SEEK_INTERVAL_MS)
            scheduleControlsHide()
        }
        btnForward.setOnClickListener {
            seekBy(SEEK_INTERVAL_MS)
            scheduleControlsHide()
        }
        btnPlayPause.setOnClickListener {
            togglePlayback()
            scheduleControlsHide()
        }

        listOf(btnExit, btnRewind, btnPlayPause, btnForward).forEach { button ->
            button.setOnFocusChangeListener { view, hasFocus ->
                view.scaleX = if (hasFocus) 1.06f else 1f
                view.scaleY = if (hasFocus) 1.06f else 1f
            }
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) updateTimecode(progressToPosition(progress))
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                isUserSeeking = true
                scheduleControlsHide()
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                isUserSeeking = false
                player?.seekTo(progressToPosition(bar.progress))
                updateTimeline()
                scheduleControlsHide()
            }
        })

        seekBar.setOnTouchListener { _, event ->
            if (controlsOverlay.visibility == View.VISIBLE &&
                (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE)
            ) scheduleControlsHide()
            false
        }

        updatePlayPauseIcon()
        updateTimeline()
    }

    private fun initializePlayer(uri: Uri, sourceIntent: Intent) {
        val headers = extractHttpHeaders(sourceIntent)
        val userAgent = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value ?: Util.getUserAgent(this, "MinimalAndroidPlayer")

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val mediaPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
        player = mediaPlayer
        playerView.player = mediaPlayer
        mediaPlayer.setAudioAttributes(audioAttributes, true)
        mediaPlayer.setHandleAudioBecomingNoisy(true)
        mediaPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlayPauseIcon()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                updatePlayPauseIcon()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                updatePlayPauseIcon()
                updateTimeline()
                if (playbackState == Player.STATE_ENDED) finishWithResult("playback_completion")
            }
        })

        val itemBuilder = MediaItem.Builder().setUri(uri)
        sourceIntent.type
            ?.takeIf { it.startsWith("video/", true) || it.startsWith("audio/", true) }
            ?.let { itemBuilder.setMimeType(it) }
        mediaPlayer.setMediaItem(itemBuilder.build())

        val externalPosition = readIntentPosition(sourceIntent)?.takeIf { it > 0L }
        val startPosition = externalPosition ?: resumeStore?.read(uri)
        if (startPosition != null && startPosition > 0L) mediaPlayer.seekTo(startPosition)
        mediaPlayer.prepare()
        mediaPlayer.playWhenReady = true
        updateTimeline()
    }

    private fun extractHttpHeaders(sourceIntent: Intent): Map<String, String> {
        val result = linkedMapOf<String, String>()
        fun putHeader(name: String, value: String) {
            val cleanName = name.trim()
            val cleanValue = value.trim()
            if (cleanName.isEmpty() || cleanValue.isEmpty()) return
            result.keys.firstOrNull { it.equals(cleanName, true) }?.let(result::remove)
            result[cleanName] = cleanValue
        }
        fun parseHeaderLine(line: String) {
            val separator = line.indexOf(':')
            if (separator > 0) putHeader(line.substring(0, separator), line.substring(separator + 1))
        }
        fun parseHeaderCollection(values: List<String>) {
            var index = 0
            while (index < values.size) {
                val current = values[index]
                if (current.contains(':')) {
                    parseHeaderLine(current)
                    index++
                } else if (index + 1 < values.size) {
                    putHeader(current, values[index + 1])
                    index += 2
                } else index++
            }
        }

        val extras = sourceIntent.extras ?: return result
        for (key in extras.keySet()) {
            val value = runCatching { extras.get(key) }.getOrNull() ?: continue
            if (key.equals("headers", true)) {
                when (value) {
                    is Array<*> -> parseHeaderCollection(value.filterIsInstance<String>())
                    is Iterable<*> -> parseHeaderCollection(value.filterIsInstance<String>())
                    is Map<*, *> -> value.forEach { (name, headerValue) ->
                        if (name is String && headerValue != null) putHeader(name, headerValue.toString())
                    }
                    is String -> value.lineSequence().filter { it.isNotBlank() }.forEach(::parseHeaderLine)
                }
            }
        }
        // Direct extras override entries in the headers collection.
        for (wanted in listOf("User-Agent", "Referer", "Cookie")) {
            for (key in extras.keySet()) {
                if (key.equals(wanted, true)) {
                    val value = runCatching { extras.get(key)?.toString() }.getOrNull()
                    if (!value.isNullOrBlank()) putHeader(wanted, value)
                }
            }
        }
        return result
    }

    private fun readIntentPosition(sourceIntent: Intent): Long? {
        val extras = sourceIntent.extras ?: return null
        for (key in listOf("position", "extra_position")) {
            val value = runCatching { extras.get(key) }.getOrNull() ?: continue
            val position = when (value) {
                is Number -> value.toLong()
                is String -> value.toLongOrNull()
                else -> null
            }
            if (position != null && position > 0L) return position
        }
        return null
    }

    private fun togglePlayback() {
        val current = player ?: return
        if (current.playWhenReady) current.pause() else current.play()
        updatePlayPauseIcon()
    }

    private fun updatePlayPauseIcon() {
        if (!::btnPlayPause.isInitialized) return
        btnPlayPause.setImageResource(
            if (player?.playWhenReady == true) R.drawable.ic_pause_white
            else R.drawable.ic_play_white
        )
    }

    private fun seekBy(deltaMs: Long) {
        val current = player ?: return
        val duration = current.duration
        var target = (current.currentPosition.coerceAtLeast(0L) + deltaMs).coerceAtLeast(0L)
        if (duration != C.TIME_UNSET && duration >= 0L) target = target.coerceAtMost(duration)
        current.seekTo(target)
        updateTimeline()
    }

    private fun updateTimeline() {
        if (!::seekBar.isInitialized || isUserSeeking) return
        val duration = currentDuration()
        val position = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val max = duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        seekBar.max = if (duration > 0L) max.coerceAtLeast(1) else 0
        seekBar.isEnabled = duration > 0L
        seekBar.progress = positionToProgress(position, duration, seekBar.max)
        updateTimecode(position, duration)
    }

    private fun positionToProgress(position: Long, duration: Long, maxProgress: Int): Int {
        if (duration <= 0L || maxProgress <= 0) return 0
        return ((position.coerceIn(0L, duration).toDouble() / duration.toDouble()) *
            maxProgress.toDouble()).roundToInt().coerceIn(0, maxProgress)
    }

    private fun progressToPosition(progress: Int): Long {
        val duration = currentDuration()
        if (duration <= 0L || seekBar.max <= 0) return 0L
        return ((progress.coerceIn(0, seekBar.max).toDouble() / seekBar.max.toDouble()) *
            duration.toDouble()).roundToInt().toLong().coerceIn(0L, duration)
    }

    private fun currentDuration(): Long =
        player?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L

    private fun updateTimecode(positionMs: Long, durationMs: Long = currentDuration()) {
        val hours = durationMs >= 3_600_000L
        timecode.text = formatTime(positionMs, hours) + " / " + formatTime(durationMs, hours)
    }

    private fun formatTime(timeMs: Long, showHours: Boolean): String {
        val totalSeconds = timeMs.coerceAtLeast(0L) / 1_000L
        val seconds = totalSeconds % 60L
        val minutes = (totalSeconds / 60L) % 60L
        return if (showHours) {
            String.format(Locale.US, "%d:%02d:%02d", totalSeconds / 3_600L, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", totalSeconds / 60L, seconds)
        }
    }

    private fun toggleControls() {
        if (controlsOverlay.visibility == View.VISIBLE) hideControls() else showControls()
    }

    private fun showControls() {
        controlsOverlay.visibility = View.VISIBLE
        btnPlayPause.requestFocus()
        scheduleControlsHide()
    }

    private fun scheduleControlsHide() {
        uiHandler.removeCallbacks(hideControlsRunnable)
        if (::controlsOverlay.isInitialized && controlsOverlay.visibility == View.VISIBLE) {
            uiHandler.postDelayed(hideControlsRunnable, CONTROL_TIMEOUT_MS)
        }
    }

    private fun hideControls() {
        uiHandler.removeCallbacks(hideControlsRunnable)
        if (!::controlsOverlay.isInitialized || controlsOverlay.visibility != View.VISIBLE) return
        if (isUserSeeking) {
            scheduleControlsHide()
            return
        }
        controlsOverlay.visibility = View.GONE
        findViewById<View>(R.id.playerRoot).requestFocus()
    }

    private fun handleBackAction() {
        if (controlsOverlay.visibility == View.VISIBLE) hideControls() else finishWithResult("user")
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::controlsOverlay.isInitialized && controlsOverlay.visibility == View.VISIBLE &&
            (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE)
        ) scheduleControlsHide()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::controlsOverlay.isInitialized && controlsOverlay.visibility == View.VISIBLE &&
            event.action == KeyEvent.ACTION_DOWN
        ) {
            scheduleControlsHide()
            if (currentFocus === seekBar &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                    event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
            ) {
                val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    -FINE_SEEK_INTERVAL_MS
                } else FINE_SEEK_INTERVAL_MS
                val next = (progressToPosition(seekBar.progress) + delta)
                    .coerceIn(0L, currentDuration())
                seekBar.progress = positionToProgress(next, currentDuration(), seekBar.max)
                player?.seekTo(next)
                updateTimecode(next)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (controlsOverlay.visibility != View.VISIBLE) {
                    showControls()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (controlsOverlay.visibility != View.VISIBLE) {
                    seekBy(-SEEK_INTERVAL_MS)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (controlsOverlay.visibility != View.VISIBLE) {
                    seekBy(SEEK_INTERVAL_MS)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (controlsOverlay.visibility == View.VISIBLE &&
                    (currentFocus === btnRewind || currentFocus === btnPlayPause ||
                        currentFocus === btnForward)
                ) {
                    seekBar.requestFocus()
                    scheduleControlsHide()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (controlsOverlay.visibility == View.VISIBLE && currentFocus === seekBar) {
                    btnPlayPause.requestFocus()
                    scheduleControlsHide()
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayback()
                scheduleControlsHide()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                player?.play()
                updatePlayPauseIcon()
                scheduleControlsHide()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.pause()
                updatePlayPauseIcon()
                scheduleControlsHide()
                return true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                handleBackAction()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        handleBackAction()
    }

    override fun onPause() {
        if (!exitHandled && streamUri != null) persistAndSetResult("user")
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::controlsOverlay.isInitialized) configureImmersiveMode()
    }

    private fun finishWithResult(endBy: String) {
        if (exitHandled) return
        exitHandled = true
        persistAndSetResult(endBy)
        finish()
    }

    private fun persistAndSetResult(endBy: String) {
        val uri = streamUri ?: return
        val current = player
        val position = current?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val rawDuration = current?.duration ?: C.TIME_UNSET
        val duration = if (rawDuration >= 0L && rawDuration != C.TIME_UNSET) rawDuration else 0L
        val remaining = if (duration > 0L) duration - position else Long.MAX_VALUE

        if (endBy == "playback_completion" || remaining <= COMPLETION_THRESHOLD_MS) {
            resumeStore?.remove(uri)
        } else {
            resumeStore?.save(uri, position)
        }

        val result = Intent(RESULT_ACTION)
            .putExtra("position", position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .putExtra("duration", duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .putExtra("end_by", endBy)
        setResult(Activity.RESULT_OK, result)
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        if (::playerView.isInitialized) playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    private class ResumeStore(context: Context) {
        private val preferences = context.getSharedPreferences(
            "minimal_android_player_resume",
            Context.MODE_PRIVATE
        )

        private fun canonicalUri(uri: Uri): String = runCatching {
            val transient = setOf(
                "token", "auth", "auth_token", "access_token", "authorization",
                "signature", "sig", "expires", "expiry", "exp", "jwt", "session",
                "sessionid", "hdnea", "hdnts", "policy", "key-pair-id"
            )
            val builder = uri.buildUpon().clearQuery().fragment(null)
            uri.queryParameterNames.forEach { name ->
                val lower = name.lowercase(Locale.ROOT)
                if (lower !in transient && !lower.startsWith("x-amz-") &&
                    !lower.startsWith("x-goog-")
                ) {
                    uri.getQueryParameters(name).forEach { value ->
                        builder.appendQueryParameter(name, value)
                    }
                }
            }
            builder.build().toString()
        }.getOrDefault(uri.toString())

        private fun key(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
            return "stream_" + digest.joinToString("") { byte -> "%02x".format(byte) }
        }

        private fun lookupKeys(uri: Uri): List<String> =
            listOf(key(canonicalUri(uri)), key(uri.toString())).distinct()

        fun read(uri: Uri): Long? {
            for (entryKey in lookupKeys(uri)) {
                val raw = preferences.getString(entryKey, null) ?: continue
                val position = raw.substringBefore('|').toLongOrNull()?.takeIf { it > 0L } ?: continue
                preferences.edit()
                    .putString(entryKey, position.toString() + "|" + System.currentTimeMillis())
                    .apply()
                return position
            }
            return null
        }

        fun save(uri: Uri, positionMs: Long) {
            if (positionMs <= 0L) {
                remove(uri)
                return
            }
            preferences.edit()
                .putString(
                    key(canonicalUri(uri)),
                    positionMs.toString() + "|" + System.currentTimeMillis()
                )
                .apply()
            pruneOldEntries()
        }

        fun remove(uri: Uri) {
            val editor = preferences.edit()
            lookupKeys(uri).forEach(editor::remove)
            editor.apply()
        }

        private fun pruneOldEntries() {
            val entries = preferences.all.mapNotNull { (name, rawValue) ->
                if (!name.startsWith("stream_") || rawValue !is String) null
                else name to (rawValue.substringAfter('|', "0").toLongOrNull() ?: 0L)
            }
            val excess = entries.size - MAX_ENTRIES
            if (excess <= 0) return
            val editor = preferences.edit()
            entries.sortedBy { it.second }.take(excess).forEach { (name, _) -> editor.remove(name) }
            editor.apply()
        }

        private companion object {
            const val MAX_ENTRIES = 200
        }
    }
}
