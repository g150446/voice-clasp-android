package com.g150446.voiceclasp.pebble

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Home-screen row: Pebble input on/off and its link state. */
@Composable
internal fun PebbleSection(
    enabled: Boolean,
    status: PebbleStatus,
    onEnabledChange: (Boolean) -> Unit,
    onLaunchWatchApp: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = "Pebble 入力", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Switch(checked = enabled, onCheckedChange = onEnabledChange)
    }
    val (label, isProblem) = pebbleStatusLabel(enabled, status)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = if (isProblem) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.weight(1f),
        )
        if (enabled && status.state == PebbleLinkState.APP_NOT_RUNNING) {
            TextButton(onClick = onLaunchWatchApp) { Text("ウォッチで開く", fontSize = 12.sp) }
        }
    }
}

internal fun pebbleStatusLabel(enabled: Boolean, status: PebbleStatus): Pair<String, Boolean> {
    if (!enabled) return "オフ — Node のみ使用" to false
    val watch = status.watch
    return when (status.state) {
        PebbleLinkState.DISABLED -> "起動中…" to false
        PebbleLinkState.WATCH_DISCONNECTED ->
            "ウォッチ未接続（Core の Pebble アプリを確認）" to true
        PebbleLinkState.APP_NOT_RUNNING ->
            "Voice Clasp ウォッチアプリが起動していません" to true
        PebbleLinkState.READY -> when {
            watch != null && !watch.protocolCompatible ->
                "接続中: ${watch.displayName} — ウォッチアプリの版が違います" to true
            watch != null && !watch.hasMicrophone ->
                "接続中: ${watch.displayName}（マイクなし: Node で録音）" to false
            watch != null -> "接続中: ${watch.displayName} — SELECT/タップで話す" to false
            else -> "接続中" to false
        }
    }
}
