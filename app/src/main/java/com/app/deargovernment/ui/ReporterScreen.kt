package com.app.deargovernment.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import com.app.deargovernment.notify.PostUpdates
import com.app.deargovernment.research.Research
import com.app.deargovernment.research.ResearchActivity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.app.deargovernment.BuildConfig
import java.io.File
import java.net.URI

const val REPORTER_URL = "https://deargormint.com/next#/videos"
const val CREATE_POST_URL = "https://deargormint.com/next#/report-video"
const val MAP_URL = "https://deargormint.com/map"
private val REPORTER_HOSTS = setOf("deargormint.com", "www.deargormint.com")
private val BRIDGE_ORIGINS = setOf("https://deargormint.com", "https://www.deargormint.com")
private val GOOGLE_CLIENT = Regex("^[0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com$")

/** The page asks for Google sign-in with its OAuth web client ID; anything else is ignored. */
internal fun googleClientIdFrom(message: String?): String? {
    val json = runCatching { JSONObject(message ?: return null) }.getOrNull() ?: return null
    if (json.optString("type") != "google-sign-in") return null
    return json.optString("clientId").takeIf { GOOGLE_CLIENT.matches(it) }
}
private const val MAX_CLIP_BYTES = 29L * 1024 * 1024
private const val MAX_CLIP_SECONDS = 180

/** Web links open inside the app's own tab (never in an outside browser); mail, phone and app links go to the phone's apps. */
internal fun staysInReporter(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) && !uri.host.isNullOrEmpty()
}

/** Only our own site may ask for the phone's location (the map's "use my location"). */
internal fun isOwnSite(url: String?): Boolean {
    val uri = runCatching { URI(url ?: return false) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) && uri.host?.lowercase() in REPORTER_HOSTS
}

/**
 * Holds one tab's WebView for the lifetime of the activity, so switching between the ride
 * screens and the web tabs keeps each page, scroll position and sign-in exactly as they were.
 */
@Stable
class ReporterState(internal val startUrl: String, internal val name: String) {
    internal var web: WebView? = null
    private var pendingUrl: String? = null
    internal var pending: ValueCallback<Array<Uri>>? = null
    internal var chooser: ((WebChromeClient.FileChooserParams) -> Boolean)? = null
    internal var customCallback: WebChromeClient.CustomViewCallback? = null
    internal var clipUri: Uri? = null
    internal val progress = mutableIntStateOf(0)
    internal val failed = mutableStateOf(false)
    internal val custom = mutableStateOf<View?>(null)
    /** Asks Android for location when the page wants it ("Use my current location"); set by the screen. */
    internal var askLocation: ((done: (Boolean) -> Unit) -> Unit)? = null
    internal var locationDone: ((Boolean) -> Unit)? = null
    /** Asks for the notification permission (Android 13+) the first time the page follows a post; set by the screen. */
    internal var askNotifications: (() -> Unit)? = null
    /** Opens the research screen for a DGApp.research request; set by the screen. */
    internal var openResearch: ((Research.Request) -> Unit)? = null
    /** Task of the research screen currently open (one at a time). */
    internal var researchTask: String? = null
    private val scope = MainScope()
    private var signIn: Job? = null

