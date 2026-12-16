// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointTest {

    private fun rejectedWith(h: Harness, reason: RejectReason) {
        assertEquals(EndpointEvent.REQUEST_REJECTED to reason.name, h.events.last())
    }

    @Test fun statusIsSignedAndBoundToTheRequest() = runTest {
        val h = Harness()
        val req = h.request(RemoteCommand.STATUS)
        val reply = h.send(req)
        assertEquals(200, reply.status)
        val resp = h.response(reply)
        assertEquals("ok", resp.result)
        assertEquals("LOCKED", resp.lockState)
        assertEquals(80, resp.batteryPercent)
        assertTrue(ControllerSide.checkCommandResponse(h.pairing.relayPublicKey, req, resp))
        assertTrue(h.lock.executed.isEmpty())
    }

    @Test fun lockReachesTheLock() = runTest {
        val h = Harness()
        val resp = h.response(h.send(h.request(RemoteCommand.LOCK)))
        assertEquals("locked", resp.result)
        assertEquals(listOf(RemoteCommand.LOCK), h.lock.executed)
    }

    @Test fun unlockWhileDisabledIsNotSent() = runTest {
        val h = Harness(unlockEnabled = false)
        val resp = h.response(h.send(h.request(RemoteCommand.UNLOCK)))
        assertEquals("not_sent", resp.result)
        assertEquals("UNLOCK_DISABLED", resp.reason)
        assertTrue(h.lock.executed.isEmpty())
    }

    @Test fun unlockWhenEnabledWithUnlockKey() = runTest {
        val h = Harness(unlockEnabled = true)
        h.lock.next = ExecutionResult(CommandResult.UNLOCKED)
        val resp = h.response(h.send(h.request(RemoteCommand.UNLOCK)))
        assertEquals("unlocked", resp.result)
        assertEquals(listOf(RemoteCommand.UNLOCK), h.lock.executed)
    }

    @Test fun unlockSignedWithStatusKeyIsRejected() = runTest {
        val h = Harness(unlockEnabled = true)
        val reply = h.send(h.request(RemoteCommand.UNLOCK, key = h.statusKey))
        assertEquals(403, reply.status)
        rejectedWith(h, RejectReason.BAD_SIGNATURE)
        assertTrue(h.lock.executed.isEmpty())
    }

    @Test fun lockSignedWithUnlockKeyIsRejected() = runTest {
        val h = Harness()
        assertEquals(403, h.send(h.request(RemoteCommand.LOCK, key = h.unlockKey)).status)
        rejectedWith(h, RejectReason.BAD_SIGNATURE)
    }

    @Test fun unlockFromControllerWithoutUnlockKeyIsRejected() = runTest {
        val h = Harness(unlockEnabled = true, pairWithUnlock = false)
        assertEquals(403, h.send(h.request(RemoteCommand.UNLOCK, key = h.statusKey)).status)
        rejectedWith(h, RejectReason.KEY_NOT_ALLOWED)
        assertTrue(h.lock.executed.isEmpty())
    }

    @Test fun tamperedSignatureIsRejected() = runTest {
        val h = Harness()
        val req = h.request(RemoteCommand.LOCK)
        val sig = B64.decode(req.sig)!!
        sig[sig.size - 1] = (sig[sig.size - 1].toInt() xor 1).toByte()
        assertEquals(403, h.send(req.copy(sig = B64.encode(sig))).status)
        rejectedWith(h, RejectReason.BAD_SIGNATURE)
        assertTrue(h.lock.executed.isEmpty())
    }

    @Test fun changedCommandIsRejected() = runTest {
        val h = Harness(unlockEnabled = true)
        // Signed as LOCK, sent as UNLOCK.
        val req = h.request(RemoteCommand.LOCK).copy(command = "unlock")
        assertEquals(403, h.send(req).status)
        assertTrue(h.lock.executed.isEmpty())
    }

    @Test fun replayIsRejected() = runTest {
        val h = Harness()
        val req = h.request(RemoteCommand.LOCK)
        assertEquals(200, h.send(req).status)
        assertEquals(403, h.send(req).status)
        rejectedWith(h, RejectReason.CHALLENGE_MISSING)
        assertEquals(1, h.lock.executed.size)
    }

    @Test fun expiredChallengeIsRejected() = runTest {
        val h = Harness()
        val req = h.request(RemoteCommand.LOCK)
        h.clock.advance(30_001)
        assertEquals(403, h.send(req).status)
        rejectedWith(h, RejectReason.CHALLENGE_EXPIRED)
        assertTrue(h.lock.executed.isEmpty())
    }

    @Test fun failedAttemptStillUsesUpTheChallenge() = runTest {
        val h = Harness()
        val good = h.request(RemoteCommand.LOCK)
        val bad = good.copy(sig = ControllerSide.commandRequest(h.relayId, h.controllerId, RemoteCommand.LOCK, good.challenge, Crypto.newKeyPair().private).sig)
        assertEquals(403, h.send(bad).status)
        assertEquals(403, h.send(good).status)
        rejectedWith(h, RejectReason.CHALLENGE_MISSING)
    }

    @Test fun challengeOfAnotherControllerIsRejected() = runTest {
        val h = Harness()
        // Pair a second controller and use its challenge with the first.
        val p2 = h.endpoint.startPairing("100.64.0.1", 48620)
        val k2 = Crypto.newKeyPair()
        val r2 = ControllerSide.pairRequest(p2, "second", k2, null)
        val id2 = ProtocolJson.decodeFromString(PairResponse.serializer(), h.endpoint.pair(ProtocolJson.encodeToString(PairRequest.serializer(), r2), Harness.SRC).body).controllerId
        val foreign = h.challenge(id2)
        val req = ControllerSide.commandRequest(h.relayId, h.controllerId, RemoteCommand.LOCK, foreign, h.statusKey.private)
        assertEquals(403, h.send(req).status)
        rejectedWith(h, RejectReason.CHALLENGE_WRONG_CONTROLLER)
    }

    @Test fun otherRelayIsRejected() = runTest {
        val h = Harness()
        val other = B64.encode(sha256("other".toByteArray()))
        val req = ControllerSide.commandRequest(other, h.controllerId, RemoteCommand.LOCK, h.challenge(), h.statusKey.private)
        assertEquals(403, h.send(req).status)
        rejectedWith(h, RejectReason.WRONG_RELAY)
    }

    @Test fun unknownControllerIsRejected() = runTest {
        val h = Harness()
        val stranger = Crypto.newKeyPair()
        val strangerId = Crypto.idOf(stranger.public)
        val reply = h.endpoint.challenge(ProtocolJson.encodeToString(ChallengeRequest.serializer(), ChallengeRequest(1, h.relayId, strangerId)), Harness.SRC)
        assertEquals(403, reply.status)
        rejectedWith(h, RejectReason.UNKNOWN_CONTROLLER)
        val req = ControllerSide.commandRequest(h.relayId, strangerId, RemoteCommand.LOCK, h.challenge(), stranger.private)
        assertEquals(403, h.send(req).status)
        rejectedWith(h, RejectReason.UNKNOWN_CONTROLLER)
    }

    @Test fun revokedControllerIsRejected() = runTest {
        val h = Harness()
        val req = h.request(RemoteCommand.STATUS)
        h.store.revoke(h.controllerId)
        assertEquals(403, h.send(req).status)
        rejectedWith(h, RejectReason.REVOKED)
        val reply = h.endpoint.challenge(ProtocolJson.encodeToString(ChallengeRequest.serializer(), ChallengeRequest(1, h.relayId, h.controllerId)), Harness.SRC)
        assertEquals(403, reply.status)
    }

    @Test fun wrongVersionAndGarbageAreRejected() = runTest {
        val h = Harness()
        assertEquals(403, h.send(h.request(RemoteCommand.STATUS).copy(v = 2)).status)
        rejectedWith(h, RejectReason.WRONG_VERSION)
        assertEquals(400, h.endpoint.command("{not json", Harness.SRC).status)
        assertEquals(400, h.endpoint.command("""{"v":1,"extra":true}""", Harness.SRC).status)
        assertEquals(400, h.endpoint.command("x".repeat(5000), Harness.SRC).status)
        assertEquals(400, h.send(h.request(RemoteCommand.STATUS).copy(command = "toggle")).status)
        rejectedWith(h, RejectReason.BAD_REQUEST)
    }

    @Test fun responseCheckCatchesTamperingAndMismatch() = runTest {
        val h = Harness()
        val req = h.request(RemoteCommand.LOCK)
        val resp = h.response(h.send(req))
        assertTrue(ControllerSide.checkCommandResponse(h.pairing.relayPublicKey, req, resp))
        assertFalse(ControllerSide.checkCommandResponse(h.pairing.relayPublicKey, req, resp.copy(result = "unlocked")))
        assertFalse(ControllerSide.checkCommandResponse(h.pairing.relayPublicKey, req, resp.copy(lockState = "UNLOCKED")))
        assertFalse(ControllerSide.checkCommandResponse(h.pairing.relayPublicKey, req.copy(challenge = h.challenge()), resp))
        val otherRelay = Crypto.encodePublicKey(Crypto.newKeyPair().public)
        assertFalse(ControllerSide.checkCommandResponse(otherRelay, req, resp))
    }

    @Test fun repeatedFailuresAreRateLimited() = runTest {
        val h = Harness()
        repeat(10) { h.endpoint.command("{}", "100.64.0.9") }
        assertEquals(429, h.endpoint.command("{}", "100.64.0.9").status)
        // Another source is not affected.
        assertEquals(200, h.send(h.request(RemoteCommand.STATUS)).status)
    }

    @Test fun recordsHoldNoKeysOrAddresses() = runTest {
        val h = Harness()
        h.send(h.request(RemoteCommand.LOCK))
        h.send(h.request(RemoteCommand.LOCK).copy(sig = "AAAA"))
        for ((_, detail) in h.events) {
            assertFalse(detail.contains("100.64"))
            assertFalse(detail.contains(h.controllerId))
            assertTrue(detail.length < 40)
        }
    }
}

