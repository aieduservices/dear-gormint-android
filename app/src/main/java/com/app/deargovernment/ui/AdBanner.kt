package com.app.deargovernment.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.app.deargovernment.BuildConfig
import com.app.deargovernment.data.AppConfigStore
import com.app.deargovernment.promo.Rotations
import com.app.deargovernment.promo.Slot
import com.app.deargovernment.promo.SlotEvent
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import kotlinx.coroutines.delay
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

/** A banner that has neither loaded nor failed by then counts as "no ad". */
internal const val LOAD_TIMEOUT_MS = 30_000L

/** With no ad and no promo to fill in, AdMob is asked again after this long (a fresh banner each time). */
internal const val RETRY_MS = 30_000L

/** When the slot last went away after showing something; it stays away for the configured pause. */
private var hiddenAt = 0L

/**
 * The Home slot above the bottom tabs. Each visit (after the pause) runs one window: the AdMob anchored banner for
 * `admobSeconds` after it loads, then a house promo for `houseSeconds`, then nothing until a later visit at least
 * `pauseSeconds` later. Without an ad (no fill, error, ads off) the promo shows instead. Times and switches come from
 * [AppConfigStore]; the two are never on screen together.
 */
@Composable
fun AdBanner() {
    val context = LocalContext.current
    val cfg by AppConfigStore.config.collectAsState()
    val r = cfg.rotation
    val admobAvailable = adsEnabled
    // Wait for the ad SDK when an ad may show, so a promo never jumps in ahead of a banner that is about to load.
    if (r.admob && admobAvailable && !ready.value) return
    val choice = remember { chooseHousePromo(context, cfg, AppConfigStore.lastPromoId) }
    var slot by remember {
        mutableStateOf(Rotations.start(SystemClock.elapsedRealtime(), hiddenAt, r, admobAvailable, choice != null))
    }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Each AdMob attempt gets a fresh banner; adShown records whether this visit has shown an ad yet.
    var attempt by remember { mutableStateOf(0) }
    var adShown by remember { mutableStateOf(false) }
    val admobOn = r.admob && admobAvailable

    fun go(event: SlotEvent) {
        val next = Rotations.next(slot, event, r, choice != null, admobOn, adShown)
        if (next == Slot.NONE && slot != Slot.NONE) hiddenAt = SystemClock.elapsedRealtime()
        if (next == Slot.ADMOB) {
            loaded = false
            failed = false
            attempt++
        }
        slot = next
    }

    LaunchedEffect(slot, loaded, failed, attempt) {
        when (slot) {
            Slot.ADMOB -> when {
                failed -> {
                    // Nothing to fill in: wait before asking AdMob again, rather than hammering it.
                    if (!(r.house && choice != null)) delay(RETRY_MS)
                    go(SlotEvent.ADMOB_FAILED)
                }
                loaded -> {
                    adShown = true
                    delay(Rotations.durationMs(Slot.ADMOB, r))
                    go(SlotEvent.ADMOB_DONE)
                }
                else -> {
                    delay(LOAD_TIMEOUT_MS)
                    failed = true
                }
            }
            Slot.HOUSE -> {
                AppConfigStore.lastPromoId = choice?.promo?.id
                delay(Rotations.durationMs(Slot.HOUSE, r))
                go(SlotEvent.HOUSE_DONE)
            }
            Slot.NONE -> Unit
        }
    }

    when (slot) {
        Slot.ADMOB -> androidx.compose.runtime.key(attempt) {
            AdMobBanner(loaded = loaded, onLoaded = { loaded = true }, onFailed = { failed = true })
        }
        Slot.HOUSE -> choice?.let { HousePromo(it) }
        Slot.NONE -> Unit
    }
}

/** One anchored adaptive banner (about 50 dp tall), full width; no height until its ad arrives. Leaving composition destroys the AdView. */
@Composable
private fun AdMobBanner(loaded: Boolean, onLoaded: () -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxWidth().background(Palette.Paper)) {
        val width = maxWidth.value.toInt()
        val size = remember(width) { AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, width) }
        val view = remember(width) {
            AdView(context).apply {
                adUnitId = BuildConfig.ADMOB_BANNER
                setAdSize(size)
                adListener = object : AdListener() {
                    override fun onAdLoaded() = onLoaded()
                    override fun onAdFailedToLoad(error: LoadAdError) = onFailed()
                }
                loadAd(AdRequest.Builder().build())
            }
        }
        DisposableEffect(view) { onDispose { view.destroy() } }
        AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(size.height.dp).testTag("adBanner"))
    }
}
