package com.app.deargovernment.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.deargovernment.R
import com.app.deargovernment.data.AppConfig
import com.app.deargovernment.data.LastPlace
import com.app.deargovernment.data.Promo
import com.app.deargovernment.promo.Promos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.random.Random

/** A promo chosen for this window, with its text filled for the phone's last known state. */
internal class HouseChoice(val promo: Promo, val filled: Promos.Filled)

/** Only packages listed under <queries> in the manifest are visible; others count as not installed. */
internal fun isInstalled(context: Context, pkg: String): Boolean = try {
    @Suppress("DEPRECATION")
    context.packageManager.getPackageInfo(pkg, 0)
    true
} catch (_: PackageManager.NameNotFoundException) {
    false
}

internal fun chooseHousePromo(context: Context, cfg: AppConfig, lastId: String?): HouseChoice? {
    val place = LastPlace.get()
    val region = Promos.regionFor(place?.lat, place?.lon, cfg.regions)
    val eligible = Promos.eligible(cfg.promos, region, com.app.deargovernment.BuildConfig.VERSION_CODE) { isInstalled(context, it) }
    val promo = Promos.pick(eligible, lastId, Random.nextDouble()) ?: return null
    val filled = Promos.fill(promo, region) ?: return null
    return HouseChoice(promo, filled)
}

private fun openInPlay(context: Context, promo: Promo) {
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Promos.marketUrl(promo.pkg, promo.id))).addFlags(flags))
    } catch (_: ActivityNotFoundException) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Promos.marketUrl(promo.pkg, promo.id, web = true))).addFlags(flags))
        }
    }
}

/** Promo icons: downloaded once with HttpURLConnection, kept for a week in the cache dir, decoded small. */
private object PromoIcons {
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60_000
    private const val MAX_BYTES = 300_000
    private val memory = HashMap<String, Bitmap>()

    suspend fun load(context: Context, url: String): Bitmap? {
        synchronized(memory) { memory[url] }?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "promo-icons").apply { mkdirs() }
                val name = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
                val file = File(dir, name)
                val fresh = file.isFile && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS
                val bytes = if (fresh) file.readBytes() else download(url)?.also { file.writeBytes(it) } ?: file.takeIf { it.isFile }?.readBytes()
                bytes?.let(::decode)?.also { synchronized(memory) { memory[url] = it } }
            }.getOrNull()
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 128) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun download(url: String): ByteArray? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            if (conn.responseCode != 200) return null
            return conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) return null
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Our own app, in the same Home slot as the AdMob banner but never with it. About as tall as the anchored banner,
 * labelled as ours and styled unlike an ad: tinted canvas, top rule, small "From the makers of" line.
 */
@Composable
internal fun HousePromo(choice: HouseChoice) {
    val context = LocalContext.current
    val promo = choice.promo
    var icon by remember(promo.icon) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(promo.icon) { icon = promo.icon?.let { PromoIcons.load(context.applicationContext, it) } }
    var picture by remember(promo.image) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(promo.image) { picture = promo.image?.let { PromoIcons.load(context.applicationContext, it) } }
    val open = { openInPlay(context, promo) }
    Column(Modifier.fillMaxWidth().background(Palette.Canvas).testTag("housePromo")) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Row(
            Modifier.fillMaxWidth().height(56.dp).clickable(onClick = open).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val shape = RoundedCornerShape(8.dp)
            val bmp = icon
            if (bmp != null) {
                Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(40.dp).clip(shape))
            } else {
                Box(Modifier.size(40.dp).clip(shape).background(Palette.Paper).border(1.dp, Palette.Line, shape), contentAlignment = Alignment.Center) {
                    Text(promo.id.take(1).uppercase(), style = Type.SubBold, color = Palette.Muted)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                promo.label?.let { label ->
                    Text(
                        label,
                        style = Type.Caption.copy(fontSize = 10.sp, lineHeight = 12.sp), color = Palette.Muted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    choice.filled.title, style = Type.CaptionBold.copy(fontSize = 14.sp, lineHeight = 17.sp), color = Palette.Ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    choice.filled.text, style = Type.Caption.copy(lineHeight = 14.sp), color = Palette.Muted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            picture?.let {
                Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)))
                Spacer(Modifier.width(8.dp))
            }
            Button(
                onClick = open,
                colors = ButtonDefaults.buttonColors(containerColor = Palette.Ink, contentColor = Palette.Paper),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp).testTag("housePromoCta"),
            ) { Text(promo.cta, style = Type.CaptionBold, maxLines = 1) }
        }
    }
}
