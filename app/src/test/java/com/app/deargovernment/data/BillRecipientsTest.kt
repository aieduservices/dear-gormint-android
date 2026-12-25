package com.app.deargovernment.data

import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.Severity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class BillRecipientsTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val ministry = """{"name": "Ministry of Road Transport and Highways (MoRTH)", "to": ["morth@example.gov.in"]}"""

    private fun ride() = RideSummary(
        id = "abcdef12-0000", startedAt = 1_797_300_000_000, endedAt = 1_797_300_600_000, duration = 600.0,
        distanceMeters = 4_250.0,
        events = listOf(ImpactEvent("a", 10.0, Severity.SEVERE, 90, 9.0, 100.0, 27.55, 76.60, 8.0, "test")),
        route = emptyList(), motionSamples = 0, locationSamples = 0, motionCsv = "", locationCsv = "", detectorVersion = "test",
    )

    private val billJson = JSONObject(
        """
        {"to": ["bdo.alw.reni@rajasthan.gov.in", "not an email"],
         "cc": ["CEO.ZP.Alwar@rajasthan.gov.in", "collector-alw@rajasthan.gov.in", "morth@example.gov.in"],
         "offices": [
           {"role": "bdo", "label": "Block Development Officer", "org": "Panchayat Samiti Reni", "person": "Sh. R. Meena",
            "email": "bdo.alw.reni@rajasthan.gov.in", "phone": "01464-242022", "method": "official", "points": 3,
            "roads": ["MDR 12", "Reni-Garhi Road"]},
           {"role": "ceo_zp", "label": "Chief Executive Officer", "org": "Zila Parishad Alwar", "person": "",
            "email": "ceo.zp.alwar@rajasthan.gov.in", "phone": "", "method": "crowd-verified", "points": 1, "roads": []},
           {"role": "ee_pwd", "label": "Executive Engineer", "org": "PWD Division Alwar", "email": "", "phone": "0144-2700000",
            "method": "directory", "points": 2, "roads": ["SH 25"]},
           {"role": "", "label": "", "org": ""}
         ],
         "calls": [],
         "intended": [
           {"role": "sarpanch", "label": "Sarpanch", "org": "Gram Panchayat Garhi", "person": "Smt. K. Devi",
            "reason": "no working email or phone is published",
            "fallback": {"label": "Block Development Officer", "org": "Panchayat Samiti Reni"}},
           "Could not reach the Ward Councillor — sent to the nearest office.",
           ""
         ]}
        """.trimIndent(),
    )

    @Test
    fun parsesOfficesAndNotes() {
        val bill = MailComposer.parseBill(billJson)!!
        assertEquals(listOf("bdo.alw.reni@rajasthan.gov.in"), bill.to)
        assertEquals(3, bill.cc.size)
        assertEquals(3, bill.offices.size)
        val bdo = bill.offices[0]
        assertEquals("Block Development Officer", bdo.label)
        assertEquals("Sh. R. Meena", bdo.person)
        assertEquals(3, bdo.points)
        assertEquals(listOf("MDR 12", "Reni-Garhi Road"), bdo.roads)
        assertEquals("", bill.offices[2].email)
        assertEquals(
            listOf(
                "Could not reach Sarpanch, Gram Panchayat Garhi (Smt. K. Devi) (no working email or phone is published) — " +
                    "sent to the nearest office: Block Development Officer, Panchayat Samiti Reni.",
                "Could not reach the Ward Councillor — sent to the nearest office.",
            ),
            bill.intended,
        )
    }

    @Test
    fun emptyAnswerAddsNothing() {
        assertNull(MailComposer.parseBill(JSONObject("""{"to":[],"cc":[],"offices":[],"intended":[]}""")))
        assertNull(MailComposer.parseBill(JSONObject("{}")))
        val lookup = MailComposer.fallback(ministry)
        assertEquals(lookup, MailComposer.withBill(lookup, null))
    }

    @Test
    fun recipientsAreMergedAndDeduped() {
        val batch = MailComposer.fallback(ministry).copy(
            to = listOf("BDO.ALW.RENI@rajasthan.gov.in", "pwd-alwar@rajasthan.gov.in"),
            cc = listOf("ceo.zp.alwar@rajasthan.gov.in"),
            resolved = true,
        )
        val mail = MailComposer.compose(ride(), MailComposer.withBill(batch, MailComposer.parseBill(billJson)), "Dear Gormint", "x", utc)
        assertEquals(listOf("bdo.alw.reni@rajasthan.gov.in", "pwd-alwar@rajasthan.gov.in"), mail.to)
        assertEquals(listOf("CEO.ZP.Alwar@rajasthan.gov.in", "collector-alw@rajasthan.gov.in", "morth@example.gov.in"), mail.cc)
    }

    @Test
    fun billAloneAddressesTheMailWhenTheAuthorityLookupFailed() {
        val lookup = MailComposer.withBill(MailComposer.fallback(ministry), MailComposer.parseBill(billJson))
        assertTrue(lookup.resolved)
        val mail = MailComposer.compose(ride(), lookup, "Dear Gormint", "x", utc)
        assertEquals(listOf("bdo.alw.reni@rajasthan.gov.in"), mail.to)
        assertTrue(mail.cc.contains("morth@example.gov.in"))
        assertEquals(3, mail.offices.size)
    }

    @Test
    fun bodyListsEveryOfficeAndUnreachableOnes() {
        val lookup = MailComposer.withBill(MailComposer.fallback(ministry), MailComposer.parseBill(billJson))
        val body = MailComposer.compose(ride(), lookup, "Dear Gormint", "x", utc).body
        val section = """
OFFICES FOR THESE POTHOLES
1. Block Development Officer, Panchayat Samiti Reni (Sh. R. Meena)
   Email: bdo.alw.reni@rajasthan.gov.in · Phone: 01464-242022
   3 potholes · Roads: MDR 12, Reni-Garhi Road
2. Chief Executive Officer, Zila Parishad Alwar
   Email: ceo.zp.alwar@rajasthan.gov.in (reported by readers, not yet confirmed)
   1 pothole
3. Executive Engineer, PWD Division Alwar
   Phone: 0144-2700000
   2 potholes · Roads: SH 25
- Could not reach Sarpanch, Gram Panchayat Garhi (Smt. K. Devi) (no working email or phone is published) — sent to the nearest office: Block Development Officer, Panchayat Samiti Reni.
- Could not reach the Ward Councillor — sent to the nearest office.

WHY THIS IS ADDRESSED TO YOU
""".trimStart('\n')
        assertTrue(body, body.contains(section))
        assertTrue(body, body.contains("ROADS ON THIS RIDE AND WHO MAINTAINS THEM\n"))
        assertFalse(Regex("\\{\\w+\\}").containsMatchIn(body))
    }

    @Test
    fun withoutTheBillTheMailIsUnchanged() {
        val body = MailComposer.compose(ride(), MailComposer.fallback(ministry), "Dear Gormint", "x", utc).body
        assertFalse(body.contains("OFFICES FOR"))
        assertTrue(body, Regex("→ [^\\n]+\\n\\nWHY THIS IS ADDRESSED TO YOU").containsMatchIn(body))
        assertFalse(Regex("\\{\\w+\\}").containsMatchIn(body))
    }

    @Test
    fun singleReportGetsTheSectionToo() {
        val report = PotholeReport("fedcba98-1111", 1_797_300_000_000, 27.55, 76.60, note = "", severity = Severity.MAJOR, photo = null)
        val lookup = MailComposer.withBill(MailComposer.fallback(ministry), MailComposer.parseBill(billJson))
        val mail = MailComposer.composeReport(report, lookup, "Dear Gormint", "x", utc)
        assertTrue(mail.body, mail.body.contains("OFFICES FOR THIS POTHOLE\n1. Block Development Officer"))
        assertEquals(listOf("bdo.alw.reni@rajasthan.gov.in"), mail.to)
    }

    @Test
    fun requestBodyCarriesPointsAndCategory() {
        val points = (0 until 250).map { MailComposer.Point(27.0 + it * 0.001, 76.0) }
        val body = MailComposer.billRequestBody(points)
        assertEquals("roads", body.getString("cat"))
        assertEquals(200, body.getJSONArray("points").length())
        assertEquals(27.0, body.getJSONArray("points").getJSONObject(0).getDouble("lat"), 1e-9)
    }
}
