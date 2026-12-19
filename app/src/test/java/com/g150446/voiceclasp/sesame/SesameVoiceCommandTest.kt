package com.g150446.voiceclasp.sesame

import com.g150446.voiceclasp.sesame.SesameVoiceCommand.LOCK
import com.g150446.voiceclasp.sesame.SesameVoiceCommand.STATUS
import com.g150446.voiceclasp.sesame.SesameVoiceCommand.UNLOCK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SesameVoiceCommandTest {
    private fun check(expected: SesameVoiceCommand?, vararg texts: String) {
        for (t in texts) assertEquals(t, expected, SesameVoiceCommand.parse(t))
    }

    @Test fun lockPhrases() = check(
        LOCK, "鍵を閉めて", "鍵閉めて。", "かぎをしめて", "玄関の鍵を閉めてください", "家の鍵かけて", "施錠して", "施錠",
        "鍵を施錠して", "鍵をロックして", "鍵 閉めて お願いします", "ドアの鍵を閉めてくれ",
    )

    @Test fun unlockPhrases() = check(
        UNLOCK, "鍵を開けて", "鍵開けて！", "かぎをあけて", "玄関の鍵を開けてください", "解錠して", "解錠", "開錠して",
        "鍵をアンロックして",
    )

    @Test fun statusPhrases() = check(
        STATUS, "鍵の状態", "鍵の状態を教えて", "鍵閉まってる？", "玄関の鍵は閉まってるかな", "鍵かかってる?", "鍵開いてる",
        "施錠状態", "鍵の状態はどう",
    )

    @Test fun sentencesThatOnlyMentionTheKeyDoNotMatch() = check(
        null,
        "鍵を開けてもらったよ", "施錠についての話をして", "家の鍵どこ", "鍵", "ロックして", "アンロックして", "鍵を閉めた",
        "鍵を閉めてから出かけるね", "画面をロックして", "鍵を開けて中に入って待ってて", "解錠の仕方を教えて",
        "鍵を閉めて鍵を開けて", "", "   ",
    )
}
