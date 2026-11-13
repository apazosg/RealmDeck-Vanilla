package app.gamenative.ui.screen.wow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalContext
import app.gamenative.R
import app.gamenative.ui.component.focusHighlight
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
    val context = LocalContext.current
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
            Text(context.getString(R.string.cf_wow_status_title), fontSize = 13.sp, color = WowGold)
            if (feed != null && !isCurrent) {
                Text(context.getString(R.string.cf_wow_last_known), fontSize = 12.sp, color = WowMuted)
            }
            Text(context.getString(R.string.cf_wow_local_build, localBuild ?: context.getString(R.string.cf_wow_unknown)), fontSize = 12.sp, color = Color(0xFFE2E8F0))
            feed?.realmName?.let { Text(context.getString(R.string.cf_wow_service, it), fontSize = 12.sp, color = Color(0xFFE2E8F0)) }
            Text(
                when {
                    feed == null -> context.getString(R.string.cf_wow_build_admission_none)
                    isCurrent -> when (feed.buildAdmission(localBuild)) {
                        BuildAdmission.ANNOUNCED -> context.getString(R.string.cf_wow_build_announced)
                        BuildAdmission.NOT_ANNOUNCED -> context.getString(R.string.cf_wow_build_not_announced)
                        BuildAdmission.UNKNOWN -> context.getString(R.string.cf_wow_build_admission_unknown)
                    }
                    else -> context.getString(R.string.cf_wow_build_last_known)
                },
                fontSize = 12.sp,
                color = WowMuted,
            )
            Text(context.getString(R.string.cf_wow_login_status, stateText(context, feed?.login)), fontSize = 12.sp, color = Color(0xFFE2E8F0))
            Text(context.getString(R.string.cf_wow_world_status, stateText(context, feed?.world)), fontSize = 12.sp, color = Color(0xFFE2E8F0))
            Text(context.getString(R.string.cf_wow_maintenance, when (feed?.maintenance) { true -> context.getString(R.string.cf_wow_yes); false -> context.getString(R.string.cf_wow_no); null -> context.getString(R.string.cf_wow_unknown) }), fontSize = 12.sp, color = Color(0xFFE2E8F0))
            feed?.message?.let { Text(it, fontSize = 12.sp, color = WowMuted) }
            Text(context.getString(R.string.cf_wow_published, feed?.updated?.let(::displayDate) ?: context.getString(R.string.cf_wow_unknown)), fontSize = 10.sp, color = WowSubtle)
            Text(context.getString(R.string.cf_wow_last_checked, snapshot?.checkedAt?.let(::displayDate) ?: context.getString(R.string.cf_wow_never)), fontSize = 10.sp, color = WowSubtle)
            if (feed?.clientBuilds != null) {
                TextButton(onClick = { showBuilds = !showBuilds }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(context.getString(if (showBuilds) R.string.cf_wow_hide_builds else R.string.cf_wow_show_builds)) }
                if (showBuilds) Text(context.getString(R.string.cf_wow_announced_builds, feed.clientBuilds.joinToString()), fontSize = 11.sp, color = WowMuted)
            }
            Row {
                TextButton(onClick = onRefresh, enabled = !refreshing, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(context.getString(if (refreshing) R.string.cf_wow_refreshing else R.string.cf_wow_update_status)) }
                Spacer(Modifier.width(8.dp))
                Text(context.getString(if (isCurrent) R.string.cf_wow_current else if (snapshot != null) R.string.cf_wow_not_current else R.string.cf_wow_unavailable), fontSize = 10.sp, color = WowSubtle)
            }
        }
    }
}

private fun stateText(context: android.content.Context, state: Boolean?): String = when (state) {
    true -> context.getString(R.string.cf_wow_available)
    false -> context.getString(R.string.cf_wow_unavailable)
    null -> context.getString(R.string.cf_wow_unknown)
}

private fun displayDate(epochMillis: Long): String = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z")
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epochMillis))

private fun displayDate(value: String): String = runCatching {
    displayDate(Instant.parse(value).toEpochMilli())
}.getOrDefault(value)
