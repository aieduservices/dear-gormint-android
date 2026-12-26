package com.app.deargovernment.promo

import com.app.deargovernment.data.Promo
import com.app.deargovernment.data.Region
import com.app.deargovernment.data.Rotation

/** Pure rules for house promos and the Home slot rotation; Android-free so they are unit tested on the JVM. */
object Promos {
    /** The region whose smallest containing box is smallest (boxes are approximate and overlap near borders). */
    fun regionFor(lat: Double?, lon: Double?, regions: List<Region>): Region? {
        if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite()) return null
        return regions.mapNotNull { r -> r.smallestContaining(lat, lon)?.let { r to it.area } }.minByOrNull { it.second }?.first
    }

    data class Filled(val title: String, val text: String)

    private fun usesLang(s: String) = s.contains("{lang}")
    private fun usesPlace(s: String) = s.contains("{region}") || usesLang(s)

    /**
     * Title and text for [promo] in [region]. The fallback is used when no region is known, or when {lang} would name
     * English or a language the promo does not offer. null when nothing sensible can be shown.
     */
    fun fill(promo: Promo, region: Region?): Filled? {
        val needsLang = usesLang(promo.title) || usesLang(promo.text)
        val langOk = region != null && !region.lang.equals("English", ignoreCase = true) &&
            (promo.langs == null || promo.langs.any { it.equals(region.lang, ignoreCase = true) })
        if (region != null && (!needsLang || langOk)) {
            fun f(s: String) = s.replace("{region}", region.name).replace("{lang}", region.lang)
            return Filled(f(promo.title), f(promo.text))
        }
        val title = promo.fallbackTitle ?: promo.title.takeUnless(::usesPlace) ?: return null
        val text = promo.fallbackText ?: promo.text.takeUnless(::usesPlace) ?: return null
        return Filled(title, text)
    }

    /** Promos that may be shown now: enabled, weighted, new enough app, in the region, not installed, fillable. */
    fun eligible(promos: List<Promo>, region: Region?, versionCode: Int, installed: (String) -> Boolean): List<Promo> =
        promos.filter { p ->
            p.enabled && p.weight > 0 && p.minVersion <= versionCode &&
                (p.regions == null || (region != null && p.regions.any { it.equals(region.id, ignoreCase = true) })) &&
                fill(p, region) != null && !installed(p.pkg)
        }

    /** Weighted pick with [roll] in [0, 1); the promo shown last time is skipped when another one is eligible. */
    fun pick(candidates: List<Promo>, lastId: String?, roll: Double): Promo? {
        val pool = if (candidates.size > 1) candidates.filter { it.id != lastId }.ifEmpty { candidates } else candidates
        val total = pool.sumOf { it.weight }
        if (total <= 0) return null
        var x = roll.coerceIn(0.0, 0.999999) * total
        for (p in pool) {
            x -= p.weight
            if (x < 0) return p
        }
        return pool.last()
    }

    /** Play Store link with an install referrer naming the promo. */
    fun marketUrl(pkg: String, campaign: String, web: Boolean = false): String {
        val referrer = "utm_source%3Ddeargormint%26utm_medium%3Dhouse%26utm_campaign%3D$campaign"
        val base = if (web) "https://play.google.com/store/apps/details" else "market://details"
        return "$base?id=$pkg&referrer=$referrer"
    }
}

/** What the Home slot shows. Never both at once: the AdMob view is removed before a promo appears. */
enum class Slot { NONE, ADMOB, HOUSE }

enum class SlotEvent { ADMOB_DONE, ADMOB_FAILED, HOUSE_DONE }

object Rotations {
    fun mayShow(now: Long, hiddenAt: Long, pauseMs: Long) = hiddenAt == 0L || now - hiddenAt >= pauseMs

    /** The slot a Home visit starts with; NONE during the pause or when nothing is switched on and available. */
    fun start(now: Long, hiddenAt: Long, r: Rotation, admobAvailable: Boolean, hasPromo: Boolean): Slot = when {
        !mayShow(now, hiddenAt, r.pauseSeconds * 1000L) -> Slot.NONE
        r.admob && admobAvailable -> Slot.ADMOB
        r.house && hasPromo -> Slot.HOUSE
        else -> Slot.NONE
    }

    /**
     * AdMob's time is up: the promo follows when allowed, otherwise the slot hides.
     * AdMob had no ad: the promo fills in when allowed, otherwise AdMob simply tries again (the slot stays ADMOB).
     * The promo is done: the slot hides once an ad has been seen this visit; before that AdMob gets another try.
     */
    fun next(slot: Slot, event: SlotEvent, r: Rotation, hasPromo: Boolean, admobOn: Boolean = true, adShown: Boolean = true): Slot {
        val promo = r.house && hasPromo
        return when {
            slot == Slot.ADMOB && event == SlotEvent.ADMOB_DONE -> if (promo) Slot.HOUSE else Slot.NONE
            slot == Slot.ADMOB && event == SlotEvent.ADMOB_FAILED -> if (promo) Slot.HOUSE else Slot.ADMOB
            slot == Slot.HOUSE && event == SlotEvent.HOUSE_DONE -> if (adShown || !admobOn) Slot.NONE else Slot.ADMOB
            else -> slot
        }
    }

    /** How long a slot stays once its content is visible. */
    fun durationMs(slot: Slot, r: Rotation): Long = when (slot) {
        Slot.ADMOB -> r.admobSeconds * 1000L
        Slot.HOUSE -> r.houseSeconds * 1000L
        Slot.NONE -> 0L
    }
}
