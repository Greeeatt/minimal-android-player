package com.greeatt.minimalandroidplayer

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure playback timeline math shared by the UI and JVM unit tests.
 */
internal object PlaybackTimeline {

    fun formatTimecode(positionMs: Long, durationMs: Long): String {
        val duration = durationMs.coerceAtLeast(0L)
        val showHours = duration >= MILLIS_PER_HOUR
        return formatTime(positionMs, showHours) + " / " + formatTime(duration, showHours)
    }

    fun progressFor(positionMs: Long, durationMs: Long, maxProgress: Int): Int {
        if (durationMs <= 0L || maxProgress <= 0) return 0
        val fraction = positionMs.coerceIn(0L, durationMs).toDouble() / durationMs.toDouble()
        return (fraction * maxProgress.toDouble()).roundToInt().coerceIn(0, maxProgress)
    }

    fun positionFor(progress: Int, durationMs: Long, maxProgress: Int): Long {
        if (durationMs <= 0L || maxProgress <= 0) return 0L
        val fraction = progress.coerceIn(0, maxProgress).toDouble() / maxProgress.toDouble()
        return (fraction * durationMs.toDouble()).roundToLong().coerceIn(0L, durationMs)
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

    private const val MILLIS_PER_HOUR = 3_600_000L
}
