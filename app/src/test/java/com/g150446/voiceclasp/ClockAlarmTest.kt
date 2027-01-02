package com.g150446.voiceclasp

import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockAlarmTest {
    private val morning = at("2027-01-02T08:30:20")
    private val noon = at("2027-01-02T13:00:00")
    private val night = at("2027-01-02T23:10:00")

    private fun at(text: String) = LocalDateTime.parse(text)
    private fun timer(text: String) = (parseClockRequest(text, noon) as? ClockRequest.Timer)?.seconds
    private fun alarm(text: String, now: LocalDateTime) = (parseClockRequest(text, now) as? ClockRequest.Alarm)?.at

    @Test
    fun `a time from now becomes a timer`() {
        mapOf(
            "1分後にアラームをセットして" to 60L,
            "１分後に、アラームをセットして。" to 60L,
            "一分後にアラームをセットしてください" to 60L,
            "30分後に起こして" to 1800L,
            "三十五分後に起こしてくれる？" to 2100L,
            "1時間半後に目覚ましをかけて" to 5400L,
            "1時間20分後に起こして" to 4800L,
            "2分半後にアラームを鳴らして" to 150L,
            "90秒後にアラームを設定して" to 90L,
            "3分のタイマーをセットして" to 180L,
            "3分間のタイマーをかけて" to 180L,
            "タイマーを5分にセットして" to 300L,
            "アラームを10分後にセットしてほしい" to 600L,
            "1分後にアラームをセットしてP" to 60L,
            "1分後にアラームをセットして1分後にアラームをセットして" to 60L,
        ).forEach { (text, seconds) -> assertEquals(text, seconds, timer(text)) }
    }

    @Test
    fun `a clock time becomes an alarm`() {
        listOf(
            Triple("7時に起こして", night, "2027-01-03T07:00"),
            Triple("7時に起こして", morning, "2027-01-03T07:00"),
            Triple("9時に起こして", morning, "2027-01-02T09:00"),
            Triple("七時半に起こしてください", night, "2027-01-03T07:30"),
            Triple("明日の朝6時45分にアラームをセットして", night, "2027-01-03T06:45"),
            Triple("アラームを7:15にセットして", night, "2027-01-03T07:15"),
            Triple("午後3時にアラームをかけて", morning, "2027-01-02T15:00"),
            Triple("3時にアラームをかけて", noon, "2027-01-02T15:00"),
            Triple("3時に起こして", night, "2027-01-03T03:00"),
            Triple("今日の7時にアラームをセットして", morning, "2027-01-02T19:00"),
            Triple("夜10時にアラームをセットして", noon, "2027-01-02T22:00"),
            Triple("今夜0時にアラームをセットして", noon, "2027-01-03T00:00"),
            Triple("15時10分に起こして", noon, "2027-01-02T15:10"),
            Triple("12時にアラームをセットして", morning, "2027-01-02T12:00"),
        ).forEach { (text, now, expected) -> assertEquals("$text @$now", at(expected), alarm(text, now)) }
    }

    @Test
    fun `anything that is not wholly such a request is left alone`() {
        listOf(
            "7時のアラームを消して",
            "7時に会議があるとリマインドして",
            "アラームをセットして",
            "毎朝7時に起こして",
            "明日の天気を教えて",
            "昨日は7時に起こしてもらった",
            "7時5分前に起こして",
            "3分のアラームをセットして",
            "25時に起こして",
            "7時75分に起こして",
            "タイマーを開いて",
            "",
        ).forEach { assertNull(it, parseClockRequest(it, noon)) }
    }

    @Test
    fun `requests the clock app would get wrong are refused`() {
        fun problem(text: String, now: LocalDateTime) = clockRequestProblem(parseClockRequest(text, now)!!, now)
        // The clock app would ring at 9:00 today.
        assertNotNull(problem("明日の9時に起こして", morning))
        assertNull(problem("明日の8時に起こして", morning))
        assertNotNull(problem("今日の午前7時に起こして", noon))
        assertNotNull(problem("25時間後に起こして", noon))
        assertNotNull(problem("0分後に起こして", noon))
        assertNull(problem("24時間後に起こして", noon))
        // The clock app takes a time equal to the current minute as tomorrow's.
        assertNull(problem("13時に起こして", noon))
        assertEquals(at("2027-01-03T13:00"), alarm("13時に起こして", noon))
    }

    @Test
    fun `confirmation says the day and the half of the day`() {
        fun say(text: String, now: LocalDateTime) = clockConfirmation(parseClockRequest(text, now)!!, now)
        assertEquals("明日午前7時にアラームをセットしました", say("7時に起こして", night))
        assertEquals("今日午後3時5分にアラームをセットしました", say("15時5分に起こして", noon))
        assertEquals("1分のタイマーをセットしました", say("1分後にアラームをセットして", noon))
        assertEquals("1時間30分のタイマーをセットしました", say("1時間半後に起こして", noon))
    }

    @Test
    fun `tool arguments are read and bad ones rejected`() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        fun parse(json: String) = ClockAlarmTool.parse(json, tokyo)
        assertEquals(ClockRequest.Timer(60), parse("""{"seconds":60}"""))
        assertEquals(ClockRequest.Alarm(at("2027-01-03T07:00")), parse("""{"datetime":"2027-01-03T07:00:00+09:00"}"""))
        assertEquals(ClockRequest.Alarm(at("2027-01-03T07:00")), parse("""{"datetime":"2027-01-02T22:00:00Z"}"""))
        assertEquals(ClockRequest.Alarm(at("2027-01-03T07:00")), parse("""{"datetime":"2027-01-03T07:00"}"""))
        listOf("{}", "", "x", """{"datetime":"7時"}""").forEach { assertNull(it, parse(it)) }
    }

    @Test
    fun `the tool is offered except when only harbor is`() {
        fun names(harborOnly: Boolean) =
            GroqChatRequestBuilder.buildToolsArray(includeHarbor = true, harborOnly = harborOnly).let { tools ->
                (0 until tools.length()).map {
                    (tools[it] as JSONObject).getJSONObject("function").getString("name")
                }
            }
        assertTrue(SET_ALARM_TOOL_NAME in names(harborOnly = false))
        assertFalse(SET_ALARM_TOOL_NAME in names(harborOnly = true))
    }

    @Test
    fun `the accidental recording gate lets these requests through`() {
        listOf("7時に起こして", "1分後にアラームをセットして", "3分のタイマーをかけて").forEach {
            assertEquals(
                it,
                UtteranceIntentGate.Verdict.PASS,
                UtteranceIntentGate.evaluate(it, SpeechBaseLanguage.entries.first(), conversationActive = false),
            )
        }
    }
}
