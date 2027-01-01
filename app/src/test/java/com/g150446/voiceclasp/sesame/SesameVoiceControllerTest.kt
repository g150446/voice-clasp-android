package com.g150446.voiceclasp.sesame

import io.github.blelockrelay.protocol.CommandResponse
import io.github.blelockrelay.protocol.RemoteCommand
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SesameVoiceControllerTest {
    private val pairing = SesamePairing("100.64.0.1", 48620, "pk", "relay", "controller", "Voice Clasp")

    private class Recorder(val result: SesameCallResult = SesameCallResult.NoAnswer) {
        val sent = mutableListOf<RemoteCommand>()
        suspend fun send(p: SesamePairing, c: RemoteCommand): SesameCallResult {
            sent += c
            return result
        }
    }

    private fun answer(result: String, reason: String = "") = SesameCallResult.Answered(
        CommandResponse(
            v = 1, relayId = "relay", controllerId = "controller", command = "unlock",
            challenge = "test", result = result, reason = reason,
            lockState = if (result == "unlocked") "UNLOCKED" else "LOCKED",
            connection = "READY", batteryPercent = 90,
        ),
    )

    @Test fun spokenUnlockSendsOnceImmediately() = runTest {
        val r = Recorder(answer("unlocked"))
        val c = SesameVoiceController({ pairing }, r::send)
        val message = c.handle(requireNotNull(SesameVoiceCommand.parse("鍵を開けて")))
        assertEquals(listOf(RemoteCommand.UNLOCK), r.sent)
        assertEquals("鍵を開けました", message)
    }

    @Test fun disabledUnlockReportsRefusalWithoutRetry() = runTest {
        val r = Recorder(answer("not_sent", "UNLOCK_DISABLED"))
        val c = SesameVoiceController({ pairing }, r::send)
        val message = c.handle(SesameVoiceCommand.UNLOCK)
        assertEquals(listOf(RemoteCommand.UNLOCK), r.sent)
        assertTrue(message.contains("解錠が無効"))
    }

    @Test fun unlockIsSentOnceEvenWhenTheResultIsUnknown() = runTest {
        val r = Recorder(SesameCallResult.NoAnswer)
        val c = SesameVoiceController({ pairing }, r::send)
        val message = c.handle(SesameVoiceCommand.UNLOCK)
        assertEquals(listOf(RemoteCommand.UNLOCK), r.sent)
        assertTrue(message, message.contains("自動では再送しません"))
    }

    @Test fun lockAndStatusDoNotAsk() = runTest {
        val r = Recorder()
        val c = SesameVoiceController({ pairing }, r::send)
        c.handle(SesameVoiceCommand.LOCK)
        c.handle(SesameVoiceCommand.STATUS)
        assertEquals(listOf(RemoteCommand.LOCK, RemoteCommand.STATUS), r.sent)
    }

    @Test fun notPairedSendsNothing() = runTest {
        val r = Recorder()
        val c = SesameVoiceController({ null }, r::send)
        assertEquals(SesameTexts.NOT_PAIRED, c.handle(SesameVoiceCommand.UNLOCK))
        assertTrue(r.sent.isEmpty())
    }
}
