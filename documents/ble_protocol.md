# BLE プロトコル仕様

nRF52840 (`voice-clasp-node/nordic-main` ファームウェア) と Android アプリ間の BLE 通信仕様。

## GATT サービス構成

| 項目 | UUID |
|---|---|
| Service | `00000001-0000-1000-8000-00805f9b34fb` |
| TX Characteristic (nRF→Android, Notify) | `00000002-0000-1000-8000-00805f9b34fb` |
| RX Characteristic (Android→nRF, Write) | `00000003-0000-1000-8000-00805f9b34fb` |
| CCCD | `00002902-0000-1000-8000-00805f9b34fb` |

## 接続シーケンス

```
Android                          nRF52840
   │── scan (no filter) ─────────────▶│
   │◀─ advertisement (Service UUID) ──│
   │── connectGatt ──────────────────▶│
   │── requestConnectionPriority(HIGH)│
   │── requestMtu(247) ───────────────▶│
   │◀─ onMtuChanged ──────────────────│
   │── discoverServices ─────────────▶│
   │◀─ onServicesDiscovered ──────────│
   │── setCharacteristicNotification ─▶│
   │── writeDescriptor(CCCD, ENABLE) ─▶│
   │◀─ onDescriptorWrite ─────────────│
   │         (CONNECTED)              │
```

**スキャンフィルタについて**  
`ScanFilter.setServiceUuid()` は Advertising Data (AD) のみ対象で、Scan Response を見ない。
nRF52840 は Service UUID を Scan Response に入れる場合があるため、フィルタなし (`emptyList()`) でスキャンし、
`onScanResult` 内で `scanRecord?.serviceUuids` を手動チェックしている。

## TX パケット形式（nRF → Android）

### 音声パケット

```
Byte 0       Byte 1   Bytes 2+
seq (0-255)  0xAA     PCM データ (16-bit LE, mono, 16kHz)
```

- `seq` はラップアラウンドするシーケンス番号（欠落検出用）
- PCM は 16-bit Little Endian 符号付き整数
- サンプルレート 16,000 Hz、モノラル
- 通常のPCM payloadは最大200 bytes（パケット全体は最大202 bytes）
- 20 ms / 640 bytesの音声フレームは通常4通知に分割され、約200 notifications/sになる

## 音声ストリームの送達規約

音声通知は「GATT APIを呼び出した」だけで送達済みと扱わない。HarnessNodeは
`bt_gatt_notify_cb()` の完了コールバックを使い、次の規約を守る。

1. 同時送信中の通知を6個までに制限する
2. `-ENOMEM` / `-EAGAIN` の場合は同じPCM範囲を再試行する
3. 通知が受理された後だけ `seq` とPCMオフセットを進める
4. 受理済みPCM通知をdrainしてから録音停止イベント `0x02` を送る

Android側は接続時と録音開始時に `CONNECTION_PRIORITY_HIGH` を要求する。また、PCMと
録音イベントを単一の順序付きChannelで処理し、録音停止が未処理PCMを追い越さないように
する。PCMの期待量は毎秒32,000 bytesで、1秒以上の録音では壁時計時間の70%以上を
受信できなければASRを実行しない。

Bluetoothヘッドセット併用時の音声経路と調査手順は
[`ble_audio_reliability.md`](ble_audio_reliability.md)を参照。

### イベントパケット

```
Byte 0  Byte 1  Byte 2      Bytes 3+
0x00    0x55    event_code  オプションデータ
```

