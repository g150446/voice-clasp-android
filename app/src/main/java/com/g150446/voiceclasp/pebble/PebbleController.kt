package com.g150446.voiceclasp.pebble

import android.content.Context
import android.util.Log
import com.g150446.voiceclasp.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What a Pebble can ask the app to do. Implemented by the service on top of VoiceProcessor. */
internal interface PebbleRemoteActions {
    fun submitTranscript(text: String)
    fun confirm()
    fun cancel()

    /** Watch without a microphone (or without dictation): record through another source. */
    fun recordToggle()
    fun showError(message: String)
}

/**
 * Pebble as an input device next to voice-clasp-node: forwards watch input to
 * [actions] and mirrors the phone's state, response and pending confirm to the
 * watch. Starting or stopping it does not touch the BLE Node path.
 */
internal class PebbleController(
    context: Context,
    private val scope: CoroutineScope,
    private val actions: PebbleRemoteActions,
    private val voiceState: StateFlow<VoiceState>,
    private val response: StateFlow<String>,
    private val confirmPrompt: Flow<String?>,
) {
    private val bridge = PebbleBridge(context, scope, ::onInbound)
    val status: StateFlow<PebbleStatus> = bridge.status

    private val jobs = mutableListOf<Job>()
    private var responseSeq = 0
    private var lastConfirmPrompt: String? = null

    @OptIn(FlowPreview::class)
    fun start() {
        bridge.start()
        jobs += scope.launch {
            var wasReady = false
            status.collect { s ->
                val ready = s.state == PebbleLinkState.READY
                if (ready && !wasReady) sendSnapshot()
                wasReady = ready
            }
        }
        jobs += scope.launch {
            voiceState.map(::phoneStateFor).distinctUntilChanged().collect { state ->
                if (bridge.isReady) bridge.send(buildStateMessage(state))
            }
        }
        jobs += scope.launch {
            // Responses are set in one go today; the debounce keeps a future
            // streaming writer from flooding the watch with partial chunks.
            response.debounce(RESPONSE_DEBOUNCE_MS)
                .distinctUntilChanged()
                .filter { it.isNotBlank() }
                .collect { text -> if (bridge.isReady) sendResponse(text) }
        }
        jobs += scope.launch {
            confirmPrompt.distinctUntilChanged().collect { prompt ->
                lastConfirmPrompt = prompt
                if (bridge.isReady) bridge.send(buildConfirmPendingMessage(prompt))
            }
        }
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        bridge.stop()
    }

    fun launchWatchApp() = bridge.launchWatchApp()

    /** Brings a (re)started watchapp up to date. */
    private fun sendSnapshot() {
        bridge.send(buildStateMessage(phoneStateFor(voiceState.value)))
        bridge.send(buildConfirmPendingMessage(lastConfirmPrompt))
        val text = response.value
        if (text.isNotBlank()) sendResponse(text)
    }

    private fun sendResponse(text: String) {
        responseSeq = (responseSeq + 1) and 0x7FFF_FFFF
        bridge.sendAll(buildResponseMessages(text, responseSeq))
    }

    private fun onInbound(message: PebbleInbound) {
        when (message) {
            is PebbleInbound.Hello -> Log.i(TAG, "Watch: ${message.info.displayName}, caps=${message.info.caps}")
            is PebbleInbound.Transcript -> actions.submitTranscript(message.text)
            PebbleInbound.Confirm -> actions.confirm()
            PebbleInbound.Cancel -> actions.cancel()
            PebbleInbound.RecordToggle -> actions.recordToggle()
            PebbleInbound.Tap -> Log.d(TAG, "Watch tap (reserved, no action)")
            is PebbleInbound.DictationError -> dictationErrorMessage(message.status)?.let(actions::showError)
            is PebbleInbound.Unknown -> Log.w(TAG, "Unknown watch command ${message.cmd}")
        }
    }

    private companion object {
        const val TAG = "PebbleController"
        const val RESPONSE_DEBOUNCE_MS = 300L
    }
}

internal fun phoneStateFor(state: VoiceState): Int = when (state) {
    VoiceState.READY -> PebblePhoneState.READY
    VoiceState.RECORDING -> PebblePhoneState.RECORDING
    VoiceState.TRANSCRIBING -> PebblePhoneState.TRANSCRIBING
    VoiceState.RESPONDING -> PebblePhoneState.RESPONDING
    VoiceState.SPEAKING -> PebblePhoneState.SPEAKING
    VoiceState.ERROR -> PebblePhoneState.ERROR
}

/**
 * Message for a failed dictation (`DictationSessionStatus`), or null when the
 * user ended it on purpose or simply said nothing.
 */
internal fun dictationErrorMessage(status: Int): String? = when (status) {
    1, 3, 4 -> null // rejected by the user, aborted (Back), no speech
    5 -> "Pebble 音声入力: 通信エラー（スマホのネット接続を確認）"
    6 -> "Pebble 音声入力が無効です（Pebble アプリの設定を確認）"
    else -> "Pebble 音声入力に失敗しました (status=$status)"
}
