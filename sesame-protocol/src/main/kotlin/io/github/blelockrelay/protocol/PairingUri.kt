// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import java.net.URI

/**
 * Contents of the pairing QR: `blr://pair?v=1&host=…&port=…&pk=…&s=…&exp=…`.
 * Holds the one-time pairing secret: never log it or turn it into a string except to show the QR.
 */
class PairingInfo(
    /** IPv4 literal of the relay on the tailnet. */
    val host: String,
    val port: Int,
    /** Base64url SPKI of the relay's public key. */
    val relayPublicKey: String,
    /** Base64url of the 32-byte one-time secret. */
    val secret: String,
    /** Wall-clock expiry, seconds since the epoch. Informational: the relay enforces its own timer. */
    val expiresAtEpochSeconds: Long,
) {
    val relayId: String get() = Crypto.idOf(relayPublicKey)

    fun toUri(): String =
        "blr://pair?v=$PROTOCOL_VERSION&host=$host&port=$port&pk=$relayPublicKey&s=$secret&exp=$expiresAtEpochSeconds"

    override fun toString(): String = "PairingInfo(host=<redacted>, port=$port, secret=<redacted>)"

    companion object {
        private const val MAX_URI_LENGTH = 512

        /** Null for anything that is not a well-formed version-1 pairing URI. Every parameter exactly once. */
        fun parse(text: String): PairingInfo? {
            if (text.length > MAX_URI_LENGTH) return null
            val uri = try {
                URI(text)
            } catch (_: Exception) {
                return null
            }
            if (uri.scheme != "blr" || uri.host != "pair" || uri.rawFragment != null) return null
            val query = uri.rawQuery ?: return null
            val params = HashMap<String, String>()
            for (part in query.split('&')) {
                val eq = part.indexOf('=')
                if (eq <= 0) return null
                val key = part.substring(0, eq)
                if (params.put(key, part.substring(eq + 1)) != null) return null
            }
            if (params.keys != setOf("v", "host", "port", "pk", "s", "exp")) return null
            if (params["v"] != PROTOCOL_VERSION.toString()) return null
            val host = params.getValue("host").takeIf(::isIpv4Literal) ?: return null
            val port = params.getValue("port").toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val pk = params.getValue("pk").takeIf { Crypto.parsePublicKey(it) != null } ?: return null
            val secret = params.getValue("s").takeIf { B64.decode(it)?.size == PairingSession.SECRET_BYTES } ?: return null
            val exp = params.getValue("exp").toLongOrNull()?.takeIf { it > 0 } ?: return null
            return PairingInfo(host, port, pk, secret, exp)
        }

        fun isIpv4Literal(text: String): Boolean {
            val parts = text.split('.')
            return parts.size == 4 && parts.all { p ->
                p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && (p == "0" || !p.startsWith("0")) && p.toInt() <= 255
            }
        }
    }
}