| event_code | 意味 | データ |
|---|---|---|
| `0x01` | **録音開始** (ジェスチャー自律 or ホスト RX `0x01` 後) | なし |
| `0x02` | **録音停止** (ジェスチャー自律 or ホスト RX `0x00` 後) | なし |
| `0x10` | モーション中 | float32×1 or ×3 (x, y, z 加速度) |
| `0x11` | モーション収束 | float32×3 + uint32 + float32×3 (統計情報) |
| `0x12` | ダブルタップ検出 | なし |
| `0x14` | シングルタップ検出 | なし |
| `0x20` | ライトスリープ移行 | なし |
| `0x21` | ライトスリープ復帰 | なし |
| `0x31` | 2本目のクライアントが接続（**当時の primary にだけ** notify） | なし |
| `0x32` | secondary が切断（残った primary に notify） | なし |
| `0x30` | ジェスチャ診断（ライブ） | stage, reason, f32×3（17 B） |
| `0x33` | ジェスチャ履歴 begin | count, session（5 B）。`GESTURE_DEBUG_HISTORY=1` のみ |
| `0x34` | ジェスチャ履歴 entry | u16 t_ms, stage, reason, f32×3（19 B） |
| `0x35` | ジェスチャ履歴 end | count, session（5 B） |
| `0x36` | IMU軌跡 begin | version 2 は35 B、3 は43 B（下記） |
| `0x37` | IMU軌跡 chunk | session, u16 start, count + 27 B×count |
| `0x38` | IMU軌跡 end | session, u16 sent, flags（7 B） |
| `0x39` | 学習データ収集 ack | mode（4 B） |
| `0x3A` | ジェスチャー検出スイッチ ack | enabled（4 B）。FW `0.0.95+` |
| `0x3B` | ジェスチャー時間設定 ack | hold_ms u16 LE, voice_wait_ms u16 LE（7 B）。FW `0.0.118+` |
| `0x40` | 運転モード ack | effective, pending（5 B） |
| `0xD0` | タップ診断（レジスタ値、接続確立時に1回） | read_ret i8 + レジスタ8 B + u16 + i8（15 B） |
| `0xD1` | 生 `TAP_SRC`（タップ1回につき1件） | TAP_SRC u8 + read_ret i8（5 B） |
| `0xD2` | IMUレジスタ応答（RX `0x50`/`0x51`） | reg, value, ret（6 B） |

`0xD0`〜`0xD2` はファーム側のタップ経路診断用（FW `0.0.82+`）。Androidはこれらを
パースせず、`BleManager` の hex ダンプログにのみ現れる。`0xD0` は `0.0.87` まで
2秒周期で流れていたが、`0.0.88` で**接続確立時の1回だけ**になった。任意のタイミングで
レジスタを見たいときは RX `0x51`（個別読み出し）→ `0xD2` を使う。

## RX 書き込みは直列化する

**Android は1接続あたり同時に1つの GATT 操作しか持てない。** `writeCharacteristic()`
を同じティックで2回呼ぶと、**2回目は例外も `onCharacteristicWrite` も無しに捨てられる**。

実際に踏んだ: 接続時ハンドラが運転モード `[0x05,0x00]` を送った直後に収集スイッチ
`[0x06,0x01]` を送っており、後者が毎回消えていた（Node は `0x39` で `00` を報告し続け、
アプリ側は `Gesture capture mismatch: app=true node=false` を出していた）。
ロール宣言（RX `0x02` / `0x03`）は `scheduleRoleCommand` が遅延再送し、反対コマンドや切断でキャンセルする。一般の RX はキュー直列化だけで足りる。

`BleManager` は RX 書き込みをキューで直列化し、`onCharacteristicWrite` で次を出す。
スタックが書き込み自体を拒否したら警告を出して再試行し、コールバックが来ない
スタック向けに2秒のタイムアウトでキューを再開する。切断時はキューを捨てる
（古いリンク宛のコマンドを新しいリンクに乗せない）。

**RXへ複数コマンドを送るコードを書くときは `sendToRx` を使うこと。** 直接
`writeCharacteristic` を呼ぶと、この静かな取りこぼしが再発する。

## 学習データの収集（FW `0.0.123+`）

Android が RX へ `[0x06, mode]` を書く。0=オフ、1=ふだん、2=お手本。Node は `[0x00, 0x55, 0x39, mode]` を全接続へ返す。
`0.0.91`〜`0.0.122` の `0x06` は 0/1 のみで、後の版ではデバッグ接続が必要だったため、アプリからは働かなかった。

- Node は RAM にだけ保持し、書いた相手が切断するとオフに戻る。アプリが接続のたびに送り直す。UI には Node が報告した値を反映する。
- 収集中は検出スイッチ `0x07` に関係なく開始判定が動くが、**録音もキュー音も始めない**。運転モード中は動かない。
- 開始条件を満たすと、直前の最大5秒を**書いた相手にだけ**送る。お手本では、曲げた後に不成立だった動きを `result=2`、
  曲げたと判定されなかった動き（振れ10°以上）を `result=3`（FW `0.0.124+`）で送る。
