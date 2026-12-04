package com.greeatt.minimalandroidplayer

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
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

class PlayerActivity : android.app.Activity() {

    private lateinit var playerRoot: View
    private lateinit var playerView: PlayerView
    private lateinit var controlsOverlay: FrameLayout
    private lateinit var btnExit: ImageButton
    private lateinit var btnRewind: ImageButton
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnForward: ImageButton

    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { hideControls() }
    private lateinit var resumeStore: ResumeStore

    private var player: ExoPlayer? = null
    private var streamUri: Uri? = null
    private var exitHandled = false

    companion object {
        private const val RESULT_ACTION = "com.mxtech.intent.result.VIEW"
        private const val CONTROL_TIMEOUT_MS = 3_500L
        private const val SEEK_INTERVAL_MS = 10_000L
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
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContentView(R.layout.activity_player)
        playerRoot = findViewById(R.id.playerRoot)
        playerView = findViewById(R.id.playerView)
        controlsOverlay = findViewById(R.id.controlsOverlay)
        btnExit = findViewById(R.id.btnExit)
        btnRewind = findViewById(R.id.btnRewind)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnForward = findViewById(R.id.btnForward)

        configureImmersiveMode()
        configureControls()
        initializePlayer(uri, intent)
    }

    private fun configureImmersiveMode() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun configureControls() {
        controlsOverlay.visibility = View.GONE
        playerRoot.requestFocus()
        playerView.setOnClickListener { toggleControls() }
        controlsOverlay.setOnClickListener { toggleControls() }

        btnExit.setOnClickListener {
            finishWithResult(endBy = "user")
        }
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
        updatePlayPauseIcon()
    }

