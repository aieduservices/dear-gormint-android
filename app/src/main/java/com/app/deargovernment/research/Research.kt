package com.app.deargovernment.research

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Pure logic for reader-assisted research (no Android types, unit-tested on the JVM).
 * The page asks (DGApp.research) for a contact search; the reader sees Google in the app and, only if they tap
 * Send, what is visible on that results page goes to the API as hints for the server to verify.
 */
object Research {
    const val MAX_RESULTS = 10
    const val MAX_OVERVIEW = 4000
    private const val MAX_QUERY = 300
    private const val MAX_TITLE = 300
    private const val MAX_SNIPPET = 500
    private const val MAX_URL = 2000
    const val MAX_BODY_BYTES = 64 * 1024
    private val TASK = Regex("^[A-Za-z0-9._~:|=+/-]{4,256}$")
    private val GOOGLE_HOST = Regex("(^|\\.)google\\.[a-z]{2,3}(\\.[a-z]{2})?$")
    private val GOOGLE_OWN = Regex("(^|\\.)(googleusercontent\\.com|translate\\.goog|gstatic\\.com)$")

    data class Request(val task: String, val query: String, val unit: String = "", val role: String = "")

    data class Result(val url: String, val title: String, val snippet: String)

    /** Parses DGApp.research(json); null unless it has a well-formed task and a query. */
    fun parseRequest(json: String?): Request? {
        val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
        val task = o.optString("task").trim()
        val query = o.optString("query").replace(Regex("\\s+"), " ").trim()
        if (!TASK.matches(task) || query.isEmpty() || query.length > MAX_QUERY) return null
        return Request(task, query, o.optString("unit").take(40), o.optString("role").take(80))
    }

    fun searchUrl(query: String): String = "https://www.google.com/search?q=" + URLEncoder.encode(query, "UTF-8") + "&hl=en"

    fun isGoogleHost(host: String?): Boolean = host != null && GOOGLE_HOST.containsMatchIn(host.lowercase())

