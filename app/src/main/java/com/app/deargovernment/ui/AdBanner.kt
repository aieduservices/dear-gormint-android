package com.app.deargovernment.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.google.android.gms.ads.AdListener
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.app.deargovernment.BuildConfig
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import java.util.concurrent.atomic.AtomicBoolean

/** Real ads only with real AdMob IDs; debug builds show Google's test banner. */
val adsEnabled: Boolean get() = BuildConfig.ADMOB_LIVE || BuildConfig.ADS_DEBUG

private val started = AtomicBoolean(false)

/** True once the ad SDK has finished starting; the banner waits for it so app start is never held up. */
private val ready = mutableStateOf(false)

fun startAds(context: Context) {
    if (adsEnabled && started.compareAndSet(false, true)) {
        val app = context.applicationContext
        Thread {
            MobileAds.initialize(app) { Handler(Looper.getMainLooper()).post { ready.value = true } }
        }.start()
    }
}

/** How long the banner stays after its ad appears, and how long it stays away before the next Home visit shows one. */
internal const val SHOW_MS = 30_000L
internal const val PAUSE_MS = 120_000L

/** An ad that has neither loaded nor failed by then counts as "no ad". */
internal const val NO_AD_MS = 20_000L
private var hiddenAt = 0L

/** When the AdMob banner last went away after its 30 seconds; the separate promo window starts then. */
internal val adHiddenAt = mutableStateOf(0L)

internal fun mayShow(now: Long, lastHidden: Long) = lastHidden == 0L || now - lastHidden >= PAUSE_MS

/**
 * One anchored adaptive banner (about 50 dp tall), full width, for the bottom of the Home screen.
 * It collapses 30 seconds after the ad appears and returns on a later Home visit, at most every 2 minutes.
 */
@Composable
fun AdBanner() {
    if (!adsEnabled || !ready.value) return
    var shown by remember { mutableStateOf(mayShow(SystemClock.elapsedRealtime(), hiddenAt)) }
    var loaded by remember { mutableStateOf(false) }
    var noAd by remember { mutableStateOf(false) }
    LaunchedEffect(loaded) {
        if (loaded) {
            delay(SHOW_MS)
            hiddenAt = SystemClock.elapsedRealtime()
            adHiddenAt.value = hiddenAt
            shown = false
        }
    }
    // No ad from AdMob (no fill / error), or none within NO_AD_MS: hide the empty box so the promo window can follow.
    LaunchedEffect(noAd) {
        if (!noAd) delay(NO_AD_MS)
        if (!loaded) {
            hiddenAt = SystemClock.elapsedRealtime()
            adHiddenAt.value = hiddenAt
            shown = false
        }
    }
    if (!shown) return
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxWidth().background(Palette.Paper)) {
        val width = maxWidth.value.toInt()
        val size = remember(width) { AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, width) }
        val view = remember(width) {
            AdView(context).apply {
                adUnitId = BuildConfig.ADMOB_BANNER
                setAdSize(size)
                adListener = object : AdListener() {
                    override fun onAdLoaded() {
                        loaded = true
                    }
                    override fun onAdFailedToLoad(error: com.google.android.gms.ads.LoadAdError) {
                        noAd = true
                    }
                }
                loadAd(AdRequest.Builder().build())
            }
        }
        DisposableEffect(view) { onDispose { view.destroy() } }
        AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(size.height.dp).testTag("adBanner"))
    }
}

/**
 * A separate window after the AdMob banner: once the banner hides, the promo shows for `houseSeconds`
 * (from app-config.json), then goes away. It never touches or replaces the AdMob banner.
 */
@androidx.compose.runtime.Composable
fun PromoAfterAd() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val cfg by com.app.deargovernment.data.AppConfigStore.config.collectAsState()
    val hidAt = adHiddenAt.value
    if (hidAt == 0L || !cfg.rotation.house) return
    val untilMs = hidAt + cfg.rotation.houseSeconds * 1000L
    var visible by remember(hidAt) { mutableStateOf(android.os.SystemClock.elapsedRealtime() < untilMs) }
    if (!visible) return
    val choice = remember(hidAt) { chooseHousePromo(context, cfg, com.app.deargovernment.data.AppConfigStore.lastPromoId) } ?: return
    LaunchedEffect(hidAt) {
        com.app.deargovernment.data.AppConfigStore.lastPromoId = choice.promo.id
        delay((untilMs - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
        visible = false
    }
    HousePromo(choice)
}