    private fun initializePlayer(uri: Uri, sourceIntent: Intent) {
        val headers = extractHttpHeaders(sourceIntent)
        val userAgent = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            ?: Util.getUserAgent(this, "MinimalAndroidPlayer")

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
                if (playbackState == Player.STATE_ENDED) {
                    finishWithResult(endBy = "playback_completion")
                }
            }
        })

        val itemBuilder = MediaItem.Builder().setUri(uri)
        sourceIntent.type
            ?.takeIf { it.startsWith("video/") || it.startsWith("audio/") }
            ?.let { itemBuilder.setMimeType(it) }

        mediaPlayer.setMediaItem(itemBuilder.build())
        val intentPosition = readIntentPosition(sourceIntent)
        val startPosition = intentPosition ?: resumeStore.read(uri)
        if (startPosition != null && startPosition > 0L) {
            mediaPlayer.seekTo(startPosition)
        }
        mediaPlayer.prepare()
        mediaPlayer.playWhenReady = true
    }

    private fun extractHttpHeaders(sourceIntent: Intent): Map<String, String> {
        val result = linkedMapOf<String, String>()

        fun putHeader(name: String, value: String) {
            val cleanName = name.trim()
            val cleanValue = value.trim()
            if (cleanName.isEmpty() || cleanValue.isEmpty()) return
            result.keys.firstOrNull { it.equals(cleanName, ignoreCase = true) }
                ?.let(result::remove)
            result[cleanName] = cleanValue
        }

        fun parseHeaderLine(line: String) {
            val separator = line.indexOf(':')
            if (separator <= 0) return
            putHeader(line.substring(0, separator), line.substring(separator + 1))
        }

        val extras = sourceIntent.extras ?: return result
        for (key in extras.keySet()) {
            val value = runCatching { extras.get(key) }.getOrNull() ?: continue
            when {
                key.equals("headers", ignoreCase = true) -> {
                    when (value) {
                        is Array<*> -> value.filterIsInstance<String>().forEach(::parseHeaderLine)
                        is Iterable<*> -> value.filterIsInstance<String>().forEach(::parseHeaderLine)
                        is Map<*, *> -> value.forEach { (name, headerValue) ->
                            if (name is String && headerValue != null) {
                                putHeader(name, headerValue.toString())
                            }
                        }
                        is String -> value.lineSequence().forEach(::parseHeaderLine)
                    }
                }
                key.equals("User-Agent", ignoreCase = true) ||
                    key.equals("Referer", ignoreCase = true) ||
                    key.equals("Cookie", ignoreCase = true) -> putHeader(key, value.toString())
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
            if (position != null && position >= 0L) return position
        }
        return null
    }

    private fun togglePlayback() {
        val currentPlayer = player ?: return
        if (currentPlayer.playWhenReady) {
            currentPlayer.pause()
        } else {
            currentPlayer.play()
        }
        updatePlayPauseIcon()
    }

    private fun updatePlayPauseIcon() {
        if (!::btnPlayPause.isInitialized) return
        val shouldShowPause = player?.playWhenReady == true
        btnPlayPause.setImageResource(
            if (shouldShowPause) R.drawable.ic_pause_white else R.drawable.ic_play_white
        )
    }

    private fun seekBy(deltaMs: Long) {
        val currentPlayer = player ?: return
        val currentPosition = currentPlayer.currentPosition.coerceAtLeast(0L)
        val duration = currentPlayer.duration
        var target = (currentPosition + deltaMs).coerceAtLeast(0L)
        if (duration != C.TIME_UNSET && duration >= 0L) {
            target = target.coerceAtMost(duration)
        }
        currentPlayer.seekTo(target)
    }

    private fun toggleControls() {
        if (controlsOverlay.visibility == View.VISIBLE) {
            hideControls()
        } else {
            showControls(focusPlayPause = true)
        }
    }

    private fun showControls(focusPlayPause: Boolean) {
        controlsOverlay.visibility = View.VISIBLE
        if (focusPlayPause) btnPlayPause.requestFocus()
        scheduleControlsHide()
    }

    private fun scheduleControlsHide() {
        uiHandler.removeCallbacks(hideControlsRunnable)
        uiHandler.postDelayed(hideControlsRunnable, CONTROL_TIMEOUT_MS)
    }

    private fun hideControls() {
        uiHandler.removeCallbacks(hideControlsRunnable)
        if (::controlsOverlay.isInitialized) {
            controlsOverlay.visibility = View.GONE
            playerRoot.requestFocus()
        }
    }

    private fun handleBackAction() {
        if (controlsOverlay.visibility == View.VISIBLE) {
            hideControls()
        } else {
            finishWithResult(endBy = "user")
        }
    }

    override fun onBackPressed() {
        handleBackAction()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (controlsOverlay.visibility != View.VISIBLE) {
                    showControls(focusPlayPause = true)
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
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayback()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                player?.play()
                updatePlayPauseIcon()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.pause()
                updatePlayPauseIcon()
                return true
            }
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE -> {
                handleBackAction()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        if (::resumeStore.isInitialized && streamUri != null && !exitHandled) {
            persistAndSetResult("user")
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::controlsOverlay.isInitialized) {
            configureImmersiveMode()
        }
    }

    private fun finishWithResult(endBy: String) {
        if (exitHandled) return
        exitHandled = true
        persistAndSetResult(endBy)
        finish()
    }

    private fun persistAndSetResult(endBy: String) {
        val uri = streamUri ?: return
        val currentPlayer = player
        val position = currentPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val rawDuration = currentPlayer?.duration ?: C.TIME_UNSET
        val duration = if (rawDuration >= 0L && rawDuration != C.TIME_UNSET) rawDuration else 0L

        if (endBy == "playback_completion" ||
            (duration > 0L && duration - position <= COMPLETION_THRESHOLD_MS)
        ) {
            resumeStore.remove(uri)
        } else {
            resumeStore.save(uri, position)
        }

        val resultIntent = Intent(RESULT_ACTION)
            .putExtra("position", position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .putExtra("duration", duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .putExtra("end_by", endBy)
        setResult(RESULT_OK, resultIntent)
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        playerViewOrNull()?.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun playerViewOrNull(): PlayerView? =
        if (::playerView.isInitialized) playerView else null

    private class ResumeStore(context: Context) {
        private val preferences = context.getSharedPreferences(
            "minimal_android_player_resume",
            Context.MODE_PRIVATE
        )

        private fun key(uri: Uri): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(uri.toString().toByteArray(Charsets.UTF_8))
            val encoded = digest.joinToString("") { byte -> "%02x".format(byte) }
            return "stream_$encoded"
        }

        fun read(uri: Uri): Long? {
            val value = preferences.getString(key(uri), null) ?: return null
            return value.substringBefore('|').toLongOrNull()?.takeIf { it >= 0L }
        }

        fun save(uri: Uri, positionMs: Long) {
            if (positionMs <= 0L) {
                remove(uri)
                return
            }
            preferences.edit()
                .putString(key(uri), positionMs.toString() + "|" + System.currentTimeMillis())
                .apply()
            pruneOldEntries()
        }

        fun remove(uri: Uri) {
            preferences.edit().remove(key(uri)).apply()
        }

        private fun pruneOldEntries() {
            val entries = preferences.all.mapNotNull { (name, rawValue) ->
                if (!name.startsWith("stream_") || rawValue !is String) {
                    null
                } else {
                    val updatedAt = rawValue.substringAfter('|', "0").toLongOrNull() ?: 0L
                    name to updatedAt
                }
            }
            val excessCount = entries.size - MAX_ENTRIES
            if (excessCount <= 0) return

            val editor = preferences.edit()
            entries.sortedBy { it.second }
                .take(excessCount)
                .forEach { (name, _) -> editor.remove(name) }
            editor.apply()
        }

        private companion object {
            const val MAX_ENTRIES = 200
        }
    }
}
