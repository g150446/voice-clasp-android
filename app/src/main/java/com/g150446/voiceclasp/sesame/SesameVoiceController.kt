package com.g150446.voiceclasp.sesame

import io.github.blelockrelay.protocol.RemoteCommand

/**
 * Runs one spoken command and returns what to say. Status and lock run at once. Unlock first asks [confirm]
 * (a Node single tap, within its timeout) and is sent at most once, only on an explicit yes; an unknown result is
 * reported, never retried.
 */
class SesameVoiceController(
    private val loadPairing: () -> SesamePairing?,
    private val send: suspend (SesamePairing, RemoteCommand) -> SesameCallResult,
    private val confirm: suspend (String) -> Boolean,
) {
    suspend fun handle(command: SesameVoiceCommand): String {
        val pairing = loadPairing() ?: return SesameTexts.NOT_PAIRED
        return when (command) {
            SesameVoiceCommand.STATUS -> SesameTexts.result(send(pairing, RemoteCommand.STATUS), isUnlock = false)
            SesameVoiceCommand.LOCK -> SesameTexts.result(send(pairing, RemoteCommand.LOCK), isUnlock = false)
            SesameVoiceCommand.UNLOCK -> {
                if (!confirm(SesameTexts.UNLOCK_QUESTION)) return SesameTexts.UNLOCK_CANCELLED
                SesameTexts.result(send(pairing, RemoteCommand.UNLOCK), isUnlock = true)
            }
        }
    }
}
