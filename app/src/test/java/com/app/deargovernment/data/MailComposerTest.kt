package com.app.deargovernment.data

import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.ManualMark
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.Severity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class MailComposerTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun event(id: String, score: Int, lat: Double?, lon: Double?, t: Double = 10.0) = ImpactEvent(
        id, t, Severity.fromScore(score), score, 9.0, 100.0, lat, lon, 8.0, "test",
    )

    private fun ride(events: List<ImpactEvent>, marks: List<ManualMark> = emptyList()) = RideSummary(
        id = "abcdef12-0000", startedAt = 1_797_300_000_000, endedAt = 1_797_300_600_000, duration = 600.0,
        distanceMeters = 4_250.0, events = events, route = emptyList(), motionSamples = 0, locationSamples = 0,
        motionCsv = "", locationCsv = "", detectorVersion = "test", marks = marks,
    )

    private val batch = JSONObject(
        """
        {"results": [
          {"road": {"type": "NH", "ref": "NH 44", "name": "Hosur Road"},
           "place": {"ward": "Koramangala", "city": "Bengaluru", "state": "Karnataka"},
           "authority": {"name": "National Highways Authority of India"},
           "legal": "NHAI maintains national highways under the NHAI Act, 1988.",
           "default": {"name": "Ministry of Road Transport and Highways (MoRTH)", "to": ["morth@example.gov.in"]}},
          {"road": {"type": "URBAN", "ref": "", "name": "80 Feet Road"},
           "place": {"ward": "Indiranagar", "city": "Bengaluru", "state": "Karnataka"},
           "authority": {"name": "BBMP"},
           "legal": "BBMP maintains city roads under the KMC Act.",
           "default": {"name": "Ministry of Road Transport and Highways (MoRTH)", "to": ["morth@example.gov.in"]}}
        ],
        "recipients": {"to": ["nhai@example.gov.in", "bbmp@example.gov.in"], "cc": ["cc@example.gov.in"]},
        "authorities": [{"name": "National Highways Authority of India", "count": 2, "roads": ["NH 44"]},
                        {"name": "BBMP", "count": 1, "roads": ["80 Feet Road"]}]}
        """.trimIndent(),
    )

    @Test
    fun fillsEveryPlaceholderAndTotals() {
        val r = ride(
            listOf(
                event("a", 90, 12.93520, 77.62450),
                event("b", 60, 12.97840, 77.64080),
                event("c", 30, 12.97845, 77.64085),
                event("d", 20, null, null),
            ),
            marks = listOf(ManualMark("m", 1_797_300_060_000, 12.9353, 77.6246, "marks/m.jpg")),
        )
        val points = MailComposer.points(r)
        assertEquals(2, points.size)
        val lookup = MailComposer.parseBatch(batch, points, null)
        val mail = MailComposer.compose(r, lookup, "Dear Government", "com.app.deargovernment", utc)

        assertFalse(mail.body, Regex("\\{\\w+\\}").containsMatchIn(mail.body))
        assertFalse(mail.subject, mail.subject.contains("{"))
        assertTrue(mail.subject, mail.subject.startsWith("Pothole invoice: 4 jolts on 4.3 km in Bengaluru on "))
        assertTrue(mail.subject, mail.subject.endsWith("| Ref IND/2026/ABCDEF"))
        // 2 minor (Rs 20) + 1 major (Rs 50) + 1 severe (Rs 200) + surcharge 250 = 520
        assertTrue(mail.body.contains("Minor impacts   2 x Rs 10   = Rs 20"))
        assertTrue(mail.body.contains("Major impacts   1 x Rs 50   = Rs 50"))
        assertTrue(mail.body.contains("Severe impacts  1 x Rs 200  = Rs 200"))
        assertTrue(mail.body.contains("Bad-stretch surcharge             = Rs 250"))
        assertTrue(mail.body.contains("TOTAL                             = Rs 520"))
        assertTrue(mail.body.contains("Distance: 4.3 km in 10:00"))
        assertTrue(mail.body, mail.body.contains("1. MANUAL MARK · NH 44 Hosur Road · Koramangala · https://maps.google.com/?q=12.93530,77.62460"))
        assertTrue(mail.body, mail.body.contains("2. SEVERE (score 90) · NH 44 Hosur Road · Koramangala · https://maps.google.com/?q=12.93520,77.62450"))
        assertTrue(mail.body, mail.body.contains("3. MAJOR (score 60) · 80 Feet Road · Indiranagar"))
        assertTrue(mail.body, mail.body.contains("MINOR (score 20) · no GPS fix"))
        assertTrue(mail.body.contains("- NH 44 → National Highways Authority of India"))
        assertTrue(mail.body.contains("- 80 Feet Road → BBMP"))
        assertTrue(mail.body.contains("NHAI maintains national highways"))
        assertTrue(mail.body.contains("BBMP maintains city roads"))
        assertTrue(mail.body, mail.body.contains("Area: Koramangala, Indiranagar, Bengaluru, Karnataka"))
        assertTrue(mail.body.contains("Dear Respected Government (National Highways Authority of India / BBMP)"))
        assertTrue(mail.body.contains("Recorded with Dear Government (https://play.google.com/store/apps/details?id=com.app.deargovernment)"))
        assertTrue(mail.body.contains("https://deargormint.com/map"))
        assertEquals(listOf("nhai@example.gov.in", "bbmp@example.gov.in"), mail.to)
        assertEquals(listOf("cc@example.gov.in", "morth@example.gov.in"), mail.cc)
    }

    @Test
    fun fallbackStillAddressesMinistry() {
        val r = ride(listOf(event("a", 80, 12.9, 77.6)))
        val cached = """{"name": "Ministry of Road Transport and Highways (MoRTH)", "to": ["morth@example.gov.in"]}"""
        val mail = MailComposer.compose(r, MailComposer.fallback(cached), "Dear Government", "com.app.deargovernment", utc)
        assertEquals(listOf("morth@example.gov.in"), mail.to)
        assertTrue(mail.cc.isEmpty())
        assertTrue(mail.body.contains("Dear Respected Government (Ministry of Road Transport and Highways (MoRTH))"))
        assertTrue(mail.body.contains("- Roads on this ride → Ministry of Road Transport and Highways (MoRTH)"))
        assertTrue(mail.body.contains("Road-owning agencies are responsible"))
        assertTrue(mail.subject.contains("in India"))
        assertFalse(Regex("\\{\\w+\\}").containsMatchIn(mail.body))

        val empty = MailComposer.compose(r, MailComposer.fallback(null), "Dear Government", "x", utc)
        assertTrue(empty.to.isEmpty())
        assertTrue(empty.body.contains("Dear Respected Government (${MailComposer.DEFAULT_NAME})"))
    }

    @Test
    fun singleReportMail() {
        val report = PotholeReport(
            "fedcba98-1111", 1_797_300_000_000, 12.93520, 77.62450,
            note = "Deep one near the bus stop", severity = Severity.SEVERE, photo = "marks/fedcba98-1111.jpg",
        )
        val point = listOf(MailComposer.Point(report.lat, report.lon))
        val one = JSONObject(batch.toString()).apply {
            put("results", JSONArray().put(batch.getJSONArray("results").getJSONObject(0)))
            put("recipients", JSONObject("""{"to": ["nhai@example.gov.in"], "cc": ["cc@example.gov.in"]}"""))
            put("authorities", JSONArray().put(JSONObject("""{"name": "National Highways Authority of India", "roads": ["NH 44"]}""")))
        }
        val mail = MailComposer.composeReport(report, MailComposer.parseBatch(one, point, null), "Dear Government", "com.app.deargovernment", utc)

        assertFalse(mail.body, Regex("\\{\\w+\\}").containsMatchIn(mail.body))
        assertEquals("Pothole report: Severe pothole in Bengaluru | Ref POT/2026/FEDCBA", mail.subject)
        assertTrue(mail.body.startsWith("Dear Respected Government (National Highways Authority of India),"))
        assertTrue(mail.body, mail.body.contains("Location: NH 44 Hosur Road, Koramangala, Bengaluru, Karnataka"))
        assertTrue(mail.body.contains("Coordinates: 12.93520, 77.62450"))
        assertTrue(mail.body.contains("Google Maps: https://maps.google.com/?q=12.93520,77.62450"))
        assertTrue(mail.body.contains("Severity: Severe"))
        assertTrue(mail.body.contains("Note: Deep one near the bus stop"))
        assertTrue(mail.body.contains("Photo: attached"))
        assertTrue(mail.body.contains("NHAI maintains national highways"))
        assertEquals(listOf("nhai@example.gov.in"), mail.to)
        assertEquals(listOf("cc@example.gov.in", "morth@example.gov.in"), mail.cc)

        val cached = """{"name": "Ministry of Road Transport and Highways (MoRTH)", "to": ["morth@example.gov.in"]}"""
        val bare = report.copy(note = " ", photo = null, severity = Severity.MAJOR)
        val fallback = MailComposer.composeReport(bare, MailComposer.fallback(cached), "Dear Government", "x", utc)
        assertEquals(listOf("morth@example.gov.in"), fallback.to)
        assertTrue(fallback.body.contains("Dear Respected Government (Ministry of Road Transport and Highways (MoRTH))"))
        assertTrue(fallback.body.contains("Road-owning agencies are responsible"))
        assertTrue(fallback.subject.contains("Major pothole in India"))
        assertFalse(fallback.body.contains("Note:"))
        assertFalse(fallback.body.contains("Photo:"))
        assertFalse(Regex("\\{\\w+\\}").containsMatchIn(fallback.body))
    }

    @Test
    fun pointsAreDedupedSeverestFirstAndCapped() {
        val near = listOf(event("a", 40, 12.9000, 77.6000), event("b", 95, 12.9005, 77.6005), event("c", 70, 12.9100, 77.6000))
        val p = MailComposer.points(ride(near))
        assertEquals(2, p.size)
        assertEquals(12.9005, p[0].lat, 1e-9)
        assertEquals(12.9100, p[1].lat, 1e-9)

        val many = (0 until 80).map { event("e$it", 50, 12.0 + it * 0.01, 77.0) }
        assertEquals(MailComposer.MAX_POINTS, MailComposer.points(ride(many)).size)
    }
}
