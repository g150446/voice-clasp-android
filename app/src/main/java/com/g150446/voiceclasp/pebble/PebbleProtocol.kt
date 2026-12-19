package com.g150446.voiceclasp.pebble

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Wire contract with the voice-clasp-pebble watchapp (`src/c/protocol.h`).
 * Keep the two files in step; bump [PEBBLE_PROTOCOL_VERSION] on incompatible changes.
 */
internal const val PEBBLE_PROTOCOL_VERSION = 1

/** The watchapp's UUID (package.json `pebble.uuid`). */
internal val PEBBLE_APP_UUID: UUID = UUID.fromString("798fa404-3164-495a-becb-3dba590f348b")

/** AppMessage keys, fixed in the watchapp's package.json `messageKeys`. */
internal object PebbleKey {
    const val CMD = 1
    const val TEXT = 2
    const val STATE = 3
    const val CHUNK_INDEX = 4
    const val CHUNK_TOTAL = 5
    const val SEQ = 6
    const val MODEL = 7
    const val PLATFORM = 8
    const val CAPS = 9
    const val SCREEN_W = 10
    const val PROTO = 11
}

internal object PebbleCmd {
    // Watch -> phone
    const val HELLO = 1
    const val TRANSCRIPT = 2
    const val TAP = 3
    const val CONFIRM = 4
    const val CANCEL = 5
    const val DICTATION_ERROR = 6
    const val RECORD_TOGGLE = 7

    // Phone -> watch
    const val STATE = 64
    const val RESPONSE = 65
    const val CONFIRM_PENDING = 66
    const val HELLO_REQUEST = 67
}

/** Phone pipeline state as the watch understands it (mirrors [com.g150446.voiceclasp.VoiceState]). */
internal object PebblePhoneState {
    const val READY = 0
    const val RECORDING = 1
    const val TRANSCRIBING = 2
    const val RESPONDING = 3
    const val SPEAKING = 4
    const val ERROR = 5
}

internal const val PEBBLE_CAP_MIC = 1 shl 0
internal const val PEBBLE_CAP_ROUND = 1 shl 1
internal const val PEBBLE_CAP_COLOR = 1 shl 2

/** Response chunk size in UTF-8 bytes; the watch inbox is opened at up to 2 KB. */
internal const val PEBBLE_RESPONSE_CHUNK_BYTES = 1000

/** The watch keeps at most this much of a response (comm.c RESPONSE_MAX minus the NUL). */
internal const val PEBBLE_RESPONSE_MAX_BYTES = 4095

/** A message from the watch, decoded. */
internal sealed interface PebbleInbound {
    data class Hello(val info: PebbleWatchInfo) : PebbleInbound
    data class Transcript(val text: String) : PebbleInbound
    data object Tap : PebbleInbound
    data object Confirm : PebbleInbound
    data object Cancel : PebbleInbound
    data class DictationError(val status: Int) : PebbleInbound
    data object RecordToggle : PebbleInbound
    data class Unknown(val cmd: Int?) : PebbleInbound
}

/** One AppMessage tuple, in the JSON shape PebbleKit Classic uses for `msg_data`. */
internal sealed interface PebbleValue {
    data class Str(val value: String) : PebbleValue
    data class Int32(val value: Int) : PebbleValue
    data class Uint(val value: Long, val width: Int) : PebbleValue
    data class Bytes(val value: ByteArray) : PebbleValue {
        override fun equals(other: Any?): Boolean = other is Bytes && value.contentEquals(other.value)
        override fun hashCode(): Int = value.contentHashCode()
    }
}

/**
 * Decodes PebbleKit Classic `msg_data`: `[{"key":1,"type":"int","length":4,"value":2}, ...]`.
 * Integer tuples of any width and signedness come back as numbers; bytes are base64.
 */
internal fun decodePebbleDictionary(json: String?): Map<Int, PebbleValue> {
    if (json.isNullOrBlank()) return emptyMap()
    val array = JSONArray(json)
    val out = LinkedHashMap<Int, PebbleValue>()
    for (i in 0 until array.length()) {
        val o = array.getJSONObject(i)
        val key = o.getInt("key")
        val value = when (o.getString("type")) {
            "string" -> PebbleValue.Str(o.getString("value"))
            "int" -> PebbleValue.Int32(o.getInt("value"))
            "uint" -> PebbleValue.Uint(o.getLong("value"), o.optInt("length", 4))
            "bytes" -> PebbleValue.Bytes(java.util.Base64.getDecoder().decode(o.getString("value")))
            else -> continue
        }
        out[key] = value
    }
    return out
}

/** Encodes tuples for an outgoing `com.getpebble.action.app.SEND`. Strings and int32 only. */
internal fun encodePebbleDictionary(values: Map<Int, PebbleValue>): String {
    val array = JSONArray()
    for ((key, value) in values) {
        val o = JSONObject().put("key", key)
        when (value) {
            is PebbleValue.Str -> o.put("type", "string").put("length", 0).put("value", value.value)
            is PebbleValue.Int32 -> o.put("type", "int").put("length", 4).put("value", value.value)
            is PebbleValue.Uint -> o.put("type", "uint").put("length", value.width).put("value", value.value)
            is PebbleValue.Bytes -> o.put("type", "bytes").put("length", 0)
                .put("value", java.util.Base64.getEncoder().encodeToString(value.value))
        }
        array.put(o)
    }
    return array.toString()
}

