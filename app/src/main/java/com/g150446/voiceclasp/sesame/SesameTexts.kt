package com.g150446.voiceclasp.sesame

import io.github.blelockrelay.protocol.CommandResponse

/** Short sentences for the glass and for reading aloud. */
object SesameTexts {
    const val NOT_PAIRED = "SESAMEの中継機が登録されていません。ホーム画面のSESAME欄で登録してください"
    const val UNLOCK_QUESTION = "鍵を開けますか？"
    const val UNLOCK_CANCELLED = "解錠を中止しました"

    fun state(resp: CommandResponse): String {
        val lock = when (resp.lockState) {
            "LOCKED" -> "鍵は閉まっています"
            "UNLOCKED" -> "鍵は開いています"
            "MOVED" -> "鍵は動作中か、手で回されています"
            else -> "鍵の状態は分かりません"
        }
        return if (resp.connection == "READY") lock else "$lock。中継機が鍵とつながっていません"
    }

    private fun notSent(reason: String) = when (reason) {
        "UNLOCK_DISABLED" -> "中継機で解錠が無効になっています。解錠していません"
        "NOT_CONNECTED" -> "中継機が鍵とつながっていません。送っていません"
        "BUSY" -> "中継機が別の操作の途中です。送っていません"
        "BLUETOOTH_OFF" -> "中継機のブルートゥースがオフです。送っていません"
        "NOT_RUNNING" -> "中継が止まっています。送っていません"
        else -> "送っていません"
    }

    fun result(r: SesameCallResult, isUnlock: Boolean): String {
        val check = "ドアを確かめてください" + if (isUnlock) "。自動では再送しません" else ""
        return when (r) {
            is SesameCallResult.Answered -> when (r.response.result) {
                "ok" -> state(r.response)
                "locked" -> "鍵を閉めました"
                "unlocked" -> "鍵を開けました"
                "not_sent" -> notSent(r.response.reason)
                "rejected" -> "鍵が操作を拒否しました"
                else -> "結果が分かりません。$check"
            }
            is SesameCallResult.Refused -> when (r.httpStatus) {
                403 -> "中継機に拒否されました。この端末が失効されている可能性があります"
                429 -> "失敗が続いたため、しばらく受け付けられません"
                else -> "中継機に拒否されました"
            }
            SesameCallResult.NotReached -> "中継機に届きませんでした。送っていません。Tailscaleを確かめてください"
            SesameCallResult.NoAnswer -> "送りましたが応答がありません。結果が分かりません。$check"
            SesameCallResult.Untrusted -> "応答の署名が合いません。結果を信用できません。$check"
        }
    }
}
