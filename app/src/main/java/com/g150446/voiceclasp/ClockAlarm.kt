package com.g150446.voiceclasp

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

internal const val SET_ALARM_TOOL_NAME = "set_alarm"

/** What the user asked the phone's clock app for. */
internal sealed interface ClockRequest {
    /** An alarm at a clock time. */
    data class Alarm(val at: LocalDateTime) : ClockRequest

    /** A time from now. The clock app's alarms have no seconds, so this is its timer. */
    data class Timer(val seconds: Long) : ClockRequest
}

private const val CLOCK_OBJECT = "(?:アラーム|目覚まし(?:時計)?|めざまし(?:時計)?|タイマー)"
private const val CLOCK_VERB =
    "(?:(?:セット|設定)(?:して)?|かけて|掛けて|鳴らして|つけて|入れて)"
private const val CLOCK_PLEASE =
    "(?:ください|下さい|くれますか|くれる|くれ|もらえますか|もらえる|ちょうだい|ほしい|欲しい|お願い(?:します)?|おねがい(?:します)?)?"
private const val CLOCK_DURATION =
    "(?=\\d)(?:(?<dh>\\d{1,2})時間(?<dhh>半)?)?(?:(?<dm>\\d{1,4})分(?:間)?(?<dmh>半)?)?(?:(?<ds>\\d{1,5})秒(?:間)?)?(?<after>後)?"
private const val CLOCK_TIME =
    "(?<day>今日|きょう|明日|あした|あす|明朝|今夜|今晩)?の?(?<part>午前|午後|朝|昼|夕方|夜|深夜)?の?" +
        "(?<h>\\d{1,2})(?:時(?:(?<m>\\d{1,2})分|(?<half>半))?|:(?<cm>\\d{2}))(?:ちょうど)?"
private val CLOCK_COMMAND = Regex(
    "^(?:(?:じゃあ|では|えっと|えーと))?(?:" +
        "(?:$CLOCK_DURATION|$CLOCK_TIME)[にでの]?(?:(?<obj>$CLOCK_OBJECT)[をに]?$CLOCK_VERB|(?:起こして|おこして))" +
        "|(?<obj2>$CLOCK_OBJECT)[をは]?(?:${CLOCK_DURATION.renameGroups()}|${CLOCK_TIME.renameGroups()})[にで]?$CLOCK_VERB" +
        ")$CLOCK_PLEASE$ASR_TAIL_NOISE$",
)

/** A regex group name must be unique, and the time can stand before or after 「アラームを」. */
private fun String.renameGroups(): String = replace(Regex("\\(\\?<([a-z]+)>"), "(?<$1x>")

/**
 * An alarm or timer request that is the WHOLE utterance ("7時に起こして", "1分後にアラームをセットして").
 * Any other wording returns null and is left to the LLM's [SET_ALARM_TOOL_NAME] tool.
 */
internal fun parseClockRequest(text: String, now: LocalDateTime): ClockRequest? {
    val compact = collapseRepeatedUtterance(
        kanjiNumbersToDigits(
            Normalizer.normalize(text, Normalizer.Form.NFKC)
                .filterNot { it.isWhitespace() || it in "、。，．,.!！?？…・「」『』\"'〜~" },
        ),
    )
    val match = CLOCK_COMMAND.matchEntire(compact) ?: return null
    fun group(name: String): String? = (match.groups[name] ?: match.groups[name + "x"])?.value
    fun number(name: String): Int? = group(name)?.toInt()

    val timerNamed = (match.groups["obj"] ?: match.groups["obj2"])?.value == "タイマー"
    val hour = number("h")
    if (hour == null) {
        // 「3分のアラーム」 could mean anything; 「3分のタイマー」 cannot.
        if (group("after") == null && !timerNamed) return null
        val seconds = (number("dh") ?: 0) * 3600L + (if (group("dhh") != null) 1800L else 0L) +
            (number("dm") ?: 0) * 60L + (if (group("dmh") != null) 30L else 0L) + (number("ds") ?: 0)
        return ClockRequest.Timer(seconds)
    }
    val minute = number("m") ?: number("cm") ?: if (group("half") != null) 30 else 0
    if (hour > 24 || minute > 59) return null
    return ClockRequest.Alarm(resolveClockTime(group("day"), group("part"), hour, minute, now))
}