private fun Map<Int, PebbleValue>.int(key: Int): Int? = when (val v = this[key]) {
    is PebbleValue.Int32 -> v.value
    is PebbleValue.Uint -> v.value.toInt()
    else -> null
}

private fun Map<Int, PebbleValue>.str(key: Int): String? = (this[key] as? PebbleValue.Str)?.value

internal fun parsePebbleMessage(values: Map<Int, PebbleValue>): PebbleInbound =
    when (val cmd = values.int(PebbleKey.CMD)) {
        PebbleCmd.HELLO -> PebbleInbound.Hello(
            PebbleWatchInfo(
                model = values.int(PebbleKey.MODEL) ?: -1,
                platform = values.str(PebbleKey.PLATFORM) ?: "unknown",
                caps = values.int(PebbleKey.CAPS) ?: 0,
                screenWidth = values.int(PebbleKey.SCREEN_W) ?: 0,
                protocolVersion = values.int(PebbleKey.PROTO) ?: 0,
            )
        )
        PebbleCmd.TRANSCRIPT -> PebbleInbound.Transcript(values.str(PebbleKey.TEXT).orEmpty())
        PebbleCmd.TAP -> PebbleInbound.Tap
        PebbleCmd.CONFIRM -> PebbleInbound.Confirm
        PebbleCmd.CANCEL -> PebbleInbound.Cancel
        PebbleCmd.DICTATION_ERROR -> PebbleInbound.DictationError(values.int(PebbleKey.STATE) ?: -1)
        PebbleCmd.RECORD_TOGGLE -> PebbleInbound.RecordToggle
        else -> PebbleInbound.Unknown(cmd)
    }

/**
 * Splits [text] into pieces of at most [maxBytes] UTF-8 bytes without cutting a
 * character (surrogate pairs stay together). Empty text gives one empty chunk so
 * the watch still learns that the response was cleared.
 */
internal fun chunkUtf8(text: String, maxBytes: Int): List<String> {
    require(maxBytes >= 4) { "maxBytes must fit one UTF-8 character" }
    if (text.isEmpty()) return listOf("")
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    var currentBytes = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val len = Character.charCount(cp)
        val bytes = utf8Length(cp)
        if (currentBytes + bytes > maxBytes) {
            chunks += current.toString()
            current.setLength(0)
            currentBytes = 0
        }
        current.appendCodePoint(cp)
        currentBytes += bytes
        i += len
    }
    if (current.isNotEmpty()) chunks += current.toString()
    return chunks
}

/** Cuts [text] to at most [maxBytes] UTF-8 bytes on a character boundary. */
internal fun truncateUtf8(text: String, maxBytes: Int): String {
    var bytes = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val b = utf8Length(cp)
        if (bytes + b > maxBytes) return text.substring(0, i)
        bytes += b
        i += Character.charCount(cp)
    }
    return text
}

private fun utf8Length(codePoint: Int): Int = when {
    codePoint < 0x80 -> 1
    codePoint < 0x800 -> 2
    codePoint < 0x10000 -> 3
    else -> 4
}

/** Builds the RESPONSE messages for one response; [seq] tells the watch a new one began. */
internal fun buildResponseMessages(text: String, seq: Int): List<Map<Int, PebbleValue>> {
    val chunks = chunkUtf8(truncateUtf8(text, PEBBLE_RESPONSE_MAX_BYTES), PEBBLE_RESPONSE_CHUNK_BYTES)
    return chunks.mapIndexed { index, chunk ->
        mapOf(
            PebbleKey.CMD to PebbleValue.Int32(PebbleCmd.RESPONSE),
            PebbleKey.TEXT to PebbleValue.Str(chunk),
            PebbleKey.CHUNK_INDEX to PebbleValue.Int32(index),
            PebbleKey.CHUNK_TOTAL to PebbleValue.Int32(chunks.size),
            PebbleKey.SEQ to PebbleValue.Int32(seq),
        )
    }
}

internal fun buildStateMessage(state: Int): Map<Int, PebbleValue> = mapOf(
    PebbleKey.CMD to PebbleValue.Int32(PebbleCmd.STATE),
    PebbleKey.STATE to PebbleValue.Int32(state),
)

internal fun buildConfirmPendingMessage(prompt: String?): Map<Int, PebbleValue> = mapOf(
    PebbleKey.CMD to PebbleValue.Int32(PebbleCmd.CONFIRM_PENDING),
    // The watch copies at most 255 bytes of the prompt.
    PebbleKey.TEXT to PebbleValue.Str(truncateUtf8(prompt.orEmpty(), 255)),
)

internal fun buildHelloRequestMessage(): Map<Int, PebbleValue> = mapOf(
    PebbleKey.CMD to PebbleValue.Int32(PebbleCmd.HELLO_REQUEST),
)
