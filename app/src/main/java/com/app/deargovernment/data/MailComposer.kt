package com.app.deargovernment.data

import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.RateCard
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.Severity
import com.app.deargovernment.ui.Fmt
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.sqrt

/** Builds the "send mail to authorities" email from a ride and the backend's authority lookup. */
object MailComposer {
    const val DEFAULT_NAME = "Ministry of Road Transport and Highways (MoRTH)"
    const val MAX_POINTS = 50
    private const val DEDUPE_M = 150.0
    private const val MATCH_M = 500.0

    data class Point(val lat: Double, val lon: Double)

    data class Place(
        val lat: Double,
        val lon: Double,
        val road: String,
        val locality: String,
        val city: String,
        val state: String,
        val authority: String,
        val legal: String,
    )

    data class Authority(val name: String, val roads: List<String>)

    data class Lookup(
        val places: List<Place>,
        val to: List<String>,
        val cc: List<String>,
        val authorities: List<Authority>,
        val defaultName: String = DEFAULT_NAME,
        val defaultTo: List<String> = emptyList(),
        val resolved: Boolean = true,
    )

    data class Mail(val to: List<String>, val cc: List<String>, val subject: String, val body: String, val authorities: List<Authority>)

    /** Manual marks first, then jolts most severe first; points within 150 m of a kept one are dropped. */
    fun points(ride: RideSummary): List<Point> {
        val candidates = ride.marks.mapNotNull { m -> if (m.lat != null && m.lon != null) Point(m.lat, m.lon) else null } +
            ride.events.sortedByDescending { it.score }.mapNotNull { e -> if (e.lat != null && e.lon != null) Point(e.lat, e.lon) else null }
        val kept = ArrayList<Point>()
        for (p in candidates) {
            if (kept.size >= MAX_POINTS) break
            if (kept.none { meters(it.lat, it.lon, p.lat, p.lon) < DEDUPE_M }) kept.add(p)
        }
        return kept
    }

    fun requestBody(points: List<Point>): JSONObject = JSONObject().put(
        "points",
        JSONArray().apply { points.forEach { put(JSONObject().put("lat", it.lat).put("lon", it.lon)) } },
    )

    /** Results are matched to the request points by index. */
    fun parseBatch(o: JSONObject, points: List<Point>, cachedDefault: String?): Lookup {
        val results = o.optJSONArray("results") ?: JSONArray()
        val places = ArrayList<Place>()
        var default: JSONObject? = null
        for (i in 0 until minOf(results.length(), points.size)) {
            val r = results.optJSONObject(i) ?: continue
            if (default == null) default = r.optJSONObject("default")
            val road = r.optJSONObject("road")
            val place = r.optJSONObject("place")
            val label = listOf(road?.str("ref"), road?.str("name")).filter { !it.isNullOrBlank() }.distinct().joinToString(" ")
            places.add(
                Place(
                    lat = points[i].lat,
                    lon = points[i].lon,
                    road = label,
                    locality = place?.str("ward") ?: place?.str("district") ?: "",
                    city = place?.str("city") ?: place?.str("district") ?: "",
                    state = place?.str("state") ?: "",
                    authority = r.optJSONObject("authority")?.str("name") ?: "",
                    legal = r.str("legal") ?: "",
                ),
            )
        }
        val rec = o.optJSONObject("recipients")
        val auths = o.optJSONArray("authorities") ?: JSONArray()
        val fallback = default ?: cachedDefault?.let { runCatching { JSONObject(it) }.getOrNull() }
        return Lookup(
            places = places,
            to = strings(rec?.optJSONArray("to")),
            cc = strings(rec?.optJSONArray("cc")),
            authorities = (0 until auths.length()).mapNotNull { i ->
                val a = auths.optJSONObject(i) ?: return@mapNotNull null
                val name = a.str("name") ?: return@mapNotNull null
                Authority(name, strings(a.optJSONArray("roads")))
            },
            defaultName = fallback?.str("name") ?: DEFAULT_NAME,
            defaultTo = strings(fallback?.optJSONArray("to")),
        )
    }

    fun fallback(cachedDefault: String?): Lookup {
        val d = cachedDefault?.let { runCatching { JSONObject(it) }.getOrNull() }
        return Lookup(
            places = emptyList(), to = emptyList(), cc = emptyList(), authorities = emptyList(),
            defaultName = d?.str("name") ?: DEFAULT_NAME,
            defaultTo = strings(d?.optJSONArray("to")),
            resolved = false,
        )
    }

