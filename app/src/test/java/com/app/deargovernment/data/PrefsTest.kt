package com.app.deargovernment.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsTest {
    @Test
    fun contributeIsOnByDefaultAndExplicitChoiceWins() {
        assertTrue(Prefs.resolveContribute(stored = null, declinedMarkShare = false))
        assertTrue(Prefs.resolveContribute(stored = true, declinedMarkShare = false))
        assertFalse(Prefs.resolveContribute(stored = false, declinedMarkShare = false))
        assertTrue(Prefs.resolveContribute(stored = true, declinedMarkShare = true))
        assertFalse(Prefs.resolveContribute(stored = null, declinedMarkShare = true))
    }
}
