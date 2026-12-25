package com.app.deargovernment.research

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchTest {
    @Test
    fun googleRedirectsAreUnwrapped() {
        assertEquals(
            "https://alwar.rajasthan.gov.in/content/raj/alwar/en/contact-us.html",
            Research.unwrapUrl("https://www.google.com/url?sa=t&q=https%3A%2F%2Falwar.rajasthan.gov.in%2Fcontent%2Fraj%2Falwar%2Fen%2Fcontact-us.html&ved=x"),
        )
        assertEquals("https://example.nic.in/a?b=1&c=2", Research.unwrapUrl("https://www.google.co.in/url?url=https://example.nic.in/a%3Fb%3D1%26c%3D2&sa=U"))
        assertEquals("https://panchayat.gov.in/", Research.unwrapUrl("https://panchayat.gov.in/"))
        assertEquals("http://old.example.org/x", Research.unwrapUrl("http://old.example.org/x"))
    }

    @Test
    fun googleOwnAndUnsafeLinksAreDropped() {
        assertNull(Research.unwrapUrl("https://www.google.com/search?q=more"))
        assertNull(Research.unwrapUrl("https://maps.google.com/maps?q=x"))
        assertNull(Research.unwrapUrl("https://www.google.com/url?q=https://www.google.com/search?q=x"))
        assertNull(Research.unwrapUrl("https://webcache.googleusercontent.com/search?q=cache:x"))
        assertNull(Research.unwrapUrl("javascript:alert(1)"))
        assertNull(Research.unwrapUrl("https://www.google.com/url?q=javascript:alert(1)"))
        assertNull(Research.unwrapUrl("mailto:a@b.gov.in"))
        assertNull(Research.unwrapUrl("https://user:pw@example.gov.in/"))
        assertNull(Research.unwrapUrl("/relative/path"))
        assertNull(Research.unwrapUrl(""))
        assertNull(Research.unwrapUrl(null))
        assertNull(Research.unwrapUrl("https://example.gov.in/" + "a".repeat(2100)))
    }

    @Test
    fun requestNeedsTaskAndQuery() {
        assertEquals(
            Research.Request("abc.DEF-123_x", "BDO Reni Panchayat Samiti Alwar email phone", "D549", "BDO"),
            Research.parseRequest("""{"task":"abc.DEF-123_x","query":"  BDO Reni  Panchayat Samiti Alwar email phone ","unit":"D549","role":"BDO"}"""),
        )
        assertNull(Research.parseRequest("""{"task":"has space","query":"x"}"""))
        assertNull(Research.parseRequest("""{"task":"abcdef","query":"  "}"""))
        assertNull(Research.parseRequest("""{"task":"abcdef","query":"${"q".repeat(301)}"}"""))
        assertNull(Research.parseRequest("""{"task":"<script>","query":"x"}"""))
        assertNull(Research.parseRequest("nope"))
    }

    @Test
    fun searchUrlIsEncodedAndEnglish() {
        assertEquals("https://www.google.com/search?q=BDO+Reni+%26+Alwar+email&hl=en", Research.searchUrl("BDO Reni & Alwar email"))
        assertTrue(Research.isGoogleSearch(Research.searchUrl("x")))
        assertTrue(Research.isGoogleSearch("https://www.google.co.in/search?q=x"))
        assertFalse(Research.isGoogleSearch("https://www.google.com/maps"))
        assertFalse(Research.isGoogleSearch("https://evilgoogle.com/search?q=x"))
        assertFalse(Research.isGoogleSearch("http://www.google.com/search?q=x"))
    }

    @Test
    fun hintsBodyIsBuiltFromTheExtractorOutput() {
        val results = JSONArray()
        results.put(JSONObject().put("url", "https://www.google.com/url?q=https%3A%2F%2Falwar.nic.in%2F").put("title", " Alwar  District ").put("snippet", "Collector office\n phone 0144-2337000"))
        results.put(JSONObject().put("url", "https://alwar.nic.in/").put("title", "Alwar District").put("snippet", "repeat"))
        results.put(JSONObject().put("url", "https://alwar.nic.in/").put("title", "Alwar contact list").put("snippet", "same site, other page"))
        results.put(JSONObject().put("url", "https://www.google.com/search?q=related").put("title", "Related").put("snippet", ""))
        results.put(JSONObject().put("url", "https://example.org/no-title").put("title", "").put("snippet", "x"))
        for (i in 1..15) results.put(JSONObject().put("url", "https://site$i.gov.in/").put("title", "Site $i").put("snippet", "s"))
        val extracted = JSONObject()
            .put("overview", "The BDO of Reni can be reached at bdo.reni@rajasthan.gov.in " + "x".repeat(5000))
            .put("results", results)
            .put("page", JSONObject().put("q", "q").put("url", "https://www.google.com/search?q=q"))
            .toString()

        val body = JSONObject(Research.hintsBody("task-1234", extracted)!!)
        assertEquals("task-1234", body.getString("task"))
        assertEquals("app-google", body.getString("source"))
        assertEquals(Research.MAX_OVERVIEW, body.getString("overview").length)
        assertFalse(body.has("page"))
        val out = body.getJSONArray("results")
        assertEquals(Research.MAX_RESULTS, out.length())
        assertEquals("https://alwar.nic.in/", out.getJSONObject(0).getString("url"))
        assertEquals("Alwar District", out.getJSONObject(0).getString("title"))
        assertEquals("Collector office phone 0144-2337000", out.getJSONObject(0).getString("snippet"))
        assertEquals("Alwar contact list", out.getJSONObject(1).getString("title"))
        assertEquals("https://site1.gov.in/", out.getJSONObject(2).getString("url"))
    }

    @Test
    fun emptyOrBrokenPagesSendNothing() {
        assertNull(Research.hintsBody("task-1234", """{"overview":"","results":[]}"""))
        assertNull(Research.hintsBody("task-1234", """{"overview":" ","results":[{"url":"https://www.google.com/search?q=x","title":"x"}]}"""))
        assertNull(Research.hintsBody("task-1234", "null"))
        assertNull(Research.hintsBody("task-1234", null))
        val onlyOverview = JSONObject(Research.hintsBody("task-1234", """{"overview":"Call 0144 2337000"}""")!!)
        assertEquals(0, onlyOverview.getJSONArray("results").length())
    }

    @Test
    fun bodyStaysUnderTheSizeLimit() {
        val results = JSONArray()
        for (i in 1..10) results.put(JSONObject().put("url", "https://site$i.gov.in/" + "p".repeat(1900)).put("title", "अ".repeat(300)).put("snippet", "अ".repeat(500)))
        val body = Research.hintsBody("task-1234", JSONObject().put("overview", "अ".repeat(4000)).put("results", results).toString())!!
        assertTrue(body.toByteArray(Charsets.UTF_8).size <= Research.MAX_BODY_BYTES)
    }

    @Test
    fun doneCallbackQuotesTheTask() {
        assertEquals("window.dgResearchDone && window.dgResearchDone(\"t-1\", true)", Research.doneScript("t-1", true))
        assertEquals("window.dgResearchDone && window.dgResearchDone(\"a\\\"b\", false)", Research.doneScript("a\"b", false))
    }
}