    /** True for a Google results page, the only kind of page the extractor understands. */
    fun isGoogleSearch(url: String?): Boolean {
        val uri = runCatching { URI(url ?: return false) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && isGoogleHost(uri.host) && uri.rawPath == "/search"
    }

    private fun param(rawQuery: String?, name: String): String? = rawQuery?.split('&')?.firstNotNullOfOrNull { part ->
        val eq = part.indexOf('=')
        if (eq > 0 && part.substring(0, eq) == name) runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrNull() else null
    }

    /**
     * The real target of a result link: Google's `/url?q=` (or `url=`) redirects are unwrapped. Returns null for
     * anything that is not a plain http(s) link to a non-Google site.
     */
    fun unwrapUrl(href: String?): String? {
        var uri = runCatching { URI(href?.trim() ?: return null) }.getOrNull() ?: return null
        if (isGoogleHost(uri.host) && uri.rawPath == "/url") {
            val target = param(uri.rawQuery, "q") ?: param(uri.rawQuery, "url") ?: return null
            uri = runCatching { URI(target) }.getOrNull() ?: return null
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (host.isNullOrEmpty() || isGoogleHost(host) || GOOGLE_OWN.containsMatchIn(host)) return null
        if (uri.rawUserInfo != null) return null
        val s = uri.toString()
        return if (s.length <= MAX_URL) s else null
    }

    private fun clean(text: String, max: Int): String {
        val t = text.replace(Regex("\\s+"), " ").trim()
        return if (t.length <= max) t else t.take(max)
    }

    /**
     * Results from the extractor: unwrapped, Google's own links dropped, exact repeats dropped, at most [MAX_RESULTS].
     * Several results may share a url (mobile Google only shows the site address), so repeats are url + title.
     */
    fun results(arr: JSONArray?): List<Result> {
        val out = LinkedHashMap<String, Result>()
        for (i in 0 until (arr?.length() ?: 0)) {
            if (out.size >= MAX_RESULTS) break
            val o = arr?.optJSONObject(i) ?: continue
            val url = unwrapUrl(o.optString("url")) ?: continue
            val title = clean(o.optString("title"), MAX_TITLE)
            val key = "$url|$title"
            if (title.isEmpty() || key in out) continue
            out[key] = Result(url, title, clean(o.optString("snippet"), MAX_SNIPPET))
        }
        return out.values.toList()
    }

    /**
     * Body for `POST /v2/research/hints` from the extractor's output; null when the page had nothing to send
     * (no overview and no results) or the output is not valid.
     */
    fun hintsBody(task: String, extracted: String?): String? {
        val o = runCatching { JSONObject(extracted ?: return null) }.getOrNull() ?: return null
        val overview = clean(o.optString("overview"), MAX_OVERVIEW)
        val results = results(o.optJSONArray("results")).toMutableList()
        if (overview.isEmpty() && results.isEmpty()) return null
        fun build() = JSONObject()
            .put("task", task)
            .put("source", "app-google")
            .put("overview", overview)
            .put("results", JSONArray(results.map { JSONObject().put("url", it.url).put("title", it.title).put("snippet", it.snippet) }))
            .toString()
        var body = build()
        while (body.toByteArray(Charsets.UTF_8).size > MAX_BODY_BYTES && results.isNotEmpty()) {
            results.removeAt(results.lastIndex)
            body = build()
        }
        return body
    }

    /** JS that tells the page how the search ended. */
    fun doneScript(task: String, ok: Boolean): String =
        "window.dgResearchDone && window.dgResearchDone(${JSONObject.quote(task)}, $ok)"

    /**
     * Runs in the Google page only when the reader taps Send. Reads what is visible: the AI Overview (if shown) and
     * the organic results; ads (#tads) are outside #search and are not read.
     */
    val EXTRACTOR = """
(function () {
  function txt(e) { return ((e && e.innerText) || '').replace(/\s+/g, ' ').trim(); }
  function real(href) {
    try {
      var u = new URL(href, location.href);
      if (/(^|\.)google\.[a-z.]+$/.test(u.hostname) && u.pathname === '/url') return u.searchParams.get('q') || u.searchParams.get('url') || '';
      return u.href;
    } catch (e) { return ''; }
  }
  var overview = '';
  var heads = Array.prototype.slice.call(document.querySelectorAll('h1,h2,h3,[role=heading],div,span'))
    .filter(function (h) { return h.children.length <= 2 && /^AI Overview$/i.test(txt(h)); });
  for (var i = 0; i < heads.length && !overview; i++) {
    var box = heads[i];
    for (var up = 0; up < 8 && box.parentElement; up++) {
      box = box.parentElement;
      var t = txt(box);
      if (t.length > 200) { overview = t.replace(/^AI Overview\s*/i, ''); break; }
    }
  }
  overview = overview.slice(0, $MAX_OVERVIEW);
  var root = document.querySelector('#search') || document.querySelector('#rso') || document.body;
  var seen = {}, results = [];
  var links = root.querySelectorAll('a[href]');
  for (var j = 0; j < links.length && results.length < $MAX_RESULTS; j++) {
    var a = links[j], h = a.querySelector('h3, [role=heading]');
    if (!h) continue;
    var href = real(a.getAttribute('href') || '');
    var host = '';
    try { host = new URL(href).hostname; } catch (e) {}
    if (!host || /(^|\.)google\.[a-z.]+$/.test(host)) {
      // Mobile results link through an opaque /goto; the visible site address is the best real target.
      var c = a.querySelector('cite, [role=text]');
      var shown = txt(c).split('›')[0].trim();
      if (shown && !/^https?:\/\//i.test(shown)) shown = 'https://' + shown;
      href = /^https?:\/\/[^\s\/]+\.[^\s\/]+/i.test(shown) ? real(shown) : '';
    }
    var title = txt(h);
    if (!href || seen[href + '|' + title]) continue;
    seen[href + '|' + title] = 1;
    var block = a.closest('div.g, div.MjjYud, div[data-hveid]') || a.parentElement;
    var sn = block && block.querySelector('[data-sncf], .VwiC3b, [style*="-webkit-line-clamp"]');
    var snippet = sn ? txt(sn) : txt(block).replace(txt(a), '').trim();
    results.push({ url: href, title: title, snippet: snippet.slice(0, 500) });
  }
  var q = '';
  try { q = new URL(location.href).searchParams.get('q') || ''; } catch (e) {}
  return JSON.stringify({ overview: overview, results: results, page: { q: q, url: location.href } });
})()
""".trimIndent()
}
