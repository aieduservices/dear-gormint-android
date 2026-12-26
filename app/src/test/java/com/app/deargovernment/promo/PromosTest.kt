package com.app.deargovernment.promo

import com.app.deargovernment.data.AppConfig
import com.app.deargovernment.data.Box
import com.app.deargovernment.data.Promo
import com.app.deargovernment.data.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromosTest {
    private val cfg = AppConfig.parse(javaClass.classLoader!!.getResource("app-config-fixture.json")!!.readText())!!
    private val zoobi = cfg.promos.first { it.id == "zoobi" }
    private val areaDost = cfg.promos.first { it.id == "areadost" }
    private fun region(lat: Double, lon: Double) = Promos.regionFor(lat, lon, cfg.regions)?.id

    @Test
    fun regionIsTheSmallestBoxContainingThePoint() {
        assertEquals("KA", region(12.97, 77.59)) // Bengaluru
        assertEquals("KA", region(12.30, 76.64)) // Mysuru
        assertEquals("DL", region(28.61, 77.21)) // New Delhi, also inside the Haryana and UP boxes
        assertEquals("HR", region(28.46, 77.03)) // Gurugram
        assertEquals("CH", region(30.73, 76.78)) // Chandigarh, inside Punjab and Haryana boxes
        assertEquals("PB", region(30.34, 76.39)) // Patiala
        assertEquals("HP", region(32.22, 76.32)) // Dharamshala
        assertEquals("GA", region(15.49, 73.83)) // Panaji
        assertEquals("PY", region(11.93, 79.83)) // Puducherry, inside Tamil Nadu box
        assertEquals("MH", region(19.08, 72.88)) // Mumbai
        assertEquals("MH", region(21.15, 79.09)) // Nagpur
        assertEquals("TN", region(13.08, 80.27)) // Chennai
        assertEquals("TN", region(11.02, 76.96)) // Coimbatore
        assertEquals("KL", region(8.52, 76.94)) // Thiruvananthapuram
        assertEquals("KL", region(9.93, 76.27)) // Kochi
        assertEquals("TS", region(17.39, 78.49)) // Hyderabad
        assertEquals("AP", region(16.51, 80.65)) // Vijayawada
        assertEquals("WB", region(22.57, 88.36)) // Kolkata
        assertEquals("BR", region(25.59, 85.14)) // Patna
        assertEquals("AS", region(26.14, 91.74)) // Guwahati
        assertEquals("MP", region(26.22, 78.18)) // Gwalior
        assertEquals("UP", region(26.85, 80.95)) // Lucknow
        assertNull(region(51.5, -0.12)) // London
        assertNull(Promos.regionFor(null, 77.0, cfg.regions))
        assertNull(Promos.regionFor(12.0, 77.0, emptyList()))
    }

    @Test
    fun extraBoxesCountOneByOne() {
        // A big state with a small extra box beats a mid-sized neighbour only inside that small box.
        val big = Region("BIG", "Big", "Hindi", listOf(Box(0.0, 0.0, 10.0, 10.0), Box(4.0, 4.0, 5.0, 5.0)))
        val mid = Region("MID", "Mid", "Hindi", listOf(Box(3.0, 3.0, 7.0, 7.0)))
        assertEquals("BIG", Promos.regionFor(4.5, 4.5, listOf(big, mid))?.id)
        assertEquals("MID", Promos.regionFor(6.0, 6.0, listOf(big, mid))?.id)
        assertEquals("BIG", Promos.regionFor(9.0, 9.0, listOf(big, mid))?.id)
    }

    @Test
    fun publishedRegionsCoverEveryStateAndUnionTerritory() {
        assertEquals(36, cfg.regions.map { it.id }.toSet().size)
        assertTrue(cfg.regions.all { it.lang.isNotBlank() && it.name.isNotBlank() })
    }

    @Test
    fun templatesAreFilledOrFallBack() {
        val ka = cfg.regions.first { it.id == "KA" }
        assertEquals(Promos.Filled("Learn Kannada with Zoobi", "Speak Kannada in minutes a day. 25+ languages."), Promos.fill(zoobi, ka))
        assertEquals("Karnataka on Area Dost", Promos.fill(areaDost, ka)!!.title)
        // No region known: both use their fallbacks.
        assertEquals(Promos.Filled("Learn any language with Zoobi", "Practice 25+ languages, anywhere."), Promos.fill(zoobi, null))
        assertEquals(Promos.Filled("Your area on Area Dost", "Local news and groups from your area."), Promos.fill(areaDost, null))
        // English (Nagaland) and a language Zoobi does not teach (Mizoram) fall back; Area Dost still names the state.
        val nl = cfg.regions.first { it.id == "NL" }
        val mz = cfg.regions.first { it.id == "MZ" }
        assertEquals("Learn any language with Zoobi", Promos.fill(zoobi, nl)!!.title)
        assertEquals("Learn any language with Zoobi", Promos.fill(zoobi, mz)!!.title)
        assertEquals("Nagaland on Area Dost", Promos.fill(areaDost, nl)!!.title)
        // Hindi-speaking state.
        assertEquals("Learn Hindi with Zoobi", Promos.fill(zoobi, cfg.regions.first { it.id == "UP" })!!.title)
        // Placeholders without a fallback cannot be shown; plain text needs none.
        val noFallback = zoobi.copy(fallbackTitle = null, fallbackText = null)
        assertNull(Promos.fill(noFallback, null))
        val plain = promo("plain", title = "Try it", text = "Nice app")
        assertEquals(Promos.Filled("Try it", "Nice app"), Promos.fill(plain, null))
    }

    @Test
    fun eligibleSkipsInstalledDisabledOldAndOtherRegions() {
        val ka = cfg.regions.first { it.id == "KA" }
        val all = cfg.promos
        assertEquals(listOf("zoobi", "areadost"), Promos.eligible(all, ka, 15) { false }.map { it.id })
        assertEquals(listOf("areadost"), Promos.eligible(all, ka, 15) { it == "com.application.zoobi" }.map { it.id })
        assertEquals(emptyList<String>(), Promos.eligible(all, ka, 15) { true }.map { it.id })
        val local = promo("local", regions = listOf("KA", "TN"))
        assertEquals(listOf("local"), Promos.eligible(listOf(local), ka, 15) { false }.map { it.id })
        assertEquals(emptyList<Promo>(), Promos.eligible(listOf(local), cfg.regions.first { it.id == "DL" }, 15) { false })
        assertEquals(emptyList<Promo>(), Promos.eligible(listOf(local), null, 15) { false })
        assertEquals(emptyList<Promo>(), Promos.eligible(listOf(promo("new", minVersion = 16)), ka, 15) { false })
        assertEquals(1, Promos.eligible(listOf(promo("new", minVersion = 15)), ka, 15) { false }.size)
        assertEquals(emptyList<Promo>(), Promos.eligible(listOf(promo("off", enabled = false)), ka, 15) { false })
        assertEquals(emptyList<Promo>(), Promos.eligible(listOf(promo("zero", weight = 0)), ka, 15) { false })
    }

    @Test
    fun weightedPickAlternates() {
        val a = promo("a", weight = 1)
        val b = promo("b", weight = 3)
        assertEquals("a", Promos.pick(listOf(a, b), null, 0.0)!!.id)
        assertEquals("a", Promos.pick(listOf(a, b), null, 0.24)!!.id)
        assertEquals("b", Promos.pick(listOf(a, b), null, 0.25)!!.id)
        assertEquals("b", Promos.pick(listOf(a, b), null, 0.99)!!.id)
        // The one shown last is skipped while another is eligible, whatever the roll.
        assertEquals("a", Promos.pick(listOf(a, b), "b", 0.99)!!.id)
        assertEquals("b", Promos.pick(listOf(a, b), "a", 0.0)!!.id)
        assertEquals("a", Promos.pick(listOf(a), "a", 0.5)!!.id)
        assertNull(Promos.pick(emptyList(), null, 0.5))
        var last: String? = null
        val shown = (1..4).map { Promos.pick(cfg.promos, last, 0.3)!!.id.also { id -> last = id } }
        assertEquals(listOf("zoobi", "areadost", "zoobi", "areadost"), shown)
    }

    @Test
    fun playLinkCarriesTheReferrer() {
        assertEquals(
            "market://details?id=com.application.zoobi&referrer=utm_source%3Ddeargormint%26utm_medium%3Dhouse%26utm_campaign%3Dzoobi",
            Promos.marketUrl("com.application.zoobi", "zoobi"),
        )
        assertTrue(Promos.marketUrl("com.areadost.app", "areadost", web = true).startsWith("https://play.google.com/store/apps/details?id=com.areadost.app&referrer="))
    }

    private fun promo(
        id: String,
        title: String = "T",
        text: String = "X",
        weight: Int = 1,
        regions: List<String>? = null,
        minVersion: Int = 0,
        enabled: Boolean = true,
    ) = Promo(id, "com.example.$id", title, text, "Install", null, weight, regions, minVersion, enabled, null, null)
}
