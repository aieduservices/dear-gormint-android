package com.app.deargovernment.research

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.app.deargovernment.BuildConfig
import com.app.deargovernment.ui.DearTheme
import com.app.deargovernment.ui.Palette
import com.app.deargovernment.ui.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/**
 * A visible Google search for one research task. Nothing is read or sent unless the reader taps Send; then the
 * visible AI Overview and organic results go to the API as hints. This WebView has no app bridge.
 */
class ResearchActivity : ComponentActivity() {
    private var web: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val task = intent.getStringExtra(EXTRA_TASK)
        val query = intent.getStringExtra(EXTRA_QUERY)
        if (task == null || query == null) return finish()
        setContent { DearTheme { Screen(task, query) } }
    }

    override fun onDestroy() {
        web?.apply {
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        web = null
        super.onDestroy()
    }

    private fun done(task: String, ok: Boolean) {
        setResult(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, Intent().putExtra(EXTRA_TASK, task).putExtra(EXTRA_OK, ok))
        finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWeb(onPage: (String?) -> Unit, onProgress: (Int) -> Unit): WebView = WebView(this).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                return scheme != "https" && scheme != "http"
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onPage(url)
            override fun onPageFinished(view: WebView, url: String?) = onPage(url)
        }
        webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
        }
    }

    @androidx.compose.runtime.Composable
    private fun Screen(task: String, query: String) {
        var url by remember { mutableStateOf<String?>(null) }
        val progress = remember { mutableIntStateOf(0) }
        var sending by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        val view = remember {
            createWeb({ url = it }, { progress.intValue = it }).also {
                web = it
                it.loadUrl(Research.searchUrl(query))
            }
        }
        BackHandler { if (view.canGoBack()) view.goBack() else done(task, false) }
        val onGoogle = Research.isGoogleSearch(url)

        Column(Modifier.fillMaxSize().background(Palette.Paper).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("🔎 $query", style = Type.SubMedium, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val p = progress.intValue
            if (p in 1..99) {
                LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Palette.Rec)
            } else {
                HorizontalDivider(color = Palette.Line)
            }
            AndroidView(
                factory = {
                    view.also {
                        (it.parent as? ViewGroup)?.removeView(it)
                        it.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            HorizontalDivider(color = Palette.Line)
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(
                    note ?: if (onGoogle) "Send what's on this page to help verify" else "Go back to the Google results to send them",
                    style = Type.SubMedium, color = Palette.Ink,
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { done(task, false) }, enabled = !sending, modifier = Modifier.testTag("researchCancel")) {
                        Text("Cancel", color = Palette.Ink)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            sending = true
                            note = "Sending…"
                            scope.launch {
                                val extracted = extract(view)
                                val body = Research.hintsBody(task, extracted)
                                if (body == null) {
                                    note = "Nothing to send on this page. Try another search."
                                    sending = false
                                    return@launch
                                }
                                val ok = withContext(Dispatchers.IO) { post(body) }
                                if (ok) {
                                    done(task, true)
                                } else {
                                    note = "Could not send. Check your connection and try again."
                                    sending = false
                                }
                            }
                        },
                        enabled = onGoogle && !sending && BuildConfig.API_BASE.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.Rec),
                        modifier = Modifier.testTag("researchSend"),
                    ) { Text("Send") }
                }
            }
        }
    }

    private suspend fun extract(view: WebView): String? = suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(Research.EXTRACTOR) { value ->
            // evaluateJavascript hands back the returned string JSON-encoded.
            val s = runCatching { JSONArray("[$value]").optString(0, "") }.getOrNull()?.takeIf { it.isNotEmpty() && it != "null" }
            if (cont.isActive) cont.resume(s)
        }
    }

    /** No device or account identity is sent with hints. */
    private fun post(body: String): Boolean = runCatching {
        val conn = URL(BuildConfig.API_BASE + "/v2/research/hints").openConnection() as HttpURLConnection
        try {
            val bytes = body.toByteArray(Charsets.UTF_8)
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    /** Opens the screen for a request; the result says which task finished and whether hints were sent. */
    class Contract : ActivityResultContract<Research.Request, Pair<String, Boolean>?>() {
        override fun createIntent(context: Context, input: Research.Request): Intent =
            Intent(context, ResearchActivity::class.java).putExtra(EXTRA_TASK, input.task).putExtra(EXTRA_QUERY, input.query)

        override fun parseResult(resultCode: Int, intent: Intent?): Pair<String, Boolean>? {
            val task = intent?.getStringExtra(EXTRA_TASK) ?: return null
            return task to (resultCode == Activity.RESULT_OK && intent.getBooleanExtra(EXTRA_OK, false))
        }
    }

    companion object {
        private const val EXTRA_TASK = "task"
        private const val EXTRA_QUERY = "query"
        private const val EXTRA_OK = "ok"
    }
}