- `0x36`（version 2、35 B。FW `0.0.124+` は version 3、43 B）: ver, session, result, reason, u16 count, u16 period_ms, f32 gyro_bias_y,
  mode, FW major/minor/patch, f32 tilt, f32 height, f32 turn, u16 age_ms, u16 hold_ms、
  version 3 は続けて f32 swing_deg（前腕の振れ）, f32 reach_m（手のひら側への移動。逆向きなら負）。
  version 1（15 B）は Mac ツールの6秒収集（`0x04`）用で、アプリは無視する。
- `0x37` は1サンプル27 B（`u16 t_ms`, `flags`, `f32 ax ay az gx gy gz`）を8個ずつ。`flags` bit0=ジャイロ通電、bit1=読取成功、bit2=安定。
  メインループ1周に1パケット送り、送信待ちが詰まったら同じ所から送り直す。
- **`period_ms` は公称値。特徴量の計算では必ず各サンプルの `t_ms` を使う。**
- 保存は `GestureDataset`（`filesDir/gesture_trajectories/`、1件1 CSV、上限3000件で収集を停止。古いものは消さない）。

**重要**: 録音セッションの開始/終了は TX `0x01`/`0x02` のみでアプリ状態を動かす。
Node（`0.0.94+`）は single (`0x14`) / double (`0x12`) を **notify-only** とする。
録音に使うタップは Android ホームで single（既定）/ double を選び、Android が RX `0x01`/`0x00` で指示する
（リーダーモード中は RX を送らず G2 ページ送りのみ）。手首ジェスチャーは
**ジェスチャー検出スイッチが ON かつ通常モード**のときのみ Node 自律で
`0x01`/`0x02`（FW `0.0.95+` では検出は既定 OFF＝タップのみ）。
`0x11` (motion_settled) も通知のみ。

デバイス名: `HarnessNode`（XIAO）および `HarnessNode-Echo`（Atom Echo）。サービス UUID 共通。

## ジェスチャー検出スイッチ（FW `0.0.95+`）

手首ジェスチャーによる録音 start/stop の実行可否。**運転モードとは独立**。
Android は RX へ `[0x07, 0x00/0x01]`（`CMD_SET_GESTURE_DETECT`）を書く。
Node は `[0x00, 0x55, 0x3A, enabled]` を返す。

- **既定オフ**（ブート時 / リセット後）。日常利用は設定されたタップのみ。
- Node はこのスイッチを **RAM にしか持たない**。接続のたびに Android が再送する。
- OFF のときジェスチャー状態機械は進まず、ライブ診断 `0x30` も出ない。
- ON かつ通常モードで従来どおりジェスチャー録音。運転モード中は検出 ON でもジェスチャー停止。
- IMU軌跡収集（`0x06`）とは別。収集は従来どおり既定オフ。

## 運転モード

AndroidはRXへ `[0x05, 0x00]`（通常）または `[0x05, 0x01]`（運転）を送る。録音中の切替はNodeが現在の録音終了後に適用する。NodeはTXへ `[0x00, 0x55, 0x40, effective, pending]` を返す。運転モードではジェスチャー検出を停止する。録音トグルはAndroidホームで選択した single / double tap/click をホスト承認する。
Android の Activity Recognition による自動運転判定は**既定オフ**（通知の「運転判定」で opt-in）。

`0x40` の扱い（FW `0.0.88+`、Android対応済み）:

- Nodeは**要求を受理した時点**と**実際に適用した時点**の2回 ack を送る。受理時のackが
  ないと、録音中に保留された切替をAndroidが観測できない（`0.0.87` までは適用時にしか
  送らず、`pending` が立った ack は構造上届かなかった）。
- ack は `notify_all_conns()` で**全接続へ**飛ぶ。`ConnectionPriority.MAC_HANDY` で
  Mac Handy に primary を譲っている間も Android がモードを追える（`0.0.87` までは
  primary 1本にしか飛ばず、secondary の Android には届かなかった）。
- 接続確立時にも primary / secondary のどちらでも現在のモードを1回送る
  （FW `0.0.91+` では収集スイッチの現在値 `0x39`、`0.0.95+` では検出スイッチ
  `0x3A` も同時に送る）。
- `pending == 0xff` は保留なし。`effective` / `pending` はいずれも 0=通常、1=運転。

