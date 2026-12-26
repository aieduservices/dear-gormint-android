package com.app.deargovernment.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigTest {
    private fun published(): String = javaClass.classLoader!!.getResource("app-config.json")!!.readText()

    @Test
    fun publishedConfigParses() {
        val c = AppConfig.parse(published())!!
        assertEquals(Rotation(30, 30, 120, admob = true, house = true), c.rotation)
        assertEquals(36, c.regions.size)
        assertEquals(listOf("zoobi", "areadost"), c.promos.map { it.id })
        val zoobi = c.promos[0]
        assertEquals("com.application.zoobi", zoobi.pkg)
        assertNull(zoobi.regions)
        assertEquals("Learn English with Zoobi", zoobi.title)
        assertEquals("Learn English with Zoobi", zoobi.fallbackTitle)
        assertTrue(zoobi.icon!!.startsWith("https://"))
        assertEquals("https://deargormint.com/promo/zoobi-tutor.png", zoobi.image)
        assertNull(zoobi.label)
        assertTrue(zoobi.enabled)
        assertFalse(c.promos[1].enabled)
        assertEquals("Join", c.promos[1].cta)
        val ka = c.regions.first { it.id == "KA" }
        assertEquals("Kannada", ka.lang)
        assertEquals(Box(11.5, 74.0, 16.6, 77.45), ka.boxes[0])
        assertEquals(3, ka.boxes.size)
        assertEquals(1, c.regions.first { it.id == "DL" }.boxes.size)
    }

    @Test
    fun numbersAreClamped() {
        val c = AppConfig.parse("""{"v":1,"rotation":{"admobSeconds":1,"houseSeconds":9999,"pauseSeconds":5,"admob":false}}""")!!
        assertEquals(5, c.rotation.admobSeconds)
        assertEquals(300, c.rotation.houseSeconds)
        assertEquals(30, c.rotation.pauseSeconds)
        assertFalse(c.rotation.admob)
        assertTrue(c.rotation.house)
        val high = AppConfig.parse("""{"v":1,"rotation":{"pauseSeconds":100000,"admobSeconds":-4}}""")!!
        assertEquals(3600, high.rotation.pauseSeconds)
        assertEquals(5, high.rotation.admobSeconds)
        val w = AppConfig.parse("""{"v":1,"promos":[{"id":"a","package":"a.b","title":"T","text":"X","weight":500}]}""")!!
        assertEquals(100, w.promos.single().weight)
    }

    @Test
    fun invalidTextGivesNullAndDefaultsMatchTheOldBanner() {
        assertNull(AppConfig.parse(null))
        assertNull(AppConfig.parse(""))
        assertNull(AppConfig.parse("<html>404</html>"))
        assertNull(AppConfig.parse("""{"v":2,"rotation":{}}"""))
        assertNull(AppConfig.parse("""{"rotation":{}}"""))
        val d = AppConfig.DEFAULT
        assertEquals(30, d.rotation.admobSeconds)
        assertEquals(120, d.rotation.pauseSeconds)
        assertTrue(d.rotation.admob)
        assertFalse(d.rotation.house)
        assertTrue(d.promos.isEmpty())
        val bare = AppConfig.parse("""{"v":1}""")!!
        assertEquals(Rotation(), bare.rotation)
    }

    @Test
    fun badEntriesAreDropped() {
        val c = AppConfig.parse(
            """{"v":1,
              "regions":[
                {"id":"OK","name":"Ok","lang":"Hindi","box":[10,70,12,72],"boxes":[[12,70,13,71],[1,2,3],"x",[5,5,4,6]]},
                {"id":"FLIP","name":"Flip","lang":"Hindi","box":[12,70,10,72]},
                {"id":"SHORT","name":"Short","lang":"Hindi","box":[10,70,12]},
                {"id":"NAN","name":"Nan","lang":"Hindi","box":["x",70,12,72]},
                {"name":"NoId","lang":"Hindi","box":[10,70,12,72]},
                {"id":"OK","name":"Dup","lang":"Hindi","box":[10,70,12,72]}],
              "promos":[
                {"id":"good","package":"com.x.y","title":"T","text":"X","icon":"http://insecure/icon.png"},
                {"id":"badpkg","package":"not a package","title":"T","text":"X"},
                {"id":"notitle","package":"com.x.z","text":"X"},
                {"id":"bad id!","package":"com.x.w","title":"T","text":"X"},
                {"id":"oddregions","package":"com.x.v","title":"T","text":"X","regions":"KA","enabled":false,"minVersion":20}]}""",
        )!!
        assertEquals(listOf("OK"), c.regions.map { it.id })
        assertEquals("Ok", c.regions.single().name)
        assertEquals(listOf(Box(10.0, 70.0, 12.0, 72.0), Box(12.0, 70.0, 13.0, 71.0)), c.regions.single().boxes)
        assertEquals(listOf("good", "oddregions"), c.promos.map { it.id })
        val good = c.promos[0]
        assertNull(good.icon)
        assertEquals("Install", good.cta)
        assertEquals(1, good.weight)
        assertTrue(good.enabled)
        assertNull(good.regions)
        val odd = c.promos[1]
        assertEquals(emptyList<String>(), odd.regions)
        assertFalse(odd.enabled)
        assertEquals(20, odd.minVersion)
    }

    @Test
    fun refreshAtMostEverySixHours() {
        val h = 60 * 60_000L
        assertTrue(AppConfigStore.due(now = 1_000, lastTry = 0, hasCopy = false))
        assertFalse(AppConfigStore.due(now = 5 * h, lastTry = 1, hasCopy = true))
        assertTrue(AppConfigStore.due(now = 6 * h + 1, lastTry = 1, hasCopy = true))
        assertTrue(AppConfigStore.due(now = h, lastTry = 1, hasCopy = false))
        assertFalse(AppConfigStore.due(now = 10 * 60_000L, lastTry = 1, hasCopy = false))
        assertTrue(AppConfigStore.due(now = 5, lastTry = 10 * h, hasCopy = true))
    }

    @Test
    fun lastPlaceIsRoundedToTwoDecimals() {
        assertEquals(12.97, LastPlace.round2(12.971599), 0.0)
        assertEquals(77.59, LastPlace.round2(77.594566), 0.0)
        LastPlace.save(12.971599, 77.594566, now = 1_000)
        val p = LastPlace.get()
        assertNotNull(p)
        assertEquals(12.97, p!!.lat, 0.0)
        assertEquals(77.59, p.lon, 0.0)
        LastPlace.save(Double.NaN, 1.0, now = 2_000)
        assertEquals(1_000, LastPlace.get()!!.at)
    }
}
