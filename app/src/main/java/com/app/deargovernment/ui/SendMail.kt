package com.app.deargovernment.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.app.deargovernment.R
import com.app.deargovernment.data.Api
import com.app.deargovernment.data.MailComposer
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.RideSummary
import java.io.File
import kotlin.concurrent.thread

class PreparedMail(
    val mail: MailComposer.Mail,
    val attachments: List<File>,
    val resolved: Boolean,
    val attachmentsNote: String = "CSVs, ride map and mark photos",
)

/**
 * Every office for the points (`/v2/bill/recipients`), fetched alongside the authority lookup.
 * Null when offline, slow or not available; the mail is then composed exactly as before.
 */
private class BillLookup(points: List<MailComposer.Point>) {
    @Volatile private var result: MailComposer.Bill? = null
    private val worker = thread(name = "bill-recipients", isDaemon = true) {
        result = try {
            val r = Api.request("POST", "/v2/bill/recipients", MailComposer.billRequestBody(points).toString(), timeoutMs = 12_000)
            if (r.ok) MailComposer.parseBill(r.json()) else null
        } catch (e: Exception) {
            null
        }
    }

    fun await(): MailComposer.Bill? {
        worker.join(13_000)
        return result
    }
}

/** One-point authority lookup + single-pothole complaint for a Home report. Call off the main thread. */
fun prepareReportMail(context: Context, report: PotholeReport): PreparedMail {
    val points = listOf(MailComposer.Point(report.lat, report.lon))
    val bill = BillLookup(points)
    var lookup = MailComposer.fallback(Prefs.defaultAuthority)
    try {
        val r = Api.request("POST", "/v1/authority/batch", MailComposer.requestBody(points).toString(), timeoutMs = 12_000)
        if (r.ok) {
            val json = r.json()
            json.optJSONArray("results")?.optJSONObject(0)?.optJSONObject("default")?.let { Prefs.defaultAuthority = it.toString() }
            lookup = MailComposer.parseBatch(json, points, Prefs.defaultAuthority)
        }
    } catch (e: Exception) {
        // Offline, slow or no backend in this build: the default authority is used.
    }
    lookup = MailComposer.withBill(lookup, bill.await())
    val mail = MailComposer.composeReport(report, lookup, context.getString(R.string.app_name), context.packageName)
    val files = listOfNotNull(report.photo?.let { RideStore.file(it) }).filter { it.exists() && it.length() > 0 }
    return PreparedMail(mail, files, lookup.resolved, "the pothole photo")
}

/** Network + disk work for "Send mail to authorities". Call off the main thread. */
fun prepareMail(context: Context, ride: RideSummary): PreparedMail {
    val points = MailComposer.points(ride)
    var lookup = MailComposer.fallback(Prefs.defaultAuthority)
    if (points.isNotEmpty()) {
        val bill = BillLookup(points)
        try {
            val r = Api.request("POST", "/v1/authority/batch", MailComposer.requestBody(points).toString(), timeoutMs = 12_000)
            if (r.ok) {
                val json = r.json()
                json.optJSONArray("results")?.optJSONObject(0)?.optJSONObject("default")?.let { Prefs.defaultAuthority = it.toString() }
                lookup = MailComposer.parseBatch(json, points, Prefs.defaultAuthority)
            }
        } catch (e: Exception) {
            // Offline or slow: the default authority is used.
        }
        lookup = MailComposer.withBill(lookup, bill.await())
    }
    val mail = MailComposer.compose(ride, lookup, context.getString(R.string.app_name), context.packageName)
    val files = buildList {
        add(RideStore.file(ride.motionCsv))
        add(RideStore.file(ride.locationCsv))
        RideMapRenderer.renderPng(context, ride)?.let { add(it) }
        ride.marks.forEach { m -> m.photo?.let { add(RideStore.file(it)) } }
    }.filter { it.exists() && it.length() > 0 }
    return PreparedMail(mail, files, lookup.resolved)
}