**接続時の `0x40` / `0xD0` は購読完了後に届く（FW `0.0.90+`）。** GATT接続から
AndroidがTXのCCCDを書くまで約1.2秒あり、`0.0.88` はその間に送っていたため接続時の
`0x40` / `0xD0` がAndroid自身には届いていなかった（別クライアントが後から接続した
ときだけ現れた）。`0.0.90` ではNodeがメインループで接続ごとに
`bt_gatt_is_subscribed()` を確認してから送る。Android側から見ると、
`TX notifications enabled` のログの直後に `0x40` と `0xD0` が1件ずつ来るのが正常。

Android側は `BleManager.parseOperationModeAck()` でパースし、`BleConnectionService` の
`nodeDrivingMode` / `nodePendingDrivingMode` に反映する。既存の `drivingMode` は
`DrivingModeController` の判定と手動overrideによる**アプリ側の意図**なので別物として残す。
ホーム画面では保留中に「運転へ切替（録音終了後）」「通常へ切替（録音終了後）」、
意図とNodeの実効モードが食い違う間は「Node: 運転」「Node: 通常」を警告色で併記する。
未確認・一致時は表示を変えない。切断時は両方 `null`（未確認）へ戻し、古い値を
Nodeの現在値として見せない。

`0x12` と `0x14` は XIAO nRF52840 Sense の LSM6DS3TR-C 内蔵タップ検出（Echo は
Button A の single/double click）を使用する。Androidはタップ回数をホーム画面へ表示する。

**FW `0.0.94+`**: single (`0x14`) / double (`0x12`) は notify-only。録音はホスト RX
またはジェスチャー。**G2 接続中は single が録音の開始/終了を一切行わない**
（モードを問わず）。録音の開始/終了はダブルタップのみが担う。Android の single 処理:

| 条件 | 動作 |
|---|---|
| リーダー、または Harbor の要約・質問表示中 | RX なし。`singleTapCount` で G2 ページ送り |
| Harbor 確認待ち | RX なしで Harbor コマンドを実行 |
| G2 接続中（上記以外。Harbor 待機中・指示録音中を含む） | RX なし（何もしない） |
| G2 未接続・ホームが single・録音中 | RX `0x00`（停止） |
| G2 未接続・ホームが single・それ以外 | RX `0x00` の後 ~150ms で RX `0x01`（開始）。優先接続が Android ならその直前に RX `0x02` |

開始は **stop→start**。切断後に Node 側だけ録音中のまま残る「幽霊セッション」を
クリアしてから開始する（単発の `0x01` では Node が既に `is_recording` だと無視される）。
接続確立後にも RX `0x00` を1回送り、状態を揃える。
優先接続が Android のときは開始前に RX `0x02` で primary を取り直す（Handy が後から奪った場合の保険）。

double は G2 接続中ならモード別の指示録音（同録音中は確定、通常処理中は割り込み）。
先頭が「グラスモード変更」のとき（または発話全体が「〈モード名〉モード（に切り替えて）」だけ）はモード切替。未接続時はホームで double を選んだときだけ
録音 start/stop。single 設定なら無視。
切替は G2 にメッセージ表示。プラグイン切断で自動 OFF。処理中はパイプライン割り込み優先。
double のあと **2 秒間**は single の録音 RX を送らない（受信時刻基準。進行中の
stop→start 遅延 Job も cancel。UI のタップ回数は増えてよい）。
Node FW 側も double 後 **1.5 秒**は single を emit しない（物理時間）。
ローカルで RECORDING を立てず、必ず TX `0x01`/`0x02` に追従する。
**GATT 切断時**はアプリの `RECORDING`/`SPEAKING` を `READY` に戻し、録音オーバーレイが
張り付かないようにする。

### 自動再接続と MAC 変動

優先デバイスは address + name を prefs に保存する。auto-connect スキャンでは:

- 保存 address と一致 → 接続
- address が変わっても `HarnessNode` / `HarnessNode-*` 名なら接続し、prefs の address を更新

RPA / キャッシュ更新で MAC が変わっても「デバイスが見つからない」状態を避ける。
FW `0.0.87+` の判定手順は次のとおり（Android側で意識すべき点は最後の2行）。

1. 1打目の衝撃でIMUがINT1をassertする（single割り込みも INT1 に割り当てているため）。
2. ファームウェアは **`TAP_SRC` に触れずに350ms待つ**。ここで読むとLIRラッチが解除され、
   進行中のダブルタップ判定がハードウェア側で中断されてしまう。
