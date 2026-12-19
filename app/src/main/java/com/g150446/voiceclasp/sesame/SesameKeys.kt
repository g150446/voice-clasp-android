// Ported from ble-lock-relay controller/ (Lock Controller). Same protocol, separate keys and pairing.
package com.g150446.voiceclasp.sesame

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec

/**
 * This phone's two signing keys, EC P-256 in Android Keystore, never exportable.
 * STATUS signs status and lock; UNLOCK signs unlock only. Both are usable only while the phone is unlocked
 * (setUnlockedDeviceRequired). By the user's choice there is no per-use biometric check.
 */
enum class SesameKey(val alias: String) {
    STATUS("voiceclasp_sesame_status_v1"),
    UNLOCK("voiceclasp_sesame_unlock_v1"),
}

object SesameKeys {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    /** Replaces any existing key under [key]'s alias with a new one. */
    fun create(key: SesameKey): KeyPair {
        deleteAll(key)
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(key.alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUnlockedDeviceRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()

        val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        return try {
            gen.initialize(spec(strongBox = true))
            gen.generateKeyPair()
        } catch (_: StrongBoxUnavailableException) {
            gen.initialize(spec(strongBox = false))
            gen.generateKeyPair()
        }
    }

    fun privateKey(key: SesameKey): PrivateKey? = keyStore().getKey(key.alias, null) as? PrivateKey

    fun deleteAll(vararg keys: SesameKey = SesameKey.entries.toTypedArray()) {
        val ks = keyStore()
        for (k in keys) if (ks.containsAlias(k.alias)) ks.deleteEntry(k.alias)
    }
}
