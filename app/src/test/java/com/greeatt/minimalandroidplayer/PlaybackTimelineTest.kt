package com.greeatt.minimalandroidplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTimelineTest {

    @Test
    fun formatsMinuteAndSecondDurationsLikeThePlayerUi() {
        assertEquals(
            "00:00 / 48:59",
            PlaybackTimeline.formatTimecode(0L, 2_939_000L)
        )
        assertEquals(
            "12:34 / 48:59",
            PlaybackTimeline.formatTimecode(754_000L, 2_939_000L)
        )
    }

    @Test
    fun switchesToHoursWhenDurationIsAtLeastOneHour() {
        assertEquals(
            "1:02:03 / 1:15:00",
            PlaybackTimeline.formatTimecode(3_723_000L, 4_500_000L)
        )
    }

    @Test
    fun clampsNegativeValuesAndUnknownDurations() {
        assertEquals(
            "00:00 / 00:00",
            PlaybackTimeline.formatTimecode(-1L, -1L)
        )
        assertEquals(0, PlaybackTimeline.progressFor(10L, 0L, 100))
        assertEquals(0L, PlaybackTimeline.positionFor(50, 0L, 100))
    }

    @Test
    fun convertsTimelineProgressToPositionAndBack() {
        assertEquals(250L, PlaybackTimeline.positionFor(5, 1_000L, 20))
        assertEquals(5, PlaybackTimeline.progressFor(250L, 1_000L, 20))
    }

    @Test
    fun scalesDurationsThatExceedTheSeekBarIntegerRange() {
        val duration = 86_400_000L * 3L
        val maxProgress = Int.MAX_VALUE - 1
        val midpoint = PlaybackTimeline.positionFor(maxProgress / 2, duration, maxProgress)
        assertEquals(duration / 2L, midpoint)
        assertEquals(
            maxProgress / 2,
            PlaybackTimeline.progressFor(midpoint, duration, maxProgress)
        )
    }

    @Test
    fun clampsProgressOutsideTheSeekBarRange() {
        assertEquals(0L, PlaybackTimeline.positionFor(-100, 1_000L, 100))
        assertEquals(1_000L, PlaybackTimeline.positionFor(500, 1_000L, 100))
        assertEquals(0, PlaybackTimeline.progressFor(-100L, 1_000L, 100))
        assertEquals(100, PlaybackTimeline.progressFor(2_000L, 1_000L, 100))
    }
}