    fun compose(
        ride: RideSummary,
        lookup: Lookup,
        appName: String,
        appId: String,
        zone: TimeZone = TimeZone.getDefault(),
    ): Mail {
        val (to, cc) = recipients(lookup)

        val authorities = lookup.authorities.ifEmpty { listOf(Authority(lookup.defaultName, emptyList())) }
        val cities = lookup.places.map { it.city }.filter { it.isNotBlank() }
        val city = cities.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "India"
        val area = (lookup.places.map { it.locality }.filter { it.isNotBlank() }.distinct().take(3) +
            cities.distinct().take(2) + lookup.places.map { it.state }.filter { it.isNotBlank() }.distinct().take(1))
            .distinct()
            .joinToString(", ")
            .ifEmpty { "Not resolved (see the map links below)" }
        val dateFmt = SimpleDateFormat("d MMM yyyy", Locale.US).apply { timeZone = zone }
        val date = dateFmt.format(Date(ride.startedAt))
        val legal = lookup.places.map { it.legal.trim() }.filter { it.isNotEmpty() }.distinct().take(2)
            .joinToString("\n\n")
            .ifEmpty { GENERIC_LEGAL }

        val values = mapOf(
            "jolts" to ride.events.size.toString(),
            "distanceKm" to String.format(Locale.US, "%.1f", ride.distanceMeters / 1000),
            "city" to city,
            "date" to date,
            "reportId" to Fmt.reportId(ride),
            "authorityName" to authorities.map { it.name }.distinct().take(3).joinToString(" / "),
            "areaLine" to area,
            "duration" to Fmt.duration(ride.duration),
            "minor" to ride.minorCount.toString(),
            "major" to ride.majorCount.toString(),
            "severe" to ride.severeCount.toString(),
            "minorAmt" to (ride.minorCount * Severity.MINOR.amount).toString(),
            "majorAmt" to (ride.majorCount * Severity.MAJOR.amount).toString(),
            "severeAmt" to (ride.severeCount * Severity.SEVERE.amount).toString(),
            "surcharge" to (if (ride.majorCount + ride.severeCount > 0) RateCard.SURCHARGE else 0).toString(),
            "total" to ride.total.toString(),
            "worstList" to worstList(ride, lookup.places),
            "roadsList" to roadsList(authorities),
            "legal" to legal,
            "appName" to appName,
            "playLink" to "https://play.google.com/store/apps/details?id=$appId",
            "mapLink" to Api.MAP_URL,
        )
        return Mail(to, cc, fill(SUBJECT, values), fill(BODY, values), authorities)
    }

