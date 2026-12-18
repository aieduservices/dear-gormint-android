package com.app.deargovernment.data

import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.ManualMark
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.Severity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxTest {
    private fun ride(n: Int, located: (Int) -> Boolean = { true }) = RideSummary(
        id = "ride-1", startedAt = 1_797_300_000_000, endedAt = 0, duration = 100.0, distanceMeters = 1234.5,
        events = (0 until n).map { i ->
            ImpactEvent(
                "e$i", i * 0.5, Severity.MAJOR, 60, 9.5, 120.0,
                if (located(i)) 12.97 else null, if (located(i)) 77.59 else null, if (i % 2 == 0) 8.3 else null, "v",
            )
        },
        route = emptyList(), motionSamples = 0, locationSamples = 0, motionCsv = "", locationCsv = "", detectorVersion = "v",
    )

    @Test
    fun joltsAreChunkedAndOnlyLocatedOnesSent() {
        val payloads = Outbox.joltPayloads(ride(1203) { it % 100 != 0 })
        val sizes = payloads.map { it.getJSONArray("events").length() }
        assertEquals(listOf(500, 500, 190), sizes)
        payloads.forEach {
            assertEquals("ride-1", it.getString("rideId"))
            assertEquals(1_797_300_000_000, it.getLong("startedAt"))
            assertEquals(1234.5, it.getDouble("distanceMeters"), 1e-9)
        }
        assertTrue(Outbox.joltPayloads(ride(0)).isEmpty())
    }

    @Test
    fun joltFieldsMatchApiContract() {
        val e = Outbox.joltPayloads(ride(2)).single().getJSONArray("events")
        val first = e.getJSONObject(0)
        assertEquals("e0", first.getString("id"))
        assertEquals(1_797_300_000_000, first.getLong("t"))
        assertEquals(12.97, first.getDouble("lat"), 1e-9)
        assertEquals(77.59, first.getDouble("lon"), 1e-9)
        assertEquals("MAJOR", first.getString("severity"))
        assertEquals(60, first.getInt("score"))
        assertEquals(8.3, first.getDouble("speed"), 1e-9)
        val second = e.getJSONObject(1)
        assertEquals(1_797_300_000_500, second.getLong("t"))
        assertTrue(second.isNull("speed"))
    }

    @Test
    fun entryRoundTripsAndMarkPayload() {
        val mark = ManualMark("m1", 1_797_300_001_000, 12.5, 77.5, "marks/m1.jpg")
        val body = Outbox.markPayload(mark, "QUJD")
        val (path, text) = Outbox.parseEntry(Outbox.entry("/v1/marks", body))
        assertEquals("/v1/marks", path)
        val o = JSONObject(text)
        assertEquals("m1", o.getString("id"))
        assertEquals(1_797_300_001_000, o.getLong("t"))
        assertEquals(12.5, o.getDouble("lat"), 1e-9)
        assertEquals("", o.getString("note"))
        assertEquals("QUJD", o.getString("photo"))
        assertFalse(Outbox.markPayload(mark, null).has("photo"))
    }

    @Test
    fun reportPayloadAndTagRoundTrip() {
        val r = PotholeReport("r1", 1_797_300_002_000, 12.9095, 77.6375, note = "x".repeat(300), severity = Severity.SEVERE)
        val text = Outbox.entry("/v1/marks", Outbox.reportPayload(r, "QUJD"), tag = "r1")
        assertEquals("r1", Outbox.entryTag(text))
        val o = JSONObject(Outbox.parseEntry(text).second)
        assertEquals("r1", o.getString("id"))
        assertEquals(12.9095, o.getDouble("lat"), 1e-9)
        assertEquals(280, o.getString("note").length)
        assertEquals("SEVERE", o.getString("severity"))
        assertEquals("QUJD", o.getString("photo"))
        assertEquals(null, Outbox.entryTag(Outbox.entry("/v1/jolts", JSONObject())))
    }

    @Test
    fun reportStoreJsonRoundTrips() {
        val list = listOf(
            PotholeReport("a", 1L, 12.9, 77.6, "note", Severity.MINOR, "marks/a.jpg", queued = true),
            PotholeReport("b", 2L, 13.0, 77.5, uploaded = true),
        )
        assertEquals(list, ReportStore.fromJson(ReportStore.toJson(list)))
    }
}
