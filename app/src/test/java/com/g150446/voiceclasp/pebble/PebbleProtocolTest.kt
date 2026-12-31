package com.g150446.voiceclasp.pebble

import com.g150446.voiceclasp.VoiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PebbleProtocolTest {

    @Test
    fun chunkUtf8_keepsJapaneseCharactersWhole() {
        // 3 bytes per character: 10 bytes fit three of them.
        val chunks = chunkUtf8("あいうえおかきくけこ", 10)
        assertEquals(listOf("あいう", "えおか", "きくけ", "こ"), chunks)
        chunks.forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= 10) }
    }

    @Test
    fun chunkUtf8_keepsSurrogatePairsTogether() {
        val text = "a😀b😀"
        val chunks = chunkUtf8(text, 5)
        assertEquals(text, chunks.joinToString(""))
        chunks.forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= 5) }
        assertEquals(listOf("a😀", "b😀"), chunks)
    }

    @Test
    fun chunkUtf8_emptyTextGivesOneEmptyChunk() {
        assertEquals(listOf(""), chunkUtf8("", 1000))
    }

    @Test
    fun truncateUtf8_cutsOnCharacterBoundary() {
        assertEquals("あい", truncateUtf8("あいう", 8))
        assertEquals("abc", truncateUtf8("abc", 8))
    }

    @Test
    fun buildResponseMessages_numbersChunksAndCarriesSeq() {
        val text = "あ".repeat(700) // 2100 bytes -> 3 chunks of <= 1000 bytes
        val messages = buildResponseMessages(text, seq = 7)
        assertEquals(3, messages.size)
        messages.forEachIndexed { i, m ->
            assertEquals(PebbleValue.Int32(PebbleCmd.RESPONSE), m[PebbleKey.CMD])
            assertEquals(PebbleValue.Int32(i), m[PebbleKey.CHUNK_INDEX])
            assertEquals(PebbleValue.Int32(3), m[PebbleKey.CHUNK_TOTAL])
            assertEquals(PebbleValue.Int32(7), m[PebbleKey.SEQ])
        }
        val joined = messages.joinToString("") { (it[PebbleKey.TEXT] as PebbleValue.Str).value }
        assertEquals(text, joined)
    }

    @Test
    fun buildResponseMessages_capsAtWatchBuffer() {
        val messages = buildResponseMessages("x".repeat(10_000), seq = 1)
        val total = messages.sumOf {
            (it[PebbleKey.TEXT] as PebbleValue.Str).value.toByteArray(Charsets.UTF_8).size
        }
        assertEquals(PEBBLE_RESPONSE_MAX_BYTES, total)
    }

    @Test
    fun dictionaryJson_roundTrips() {
        val values = mapOf(
            PebbleKey.CMD to PebbleValue.Int32(PebbleCmd.TRANSCRIPT),
            PebbleKey.TEXT to PebbleValue.Str("明日の予定は？"),
        )
        assertEquals(values, decodePebbleDictionary(encodePebbleDictionary(values)))
    }

    @Test
    fun decode_acceptsCoreAppJsonShape() {
        // What libpebble3 produces for a watch dict_write_int32 / dict_write_cstring.
        val json = """[{"key":1,"type":"int","length":4,"value":2},""" +
            """{"key":2,"type":"string","length":0,"value":"こんにちは"}]"""
        val message = parsePebbleMessage(decodePebbleDictionary(json))
        assertEquals(PebbleInbound.Transcript("こんにちは"), message)
    }

    @Test
    fun parse_helloCarriesCapabilities() {
        val json = """[{"key":1,"type":"int","length":4,"value":1},""" +
            """{"key":7,"type":"int","length":4,"value":3},""" +
            """{"key":8,"type":"string","length":0,"value":"basalt"},""" +
            """{"key":9,"type":"int","length":4,"value":5},""" +
            """{"key":10,"type":"int","length":4,"value":144},""" +
            """{"key":11,"type":"int","length":4,"value":1}]"""
        val hello = parsePebbleMessage(decodePebbleDictionary(json)) as PebbleInbound.Hello
        val info = hello.info
        assertEquals("basalt", info.platform)
        assertTrue(info.hasMicrophone)
        assertFalse(info.isRound)
        assertTrue(info.isColor)
        assertTrue(info.protocolCompatible)
        assertEquals("Pebble Time (basalt)", info.displayName)
    }

    @Test
    fun parse_unknownModelFallsBackToPlatform() {
        val info = PebbleWatchInfo(model = 99, platform = "gabbro", caps = 0, screenWidth = 260, protocolVersion = 1)
        assertEquals("Pebble (gabbro)", info.displayName)
        assertFalse(info.hasMicrophone)
    }

    @Test
    fun parse_simpleCommands() {
        fun cmd(c: Int) = mapOf(PebbleKey.CMD to PebbleValue.Int32(c))
        assertEquals(PebbleInbound.Confirm, parsePebbleMessage(cmd(PebbleCmd.CONFIRM)))
        assertEquals(PebbleInbound.Cancel, parsePebbleMessage(cmd(PebbleCmd.CANCEL)))
        assertEquals(PebbleInbound.RecordToggle, parsePebbleMessage(cmd(PebbleCmd.RECORD_TOGGLE)))
        assertEquals(PebbleInbound.Unknown(null), parsePebbleMessage(emptyMap()))
    }

    @Test
    fun dictationError_ignoresUserEndedSessions() {
        assertNull(dictationErrorMessage(1))
        assertNull(dictationErrorMessage(3))
        assertNull(dictationErrorMessage(4))
        assertTrue(dictationErrorMessage(5)!!.contains("通信"))
    }

    @Test
    fun phoneState_mapsEveryVoiceState() {
        assertEquals(PebblePhoneState.READY, phoneStateFor(VoiceState.READY))
        assertEquals(PebblePhoneState.RESPONDING, phoneStateFor(VoiceState.RESPONDING))
        assertEquals(PebblePhoneState.ERROR, phoneStateFor(VoiceState.ERROR))
    }

    @Test
    fun statusLabel_offMeansNodeOnly() {
        val (label, problem) = pebbleStatusLabel(enabled = false, status = PebbleStatus())
        assertTrue(label.contains("Node"))
        assertFalse(problem)
    }
}
