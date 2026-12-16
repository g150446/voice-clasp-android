// Ported from ble-lock-relay controller/ (Lock Controller). Same protocol, separate keys and pairing.
package com.g150446.voiceclasp.sesame

import io.github.blelockrelay.protocol.ChallengeRequest
import io.github.blelockrelay.protocol.ChallengeResponse
import io.github.blelockrelay.protocol.CommandRequest
import io.github.blelockrelay.protocol.CommandResponse
import io.github.blelockrelay.protocol.ControllerSide
import io.github.blelockrelay.protocol.Crypto
import io.github.blelockrelay.protocol.PROTOCOL_VERSION
import io.github.blelockrelay.protocol.PairRequest
import io.github.blelockrelay.protocol.PairResponse
import io.github.blelockrelay.protocol.PairingInfo
import io.github.blelockrelay.protocol.ProtocolJson
import io.github.blelockrelay.protocol.RemoteCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** What happened to one call. Never retried automatically. */
sealed interface SesameCallResult {
    /** A signed answer from the relay, checked against the relay's key from the pairing QR. */
    data class Answered(val response: CommandResponse) : SesameCallResult

    /** The relay refused the request before acting on it. */
    data class Refused(val httpStatus: Int, val code: String) : SesameCallResult

    /** The request never reached the relay: certainly not run. */
    data object NotReached : SesameCallResult

    /** Sent, but no usable answer came back. The command may have run. */
    data object NoAnswer : SesameCallResult

    /** An answer came back but its signature or contents do not match: not trusted. */
    data object Untrusted : SesameCallResult
}

sealed interface SesamePairResult {
    data class Paired(val pairing: SesamePairing) : SesamePairResult
    data class Refused(val httpStatus: Int, val code: String) : SesamePairResult
    data object NotReached : SesamePairResult
    data object Failed : SesamePairResult
}

private class Http(val status: Int, val body: String)

/** Thrown when the request was written but nothing usable came back. */
private class AfterSendException : IOException()

object SesameRelayClient {

    suspend fun pair(info: PairingInfo, name: String): SesamePairResult = withContext(Dispatchers.IO) {
        if (!SesameHostPolicy.isTailscaleAddress(info.host)) return@withContext SesamePairResult.Failed
        val statusKey = SesameKeys.create(SesameKey.STATUS)
        val unlockKey = SesameKeys.create(SesameKey.UNLOCK)
        var ok = false
        try {
            val req = ControllerSide.pairRequest(info, name, statusKey, unlockKey)
            val http = try {
                post(info.host, info.port, "/v1/pair", ProtocolJson.encodeToString(PairRequest.serializer(), req))
            } catch (_: AfterSendException) {
                return@withContext SesamePairResult.Failed
            } catch (_: IOException) {
                return@withContext SesamePairResult.NotReached
            }
            if (http.status != 200) return@withContext SesamePairResult.Refused(http.status, errorCode(http.body))
            val resp = decode(http.body, PairResponse.serializer()) ?: return@withContext SesamePairResult.Failed
            if (!ControllerSide.checkPairResponse(info, req, resp)) return@withContext SesamePairResult.Failed
            ok = true
            SesamePairResult.Paired(SesamePairing(info.host, info.port, info.relayPublicKey, info.relayId, resp.controllerId, name))
        } finally {
            if (!ok) SesameKeys.deleteAll()
        }
    }

    suspend fun send(p: SesamePairing, command: RemoteCommand): SesameCallResult = withContext(Dispatchers.IO) {
        if (!SesameHostPolicy.isTailscaleAddress(p.host) || Crypto.idOf(p.relayPublicKey) != p.relayId) {
            return@withContext SesameCallResult.Untrusted
        }
        val keyRole = if (command == RemoteCommand.UNLOCK) SesameKey.UNLOCK else SesameKey.STATUS
        val key = SesameKeys.privateKey(keyRole) ?: return@withContext SesameCallResult.NotReached

        // Getting a challenge changes nothing on the lock, so any failure here means "not sent".
        val challenge = try {
            val http = post(
                p.host, p.port, "/v1/challenge",
                ProtocolJson.encodeToString(ChallengeRequest.serializer(), ChallengeRequest(PROTOCOL_VERSION, p.relayId, p.controllerId)),
            )
            if (http.status != 200) return@withContext SesameCallResult.Refused(http.status, errorCode(http.body))
            decode(http.body, ChallengeResponse.serializer())?.challenge ?: return@withContext SesameCallResult.NotReached
        } catch (_: IOException) {
            return@withContext SesameCallResult.NotReached
        }

        val req = ControllerSide.commandRequest(p.relayId, p.controllerId, command, challenge, key)
        val http = try {
            post(p.host, p.port, "/v1/command", ProtocolJson.encodeToString(CommandRequest.serializer(), req))
        } catch (_: AfterSendException) {
            return@withContext SesameCallResult.NoAnswer
        } catch (_: IOException) {
            return@withContext SesameCallResult.NotReached
        }
        if (http.status != 200) return@withContext SesameCallResult.Refused(http.status, errorCode(http.body))
        val resp = decode(http.body, CommandResponse.serializer()) ?: return@withContext SesameCallResult.Untrusted
        if (!ControllerSide.checkCommandResponse(p.relayPublicKey, req, resp)) return@withContext SesameCallResult.Untrusted
        SesameCallResult.Answered(resp)
    }

    /**
     * POSTs [json]. Throws a plain IOException if the connection could not be made (nothing sent), and
     * [AfterSendException] for any failure once the body may have been sent.
     */
    private fun post(host: String, port: Int, path: String, json: String): Http {
        val conn = URL("http", host, port, path).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 25_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Content-Type", "application/json")
            val bytes = json.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            // A failure here means nothing was sent.
            conn.connect()
            try {
                conn.outputStream.use { it.write(bytes) }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { s -> readLimited(s) } ?: ""
                return Http(status, body)
            } catch (_: IOException) {
                throw AfterSendException()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(s: java.io.InputStream): String {
        val buf = ByteArray(MAX_RESPONSE_BYTES + 1)
        var n = 0
        while (n < buf.size) {
            val r = s.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        if (n > MAX_RESPONSE_BYTES) throw IOException("response too large")
        return String(buf, 0, n, Charsets.UTF_8)
    }

    private fun <T> decode(body: String, serializer: kotlinx.serialization.KSerializer<T>): T? = try {
        ProtocolJson.decodeFromString(serializer, body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun errorCode(body: String): String =
        Regex(""""error":"([a-z_]+)"""").find(body)?.groupValues?.get(1) ?: ""

    private const val MAX_RESPONSE_BYTES = 8192
}