fun launchMail(context: Context, p: PreparedMail) {
    val uris = ArrayList<Uri>(p.attachments.mapNotNull { f ->
        runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", f) }.getOrNull()
    })
    val send = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
        type = "message/rfc822"
        putExtra(Intent.EXTRA_EMAIL, p.mail.to.toTypedArray())
        putExtra(Intent.EXTRA_CC, p.mail.cc.toTypedArray())
        putExtra(Intent.EXTRA_SUBJECT, p.mail.subject)
        putExtra(Intent.EXTRA_TEXT, p.mail.body)
        if (uris.size > 1) putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris) else if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0])
        if (uris.isNotEmpty()) {
            clipData = ClipData.newRawUri("attachments", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    try {
        context.startActivity(Intent(send).apply { selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")) })
        return
    } catch (e: ActivityNotFoundException) {
        // Some mail apps reject SEND_MULTIPLE through a selector; target them by package instead.
    }
    val mailApps = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0)
        .map { it.activityInfo.packageName }.distinct()
    val targeted = mailApps.map { Intent(send).setPackage(it) }
    try {
        when {
            targeted.size == 1 -> context.startActivity(targeted[0])
            targeted.size > 1 -> context.startActivity(
                Intent.createChooser(targeted[0], "Send mail").putExtra(Intent.EXTRA_INITIAL_INTENTS, targeted.drop(1).toTypedArray()),
            )
            else -> context.startActivity(Intent.createChooser(send, "Send mail"))
        }
    } catch (e: ActivityNotFoundException) {
        try {
            context.startActivity(Intent.createChooser(send, "Send mail"))
        } catch (e: ActivityNotFoundException) {
            android.widget.Toast.makeText(context, "No email app found", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
fun MailProgressDialog() {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Send mail to authorities", style = Type.Headline) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = Palette.Ink, modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                Text("Finding who maintains these roads…", style = Type.Sub, color = Palette.Ink)
            }
        },
        confirmButton = {},
        containerColor = Palette.Paper,
    )
}

@Composable
fun MailPreviewDialog(p: PreparedMail, onSend: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ready to send", style = Type.Headline) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("To", p.mail.to.joinToString(", ").ifEmpty { "(add a recipient in your email app)" })
                if (p.mail.cc.isNotEmpty()) Field("CC", p.mail.cc.joinToString(", "))
                Field("Subject", p.mail.subject)
                HorizontalDivider(color = Palette.Line)
                Text("Who maintains these roads", style = Type.CaptionBold, color = Palette.Muted)
                p.mail.authorities.forEach { a ->
                    Column {
                        Text(a.name, style = Type.SubMedium, color = Palette.Ink)
                        if (a.roads.isNotEmpty()) Text(a.roads.joinToString(", "), style = Type.Caption, color = Palette.Muted)
                    }
                }
                if (p.mail.offices.isNotEmpty()) {
                    Text("Offices for these potholes (listed in the mail)", style = Type.CaptionBold, color = Palette.Muted)
                    p.mail.offices.forEach { o ->
                        Column {
                            Text(listOf(o.label.ifEmpty { o.role }, o.org).filter { it.isNotEmpty() }.distinct().joinToString(", "), style = Type.SubMedium, color = Palette.Ink)
                            val line = listOf(o.person, o.email.ifEmpty { o.phone }, if (o.points == 1) "1 pothole" else "${o.points} potholes")
                                .filter { it.isNotEmpty() }.joinToString(" · ")
                            Text(line, style = Type.Caption, color = Palette.Muted)
                        }
                    }
                }
                if (!p.resolved) {
                    Text(
                        "Couldn’t reach the road lookup, so this is addressed to the ministry by default.",
                        style = Type.Caption, color = Palette.Rec,
                    )
                }
                Text(
                    if (p.attachments.isEmpty()) "No attachments." else "${p.attachments.size} attachments: ${p.attachmentsNote}.",
                    style = Type.Caption, color = Palette.Muted,
                )
            }
        },
        confirmButton = { TextButton(onClick = onSend) { Text("Open in email app", color = Palette.Ink) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.Muted) } },
        containerColor = Palette.Paper,
    )
}

@Composable
private fun Field(label: String, value: String) {
    Column {
        Text(label, style = Type.CaptionBold, color = Palette.Muted)
        Text(value, style = Type.Footnote, color = Palette.Ink)
    }
}