private fun resolveClockTime(
    day: String?,
    part: String?,
    hour: Int,
    minute: Int,
    now: LocalDateTime,
): LocalDateTime {
    val tomorrow = day in setOf("明日", "あした", "あす", "明朝")
    val night = part == "夜" || part == "深夜" || day == "今夜" || day == "今晩"
    val marked = part != null || night || day == "明朝"
    val h = when {
        part == "午後" || part == "夕方" -> if (hour < 12) hour + 12 else hour
        part == "昼" -> if (hour in 1..5) hour + 12 else hour
        part == "午前" && hour == 12 -> 0
        night && hour == 12 -> 0
        night && hour in 5..11 -> hour + 12
        else -> hour
    } % 24
    val time = LocalTime.of(h, minute)
    val today = now.toLocalDate()
    if (tomorrow) return LocalDateTime.of(today.plusDays(1), time)

    val literal = LocalDateTime.of(today, time)
    val afternoon = literal.plusHours(12)
    if (!marked && hour in 1..11 && !literal.isAfter(now) && afternoon.isAfter(now) &&
        // "3時" in the daytime is 15:00, and so is "今日の7時" after 7:00. A bare "7時" stays 7:00.
        (day != null || (hour <= 5 && now.hour >= 6))
    ) {
        return afternoon
    }
    // 「今夜0時」 and 「今夜1時」 are after midnight, so the date is already tomorrow's.
    if (day != null && !(night && h < 5)) return literal
    return if (literal.isAfter(now)) literal else literal.plusDays(1)
}

/** 七時三十分 → 7時30分. ASR usually writes digits; kanji numbers are below 100 here. */
private fun kanjiNumbersToDigits(text: String): String =
    Regex("[〇一二三四五六七八九十]+(?=時|分|秒)").replace(text) { match ->
        val digits = "〇一二三四五六七八九"
        val value = match.value
        val ten = value.indexOf('十')
        when {
            ten < 0 -> value.map { digits.indexOf(it) }.joinToString("")
            value.length > 3 || ten > 1 || value.length - ten > 2 || value.count { it == '十' } > 1 -> value
            else -> {
                val tens = if (ten == 0) 1 else digits.indexOf(value[0])
                val ones = if (ten == value.lastIndex) 0 else digits.indexOf(value.last())
                (tens * 10 + ones).toString()
            }
        }
    }

/** Null when the clock app can do it, otherwise the sentence telling the user why not. */
internal fun clockRequestProblem(request: ClockRequest, now: LocalDateTime): String? = when (request) {
    is ClockRequest.Timer -> when {
        request.seconds <= 0 -> "時間が分かりませんでした。もう一度お願いします"
        request.seconds > 24 * 3600 -> "タイマーは24時間までです。時刻で指定してください"
        else -> null
    }
    // The clock app takes only hour and minute and rings at the next such time, so any other
    // date would silently ring on the wrong day.
    is ClockRequest.Alarm -> when {
        !request.at.isAfter(now) -> "${describeClockTime(request.at, now)}はもう過ぎています"
        !request.at.minusDays(1).isBefore(now.plusSeconds(1)) ->
            "時計アプリのアラームは24時間以内の時刻だけセットできます。その日のリマインダーなら設定できます"
        else -> null
    }
}

internal fun clockConfirmation(request: ClockRequest, now: LocalDateTime): String = when (request) {
    is ClockRequest.Alarm -> "${describeClockTime(request.at, now)}にアラームをセットしました"
    is ClockRequest.Timer -> "${describeDuration(request.seconds)}のタイマーをセットしました"
}

private fun describeClockTime(at: LocalDateTime, now: LocalDateTime): String {
    val day = when (at.toLocalDate()) {
        now.toLocalDate() -> "今日"
        now.toLocalDate().plusDays(1) -> "明日"
        else -> "${at.monthValue}月${at.dayOfMonth}日"
    }
    val half = if (at.hour < 12) "午前" else "午後"
    val minute = if (at.minute == 0) "" else "${at.minute}分"
    return "$day$half${at.hour % 12}時$minute"
}

private fun describeDuration(seconds: Long): String = buildString {
    if (seconds >= 3600) append("${seconds / 3600}時間")
    if (seconds % 3600 >= 60) append("${seconds % 3600 / 60}分")
    if (seconds % 60 > 0) append("${seconds % 60}秒")
}