class PairingTest {

    private fun pairReply(endpoint: RelayEndpoint, req: PairRequest, source: String = Harness.SRC) =
        endpoint.pair(ProtocolJson.encodeToString(PairRequest.serializer(), req), source)

    private fun newEndpoint(clock: FakeClock, store: ControllerStore = InMemoryControllerStore()) = RelayEndpoint(
        SoftwareSigner(Crypto.newKeyPair()), store, FakeLock(), { clock.now },
    )

    @Test fun pairingUriRoundTripsAndHidesSecretInToString() {
        val e = newEndpoint(FakeClock())
        val info = e.startPairing("100.101.102.103", 48620)
        val parsed = PairingInfo.parse(info.toUri())
        assertNotNull(parsed)
        assertEquals(info.secret, parsed!!.secret)
        assertEquals(e.relayId, parsed.relayId)
        assertFalse(info.toString().contains(info.secret))
        assertFalse(info.toString().contains("100.101"))
    }

    @Test fun malformedPairingUrisAreRejected() {
        val good = newEndpoint(FakeClock()).startPairing("100.64.0.1", 48620).toUri()
        assertNull(PairingInfo.parse(good.replace("blr://", "https://")))
        assertNull(PairingInfo.parse(good.replace("v=1", "v=2")))
        assertNull(PairingInfo.parse(good + "&s=AAAA"))
        assertNull(PairingInfo.parse(good.replace("host=100.64.0.1", "host=example.com")))
        assertNull(PairingInfo.parse(good.replace("host=100.64.0.1", "host=100.64.0.01")))
        assertNull(PairingInfo.parse(good.replace("port=48620", "port=70000")))
        assertNull(PairingInfo.parse(good + "#x"))
    }

