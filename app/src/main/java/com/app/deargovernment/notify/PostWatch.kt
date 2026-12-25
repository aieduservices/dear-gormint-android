package com.app.deargovernment.notify

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure logic for post-update notifications (no Android types, unit-tested on the JVM).
 * The Feed page tells the app which posts it follows and what the reader last saw (DGApp.watch);
 * a background worker reads the public digest and notifies about anything newer.
 */
object PostWatch {
    const val MAX_IDS = 50
    private val ID = Regex("^[A-Za-z0-9-]{6,64}$")
    private const val SHORT_TEXT = 80

    fun validId(id: String?): Boolean = id != null && ID.matches(id)

    fun postUrl(id: String): String = "https://deargormint.com/next#/i/$id"

    /** What the reader last saw of one post. Empty [status] means unknown (never notify a status change from it). */
    data class Seen(val comments: Int = 0, val status: String = "", val agentAt: Long = 0, val updatedAt: Long = 0)

    data class Watch(val ids: List<String>, val seen: Map<String, Seen>, val lang: String = "")

    data class Last(val name: String, val text: String, val agent: Boolean)
    data class Agent(val state: String, val at: Long)
    data class Item(
        val id: String,
        val title: String,
        val status: String,
        val comments: Int,
        val updatedAt: Long,
        val last: Last?,
        val agent: Agent?,
    )

    /** One notification for one post: [title] is the headline, [lines] the details (first line = collapsed text). */
    data class Update(val id: String, val title: String, val lines: List<String>)

    /** Parses DGApp.watch(json); null when it is not valid. Bad ids are dropped, at most [MAX_IDS] are kept. */
    fun parseWatch(json: String?): Watch? {
        val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
        val arr = o.optJSONArray("ids") ?: JSONArray()
        val ids = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            if (ids.size >= MAX_IDS) break
            val id = arr.optString(i)
            if (validId(id)) ids.add(id)
        }
        val seenObj = o.optJSONObject("seen")
        val seen = ids.mapNotNull { id -> seenObj?.optJSONObject(id)?.let { id to seenFrom(it) } }.toMap()
        val lang = o.optString("lang").takeIf { it.length in 1..12 && it.all { c -> c.isLetterOrDigit() || c == '-' } } ?: ""
        return Watch(ids.toList(), seen, lang)
    }

    private fun seenFrom(o: JSONObject) = Seen(
        comments = o.optInt("comments", 0).coerceAtLeast(0),
        status = o.optString("status").take(40),
        agentAt = o.optLong("agentAt", 0),
        updatedAt = o.optLong("updatedAt", 0),
    )

    /** The newer of two seen states wins; on a tie, take the furthest of each counter so nothing is notified twice. */
    fun newer(a: Seen?, b: Seen?): Seen? {
        if (a == null) return b
        if (b == null) return a
        return when {
            a.updatedAt > b.updatedAt -> a
            b.updatedAt > a.updatedAt -> b
            else -> Seen(
                comments = maxOf(a.comments, b.comments),
                status = b.status.ifEmpty { a.status },
                agentAt = maxOf(a.agentAt, b.agentAt),
                updatedAt = a.updatedAt,
            )
        }
    }

    /** Applies a page's watch to the stored state: only the page's ids stay; per post the newer seen state wins. */
    fun merge(stored: Watch?, page: Watch): Watch {
        val seen = page.ids.mapNotNull { id -> newer(stored?.seen?.get(id), page.seen[id])?.let { id to it } }.toMap()
        return Watch(page.ids, seen, page.lang.ifEmpty { stored?.lang ?: "" })
    }

    fun encode(w: Watch): String = JSONObject()
        .put("ids", JSONArray(w.ids))
        .put("seen", JSONObject().apply {
            w.seen.forEach { (id, s) ->
                put(id, JSONObject().put("comments", s.comments).put("status", s.status).put("agentAt", s.agentAt).put("updatedAt", s.updatedAt))
            }
        })
        .put("lang", w.lang)
        .toString()

    fun decode(json: String?): Watch? = parseWatch(json)

    /** Parses the digest response; malformed items are skipped. */
    fun parseDigest(body: String): List<Item> {
        val arr = runCatching { JSONObject(body).optJSONArray("items") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (!validId(id)) return@mapNotNull null
            Item(
                id = id,
                title = o.optString("title"),
                status = o.optString("status"),
                comments = o.optInt("comments", 0),
                updatedAt = o.optLong("updatedAt", 0),
                last = o.optJSONObject("last")?.let { Last(it.optString("name"), it.optString("text"), it.optBoolean("agent", false)) },
                agent = o.optJSONObject("agent")?.let { Agent(it.optString("state"), it.optLong("at", 0)) },
            )
        }
    }

    /** The state to remember after looking at [item]; timestamps never go backwards. */
    fun seenOf(item: Item, before: Seen?): Seen = Seen(
        comments = item.comments,
        status = item.status,
        agentAt = maxOf(item.agent?.at ?: 0, before?.agentAt ?: 0),
        updatedAt = maxOf(item.updatedAt, before?.updatedAt ?: 0),
    )

    /**
     * What changed since [seen]. A post seen for the first time (no state yet) only sets the baseline,
     * so following a post never notifies about its past.
     */
    fun diff(seen: Seen?, item: Item): Update? {
        if (seen == null) return null
        val name = short(item.title, 60).ifEmpty { "your post" }
        val lines = mutableListOf<String>()
        var title: String? = null
        var agentLine = false

        val agent = item.agent
        if (agent != null && agent.at > seen.agentAt) {
            val text = when (agent.state) {
                "asking" -> "Assistant needs more details on your post"
                "drafted" -> "Email draft ready to send"
                else -> null
            }
            if (text != null) {
                title = text
                lines += "“$name”"
                agentLine = true
            }
        }

        val added = item.comments - seen.comments
        if (added > 0) {
            val last = item.last
            // The assistant's own question or draft is already the headline; do not announce it twice.
            val onlyAgent = agentLine && added == 1 && last?.agent == true
            if (!onlyAgent) {
                val head = if (added == 1) "New comment on “$name”" else "$added new comments on “$name”"
                if (title == null) title = head else lines += head
                if (last != null && last.text.isNotBlank()) {
                    val who = if (last.agent) "Dear Gormint Assistant" else last.name.ifBlank { "Someone" }
                    lines += "$who: ${short(last.text)}"
                }
            }
        }

        if (seen.status.isNotEmpty() && item.status.isNotEmpty() && item.status != seen.status) {
            if (title == null) title = "Status changed on “$name”"
            lines += "Status changed to ${statusLabel(item.status)}"
        }

        return title?.let { Update(item.id, it, lines) }
    }

    fun statusLabel(status: String): String = status.replace('_', ' ').replace('-', ' ').trim().ifEmpty { status }

    internal fun short(text: String, max: Int = SHORT_TEXT): String {
        val t = text.replace(Regex("\\s+"), " ").trim()
        return if (t.length <= max) t else t.take(max - 1).trimEnd() + "…"
    }

    /** Stable notification id per post, away from the ride notification (7) and the group summary. */
    fun notificationId(id: String): Int = 0x40000000 or (id.hashCode() and 0x3fffffff)
}
