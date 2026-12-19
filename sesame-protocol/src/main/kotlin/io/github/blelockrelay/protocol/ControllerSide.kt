// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import java.security.KeyPair
import java.security.PrivateKey

/** What a controller (the phone app in phase 3, the dev client now) needs to build and check messages. */
object ControllerSide {

    fun pairRequest(info: PairingInfo, name: String, statusKey: KeyPair, unlockKey: KeyPair?): PairRequest {
        val relayId = info.relayId
        val statusB64 = Crypto.encodePublicKey(statusKey.public)
        val unlockB64 = unlockKey?.let { Crypto.encodePublicKey(it.public) }
        val secret = B64.decode(info.secret) ?: throw IllegalArgumentException("bad pairing secret")
        val mac = try {
            B64.encode(Crypto.hmac(secret, RelayEndpoint.pairMacData(relayId, name, statusB64, unlockB64)))
        } finally {
            secret.fill(0)
        }
        val proof = canonical(Tags.PAIR_PROOF, relayId, mac)
        return PairRequest(
            v = PROTOCOL_VERSION,
            relayId = relayId,
            name = name,
            statusKey = statusB64,
            unlockKey = unlockB64,
            mac = mac,
            statusProof = Crypto.sign(statusKey.private, proof),
            unlockProof = unlockKey?.let { Crypto.sign(it.private, proof) },
        )
    }

    /** True if [resp] is the relay's signed acceptance of [req] and names the controller id of its status key. */
    fun checkPairResponse(info: PairingInfo, req: PairRequest, resp: PairResponse): Boolean {
        val relayKey = Crypto.parsePublicKey(info.relayPublicKey) ?: return false
        return resp.v == PROTOCOL_VERSION &&
            resp.relayId == info.relayId &&
            resp.controllerId == Crypto.idOf(req.statusKey) &&
            Crypto.verify(relayKey, canonical(Tags.PAIR_OK, resp.relayId, resp.controllerId, req.mac), resp.sig)
    }

    fun commandRequest(
        relayId: String,
        controllerId: String,
        command: RemoteCommand,
        challenge: String,
        signingKey: PrivateKey,
    ): CommandRequest = CommandRequest(
        v = PROTOCOL_VERSION,
        relayId = relayId,
        controllerId = controllerId,
        command = command.wire,
        challenge = challenge,
        sig = Crypto.sign(signingKey, canonical(Tags.COMMAND, relayId, controllerId, command.wire, challenge)),
    )

    /** True only if [resp] is signed by the relay and answers exactly [req] (same relay, controller, command, challenge). */
    fun checkCommandResponse(relayPublicKey: String, req: CommandRequest, resp: CommandResponse): Boolean {
        val relayKey = Crypto.parsePublicKey(relayPublicKey) ?: return false
        return resp.v == PROTOCOL_VERSION &&
            resp.relayId == req.relayId &&
            resp.relayId == Crypto.idOf(relayPublicKey) &&
            resp.controllerId == req.controllerId &&
            resp.command == req.command &&
            resp.challenge == req.challenge &&
            CommandResult.fromWire(resp.result) != null &&
            Crypto.verify(relayKey, resp.signedBytes(), resp.sig)
    }
}