    @Test fun pairingWorksOnceOnly() {
        val clock = FakeClock()
        val e = newEndpoint(clock)
        val info = e.startPairing("100.64.0.1", 48620)
        assertEquals(200, pairReply(e, ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), null)).status)
        assertEquals(403, pairReply(e, ControllerSide.pairRequest(info, "b", Crypto.newKeyPair(), null)).status)
        assertEquals(0, e.pairingRemainingMillis())
    }

    @Test fun expiredPairingIsRejected() {
        val clock = FakeClock()
        val e = newEndpoint(clock)
        val info = e.startPairing("100.64.0.1", 48620)
        clock.advance(5 * 60_000 + 1)
        assertEquals(403, pairReply(e, ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), null)).status)
    }

    @Test fun wrongSecretIsRejectedAndClosesAfterThreeTries() {
        val clock = FakeClock()
        val store = InMemoryControllerStore()
        val e = newEndpoint(clock, store)
        val info = e.startPairing("100.64.0.1", 48620)
        val wrong = PairingInfo(info.host, info.port, info.relayPublicKey, B64.encode(ByteArray(32) { 7 }), info.expiresAtEpochSeconds)
        repeat(3) { assertEquals(403, pairReply(e, ControllerSide.pairRequest(wrong, "x", Crypto.newKeyPair(), null)).status) }
        // Closed now, even with the right secret.
        assertEquals(403, pairReply(e, ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), null)).status)
        assertTrue(store.all().isEmpty())
    }

    @Test fun changedKeysAfterMacAreRejected() {
        val e = newEndpoint(FakeClock())
        val info = e.startPairing("100.64.0.1", 48620)
        val req = ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), null)
        val swapped = Crypto.newKeyPair()
        assertEquals(403, pairReply(e, req.copy(statusKey = Crypto.encodePublicKey(swapped.public))).status)
    }

    @Test fun proofWithoutPrivateKeyIsRejected() {
        val e = newEndpoint(FakeClock())
        val info = e.startPairing("100.64.0.1", 48620)
        val req = ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), Crypto.newKeyPair())
        val other = ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), Crypto.newKeyPair())
        assertEquals(403, pairReply(e, req.copy(unlockProof = other.unlockProof)).status)
    }

    @Test fun sameKeyForBothRolesIsRejected() {
        val e = newEndpoint(FakeClock())
        val info = e.startPairing("100.64.0.1", 48620)
        val k = Crypto.newKeyPair()
        assertEquals(400, pairReply(e, ControllerSide.pairRequest(info, "a", k, k)).status)
    }

    @Test fun badNamesAndKeysAreRejected() {
        val e = newEndpoint(FakeClock())
        val info = e.startPairing("100.64.0.1", 48620)
        assertEquals(400, pairReply(e, ControllerSide.pairRequest(info, "a".repeat(33), Crypto.newKeyPair(), null)).status)
        assertEquals(400, pairReply(e, ControllerSide.pairRequest(info, "a\u0000b", Crypto.newKeyPair(), null)).status)
        val req = ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), null)
        assertEquals(400, pairReply(e, req.copy(statusKey = "AAAA")).status)
    }

    @Test fun nonP256KeysAreRejected() {
        val gen = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp384r1")) }
        assertNull(Crypto.parsePublicKey(Crypto.encodePublicKey(gen.generateKeyPair().public)))
        val rsa = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertNull(Crypto.parsePublicKey(Crypto.encodePublicKey(rsa.public)))
    }

    @Test fun noPairingWindowMeansNoPairing() {
        val e = newEndpoint(FakeClock())
        val info = e.startPairing("100.64.0.1", 48620)
        e.cancelPairing()
        assertEquals(403, pairReply(e, ControllerSide.pairRequest(info, "a", Crypto.newKeyPair(), null)).status)
    }
}

class ChallengeStoreTest {
    @Test fun limitsOutstandingChallenges() {
        val clock = FakeClock()
        val store = ChallengeStore({ clock.now })
        val first = store.issue("a")
        repeat(4) { store.issue("a") }
        assertEquals(4, store.outstanding())
        assertEquals(ChallengeStore.Check.MISSING, store.consume(first, "a"))
        repeat(40) { store.issue("c$it") }
        assertEquals(32, store.outstanding())
    }

    @Test fun canonicalSeparatesFields() {
        assertFalse(canonical("ab", "c").contentEquals(canonical("a", "bc")))
        assertFalse(canonical("", "x").contentEquals(canonical("x", "")))
    }
}
