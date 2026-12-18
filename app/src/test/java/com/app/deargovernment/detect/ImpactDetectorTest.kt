package com.app.deargovernment.detect

import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.RateCard
import com.app.deargovernment.model.Severity
import com.app.deargovernment.record.RideEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImpactDetectorTest {
    private fun ImpactDetector.feedBaseline(speed: Double) {
        for (i in 0 until 400) {
            val t = i / 100.0
            val v = if (i % 2 == 0) 0.18 else -0.18
            assertNull(process(t, v, speed, 12.97, 77.59, t))
        }
    }

    @Test
    fun ignoresCalibrationAndDetectsSharpMovingImpact() {
        val d = ImpactDetector()
        d.feedBaseline(speed = 8.0)
        var event: ImpactEvent? = null
        listOf(0.2, 24.0, -20.0, 2.0).forEachIndexed { i, v ->
            val t = 4.0 + i / 100.0
            event = event ?: d.process(t, v, 8.0, 12.97, 77.59, t)
        }
        assertNotNull(event)
        assertTrue(event!!.score >= 1)
        assertEquals(12.97, event!!.lat!!, 1e-9)
    }

    @Test
    fun suppressesKnownStationaryImpact() {
        val d = ImpactDetector()
        for (i in 0 until 400) d.process(i / 100.0, 0.1, 0.0, 12.97, 77.59, i / 100.0)
        var event: ImpactEvent? = null
        listOf(0.0, 24.0, -20.0).forEachIndexed { i, v ->
            val t = 4.0 + i / 100.0
            event = event ?: d.process(t, v, 0.0, 12.97, 77.59, t)
        }
        assertNull(event)
    }

    @Test
    fun detectsWithoutGpsAndRespectsRefractoryWindow() {
        val d = ImpactDetector()
        for (i in 0 until 400) d.process(i / 100.0, if (i % 2 == 0) 0.2 else -0.2)
        var count = 0
        // Two bumps 0.3 s apart: second falls inside the 0.65 s refractory window.
        for (start in listOf(4.0, 4.3, 5.5)) {
            listOf(0.2, 25.0, -20.0, 1.0).forEachIndexed { i, v ->
                if (d.process(start + i / 100.0, v) != null) count++
            }
            for (i in 4 until 20) d.process(start + i / 100.0, 0.1)
        }
        assertEquals(2, count)
    }

    @Test
    fun rateCardIsDeterministic() {
        val events = Severity.entries.map {
            ImpactEvent("x", 5.0, it, 60, 10.0, 100.0, null, null, null, "test")
        }
        assertEquals(10 + 50 + 200 + 250, RateCard.total(events))
        assertEquals(20, RateCard.total(events.take(1) + events.take(1)))
    }

    @Test
    fun csvFixedPointFormatting() {
        fun f(v: Double, d: Int) = RideEngine.appendFixed(StringBuilder(), v, d).toString()
        assertEquals("1.0005", f(1.0005, 4))
        assertEquals("-9.8100", f(-9.81, 4))
        assertEquals("0.0000", f(-0.00001, 4))
        assertEquals("77.5946000", f(77.5946, 7))
        assertEquals("12", f(12.4, 0))
    }
}