    /** A short complaint about one pothole reported from Home; [lookup] comes from a one-point batch lookup. */
    fun composeReport(
        report: PotholeReport,
        lookup: Lookup,
        appName: String,
        appId: String,
        zone: TimeZone = TimeZone.getDefault(),
    ): Mail {
        val (to, cc) = recipients(lookup)
        val place = lookup.places.firstOrNull()
        val authority = place?.authority?.ifBlank { null }
            ?: lookup.authorities.firstOrNull()?.name
            ?: lookup.defaultName
        val authorities = lookup.authorities.ifEmpty { listOf(Authority(authority, listOfNotNull(place?.road?.ifBlank { null }))) }
        val where = listOfNotNull(place?.road?.ifBlank { null }, place?.locality?.ifBlank { null }, place?.city?.ifBlank { null }, place?.state?.ifBlank { null })
            .distinct().joinToString(", ")
        val date = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).apply { timeZone = zone }.format(Date(report.t))
        val year = SimpleDateFormat("yyyy", Locale.US).apply { timeZone = zone }.format(Date(report.t))
        val details = buildList {
            add("Severity: ${report.severity.title}")
            report.note.trim().takeIf { it.isNotEmpty() }?.let { add("Note: $it") }
            if (report.photo != null) add("Photo: attached")
        }.joinToString("\n")
        val values = mapOf(
            "authorityName" to authority,
            "date" to date,
            "location" to where.ifEmpty { "Not resolved (see the map link below)" },
            "coords" to "${coord(report.lat)}, ${coord(report.lon)}",
            "mapsLink" to "https://maps.google.com/?q=${coord(report.lat)},${coord(report.lon)}",
            "details" to details,
            "severity" to report.severity.title,
            "city" to (place?.city?.ifBlank { null } ?: "India"),
            "legal" to (place?.legal?.trim()?.ifEmpty { null } ?: GENERIC_LEGAL),
            "reportId" to "POT/$year/${report.id.take(6).uppercase()}",
            "appName" to appName,
            "playLink" to "https://play.google.com/store/apps/details?id=$appId",
            "mapLink" to Api.MAP_URL,
        )
        return Mail(to, cc, fill(REPORT_SUBJECT, values), fill(REPORT_BODY, values), authorities)
    }

    private fun recipients(lookup: Lookup): Pair<List<String>, List<String>> {
        val to = LinkedHashSet(lookup.to)
        val cc = LinkedHashSet(lookup.cc)
        if (to.isEmpty()) to.addAll(lookup.defaultTo) else cc.addAll(lookup.defaultTo)
        cc.removeAll(to)
        return to.toList() to cc.toList()
    }

    internal fun fill(template: String, values: Map<String, String>): String =
        Regex("\\{(\\w+)\\}").replace(template) { m -> values[m.groupValues[1]] ?: m.value }

    private fun worstList(ride: RideSummary, places: List<Place>): String {
        val lines = ArrayList<String>()
        ride.marks.take(5).forEach { m -> lines.add(spot("MANUAL MARK", m.lat, m.lon, (m.t - ride.startedAt) / 1000.0, places)) }
        ride.events.sortedByDescending { it.score }.take(5).forEach { e ->
            lines.add(spot("${e.severity.name} (score ${e.score})", e.lat, e.lon, e.elapsed, places))
        }
        if (lines.isEmpty()) return "No jolts recorded on this ride."
        return lines.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
    }

    private fun spot(label: String, lat: Double?, lon: Double?, elapsed: Double, places: List<Place>): String {
        if (lat == null || lon == null) return "$label · no GPS fix · ${Fmt.duration(elapsed)} into the ride"
        val place = places.minByOrNull { meters(it.lat, it.lon, lat, lon) }?.takeIf { meters(it.lat, it.lon, lat, lon) <= MATCH_M }
        val parts = listOf(label, place?.road?.ifBlank { null } ?: "Road not identified") +
            listOfNotNull(place?.locality?.ifBlank { null }) +
            "https://maps.google.com/?q=${coord(lat)},${coord(lon)}"
        return parts.joinToString(" · ")
    }

    private fun roadsList(authorities: List<Authority>): String = authorities.flatMap { a ->
        if (a.roads.isEmpty()) listOf("- Roads on this ride → ${a.name}") else a.roads.map { "- $it → ${a.name}" }
    }.joinToString("\n")

    private fun coord(v: Double) = String.format(Locale.US, "%.5f", v)

    private fun JSONObject.str(key: String): String? = optString(key, "").takeIf { it.isNotBlank() && it != "null" }

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.distinct()

    internal fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dy = (lat2 - lat1) * 111_320.0
        val dx = (lon2 - lon1) * 111_320.0 * cos(Math.toRadians((lat1 + lat2) / 2))
        return sqrt(dx * dx + dy * dy)
    }

    private const val GENERIC_LEGAL =
        "Road-owning agencies are responsible for keeping public roads in a safe, motorable condition " +
            "(National Highways Act, 1956 for national highways; the respective State Highways and Municipal " +
            "Corporation Acts for state and city roads). If this stretch is maintained by another agency, " +
            "please forward this report to them."

    const val SUBJECT = "Pothole invoice: {jolts} jolts on {distanceKm} km in {city} on {date} | Ref {reportId}"

    val BODY = """
Dear Respected Government ({authorityName}),

I am a tax-paying rider. Today my bike paid for your roads, so here is the invoice.

RIDE
Date: {date}
Area: {areaLine}
Distance: {distanceKm} km in {duration}
Jolts recorded by phone sensors: {jolts} (Minor {minor}, Major {major}, Severe {severe})

ITEMISED BUMP BILL
Minor impacts   {minor} x Rs 10   = Rs {minorAmt}
Major impacts   {major} x Rs 50   = Rs {majorAmt}
Severe impacts  {severe} x Rs 200  = Rs {severeAmt}
Bad-stretch surcharge             = Rs {surcharge}
-----------------------------------------------
TOTAL                             = Rs {total}

WORST SPOTS (please inspect and repair)
{worstList}

ROADS ON THIS RIDE AND WHO MAINTAINS THEM
{roadsList}

WHY THIS IS ADDRESSED TO YOU
{legal}

I am not asking for a cheque. I am asking for these stretches to be repaired, and for an acknowledgement that this was received. I'm paying road tax. I expect roads that don't break my bike, or my back.

Regards,
A tax-paying rider

---
Report ID {reportId} · Recorded with {appName} ({playLink})
Live pothole map of India: {mapLink}
Raw motion/location CSVs attached where available. Phone sensors detect road impacts; please verify on site.
Dear Gormint is a citizen satire app and is not affiliated with any government.
""".trimStart('\n')

    const val REPORT_SUBJECT = "Pothole report: {severity} pothole in {city} | Ref {reportId}"

    val REPORT_BODY = """
Dear Respected Government ({authorityName}),

I am a tax-paying citizen reporting a pothole on a road you maintain. Please inspect and repair it.

POTHOLE
Reported: {date}
Location: {location}
Coordinates: {coords}
Google Maps: {mapsLink}
{details}

WHY THIS IS ADDRESSED TO YOU
{legal}

Please repair this spot and acknowledge that this report was received. I'm paying road tax. I expect roads that don't break my bike, or my back.

Regards,
A tax-paying citizen

---
Report ID {reportId} · Reported with {appName} ({playLink})
Live pothole map of India: {mapLink}
Dear Gormint is a citizen satire app and is not affiliated with any government.
""".trimStart('\n')
}
