// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64

/** Protocol version carried in every message as `v`. */
const val PROTOCOL_VERSION = 1

/** Domain-separation tags: a signature or MAC made for one purpose never verifies for another. */
internal object Tags {
    const val PAIR = "ble-lock-relay/1/pair"
    const val PAIR_PROOF = "ble-lock-relay/1/pair-proof"
    const val PAIR_OK = "ble-lock-relay/1/pair-ok"
    const val COMMAND = "ble-lock-relay/1/command"
    const val RESPONSE = "ble-lock-relay/1/response"
}

/** URL-safe Base64 without padding, the only binary encoding in the protocol. */
object B64 {
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encode(bytes: ByteArray): String = encoder.encodeToString(bytes)

    /** Null for anything that is not strict unpadded base64url. */
    fun decode(text: String): ByteArray? {
        if (text.isEmpty() || text.any { !(it.isLetterOrDigit() && it.code < 128) && it != '-' && it != '_' }) return null
        return try {
            decoder.decode(text)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/**
 * What is signed or MACed: each field as a 4-byte big-endian length followed by its UTF-8 bytes.
 * Independent of JSON key order or whitespace, and no field can run into the next.
 */
fun canonical(vararg fields: String): ByteArray {
    val out = ByteArrayOutputStream()
    for (field in fields) {
        val bytes = field.toByteArray(Charsets.UTF_8)
        val n = bytes.size
        out.write(n ushr 24); out.write(n ushr 16); out.write(n ushr 8); out.write(n)
        out.write(bytes)
    }
    return out.toByteArray()
}

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

/** Constant-time comparison. */
internal fun sameBytes(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
