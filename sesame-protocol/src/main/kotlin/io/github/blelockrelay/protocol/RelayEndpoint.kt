// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import kotlinx.serialization.SerializationException
import java.security.SecureRandom

/** The lock as the endpoint sees it. The relay adapts its LockClient to this. */
interface LockPort {
    fun status(): LockStatus

    /** Read just before acting on an unlock. The lock client checks it again before sending. */
    fun unlockEnabled(): Boolean

    /** LOCK or UNLOCK only. Must not retry an unlock on its own. */
    suspend fun execute(command: RemoteCommand): ExecutionResult
}

data class LockStatus(val lockState: String, val connection: String, val batteryPercent: Int?)

data class ExecutionResult(val result: CommandResult, val reason: String = "")

/** Things worth a line in the relay's record. Details are enum names and short ids only. */
enum class EndpointEvent { PAIRED, PAIRING_REJECTED, REQUEST_REJECTED, COMMAND_RECEIVED }

/** An HTTP-shaped answer, independent of the server library. */
data class Reply(val status: Int, val body: String)

/**
 * Everything the relay does with a request, without HTTP. The transport hands over the body text and the
 * remote address (used for rate limiting in memory only), and sends back the [Reply].
 */
class RelayEndpoint(
    private val signer: RelaySigner,
    private val controllers: ControllerStore,
    private val lock: LockPort,
    private val monotonicMillis: () -> Long,
    private val wallMillis: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val onEvent: (EndpointEvent, String) -> Unit = { _, _ -> },
) {
    val relayId: String = Crypto.idOf(signer.publicKey)
    private val challenges = ChallengeStore(monotonicMillis, random)
    private val verifier = CommandVerifier(relayId, controllers, challenges)
    private val limiter = RateLimiter(monotonicMillis)
    private var pairing: PairingSession? = null

    /** Opens a pairing window (closing any earlier one) and returns what the QR shows. */
    @Synchronized
    fun startPairing(host: String, port: Int): PairingInfo {
        pairing?.close()
        val session = PairingSession(monotonicMillis, random)
        pairing = session
        return PairingInfo(
            host = host,
            port = port,
            relayPublicKey = signer.publicKey,
            secret = session.secretB64,
            expiresAtEpochSeconds = (wallMillis() + session.ttlMillis) / 1000,
        )
    }

    @Synchronized
    fun cancelPairing() {
        pairing?.close()
        pairing = null
    }

    /** Milliseconds left in the pairing window, 0 if none is open. */
    @Synchronized
    fun pairingRemainingMillis(): Long = pairing?.takeIf { it.isOpen() }?.remainingMillis() ?: 0

    fun pair(body: String, source: String): Reply {
        if (!limiter.allow(source)) return error(429, ErrorCodes.RATE_LIMITED)
        val req = decode<PairRequest>(body) ?: return pairFailed(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        if (req.v != PROTOCOL_VERSION) return pairFailed(source, RejectReason.WRONG_VERSION, 400, ErrorCodes.BAD_REQUEST)
        if (req.relayId != relayId) return pairFailed(source, RejectReason.WRONG_RELAY, 403, ErrorCodes.PAIRING_FAILED)
        val name = sanitizeName(req.name) ?: return pairFailed(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        val statusKey = Crypto.parsePublicKey(req.statusKey)
            ?: return pairFailed(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        val unlockKey = req.unlockKey?.let {
            Crypto.parsePublicKey(it) ?: return pairFailed(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        }
        if (req.unlockKey != null && req.unlockKey == req.statusKey) {
            return pairFailed(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        }
        if ((unlockKey == null) != (req.unlockProof == null)) {
            return pairFailed(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        }

        synchronized(this) {
            val session = pairing ?: return pairFailed(source, RejectReason.NO_PAIRING, 403, ErrorCodes.PAIRING_FAILED)
            val macData = pairMacData(relayId, req.name, req.statusKey, req.unlockKey)
            when (session.check(macData, req.mac)) {
                PairingSession.Check.VALID -> Unit
                PairingSession.Check.CLOSED -> return pairFailed(source, RejectReason.NO_PAIRING, 403, ErrorCodes.PAIRING_FAILED)
                PairingSession.Check.EXPIRED -> return pairFailed(source, RejectReason.PAIRING_EXPIRED, 403, ErrorCodes.PAIRING_FAILED)
                PairingSession.Check.BAD_MAC -> return pairFailed(source, RejectReason.BAD_MAC, 403, ErrorCodes.PAIRING_FAILED)
            }
            val proofData = canonical(Tags.PAIR_PROOF, relayId, req.mac)
            if (!Crypto.verify(statusKey, proofData, req.statusProof) ||
                (unlockKey != null && !Crypto.verify(unlockKey, proofData, req.unlockProof!!))
            ) {
                return pairFailed(source, RejectReason.BAD_PROOF, 403, ErrorCodes.PAIRING_FAILED)
            }
            val id = Crypto.idOf(req.statusKey)
            if (controllers.all().count { !it.revoked } >= MAX_CONTROLLERS) {
                return pairFailed(source, RejectReason.TOO_MANY_CONTROLLERS, 403, ErrorCodes.PAIRING_FAILED)
            }
            val record = ControllerRecord(id, name, req.statusKey, req.unlockKey, wallMillis())
            if (!controllers.add(record)) return pairFailed(source, RejectReason.ALREADY_PAIRED, 403, ErrorCodes.PAIRING_FAILED)
            session.close()
            pairing = null
            onEvent(EndpointEvent.PAIRED, "${Crypto.shortId(id)} unlock=${if (unlockKey != null) "yes" else "no"}")
            val sig = signer.sign(canonical(Tags.PAIR_OK, relayId, id, req.mac))
            return ok(ProtocolJson.encodeToString(PairResponse.serializer(), PairResponse(PROTOCOL_VERSION, relayId, id, sig)))
        }
    }

    fun challenge(body: String, source: String): Reply {
        if (!limiter.allow(source)) return error(429, ErrorCodes.RATE_LIMITED)
        val req = decode<ChallengeRequest>(body) ?: return rejected(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        if (req.v != PROTOCOL_VERSION) return rejected(source, RejectReason.WRONG_VERSION, 400, ErrorCodes.BAD_REQUEST)
        if (req.relayId != relayId) return rejected(source, RejectReason.WRONG_RELAY, 403, ErrorCodes.UNAUTHORIZED)
        val controller = controllers.find(req.controllerId)
            ?: return rejected(source, RejectReason.UNKNOWN_CONTROLLER, 403, ErrorCodes.UNAUTHORIZED)
        if (controller.revoked) return rejected(source, RejectReason.REVOKED, 403, ErrorCodes.UNAUTHORIZED)
        val challenge = challenges.issue(controller.id)
        return ok(ProtocolJson.encodeToString(ChallengeResponse.serializer(), ChallengeResponse(PROTOCOL_VERSION, challenge, challenges.ttlMillis)))
    }

    suspend fun command(body: String, source: String): Reply {
        if (!limiter.allow(source)) return error(429, ErrorCodes.RATE_LIMITED)
        val req = decode<CommandRequest>(body) ?: return rejected(source, RejectReason.BAD_REQUEST, 400, ErrorCodes.BAD_REQUEST)
        val accepted = when (val v = verifier.verify(req)) {
            is Verification.Rejected -> return rejected(source, v.reason, if (v.reason == RejectReason.BAD_REQUEST) 400 else 403, ErrorCodes.UNAUTHORIZED)
            is Verification.Accepted -> v
        }
        val command = accepted.command
        onEvent(EndpointEvent.COMMAND_RECEIVED, "${command.name} ${Crypto.shortId(accepted.controller.id)}")
        val outcome = when {
            command == RemoteCommand.STATUS -> ExecutionResult(CommandResult.OK)
            command == RemoteCommand.UNLOCK && !lock.unlockEnabled() -> ExecutionResult(CommandResult.NOT_SENT, "UNLOCK_DISABLED")
            else -> lock.execute(command)
        }
        val status = lock.status()
        val unsigned = CommandResponse(
            v = PROTOCOL_VERSION,
            relayId = relayId,
            controllerId = accepted.controller.id,
            command = command.wire,
            challenge = req.challenge,
            result = outcome.result.wire,
            reason = outcome.reason,
            lockState = status.lockState,
            connection = status.connection,
            batteryPercent = status.batteryPercent ?: -1,
        )
        val signed = unsigned.copy(sig = signer.sign(unsigned.signedBytes()))
        return ok(ProtocolJson.encodeToString(CommandResponse.serializer(), signed))
    }

    private inline fun <reified T> decode(body: String): T? {
        if (body.length > MAX_BODY_CHARS) return null
        return try {
            ProtocolJson.decodeFromString<T>(body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun pairFailed(source: String, reason: RejectReason, status: Int, code: String): Reply {
        limiter.failed(source)
        onEvent(EndpointEvent.PAIRING_REJECTED, reason.name)
        return error(status, code)
    }

    private fun rejected(source: String, reason: RejectReason, status: Int, code: String): Reply {
        limiter.failed(source)
        onEvent(EndpointEvent.REQUEST_REJECTED, reason.name)
        return error(status, code)
    }

    private fun ok(body: String) = Reply(200, body)

    private fun error(status: Int, code: String) =
        Reply(status, ProtocolJson.encodeToString(ErrorResponse.serializer(), ErrorResponse(code)))

    companion object {
        const val MAX_BODY_CHARS = 4096
        const val MAX_CONTROLLERS = 8
        const val MAX_NAME_LENGTH = 32

        internal fun pairMacData(relayId: String, name: String, statusKey: String, unlockKey: String?): ByteArray =
            canonical(Tags.PAIR, relayId, name, statusKey, unlockKey ?: "")

        /** A controller's name as shown on the relay's screen: trimmed, printable, 1–32 characters. */
        fun sanitizeName(name: String): String? {
            val trimmed = name.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_NAME_LENGTH) return null
            if (trimmed.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
            return trimmed
        }
    }
}
