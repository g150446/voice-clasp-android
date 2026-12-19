// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** ECDSA P-256 with SHA-256 for signatures, HMAC-SHA256 for the pairing secret. Nothing else. */
object Crypto {
    const val SIGNATURE_ALGORITHM = "SHA256withECDSA"

    /** Order of the P-256 group: used to make sure a received key is on P-256 and not some other curve. */
    private val P256_ORDER = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)

    /** A received public key is a base64url SPKI (X.509) encoding of a P-256 key. Null if it is anything else. */
    fun parsePublicKey(b64: String): ECPublicKey? {
        if (b64.length > MAX_PUBLIC_KEY_CHARS) return null
        val der = B64.decode(b64) ?: return null
        return try {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der)) as? ECPublicKey ?: return null
            if (key.params.order != P256_ORDER || key.params.curve.field.fieldSize != 256) return null
            key
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ClassCastException) {
            null
        }
    }

    fun encodePublicKey(key: PublicKey): String = B64.encode(key.encoded)

    /** Identifier of a key: base64url of SHA-256 over its SPKI encoding (43 characters). */
    fun idOf(publicKeyB64: String): String {
        val der = B64.decode(publicKeyB64) ?: throw IllegalArgumentException("not base64url")
        return B64.encode(sha256(der))
    }

    fun idOf(key: PublicKey): String = B64.encode(sha256(key.encoded))

    /** The first characters of an identifier, for records and the screen. Not a security boundary. */
    fun shortId(id: String): String = id.take(6)

    fun verify(key: PublicKey, data: ByteArray, signatureB64: String): Boolean {
        if (signatureB64.length > MAX_SIGNATURE_CHARS) return false
        val sig = B64.decode(signatureB64) ?: return false
        return try {
            Signature.getInstance(SIGNATURE_ALGORITHM).run {
                initVerify(key)
                update(data)
                verify(sig)
            }
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    fun sign(key: PrivateKey, data: ByteArray): String =
        B64.encode(Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initSign(key)
            update(data)
            sign()
        })

    fun hmac(secret: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(secret, "HmacSHA256"))
            doFinal(data)
        }

    /** A software P-256 key pair, for clients and tests. The relay keeps its own key in Android Keystore. */
    fun newKeyPair(random: SecureRandom = SecureRandom()): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"), random)
            generateKeyPair()
        }

    fun randomBytes(n: Int, random: SecureRandom = SecureRandom()): ByteArray = ByteArray(n).also(random::nextBytes)

    /** SPKI of a P-256 key is 91 bytes (122 characters); leave a little room. */
    const val MAX_PUBLIC_KEY_CHARS = 200

    /** DER ECDSA P-256 signatures are at most 72 bytes (96 characters). */
    const val MAX_SIGNATURE_CHARS = 100
}

/** Signs with the relay's key. On the relay this is an Android Keystore key that never leaves the device. */
interface RelaySigner {
    /** Base64url SPKI of the relay's public key. */
    val publicKey: String

    fun sign(data: ByteArray): String
}

/** A [RelaySigner] over a software key. For tests and development only. */
class SoftwareSigner(private val keyPair: KeyPair) : RelaySigner {
    override val publicKey: String = Crypto.encodePublicKey(keyPair.public)

    override fun sign(data: ByteArray): String = Crypto.sign(keyPair.private, data)
}
