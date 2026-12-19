package com.g150446.voiceclasp.sesame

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

    @Test fun unlockIsNotSentWithoutAYes() = runTest {
        val r = Recorder()
        var asked = 0
        val c = SesameVoiceController({ pairing }, r::send, confirm = { asked++; false })
        assertEquals(SesameTexts.UNLOCK_CANCELLED, c.handle(SesameVoiceCommand.UNLOCK))
        assertEquals(1, asked)
        assertTrue(r.sent.isEmpty())
    }

    @Test fun unlockIsSentOnceEvenWhenTheResultIsUnknown() = runTest {
        val r = Recorder(SesameCallResult.NoAnswer)
        val c = SesameVoiceController({ pairing }, r::send, confirm = { true })
        val message = c.handle(SesameVoiceCommand.UNLOCK)
        assertEquals(listOf(RemoteCommand.UNLOCK), r.sent)
        assertTrue(message, message.contains("自動では再送しません"))
    }

    @Test fun lockAndStatusDoNotAsk() = runTest {
        val r = Recorder()
        val c = SesameVoiceController({ pairing }, r::send, confirm = { throw AssertionError("must not ask") })
        c.handle(SesameVoiceCommand.LOCK)
        c.handle(SesameVoiceCommand.STATUS)
        assertEquals(listOf(RemoteCommand.LOCK, RemoteCommand.STATUS), r.sent)
    }

    @Test fun notPairedSendsNothing() = runTest {
        val r = Recorder()
        val c = SesameVoiceController({ null }, r::send, confirm = { true })
        assertEquals(SesameTexts.NOT_PAIRED, c.handle(SesameVoiceCommand.UNLOCK))
        assertTrue(r.sent.isEmpty())
    }
}
