package com.g150446.voiceclasp.sesame

import io.github.blelockrelay.protocol.RemoteCommand

/** Send once per recognized command, even if the result is unknown. */
class SesameVoiceController(
    private val loadPairing: () -> SesamePairing?,
    private val send: suspend (SesamePairing, RemoteCommand) -> SesameCallResult,
) {
    suspend fun handle(command: SesameVoiceCommand): String {
        val pairing = loadPairing() ?: return SesameTexts.NOT_PAIRED
        return when (command) {
            SesameVoiceCommand.STATUS -> SesameTexts.result(send(pairing, RemoteCommand.STATUS), isUnlock = false)
            SesameVoiceCommand.LOCK -> SesameTexts.result(send(pairing, RemoteCommand.LOCK), isUnlock = false)
            SesameVoiceCommand.UNLOCK -> SesameTexts.result(send(pairing, RemoteCommand.UNLOCK), isUnlock = true)
        }
    }
}