3. HWのDuration窓（約308ms）が閉じた後に `TAP_SRC` を1回だけ読む。
   `TAP_IA|DOUBLE|Z` なら `0x12`、それ以外なら `0x14`。
4. クールダウンは700ms。singleとdoubleで別々に持つ（FW `0.0.81`〜）。

したがって **タップ1回につきAndroidが受け取るイベントはちょうど1つ**で、
`0x12` の直前に `0x14` が来ることはない。物理タップからBLE通知までは約350〜400ms遅れる。

**FW `0.0.76`〜`0.0.86` の回帰**: `0.0.76` が single 割り込みを INT1 に追加した結果、
ファームウェアが1打目の時点で `TAP_SRC` を読むようになり、上記2のラッチ解除で
ダブルタップ判定が毎回壊れていた。ダブルタップは `TAP_SRC=0x21`（`SINGLE|Z`、
`TAP_IA` なし）2発に分解され、`0x12` はAndroidへ一切届かなくなっていた。
`0.0.81` で修正した「single/doubleのクールダウン共有」も実バグだが、こちらが本体。

### 0x30 ジェスチャ診断

```
17 bytes: [0x00][0x55][0x30][stage][reason][f32 v1][f32 v2][f32 v3]
```

stage 例（FW 0.0.68）: `0x01` outbound_start, `0x02` outbound_ready,
`0x07/08` hold start/ready, `0x09` match, `0x0A` match_detail,
`0x0C` stop_palm_up, `0x0D/0E` gyro on/off, `0x0F` outbound_gyro,
`0x22` hold_sample, `0x23` motion_complete, `0x24` palm_down_gate, `0x80` reset。
`match_detail` v1=xy, v2=lift入口+imp, v3=roll_at_lift。reason bit0=before_flip, bit1=xy_waive。
FW `0.0.118+` の開始は `0x26` lift_raised, `0x27` lift_reject, `0x28` lift_expired,
`0x29` lift_match, 声なし終了は `0x2A` no_speech_stop。
詳細は voice-clasp-node `docs/lift_hold_gesture.md`（旧 stage は `docs/flex_pronation_gesture.md`）。

**Android 側の扱い**

- `BleManager` が `0x30` をパースし `GestureDiagStore` に蓄積する（音声パイプラインには載せない）
- 録音停止時に時間窓をスライスし、`HistoryEntry.gestureDiags` に保存（最新 `outbound_start` 起点・マイルストーン優先・最大60件）
- 履歴詳細で文字起こしと並べて表示（ライブ確認はホーム「ジェスチャ診断」）
- 本番 FW はライブ `0x30` のみで足りる（バッチ不要）

### 0x33–0x35 ジェスチャ履歴バッチ

録音終了（`0x02` の前後）またはシーケンス失敗後にまとめて送信。録音中の PCM とは競合しない。
`GESTURE_DEBUG_HISTORY=1` のデバッグ OTA のみ。

```
5 bytes:  [0x00][0x55][0x33][count][session]
19 bytes: [0x00][0x55][0x34][u16 t_ms LE][stage][reason][f32×3]
5 bytes:  [0x00][0x55][0x35][count][session]
```

Android は `GestureDiagStore` に蓄積する。停止直後にバッチが届けば履歴スナップショットとして優先利用する。

### 0x10 モーション中パケット詳細

```
15 bytes: [0x00][0x55][0x10][f32 x][f32 y][f32 z]
 7 bytes: [0x00][0x55][0x10][f32 z]
 3 bytes: [0x00][0x55][0x10]
```

### 0x11 モーション収束パケット詳細

```
31 bytes: [0x00][0x55][0x11][f32 x][f32 y][f32 z][u32 elapsed_ms][f32 avg_speed][f32 peak_speed][f32 distance]
23 bytes: [0x00][0x55][0x11][f32 z][u32 elapsed_ms][f32 avg_speed][f32 peak_speed][f32 distance]
```

## RX コマンド（Android → Node）

手首ジェスチャーの録音開始・停止は、検出スイッチ ON かつ通常モードのとき
ファームウェア自律（TX `0x01` / `0x02`）。
タップ録音はホスト承認（FW `0.0.94+`）で Android が RX を送る。ホーム設定の既定は single で、
double に変更できるが、**G2接続中はこの設定に関係なく double のみが録音を開始/終了する**
（Harbor 待機中を含め、single が録音を開始/終了することはない）。
Android からの無音による自動停止（RX `0x00`）は廃止済み。FW `0.0.118+` では、ジェスチャーで始めた録音に
声がないとき Node が自分で終える（TX `0x02`）。タップで始めた録音は対象外。

