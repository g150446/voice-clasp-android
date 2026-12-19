# Pebble 入力

Pebble（最初の対象は初代 Pebble Time）を、voice-clasp-node と並ぶ入力デバイスとして使う。
watchapp とメッセージ仕様は [voice-clasp-pebble](../../voice-clasp-pebble/README.md) を参照。

## 方針

- **Node の経路は変えない。** `BleManager`、BLE プロトコル、`BleVoiceInput` の Channel には手を入れていない。
  ホームの「Pebble 入力」は**既定 OFF**で、OFF の間はアプリの挙動が従来とまったく同じ。ON にすれば Node と同時に使える。
- Pebble の watchapp は生の PCM を取れないため、Core Pebble アプリの Dictation が出したテキストを受け取る。
  `VoiceProcessor.submitRemoteTranscript()` → `submitTranscript()` に渡し、ASR を飛ばして Node の録音と同じ LLM 経路に流す。
- 応答は `presentResponse()` を変えずに、`response` / `voiceState` の StateFlow を監視して Pebble へミラーする。
  そのため TTS と G2 は従来の設定どおりに出力される。

## 構成（`app/src/main/java/com/g150446/voiceclasp/pebble/`）

| ファイル | 役割 |
|---|---|
| `PebbleProtocol.kt` | キーとコマンドの定義、PebbleKit Classic の JSON 辞書、UTF-8 分割（純関数、`PebbleProtocolTest`） |
| `PebbleBridge.kt` | Core アプリとの intent の送受信、ACK、直列化した送信キュー、接続状態の確認 |
| `PebbleController.kt` | 受信したメッセージを `PebbleRemoteActions` に振り分け、状態・応答・確認待ちをウォッチへミラーする |
| `PebbleWatchInfo.kt` | HELLO の機種情報と能力値。機種の追加時に Android の改修を不要にするため |
| `PebblePreferences.kt` / `PebbleSection.kt` | ON/OFF 設定とホームの表示 |

`BleConnectionService` 側は `applyPebbleEnabled()` の配線だけ。`VoiceProcessor` には
`submitRemoteTranscript` / `confirmFromRemote` / `cancelFromRemote` と `remoteConfirmPrompt`（確認待ちの表示用 StateFlow）を追加した。
Node が使う `handleSingleTap` / `handleDoubleTap` は変更していない。

## PebbleKit ライブラリを使わない理由

`com.getpebble:pebblekit:4.0.1` は `registerReceiver` に `RECEIVER_EXPORTED` を付けないため、
targetSdk 34 以降（本アプリは 36）では例外になる。そこで、Core アプリ（libpebble3 の
`PebbleKitClassic.kt`）が受け付ける intent を直接扱っている。

- 受信: `com.getpebble.action.app.RECEIVE`（ordered broadcast。`uuid`, `transaction_id`, `msg_data`）。
  必ず `ACK` か `NACK` を返す。
- 送信: `com.getpebble.action.app.SEND`。結果は `RECEIVE_ACK` / `RECEIVE_NACK` で返る。
- 接続状態: `content://com.getpebble.android.provider.basalt/state` の列 0。Manifest の `<queries>` に provider を登録してある。
- Core アプリは、watchapp の起動中にしか中継しない。初回は companion としての許可をユーザーに求める。

## 実機確認チェックリスト

1. Core アプリ＋Pebble Time で、日本語の Dictation が認識されるか。
2. 日本語の応答がウォッチで表示されるか（言語パックの有無）。
3. Pebble の SELECT → 発話 → 文字起こし欄にテキスト → 応答が TTS で流れ、ウォッチにも表示されるか。
4. 手首タップで同じ流れになるか。SELECT 長押しで中断できるか。
5. Pebble OFF の状態で、ClaspNode のタップ録音が従来どおり動くか。Pebble ON で Node と同時に接続しても動くか。
