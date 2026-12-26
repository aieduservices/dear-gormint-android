package com.app.deargovernment.data

import org.json.JSONArray
import org.json.JSONObject

/** How the Home slot rotates: AdMob banner, then a house promo, then nothing for a while. Times in seconds. */
data class Rotation(
    val admobSeconds: Int = 30,
    val houseSeconds: Int = 30,
    val pauseSeconds: Int = 120,
    val admob: Boolean = true,
    val house: Boolean = true,
)

/** [minLat, minLon, maxLat, maxLon]. */
data class Box(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double) {
    fun contains(lat: Double, lon: Double) = lat in minLat..maxLat && lon in minLon..maxLon
    val area: Double get() = (maxLat - minLat) * (maxLon - minLon)
}

/**
 * A state or UT and its main language. [boxes] are approximate: the first is the published `box`, any others come
 * from the optional `boxes` list and cover irregular shapes (Kerala's diagonal, Haryana around Delhi, ...).
 */
data class Region(val id: String, val name: String, val lang: String, val boxes: List<Box>) {
    constructor(id: String, name: String, lang: String, minLat: Double, minLon: Double, maxLat: Double, maxLon: Double) :
        this(id, name, lang, listOf(Box(minLat, minLon, maxLat, maxLon)))

    /** The smallest of this region's boxes that contains the point, or null. */
    fun smallestContaining(lat: Double, lon: Double): Box? = boxes.filter { it.contains(lat, lon) }.minByOrNull { it.area }
}

/** One of our own apps. [title]/[text] may use {region} and {lang}; [fallbackTitle]/[fallbackText] are used when they cannot be filled. */
data class Promo(
    val id: String,
    val pkg: String,
    val title: String,
    val text: String,
    val cta: String,
    val icon: String?,
    val weight: Int,
    val regions: List<String>?,
    val minVersion: Int,
    val enabled: Boolean,
    val fallbackTitle: String?,
    val fallbackText: String?,
    /** Languages {lang} may name; null = any language except English. */
    val langs: List<String>? = null,
    /** Optional picture shown next to the button (e.g. the app's tutor), https only. */
    val image: String? = null,
    /** Optional small line above the title; none when absent. */
    val label: String? = null,
)

data class AppConfig(val rotation: Rotation, val regions: List<Region>, val promos: List<Promo>) {
    companion object {
        const val URL = "https://deargormint.com/app-config.json"

        /** Built in, used offline or when the published file is invalid: the AdMob banner only, as before 1.11.0. */
        val DEFAULT = AppConfig(Rotation(house = false), emptyList(), emptyList())

        private val PACKAGE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
        private val ID = Regex("^[A-Za-z0-9_-]{1,40}$")

        internal fun clamp(v: Int, lo: Int, hi: Int) = v.coerceIn(lo, hi)

        /** Parses schema v1; null when the text is not a v1 config. Numbers are clamped and bad entries dropped. */
        fun parse(text: String?): AppConfig? {
            if (text.isNullOrBlank() || text.length > 256_000) return null
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
            if (o.optInt("v", -1) != 1) return null
            val d = Rotation()
            val r = o.optJSONObject("rotation")
            val rotation = if (r == null) d else Rotation(
                admobSeconds = clamp(r.optInt("admobSeconds", d.admobSeconds), 5, 300),
                houseSeconds = clamp(r.optInt("houseSeconds", d.houseSeconds), 5, 300),
                pauseSeconds = clamp(r.optInt("pauseSeconds", d.pauseSeconds), 30, 3600),
                admob = r.optBoolean("admob", d.admob),
                house = r.optBoolean("house", d.house),
            )
            val regions = o.optJSONArray("regions").objects().mapNotNull(::region).distinctBy { it.id }
            val promos = o.optJSONArray("promos").objects().mapNotNull(::promo).distinctBy { it.id }
            return AppConfig(rotation, regions, promos)
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        private fun JSONObject.str(key: String, max: Int = 120): String? =
            if (has(key) && !isNull(key)) optString(key).trim().takeIf { it.isNotEmpty() && it.length <= max } else null

        private fun box(a: JSONArray?): Box? {
            if (a == null || a.length() != 4) return null
            val b = (0 until 4).map { a.optDouble(it, Double.NaN) }
            if (b.any { !it.isFinite() }) return null
            val (minLat, minLon, maxLat, maxLon) = b
            if (minLat < -90 || maxLat > 90 || minLon < -180 || maxLon > 180 || minLat >= maxLat || minLon >= maxLon) return null
            return Box(minLat, minLon, maxLat, maxLon)
        }

        private fun region(o: JSONObject): Region? {
            val id = o.str("id")?.takeIf { ID.matches(it) } ?: return null
            val name = o.str("name", 60) ?: return null
            val lang = o.str("lang", 40) ?: return null
            val main = box(o.optJSONArray("box")) ?: return null
            val extra = o.optJSONArray("boxes")?.let { arr -> (0 until minOf(arr.length(), 10)).mapNotNull { box(arr.optJSONArray(it)) } }
            return Region(id, name, lang, listOf(main) + extra.orEmpty())
        }

        /** null when absent or null; a malformed value becomes an empty list (matches nothing) rather than "everywhere". */
        private fun JSONObject.strings(key: String, max: Int): List<String>? {
            if (isNull(key)) return null
            val arr = optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() && s.length <= max } }
        }

        private fun promo(o: JSONObject): Promo? {
            val id = o.str("id")?.takeIf { ID.matches(it) } ?: return null
            val pkg = o.str("package")?.takeIf { PACKAGE.matches(it) } ?: return null
            val title = o.str("title", 80) ?: return null
            val text = o.str("text", 160) ?: return null
            val fb = o.optJSONObject("fallback")
            return Promo(
                id = id,
                pkg = pkg,
                title = title,
                text = text,
                cta = o.str("cta", 20) ?: "Install",
                icon = o.str("icon", 500)?.takeIf { it.startsWith("https://") },
                weight = clamp(o.optInt("weight", 1), 0, 100),
                regions = o.strings("regions", 40),
                minVersion = o.optInt("minVersion", 0).coerceAtLeast(0),
                enabled = o.optBoolean("enabled", true),
                fallbackTitle = fb?.str("title", 80),
                fallbackText = fb?.str("text", 160),
                langs = o.strings("langs", 40),
                image = o.str("image", 500)?.takeIf { it.startsWith("https://") },
                label = o.str("label", 60),
            )
        }
    }
}