    /** Shows the phone's Google account picker and replies to the page with an ID token (or why not). */
    internal fun googleSignIn(context: Context, clientId: String, reply: (String) -> Unit) {
        if (signIn?.isActive == true) return
        signIn = scope.launch {
            val answer = JSONObject()
            try {
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(GetSignInWithGoogleOption.Builder(clientId).build())
                    .build()
                val credential = CredentialManager.create(context).getCredential(context, request).credential
                if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    answer.put("idToken", GoogleIdTokenCredential.createFrom(credential.data).idToken)
                } else {
                    answer.put("error", "Google sign-in did not return an account.")
                }
            } catch (e: GetCredentialCancellationException) {
                answer.put("cancelled", true).put("error", "Google sign-in was cancelled.")
            } catch (e: NoCredentialException) {
                answer.put("error", "No Google account on this phone. Add one in Settings, or use email.")
            } catch (e: GetCredentialException) {
                answer.put("error", "Google sign-in did not work. Try again, or use email.")
            } catch (e: Exception) {
                answer.put("error", "Google sign-in did not work. Try again, or use email.")
            }
            reply(answer.toString())
        }
    }

    /** Handles system back inside the tab. Returns false when the caller should leave the tab. */
    fun back(): Boolean {
        if (custom.value != null) {
            customCallback?.onCustomViewHidden()
            return true
        }
        val web = web ?: return false
        if (web.canGoBack()) {
            web.goBack()
            return true
        }
        return false
    }

    fun pause() {
        web?.apply {
            evaluateJavascript("document.querySelectorAll('video').forEach(function(v){v.pause()})", null)
            onPause()
        }
    }

    fun resume() {
        web?.onResume()
    }

    /** Shows [url] in this tab, now or as soon as the tab is first opened. */
    fun go(url: String) {
        val web = web
        if (web == null) pendingUrl = url else web.loadUrl(url)
    }

    internal fun takeUrl(): String = (pendingUrl ?: startUrl).also { pendingUrl = null }

    fun destroy() {
        scope.cancel()
        pending?.onReceiveValue(null)
        pending = null
        chooser = null
        web?.apply {
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        web = null
    }

    internal fun deliver(result: Array<Uri>?) {
        pending?.onReceiveValue(result)
        pending = null
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createReporterWeb(context: Context, state: ReporterState): WebView = WebView(context).apply {
    if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.userAgentString = settings.userAgentString + " DearGormintApp/" + BuildConfig.VERSION_NAME
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    // Only deargormint.com pages get the bridge; other sites opened in the tab never see it.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        WebViewCompat.addWebMessageListener(this, "DearGormintApp", BRIDGE_ORIGINS) { view, message, _, isMainFrame, reply ->
            val clientId = googleClientIdFrom(message.data)
            if (isMainFrame && clientId != null) state.googleSignIn(view.context, clientId) { reply.postMessage(it) }
        }
    }
    // window.DGApp.watch(...) from the Feed page: which posts to check for updates in the background.
    addJavascriptInterface(PostBridge(this, state), "DGApp")
    setBackgroundColor(android.graphics.Color.parseColor("#101214"))
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (!request.isForMainFrame || staysInReporter(url)) return false
            runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            state.failed.value = false
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) state.failed.value = true
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            state.progress.intValue = newProgress
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            state.deliver(null)
            state.pending = callback
            if (state.chooser?.invoke(params) != true) state.deliver(null)
            return true
        }

        // The app holds no camera permission; the page then falls back to the phone's camera app.
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) {
            if (!isOwnSite(origin)) return callback.invoke(origin, false, false)
            val has = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
            val ask = state.askLocation
            when {
                has -> callback.invoke(origin, true, false)
                ask != null -> ask { granted -> callback.invoke(origin, granted, false) }
                else -> callback.invoke(origin, false, false)
            }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            state.customCallback = callback
            state.custom.value = view
        }

        override fun onHideCustomView() {
            state.customCallback = null
            state.custom.value = null
        }
    }
    loadUrl(state.takeUrl())
}

/**
 * `window.DGApp` in the tab's pages. Calls run on a background thread; they are handled on the main thread and only
 * while the main frame shows https://deargormint.com, so other sites opened in the tab cannot use it.
 */
internal class PostBridge(private val web: WebView, private val state: ReporterState) {
    @JavascriptInterface
    fun watch(json: String?) {
        if (json == null || json.length > 100_000) return
        web.post {
            if (!isOwnSite(web.url)) return@post
            val context = web.context.applicationContext
            val ask = state.askNotifications
            if (PostUpdates.watch(context, json) && ask != null && PostUpdates.shouldAskPermission(context)) ask()
        }
    }

    /** Opens the visible Google search for one research task; one task per tap, ignored while one is open. */
    @JavascriptInterface
    fun research(json: String?) {
        if (json == null || json.length > 10_000) return
        web.post {
            if (!isOwnSite(web.url)) return@post
            val request = Research.parseRequest(json) ?: return@post
            state.openResearch?.invoke(request)
        }
    }
}

private fun newClipFile(context: Context): File {
    val dir = File(context.cacheDir, "videos").apply { mkdirs() }
    val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    dir.listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
    return File(dir, "clip-${System.currentTimeMillis()}.mp4")
}

