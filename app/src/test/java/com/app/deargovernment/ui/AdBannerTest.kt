package com.app.deargovernment.ui

import com.app.deargovernment.data.Rotation
import com.app.deargovernment.promo.Rotations
import com.app.deargovernment.promo.Slot
import com.app.deargovernment.promo.SlotEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBannerTest {
    private val r = Rotation(admobSeconds = 30, houseSeconds = 20, pauseSeconds = 120, admob = true, house = true)

    @Test
    fun defaultsKeepThirtySecondsThenTwoMinutesAway() {
        val d = Rotation()
        assertEquals(30_000L, Rotations.durationMs(Slot.ADMOB, d))
        assertEquals(30_000L, Rotations.durationMs(Slot.HOUSE, d))
        assertEquals(0L, Rotations.durationMs(Slot.NONE, d))
        assertTrue(Rotations.mayShow(now = 5_000, hiddenAt = 0, pauseMs = 120_000))
        assertFalse(Rotations.mayShow(now = 100_000, hiddenAt = 60_000, pauseMs = 120_000))
        assertTrue(Rotations.mayShow(now = 180_000, hiddenAt = 60_000, pauseMs = 120_000))
        assertEquals(30_000L, LOAD_TIMEOUT_MS)
    }

    @Test
    fun admobThenHouseThenHidden() {
        var slot = Rotations.start(now = 1_000, hiddenAt = 0, r = r, admobAvailable = true, hasPromo = true)
        assertEquals(Slot.ADMOB, slot)
        slot = Rotations.next(slot, SlotEvent.ADMOB_DONE, r, hasPromo = true)
        assertEquals(Slot.HOUSE, slot)
        assertEquals(20_000L, Rotations.durationMs(slot, r))
        slot = Rotations.next(slot, SlotEvent.HOUSE_DONE, r, hasPromo = true)
        assertEquals(Slot.NONE, slot)
        // Stray events change nothing.
        assertEquals(Slot.NONE, Rotations.next(Slot.NONE, SlotEvent.ADMOB_DONE, r, true))
        assertEquals(Slot.HOUSE, Rotations.next(Slot.HOUSE, SlotEvent.ADMOB_FAILED, r, true))
    }

    @Test
    fun pauseHoldsTheSlotOnLaterVisits() {
        val hiddenAt = 50_000L
        assertEquals(Slot.NONE, Rotations.start(now = 100_000, hiddenAt = hiddenAt, r = r, admobAvailable = true, hasPromo = true))
        assertEquals(Slot.ADMOB, Rotations.start(now = 170_000, hiddenAt = hiddenAt, r = r, admobAvailable = true, hasPromo = true))
        val longPause = r.copy(pauseSeconds = 600)
        assertEquals(Slot.NONE, Rotations.start(now = 170_000, hiddenAt = hiddenAt, r = longPause, admobAvailable = true, hasPromo = true))
    }

    @Test
    fun noAdMeansThePromoInstead() {
        assertEquals(Slot.HOUSE, Rotations.next(Slot.ADMOB, SlotEvent.ADMOB_FAILED, r, hasPromo = true))
        // No ad and nothing to fill in (e.g. Zoobi already installed): keep trying AdMob instead of going blank.
        assertEquals(Slot.ADMOB, Rotations.next(Slot.ADMOB, SlotEvent.ADMOB_FAILED, r, hasPromo = false))
        // Ads off in this build (release without AdMob IDs): straight to the promo.
        assertEquals(Slot.HOUSE, Rotations.start(1_000, 0, r, admobAvailable = false, hasPromo = true))
        assertEquals(Slot.NONE, Rotations.start(1_000, 0, r, admobAvailable = false, hasPromo = false))
    }

    @Test
    fun promoAfterNoFillGivesAdMobAnotherTry() {
        // No ad yet this visit: after the promo, AdMob tries again instead of starting the pause.
        assertEquals(Slot.ADMOB, Rotations.next(Slot.HOUSE, SlotEvent.HOUSE_DONE, r, hasPromo = true, admobOn = true, adShown = false))
        // Once an ad has been seen, the promo ends the window and the pause begins.
        assertEquals(Slot.NONE, Rotations.next(Slot.HOUSE, SlotEvent.HOUSE_DONE, r, hasPromo = true, admobOn = true, adShown = true))
        // AdMob switched off: the promo alone, then the pause.
        assertEquals(Slot.NONE, Rotations.next(Slot.HOUSE, SlotEvent.HOUSE_DONE, r, hasPromo = true, admobOn = false, adShown = false))
    }

    @Test
    fun switchesAreRespected() {
        val noHouse = r.copy(house = false)
        assertEquals(Slot.ADMOB, Rotations.start(1_000, 0, noHouse, admobAvailable = true, hasPromo = true))
        assertEquals(Slot.NONE, Rotations.next(Slot.ADMOB, SlotEvent.ADMOB_DONE, noHouse, hasPromo = true))
        assertEquals(Slot.ADMOB, Rotations.next(Slot.ADMOB, SlotEvent.ADMOB_FAILED, noHouse, hasPromo = true))
        val noAdmob = r.copy(admob = false)
        assertEquals(Slot.HOUSE, Rotations.start(1_000, 0, noAdmob, admobAvailable = true, hasPromo = true))
        val neither = r.copy(admob = false, house = false)
        assertEquals(Slot.NONE, Rotations.start(1_000, 0, neither, admobAvailable = true, hasPromo = true))
        // The built-in defaults (no config yet) behave like 1.10.0: AdMob only.
        val d = Rotation(house = false)
        assertEquals(Slot.ADMOB, Rotations.start(1_000, 0, d, admobAvailable = true, hasPromo = true))
        assertEquals(Slot.NONE, Rotations.next(Slot.ADMOB, SlotEvent.ADMOB_DONE, d, hasPromo = true))
    }
}
