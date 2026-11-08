package app.gamenative.ui.screen.wow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import app.gamenative.ui.theme.WowGold
import app.gamenative.ui.theme.WowMuted
import app.gamenative.ui.theme.WowSubtle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ClassicForeverStatusPanel(
    snapshot: ClassicForeverStatusSnapshot?,
    localBuild: String?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
) {
    var showBuilds by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val feed = snapshot?.feed
    LaunchedEffect(snapshot) {
        now = System.currentTimeMillis()
        while (snapshot?.isCurrent(now) == true) {
            val expiry = snapshot.currentUntil() ?: break
            delay((expiry - now + 1).coerceAtLeast(1))
            now = System.currentTimeMillis()
        }
    }
    val isCurrent = snapshot?.isCurrent(now) == true
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF131D2E).copy(alpha = 0.85f))) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("CLASSIC FOREVER STATUS", fontSize = 13.sp, color = WowGold)
            if (feed != null && !isCurrent) {
                Text("LAST KNOWN · Service status may have changed", fontSize = 12.sp, color = WowMuted)
            }
            Text("Local wowf build: ${localBuild ?: "Unknown"}", fontSize = 12.sp, color = Color(0xFFE2E8F0))
            feed?.realmName?.let { Text("Service: $it", fontSize = 12.sp, color = Color(0xFFE2E8F0)) }
            Text(
                when {
                    feed == null -> "Build admission: No current status data"
                    isCurrent -> when (feed.buildAdmission(localBuild)) {
                        BuildAdmission.ANNOUNCED -> "Build announced by Classic Forever"
                        BuildAdmission.NOT_ANNOUNCED -> "Build not announced by Classic Forever"
                        BuildAdmission.UNKNOWN -> "Build admission: Unknown"
                    }
                    else -> "Build admission: Last known data (not current)"
                },
                fontSize = 12.sp,
                color = WowMuted,
            )
            Text("Login: ${feed?.login?.let { if (it) "Available" else "Unavailable" } ?: "Unknown"}", fontSize = 12.sp, color = Color(0xFFE2E8F0))
            Text("World: ${feed?.world?.let { if (it) "Available" else "Unavailable" } ?: "Unknown"}", fontSize = 12.sp, color = Color(0xFFE2E8F0))
            Text("Maintenance: ${feed?.maintenance?.let { if (it) "Yes" else "No" } ?: "Unknown"}", fontSize = 12.sp, color = Color(0xFFE2E8F0))
            feed?.message?.let { Text(it, fontSize = 12.sp, color = WowMuted) }
            Text("Published: ${feed?.updated?.let(::displayDate) ?: "Unknown"}", fontSize = 10.sp, color = WowSubtle)
            Text("Last checked: ${snapshot?.checkedAt?.let(::displayDate) ?: "Never"}", fontSize = 10.sp, color = WowSubtle)
            if (feed?.clientBuilds != null) {
                TextButton(onClick = { showBuilds = !showBuilds }) { Text(if (showBuilds) "Hide announced builds" else "Show announced builds") }
                if (showBuilds) Text("Announced builds: ${feed.clientBuilds.joinToString()}", fontSize = 11.sp, color = WowMuted)
            }
            Row {
                TextButton(onClick = onRefresh, enabled = !refreshing) { Text(if (refreshing) "Refreshing…" else "Update status") }
                Spacer(Modifier.width(8.dp))
                Text(if (isCurrent) "Current" else if (snapshot != null) "Not current" else "Unavailable", fontSize = 10.sp, color = WowSubtle)
            }
        }
    }
}

private fun displayDate(epochMillis: Long): String = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z")
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epochMillis))

private fun displayDate(value: String): String = runCatching {
    displayDate(Instant.parse(value).toEpochMilli())
}.getOrDefault(value)
