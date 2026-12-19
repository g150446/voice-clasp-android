package com.g150446.voiceclasp.sesame

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.blelockrelay.protocol.Crypto
import io.github.blelockrelay.protocol.PairingInfo
import io.github.blelockrelay.protocol.RemoteCommand
import kotlinx.coroutines.launch

/** Name shown in the relay's list of controllers. */
private const val CONTROLLER_NAME = "Voice Clasp"

/** Home-screen section: pair with the ble-lock-relay relay, check the state, remove the pairing. */
@Composable
fun SesameSettingsSection() {
    val context = LocalContext.current
    val store = remember { SesamePairingStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var pairing by remember { mutableStateOf(store.load()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }

    fun pairWith(raw: String) {
        val info = PairingInfo.parse(raw)
        if (info == null) {
            message = "ペアリング用のQRではありません"
            return
        }
        if (!SesameHostPolicy.isTailscaleAddress(info.host)) {
            message = "QRの接続先がTailscaleのアドレスではありません"
            return
        }
        busy = true
        message = "登録中…"
        scope.launch {
            message = when (val r = SesameRelayClient.pair(info, CONTROLLER_NAME)) {
                is SesamePairResult.Paired -> {
                    store.save(r.pairing)
                    pairing = r.pairing
                    "登録しました"
                }
                is SesamePairResult.Refused -> "中継機に断られました。QRの期限切れか使用済みです。QRを出し直してください"
                SesamePairResult.NotReached -> "中継機に届きません。Tailscaleを確かめてください"
                SesamePairResult.Failed -> "登録できませんでした。中継機の一覧に出ていれば失効させてから、やり直してください"
            }
            busy = false
        }
    }

    Text("SESAME（ble-lock-relay）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    val p = pairing
    Text(
        if (p == null) "未登録" else "登録済み: 中継機 ${Crypto.shortId(p.relayId)} / この端末 ${Crypto.shortId(p.controllerId)}",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "「鍵の状態」「鍵を閉めて」はすぐ実行。「鍵を開けて」は確認のあと、Nodeの1タップ（またはこの画面の「実行」）で解錠、" +
            "ダブルタップで中止。発話全体が決まった言い方のときだけ反応します。",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 4.dp),
    )
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (p == null) {
            OutlinedButton(enabled = !busy, onClick = {
                val options = GmsBarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .enableAutoZoom()
                    .build()
                GmsBarcodeScanning.getClient(context, options).startScan()
                    .addOnSuccessListener { barcode -> barcode.rawValue?.let(::pairWith) }
                    .addOnFailureListener { message = "QRを読み取れませんでした" }
            }) { Text("QRで登録", fontSize = 11.sp) }
        } else {
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    message = SesameTexts.result(SesameRelayClient.send(p, RemoteCommand.STATUS), isUnlock = false)
                    busy = false
                }
            }) { Text("状態を確認", fontSize = 11.sp) }
            TextButton(enabled = !busy, onClick = { confirmRemove = true }) { Text("登録を削除", fontSize = 11.sp) }
        }
    }
    message?.let { Text(it, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp)) }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("SESAMEの登録を削除しますか？") },
            text = { Text("この端末の鍵と登録情報を消します。中継機の一覧からも「$CONTROLLER_NAME」を失効させてください。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    SesameKeys.deleteAll()
                    store.delete()
                    pairing = null
                    message = "削除しました"
                }) { Text("削除") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("やめる") } },
        )
    }
}
