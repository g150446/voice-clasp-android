package com.g150446.voiceclasp.sesame

import java.text.Normalizer

/**
 * Spoken SESAME commands. Matched only when the WHOLE utterance (after dropping spaces, punctuation and a polite
 * ending) is one of these fixed phrases; a sentence that merely mentions the key never matches. No LLM is involved,
 * so text on the screen or the flow of a conversation cannot trigger it.
 */
enum class SesameVoiceCommand {
    STATUS,
    LOCK,
    UNLOCK;

    companion object {
        private const val OBJ = "(?:(?:玄関|家|うち|ドア|部屋)の?)?(?:鍵|かぎ|カギ)"
        private const val PLEASE = "(?:ください|下さい|くれる|くれ|ちょうだい|お願い(?:します)?|おねがい(?:します)?)?"

        private val LOCK_RE = Regex(
            "^(?:$OBJ[をは]?(?:閉めて|しめて|かけて|掛けて)$PLEASE|(?:$OBJ[をの]?)?施錠(?:して)?$PLEASE|$OBJ[をの]?ロックして$PLEASE)$",
        )
        private val UNLOCK_RE = Regex(
            "^(?:$OBJ[をは]?(?:開けて|あけて)$PLEASE|(?:$OBJ[をの]?)?(?:解錠|開錠)(?:して)?$PLEASE|$OBJ[をの]?アンロックして$PLEASE)$",
        )
        private val STATUS_RE = Regex(
            "^(?:$OBJ(?:の)?(?:状態|状況)(?:を?(?:教えて|おしえて)$PLEASE|は|はどう)?" +
                "|$OBJ(?:は)?(?:閉まってる|しまってる|閉まってます|閉まっている|かかってる|掛かってる|かかってます|開いてる|あいてる|開いてます)(?:か|かな)?" +
                "|施錠状態)$",
        )

        /** Null unless the whole utterance is a known command. */
        fun parse(text: String): SesameVoiceCommand? {
            val n = normalize(text)
            if (n.isEmpty() || n.length > 24) return null
            return when {
                LOCK_RE.matches(n) -> LOCK
                UNLOCK_RE.matches(n) -> UNLOCK
                STATUS_RE.matches(n) -> STATUS
                else -> null
            }
        }

        internal fun normalize(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFKC)
                .filterNot { it.isWhitespace() || it in "、。，．,.!！?？…・「」『』\"'〜~" }
                .trimEnd('ー')
    }
}