@Composable
fun ReporterScreen(state: ReporterState, contentPadding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        state.deliver(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        state.locationDone?.invoke(result.values.any { it })
        state.locationDone = null
    }
    state.askLocation = { done ->
        state.locationDone?.invoke(false)
        state.locationDone = done
        runCatching {
            location.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }.onFailure { state.locationDone?.invoke(false); state.locationDone = null }
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    state.askNotifications = {
        if (Build.VERSION.SDK_INT >= 33) runCatching { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
    val research = rememberLauncherForActivityResult(ResearchActivity.Contract()) { result ->
        val task = result?.first ?: state.researchTask
        state.researchTask = null
        if (task != null) state.web?.evaluateJavascript(Research.doneScript(task, result?.second == true), null)
    }
    state.openResearch = { request ->
        if (state.researchTask == null) {
            state.researchTask = request.task
            runCatching { research.launch(request) }.onFailure { state.researchTask = null }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = state.clipUri
        state.clipUri = null
        state.deliver(if (result.resultCode == Activity.RESULT_OK && uri != null) arrayOf(uri) else null)
    }
    state.chooser = { params ->
        runCatching {
            if (params.isCaptureEnabled && params.acceptTypes.any { it.startsWith("video") }) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", newClipFile(context))
                state.clipUri = uri
                camera.launch(
                    Intent(MediaStore.ACTION_VIDEO_CAPTURE)
                        .putExtra(MediaStore.EXTRA_OUTPUT, uri)
                        .putExtra(MediaStore.EXTRA_SIZE_LIMIT, MAX_CLIP_BYTES)
                        .putExtra(MediaStore.EXTRA_DURATION_LIMIT, MAX_CLIP_SECONDS)
                        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            } else {
                picker.launch(params.createIntent())
            }
            true
        }.getOrDefault(false)
    }
    val web = state.web ?: createReporterWeb(context, state).also { state.web = it }
    val progress by state.progress
    val failed by state.failed
    val custom by state.custom

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Paper)
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, modifier = Modifier.testTag("reporterBack")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Palette.Ink)
                Spacer(Modifier.width(6.dp))
                Text("Home", style = Type.SubMedium, color = Palette.Ink)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { state.failed.value = false; web.reload() }) {
                Icon(Icons.Filled.Refresh, "Reload", tint = Palette.Muted)
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Palette.Rec)
        } else {
            HorizontalDivider(color = Palette.Line)
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                factory = {
                    web.also {
                        (it.parent as? ViewGroup)?.removeView(it)
                        // WRAP_CONTENT (the AndroidView default) gives the page a 0px viewport height.
                        it.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                },
                modifier = Modifier.fillMaxSize().testTag("reporterWeb"),
            )
            if (failed) {
                Column(
                    Modifier.fillMaxSize().background(Palette.Canvas).padding(Layout.Inset),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Can’t reach ${state.name}", style = Type.Headline, color = Palette.Ink)
                    Text("Check your connection and try again. Your rides still work offline.", style = Type.Caption, color = Palette.Muted)
                    TextButton(onClick = { state.failed.value = false; web.reload() }) { Text("Try again", color = Palette.Rec) }
                }
            }
            custom?.let { full ->
                AndroidView(
                    factory = {
                        full.also {
                            (it.parent as? ViewGroup)?.removeView(it)
                            it.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        }
                    },
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                )
            }
        }
    }
}

private val ReporterGradient = Brush.horizontalGradient(listOf(Color(0xFFFFB020), Color(0xFFFF4D8D), Color(0xFF8B5CF6)))

/** Compact, highlighted entry point on the home screen; opens the create-post page in the Feed tab. */
@Composable
fun CitizenReporterButton(onClick: () -> Unit, showNew: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ReporterGradient)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("citizenReporter"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(50)).background(Color(0x33000000)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Add, null, tint = Color.White) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Create post", style = Type.HeadlineBold, color = Color.White)
                if (showNew) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "NEW",
                        style = Type.CaptionBold,
                        color = Palette.Rec,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).padding(horizontal = 7.dp, vertical = 1.dp),
                    )
                }
            }
            Text("News, photo or video · anonymous", style = Type.Caption, color = Color.White)
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Color.White)
    }
}
