/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback.queues

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueDurationFilterTest {
    @Test
    fun maxDurationConstant_isThirtyMinutesInSeconds() {
        assertEquals(1800, MAX_CONTINUE_PLAYING_DURATION_SECONDS)
    }

    @Test
    fun isDurationWithinLimit_allowsSongsUnderThirtyMinutes() {
        assertTrue(isDurationWithinLimit(1799))
        assertTrue(isDurationWithinLimit(180))
    }

    @Test
    fun isDurationWithinLimit_excludesThirtyMinutesAndLonger() {
        assertFalse(isDurationWithinLimit(1800))
        assertFalse(isDurationWithinLimit(3600))
    }

    @Test
    fun isDurationWithinLimit_preservesUnknownDuration() {
        assertTrue(isDurationWithinLimit(-1))
        assertTrue(isDurationWithinLimit(0))
        assertTrue(isDurationWithinLimit(null))
    }
}