| バイト | 意味 |
|---|---|
| `0x01` | 録音開始（選択中の tap をホスト承認） |
| `0x00` | 録音停止（選択中の tap をホスト承認） |
| `0x02` | **primary 宣言**（last-write-wins） |
| `0x03` | **primary 譲渡**（自分以外の接続を primary にする） |
| `[0x05, m]` | 運転モード（0=通常, 1=運転） |
| `[0x06, m]` | 学習データ収集（0=オフ, 1=ふだん, 2=お手本）。既定オフ |
| `[0x07, e]` | ジェスチャー検出（0=off, 1=on）。既定 off。FW `0.0.95+` |
| `[0x09, hold u16 LE, voice_wait u16 LE]` | ひねった後の静止（500–3000 ms、既定500）と声なし終了（3000–10000 ms、既定10000）。接続のたびに送る。FW `0.0.118+` |
| `[0x08, e]` | タップ権限（M5 StickC のみ）。0=ローカル録音トグル（既定・Handy）、1=notify-only。接続時に 1 を送り、Node は切断で 0 に戻す。nRF52/XIAO は無視 |

M5 StickC の単発クリックは既定でファームウェアが録音をトグルするため、Harbor 確認画面や
要約表示でも録音が始まる。Android は接続時に `[0x08, 0x01]` を送ってこれを止め、
nRF52 と同じホスト承認モデルに揃える。

値 `0x02` は「クライアントからの primary 宣言」と「TX 録音終了イベント」で共用。
区別はパケット形式（イベントは `[0x00][0x55][code]`）で行う。

## デュアル接続と優先接続

HarnessNode は最大 2 本の BLE 接続を持ち、`primary_idx` が音声 PCM と
録音開始/終了（TX `0x01`/`0x02`）の送り先。タップ `0x12`/`0x14` は
`notify_all_conns()` なので secondary にも届く。そのため **ホームのタップ回数は
増えるのに録音 UI が動かない**ときは、Mac Handy が primary を握っていることが多い。

ホームの「優先接続: Mac Handy / Android」（既定 Android）がどちらが primary かを決める。

| 優先 | 接続時 | TX `0x31`（peer 接続） | ホスト承認の録音開始 |
|---|---|---|---|
| Android | RX `0x02` を 0 / 1000 / 1600 ms | 同じ `0x02` 再宣言 | 直前に RX `0x02` |
| Mac Handy | `0x02` を送らない | RX `0x03` で yield | claim しない |

Handy は接続約 800 ms 後に必ず RX `0x02` を送る。Android 側の claim 再送は
その後（1000 / 1600 ms）に置き、last-write-wins で Android 優先を維持する。
反対のロールコマンドや GATT 切断では遅延再送をキャンセルする。

`0x31` は**当時の primary にしか飛ばない**。Handy に既に奪われたあとの Android は
`0x31` を受け取れないので、タップ録音開始前の `0x02` が必要。
primary 切断時は Node が残接続を自動昇格し、`0x32` は secondary 切断時だけ残 primary へ飛ぶ。

## 再接続ロジック

### 通常時

保存済みの優先デバイスがあり、自動再接続が有効な場合は、起動時および予期しない切断時に指数バックオフで自動再接続する。

| 試行 | 待機時間 |
|---|---|
| 1回目 | 2 秒 |
| 2回目 | 4 秒 |
| 3回目 | 8 秒 |
| … | … |
| 上限 | 60 秒 |

スキャンタイムアウト: 30 秒（`SCAN_TIMEOUT_MS`）

### 手動切断時

ユーザーがアプリの `Disconnect` ボタンを押した場合は、サービスは起動したまま `DISCONNECTED` で待機し、即時の自動再接続は行わない。  
この状態ではユーザーが `Scan devices` を押し、スキャン結果の単一選択リストから対象デバイスを選んで `Connect` を押したときだけ再接続を開始する。

### 手動再接続後

ユーザーが手動で再接続に成功したデバイスは再び優先デバイスとして保存され、次回アプリ起動時にはそのデバイスへ自動再接続できる。
