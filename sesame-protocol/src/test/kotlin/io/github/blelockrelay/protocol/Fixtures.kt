// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import java.security.KeyPair

/** A test clock that only moves when told to. */
class FakeClock(var now: Long = 1_000_000) {
    fun advance(ms: Long) {
        now += ms
    }
}

/** Records what the endpoint asked the lock to do. Unlock is never sent anywhere real. */
class FakeLock(var unlock: Boolean = false) : LockPort {
    val executed = mutableListOf<RemoteCommand>()
    var next = ExecutionResult(CommandResult.LOCKED)

    override fun status() = LockStatus("LOCKED", "READY", 80)

    override fun unlockEnabled() = unlock

    override suspend fun execute(command: RemoteCommand): ExecutionResult {
        executed += command
        return next
    }
}

/** A relay endpoint and one paired controller (with an unlock key), all with fresh test keys. */
class Harness(unlockEnabled: Boolean = false, pairWithUnlock: Boolean = true) {
    val clock = FakeClock()
    val relayKeys: KeyPair = Crypto.newKeyPair()
    val store = InMemoryControllerStore()
    val lock = FakeLock(unlockEnabled)
    val events = mutableListOf<Pair<EndpointEvent, String>>()
    val endpoint = RelayEndpoint(
        signer = SoftwareSigner(relayKeys),
        controllers = store,
        lock = lock,
        monotonicMillis = { clock.now },
        wallMillis = { 1_765_000_000_000 },
        onEvent = { e, d -> events += e to d },
    )
    val statusKey: KeyPair = Crypto.newKeyPair()
    val unlockKey: KeyPair = Crypto.newKeyPair()
    val relayId get() = endpoint.relayId
    lateinit var controllerId: String
    lateinit var pairing: PairingInfo

    init {
        pairing = endpoint.startPairing("100.64.0.1", 48620)
        val req = ControllerSide.pairRequest(pairing, "test phone", statusKey, if (pairWithUnlock) unlockKey else null)
        val reply = endpoint.pair(ProtocolJson.encodeToString(PairRequest.serializer(), req), SRC)
        check(reply.status == 200) { "pairing failed: ${reply.body}" }
        val resp = ProtocolJson.decodeFromString(PairResponse.serializer(), reply.body)
        check(ControllerSide.checkPairResponse(pairing, req, resp))
        controllerId = resp.controllerId
    }

    fun challenge(id: String = controllerId, source: String = SRC): String {
        val reply = endpoint.challenge(ProtocolJson.encodeToString(ChallengeRequest.serializer(), ChallengeRequest(1, relayId, id)), source)
        check(reply.status == 200) { "challenge failed: ${reply.body}" }
        return ProtocolJson.decodeFromString(ChallengeResponse.serializer(), reply.body).challenge
    }

    fun request(command: RemoteCommand, key: KeyPair = if (command == RemoteCommand.UNLOCK) unlockKey else statusKey): CommandRequest =
        ControllerSide.commandRequest(relayId, controllerId, command, challenge(), key.private)

    suspend fun send(req: CommandRequest, source: String = SRC): Reply =
        endpoint.command(ProtocolJson.encodeToString(CommandRequest.serializer(), req), source)

    fun response(reply: Reply): CommandResponse = ProtocolJson.decodeFromString(CommandResponse.serializer(), reply.body)

    companion object {
        const val SRC = "100.64.0.2"
    }
}
