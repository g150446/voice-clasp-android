// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Strict JSON: unknown fields are an error, so a typo never silently drops a field. */
val ProtocolJson: Json = Json {
    ignoreUnknownKeys = false
    explicitNulls = false
    encodeDefaults = true
}

/** What a controller may ask for. There is no toggle. */
enum class RemoteCommand(val wire: String) {
    STATUS("status"),
    LOCK("lock"),
    UNLOCK("unlock");

    companion object {
        fun fromWire(text: String): RemoteCommand? = entries.firstOrNull { it.wire == text }
    }
}

/** Result of a command, as the relay reports it. */
enum class CommandResult(val wire: String) {
    /** Status only: the fields describe the current state. */
    OK("ok"),

    /** The lock confirmed the target state. */
    LOCKED("locked"),
    UNLOCKED("unlocked"),

    /** The command may or may not have run. The controller must not retry an unlock on its own. */
    UNKNOWN("unknown"),

    /** The command certainly did not reach the lock. */
    NOT_SENT("not_sent"),

    /** The lock refused it. */
    REJECTED("rejected");

    companion object {
        fun fromWire(text: String): CommandResult? = entries.firstOrNull { it.wire == text }
    }
}

/**
 * Sent once, with the secret from the pairing QR. [mac] is HMAC-SHA256(secret, canonical(PAIR, relayId, name,
 * statusKey, unlockKey or "")). Each proof is a signature by that key over canonical(PAIR_PROOF, relayId, mac),
 * showing the controller holds the private key.
 */
@Serializable
data class PairRequest(
    val v: Int,
    val relayId: String,
    val name: String,
    /** Signs status and lock. */
    val statusKey: String,
    /** Signs unlock. Absent for a controller that must never unlock. */
    val unlockKey: String? = null,
    val mac: String,
    val statusProof: String,
    val unlockProof: String? = null,
)

/** [sig] is the relay's signature over canonical(PAIR_OK, relayId, controllerId, mac). */
@Serializable
data class PairResponse(val v: Int, val relayId: String, val controllerId: String, val sig: String)

@Serializable
data class ChallengeRequest(val v: Int, val relayId: String, val controllerId: String)

@Serializable
data class ChallengeResponse(val v: Int, val challenge: String, val ttlMillis: Long)

/** [sig] is over canonical(COMMAND, relayId, controllerId, command, challenge); unlock with the unlock key. */
@Serializable
data class CommandRequest(
    val v: Int,
    val relayId: String,
    val controllerId: String,
    val command: String,
    val challenge: String,
    val sig: String,
)

/** Signed by the relay over [CommandResponse.signedBytes], which includes the request's challenge. */
@Serializable
data class CommandResponse(
    val v: Int,
    val relayId: String,
    val controllerId: String,
    val command: String,
    val challenge: String,
    val result: String,
    /** Enum name of why, for not_sent / unknown / rejected; empty otherwise. */
    val reason: String,
    /** LOCKED, UNLOCKED, MOVED or UNKNOWN. */
    val lockState: String,
    /** The relay's connection state with the lock, e.g. READY. */
    val connection: String,
    /** -1 when unknown. */
    val batteryPercent: Int,
    val sig: String = "",
) {
    fun signedBytes(): ByteArray = canonical(
        Tags.RESPONSE, v.toString(), relayId, controllerId, command, challenge, result, reason, lockState, connection,
        batteryPercent.toString(),
    )
}

/** Unsigned. Deliberately coarse: the relay's own record has the precise reason. */
@Serializable
data class ErrorResponse(val error: String)

object ErrorCodes {
    const val BAD_REQUEST = "bad_request"
    const val UNAUTHORIZED = "unauthorized"
    const val RATE_LIMITED = "rate_limited"
    const val PAIRING_FAILED = "pairing_failed"
    const val TOO_LARGE = "too_large"
    const val NOT_FOUND = "not_found"
    const val FORBIDDEN = "forbidden"
    const val UNSUPPORTED_MEDIA_TYPE = "unsupported_media_type"
}
