package com.app.deargovernment.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBannerTest {
    @Test
    fun bannerShowsForThirtySecondsThenPausesTwoMinutes() {
        assertEquals(30_000L, SHOW_MS)
        assertTrue(mayShow(now = 5_000, lastHidden = 0))
        assertFalse(mayShow(now = 100_000, lastHidden = 60_000))
        assertTrue(mayShow(now = 180_000, lastHidden = 60_000))
    }
}
