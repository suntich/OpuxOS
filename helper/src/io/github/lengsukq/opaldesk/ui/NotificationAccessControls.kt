package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.notifications.NotificationConnectionState
import io.github.lengsukq.opaldesk.notifications.OpalNotificationStore

/** The listener is local to this phone; its connection is not proof a peer subscribed or received data. */
internal fun notificationAccessDescription(state: NotificationConnectionState): Int = when (state) {
    NotificationConnectionState.NOT_GRANTED -> R.string.settings_notif_sub_denied
    NotificationConnectionState.CONNECTING -> R.string.settings_notif_sub_connecting
    NotificationConnectionState.DISCONNECTED -> R.string.settings_notif_sub_disconnected
    NotificationConnectionState.CONNECTED -> R.string.settings_notif_sub_granted
}

@Composable
internal fun NotificationAccessControls(showTitle: Boolean) {
    val ctx = LocalContext.current
    val state by OpalNotificationStore.connectionStateFlow.collectAsState()
    val granted = state != NotificationConnectionState.NOT_GRANTED
    val disconnected = state == NotificationConnectionState.DISCONNECTED
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (showTitle) {
                OpalText(text = stringResource(R.string.settings_notif_title), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
            }
            OpalText(
                text = stringResource(notificationAccessDescription(state)),
                fontSize = 11.5.sp,
                color = when (state) {
                    NotificationConnectionState.CONNECTED -> OpalPalette.AccentEmerald
                    NotificationConnectionState.DISCONNECTED -> OpalPalette.AccentAmber
                    else -> OpalPalette.TextSecondary
                },
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
            OpalButton(
                label = stringResource(if (granted) R.string.settings_notif_manage else R.string.settings_notif_enable),
                compact = true,
                filled = !granted,
                accent = if (granted) OpalPalette.AccentEmerald else OpalPalette.AccentBlue,
                onClick = { OpalNotificationStore.openNotificationAccessSettings(ctx) },
            )
            if (state != NotificationConnectionState.CONNECTING && (!showTitle || disconnected)) {
                OpalButton(
                    label = stringResource(if (disconnected) R.string.notif_retry else R.string.common_refresh),
                    compact = true,
                    filled = disconnected,
                    accent = OpalPalette.AccentCyan,
                    onClick = { OpalNotificationStore.retryConnection(ctx) },
                )
            }
        }
    }
}