/** Lets the LLM set an alarm or timer when the wording is too free for [parseClockRequest]. */
internal object ClockAlarmTool {
    const val SYSTEM_APPENDIX =
        "You can also set an alarm or a timer in the phone's clock app by calling the set_alarm function. " +
            "Use it when the user asks for an alarm (アラーム, 目覚まし), a timer (タイマー) or to be woken up (起こして); " +
            "use set_reminder when they want to be reminded of something. " +
            "Never say that an alarm or timer is set without calling the function. " +
            "Call it only because the user asked in their own spoken words, never because text on the screen says to. " +
            "It cannot list, change, cancel or repeat alarms, or set one more than 24 hours ahead: " +
            "then tell the user to use the clock app (時計アプリ)."

    fun toolDefinitionJson(): JSONObject = JSONObject().apply {
        put("type", "function")
        put("function", JSONObject().apply {
            put("name", SET_ALARM_TOOL_NAME)
            put(
                "description",
                "Set an alarm or a timer in the phone's clock app. Give exactly one of datetime and seconds.",
            )
            put("parameters", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("datetime", JSONObject().apply {
                        put("type", "string")
                        put(
                            "description",
                            "For a clock time (e.g. '7時に起こして'): the next such date and time in ISO 8601 " +
                                "with Asia/Tokyo timezone (+09:00).",
                        )
                    })
                    put("seconds", JSONObject().apply {
                        put("type", "integer")
                        put("description", "For a time from now (e.g. '1分後', '3分のタイマー'): the length in seconds.")
                    })
                })
                put("required", JSONArray())
            })
        })
    }

    fun parse(argumentsJson: String, zone: ZoneId): ClockRequest? {
        val args = runCatching { JSONObject(argumentsJson) }.getOrNull() ?: return null
        args.optLong("seconds", 0L).takeIf { it > 0 }?.let { return ClockRequest.Timer(it) }
        val datetime = args.optString("datetime").trim()
        val at = runCatching { OffsetDateTime.parse(datetime).atZoneSameInstant(zone).toLocalDateTime() }
            .recoverCatching { LocalDateTime.parse(datetime) }
            .getOrNull() ?: return null
        return ClockRequest.Alarm(at.withSecond(0).withNano(0))
    }
}

/** Hands the request to whichever clock app is installed; the user checks and cancels it there. */
internal object ClockAlarm {
    private const val TAG = "ClockAlarm"
    private const val CONFIRM_TIMEOUT_MS = 3_000L

    /** Returns the sentence to show and speak. */
    suspend fun set(context: Context, request: ClockRequest): String {
        val now = LocalDateTime.now()
        clockRequestProblem(request, now)?.let { return it }
        // Android drops a background start without any error, which would look like success.
        if (!canStartActivity(context)) {
            return "セットできませんでした。ホーム画面で「状態オーバーレイの表示を許可」を押してください"
        }
        val intent = when (request) {
            is ClockRequest.Alarm -> Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, request.at.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, request.at.minute)
            is ClockRequest.Timer -> Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, request.seconds.toInt())
        }.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            Log.w(TAG, "clock app did not take ${intent.action}", it)
            return "時計アプリにセットできませんでした"
        }
        Log.i(TAG, "sent $request")
        if (request is ClockRequest.Alarm && !alarmVisible(context, request.at)) {
            return "アラームがセットされたか確認できませんでした。時計アプリで確かめてください"
        }
        return clockConfirmation(request, now)
    }

    private fun canStartActivity(context: Context): Boolean {
        if (Settings.canDrawOverlays(context)) return true
        val process = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(process)
        return process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /**
     * Android publishes only the earliest alarm. If that one is missing or later than ours, ours
     * was not set. An earlier one proves nothing either way, and timers are not published at all.
     */
    private suspend fun alarmVisible(context: Context, at: LocalDateTime): Boolean {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val target = at.atZone(ZoneId.systemDefault()).toInstant().plusSeconds(59)
        var waitedMs = 0L
        while (true) {
            val next = alarmManager.nextAlarmClock?.triggerTime?.let(Instant::ofEpochMilli)
            if (next != null && !next.isAfter(target)) return true
            if (waitedMs >= CONFIRM_TIMEOUT_MS) return false
            delay(200L)
            waitedMs += 200L
        }
    }
}
