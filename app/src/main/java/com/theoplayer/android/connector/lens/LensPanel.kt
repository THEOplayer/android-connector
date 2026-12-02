package com.theoplayer.android.connector.lens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keys of a Lens JSON report, as registered in the OptiView Lens data spec. */
private object LensKey {
    /** The event: `ps` for a play state change, `ce` for a custom event. */
    const val EVENT = "e"
    /** The play state of a `ps` report. */
    const val STATE = "sta"
    /** The name of a `ce` report. */
    const val CUSTOM_EVENT_NAME = "cen"
    const val SEQUENCE_NUMBER = "sn"
    /** The namespace of the handle that sent the report. */
    const val NAMESPACE = "ns"
    /** Epoch milliseconds. */
    const val TIMESTAMP = "ts"
    /** The CMCD version. */
    const val VERSION = "v"
    const val SESSION_ID = "sid"
    const val CONTENT_ID = "cid"
    const val STREAM_FORMAT = "sf"
    /** The user ID Lens generates for the device. */
    const val USER_ID = "u"
    const val PLATFORM = "p"
    const val OS_NAME = "os"
    const val OS_VERSION = "osv"
    const val DEVICE_CLASS = "dc"
    const val HOSTNAME = "h"
}

/** Keys every report carries, left out of the per-report line; the session ones are shown above the list. */
private val ENVELOPE = with(LensKey) {
    setOf(
        EVENT, STATE, CUSTOM_EVENT_NAME, SEQUENCE_NUMBER, NAMESPACE, TIMESTAMP, VERSION, SESSION_ID, CONTENT_ID,
        STREAM_FORMAT, USER_ID, PLATFORM, OS_NAME, OS_VERSION, DEVICE_CLASS, HOSTNAME,
    )
}

private val TIME = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)

private fun JSONObject.event(): String =
    when (val e = optString(LensKey.EVENT)) {
        "ps" -> "ps:${optString(LensKey.STATE)}"
        "ce" -> "ce:${optString(LensKey.CUSTOM_EVENT_NAME)}"
        else -> e
    }

private fun value(value: Any?): String =
    when (value) {
        is JSONArray -> (0 until value.length()).joinToString(",") { value(value.get(it)) }
        is JSONObject -> if (value.has("value")) value(value.get("value")) else value.toString()
        else -> value.toString()
    }

private fun LensReport.line(): String {
    val keys = json.keys().asSequence().filter { it !in ENVELOPE }.joinToString(" ") { "$it=${value(json.get(it))}" }
    return "${TIME.format(Date(receivedAt))} ${json.optString(LensKey.NAMESPACE)} ${json.event()} #${json.optInt(LensKey.SEQUENCE_NUMBER)}  $keys"
}

/**
 * What the demo sends to Lens, received in the app, with the scenario runner.
 */
@Composable
fun LensPanel(
    reports: List<LensReport>,
    scenarioStatus: String?,
    scenarioRunning: Boolean,
    onRunScenario: () -> Unit,
    onStopScenario: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(horizontal = 8.dp)) {
        Text("Lens", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (scenarioRunning) {
                TextButton(onClick = onStopScenario) { Text("Stop scenario") }
            } else {
                TextButton(onClick = onRunScenario) { Text("Run scenario") }
            }
            TextButton(onClick = onClear) { Text("Clear") }
            Spacer(Modifier.width(4.dp))
            Text(scenarioStatus.orEmpty(), style = MaterialTheme.typography.bodySmall)
        }
        val last = reports.firstOrNull()?.json
        Text(
            text = if (last == null) "No reports yet: Lens reports from the first play request on a source." else
                "sid ${last.optString(LensKey.SESSION_ID)}\ncid ${last.optString(LensKey.CONTENT_ID)}  sf ${last.optString(LensKey.STREAM_FORMAT)}  ${reports.size} reports",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        LazyColumn(Modifier.fillMaxWidth()) {
            items(reports) { report ->
                Text(report.line(), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
            }
        }
    }
}
