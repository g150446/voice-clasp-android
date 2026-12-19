// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

/** Why a request was refused. Recorded on the relay; the controller only sees a coarse error. */
enum class RejectReason {
    BAD_REQUEST,
    WRONG_VERSION,
    WRONG_RELAY,
    UNKNOWN_CONTROLLER,
    REVOKED,
    CHALLENGE_MISSING,
    CHALLENGE_EXPIRED,
    CHALLENGE_WRONG_CONTROLLER,
    KEY_NOT_ALLOWED,
    BAD_SIGNATURE,
    RATE_LIMITED,
    NO_PAIRING,
    PAIRING_EXPIRED,
    BAD_MAC,
    BAD_PROOF,
    ALREADY_PAIRED,
    TOO_MANY_CONTROLLERS,
}

sealed interface Verification {
    data class Accepted(val controller: ControllerRecord, val command: RemoteCommand) : Verification
    data class Rejected(val reason: RejectReason) : Verification
}

/**
 * Checks one command request, in this order: version, relay, controller (registered, not revoked), challenge
 * (exists, fresh, issued to this controller; consumed whatever happens next), key (unlock needs the unlock key,
 * everything else the status key), signature. The first failure wins.
 */
class CommandVerifier(
    private val relayId: String,
    private val controllers: ControllerStore,
    private val challenges: ChallengeStore,
) {
    fun verify(req: CommandRequest): Verification {
        if (req.v != PROTOCOL_VERSION) return reject(RejectReason.WRONG_VERSION)
        if (req.relayId != relayId) return reject(RejectReason.WRONG_RELAY)
        val command = RemoteCommand.fromWire(req.command) ?: return reject(RejectReason.BAD_REQUEST)
        val controller = controllers.find(req.controllerId) ?: return reject(RejectReason.UNKNOWN_CONTROLLER)
        if (controller.revoked) return reject(RejectReason.REVOKED)
        when (challenges.consume(req.challenge, controller.id)) {
            ChallengeStore.Check.VALID -> Unit
            ChallengeStore.Check.MISSING -> return reject(RejectReason.CHALLENGE_MISSING)
            ChallengeStore.Check.EXPIRED -> return reject(RejectReason.CHALLENGE_EXPIRED)
            ChallengeStore.Check.WRONG_CONTROLLER -> return reject(RejectReason.CHALLENGE_WRONG_CONTROLLER)
        }
        val keyB64 = if (command == RemoteCommand.UNLOCK) controller.unlockKey else controller.statusKey
        val key = keyB64?.let(Crypto::parsePublicKey) ?: return reject(RejectReason.KEY_NOT_ALLOWED)
        val signed = canonical(Tags.COMMAND, relayId, controller.id, command.wire, req.challenge)
        if (!Crypto.verify(key, signed, req.sig)) return reject(RejectReason.BAD_SIGNATURE)
        return Verification.Accepted(controller, command)
    }

    private fun reject(reason: RejectReason) = Verification.Rejected(reason)
}
