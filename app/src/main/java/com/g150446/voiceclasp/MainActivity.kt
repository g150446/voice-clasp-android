package com.g150446.voiceclasp

import com.g150446.voiceclasp.pebble.PebbleSection
import com.g150446.voiceclasp.epub.EpubLibraryActivity
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.g150446.voiceclasp.ui.theme.HarnessVoiceTheme
import com.g150446.voiceclasp.assistant.AssistantRoleManager
import com.g150446.voiceclasp.assistant.AssistantSessionController
import com.g150446.voiceclasp.assistant.HarnessAssistantActivity
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

private const val TAG = "MainActivity"

class MainActivity : ComponentActivity() {

    private val voiceViewModel: VoiceViewModel by viewModels()

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasBlePermissions()) {
            BleConnectionService.start(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (hasRequiredPermissions()) {
            BleConnectionService.start(this)
        } else {
            requestAllPermissions()
        }

        requestBatteryOptimizationExemption()

        setContent {
            HarnessVoiceTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    VoiceScreen(
                        modifier = Modifier.padding(innerPadding),
                        viewModel = voiceViewModel
                    )
                }
            }
        }
    }

    private fun hasBlePermissions(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun hasRequiredPermissions(): Boolean = hasBlePermissions() &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("battery_opt_requested", false)) return
        prefs.edit().putBoolean("battery_opt_requested", true).apply()
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not request battery optimization exemption", e)
        }
    }

    private fun requestAllPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.RECORD_AUDIO,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            permissions += Manifest.permission.ACTIVITY_RECOGNITION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.POST_NOTIFICATIONS
        }
        requestPermissionsLauncher.launch(permissions.toTypedArray())
    }
}

@Composable
fun VoiceScreen(
    modifier: Modifier = Modifier,
    viewModel: VoiceViewModel = viewModel()
) {
    val currentScreen by viewModel.currentScreen.collectAsState()

    key(currentScreen) {
        when (currentScreen) {
            AppScreen.HOME -> Column(modifier = modifier.fillMaxSize()) {
                NodeConnectionBar(viewModel)
                HomeScreen(viewModel = viewModel)
            }
            AppScreen.HISTORY_LIST -> HistoryListScreen(modifier = modifier, viewModel = viewModel)
            AppScreen.HISTORY_DETAIL -> HistoryDetailScreen(modifier = modifier, viewModel = viewModel)
            AppScreen.REMINDER_LIST -> ReminderListScreen(modifier = modifier, viewModel = viewModel)
            AppScreen.GESTURE_DIAG -> GestureDiagScreen(modifier = modifier, viewModel = viewModel)
            AppScreen.HARBOR_DEVICES -> HarborDevicesScreen(modifier, viewModel)
            AppScreen.HARBOR_WORKSPACES -> HarborWorkspacesScreen(modifier, viewModel)
            AppScreen.HARBOR_DETAIL -> HarborWorkspaceScreen(modifier, viewModel)
        }
    }
}

/** Node の接続状態。スクロールしても見えるよう、ホーム画面の上端に固定する。 */
@Composable
private fun NodeConnectionBar(viewModel: VoiceViewModel) {
    val connectionState by viewModel.bleConnectionState.collectAsState()
    val batteryLevel by viewModel.batteryLevel.collectAsState()
    val connected = connectionState == BleConnectionState.CONNECTED
    val label = when (connectionState) {
        BleConnectionState.CONNECTED -> "Connected"
        BleConnectionState.CONNECTING -> "Connecting..."
        BleConnectionState.SCANNING -> "Scanning..."
        BleConnectionState.DISCONNECTED -> "Disconnected"
    }
    val contentColor = if (connected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (connected) Color(0xFF2E7D32) else MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Node: $label", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = contentColor)
        if (connected) {
            Text("電池 ${batteryLevel?.let { "$it%" } ?: "..."}", fontSize = 14.sp, color = contentColor)
        }
    }
}

@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    viewModel: VoiceViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val transcription by viewModel.transcription.collectAsState()
    val response by viewModel.response.collectAsState()
    val harborInterpreting by viewModel.harborInterpreting.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val bleConnectionState by viewModel.bleConnectionState.collectAsState()
    val bleMode by viewModel.bleMode.collectAsState()
    val availableBleDevices by viewModel.availableBleDevices.collectAsState()
    val selectedBleDeviceAddress by viewModel.selectedBleDeviceAddress.collectAsState()
    val preferredBleDevice by viewModel.preferredBleDevice.collectAsState()
    val isPrimary by viewModel.isPrimary.collectAsState()
    val doubleTapStatus by viewModel.doubleTapStatus.collectAsState()
    val singleTapStatus by viewModel.singleTapStatus.collectAsState()
    val recordingTapMode by viewModel.recordingTapMode.collectAsState()
    val drivingMode by viewModel.drivingMode.collectAsState()
    val nodeDrivingMode by viewModel.nodeDrivingMode.collectAsState()
    val nodePendingDrivingMode by viewModel.nodePendingDrivingMode.collectAsState()
    val connectionPriority by viewModel.connectionPriority.collectAsState()
    val responseOutputTarget by viewModel.responseOutputTarget.collectAsState()
    val smartGlassesState by viewModel.smartGlassesState.collectAsState()
    val readingPassthroughEnabled by viewModel.readingPassthroughEnabled.collectAsState()
    val interactionMode by viewModel.interactionMode.collectAsState()
    val harborConnectionState by viewModel.harborConnectionState.collectAsState()
    val gestureCaptureMode by viewModel.gestureCaptureMode.collectAsState()
    val gestureDetectEnabled by viewModel.gestureDetectEnabled.collectAsState()
    val nodeGestureDetectEnabled by viewModel.nodeGestureDetectEnabled.collectAsState()
    val gestureTiming by viewModel.gestureTiming.collectAsState()
    val nodeGestureTiming by viewModel.nodeGestureTiming.collectAsState()
    val recordingCueEnabled by viewModel.recordingCueEnabled.collectAsState()
    val pebbleEnabled by viewModel.pebbleEnabled.collectAsState()
    val pebbleStatus by viewModel.pebbleStatus.collectAsState()
    val modelStatus by viewModel.modelStatus.collectAsState()
    val lastPipelineMs by viewModel.lastPipelineMs.collectAsState()
    val recordingTapLabel = when (recordingTapMode) {
        RecordingTapMode.DOUBLE -> "ダブルタップ"
        RecordingTapMode.SINGLE -> "シングルタップ"
        RecordingTapMode.OFF -> null
    }
    val context = LocalContext.current
    val displayLocale = LocalConfiguration.current.locales[0]
    val scrollState = rememberScrollState()
    var isAssistant by remember { mutableStateOf(AssistantRoleManager.isHeld(context)) }
    var assistantSettingsError by remember { mutableStateOf<String?>(null) }
    var canDrawOverlay by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }
    var accessibilityEnabled by remember {
        mutableStateOf(isRingAccessibilityEnabled(context))
    }
    var accessibilitySettingsError by remember { mutableStateOf<String?>(null) }
    var showHarborManualEntry by remember { mutableStateOf(false) }
    var harborPairUri by remember { mutableStateOf("") }
    val assistantRoleLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isAssistant = AssistantRoleManager.isHeld(context)
    }
    val overlayPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        canDrawOverlay = Settings.canDrawOverlays(context)
    }
    val accessibilitySettingsLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        accessibilityEnabled = isRingAccessibilityEnabled(context)
    }
    // Voice (or the buttons) flips the Secure setting while this screen stays open.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val settingsObserver = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                accessibilityEnabled = isRingAccessibilityEnabled(context)
            }
        }
        val resolver = context.contentResolver
        resolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            settingsObserver,
        )
        accessibilityEnabled = isRingAccessibilityEnabled(context)
        onDispose { resolver.unregisterContentObserver(settingsObserver) }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                isAssistant = AssistantRoleManager.isHeld(context)
                canDrawOverlay = Settings.canDrawOverlays(context)
                accessibilityEnabled = isRingAccessibilityEnabled(context)
            }
        }
        val owner = context as? androidx.lifecycle.LifecycleOwner
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(scrollState),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top
    ) {
        Text(
            text = "Voice Clasp",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
        )

        if (!isAssistant) {
            OutlinedButton(
                onClick = {
                    assistantSettingsError = null
                    try {
                        assistantRoleLauncher.launch(AssistantRoleManager.settingsIntent())
                    } catch (e: ActivityNotFoundException) {
                        Log.w(TAG, "Could not open voice assistant settings", e)
                        assistantSettingsError =
                            "設定画面を開けませんでした。Android設定からデフォルトのデジタルアシスタントを変更してください"
                    }
                },
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                Text("デフォルトのデジタルアシスタントアプリに設定")
            }
        } else {
            Text(
                text = "デフォルトの音声アシスタントに設定済み",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        assistantSettingsError?.let { message ->
            Text(
                text = message,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        if (!canDrawOverlay) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    )
                    overlayPermissionLauncher.launch(intent)
                },
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                Text("状態オーバーレイの表示を許可")
            }
            Text(
                text = "他アプリ表示中に録音・リーダーモード状態を画面に出すために必要です",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        val secureSettingsGranted = canWriteSecureSettings(context)
        fun openAccessibilitySettings() {
            accessibilitySettingsError = null
            val intent = accessibilitySettingsIntent(context)
            try {
                accessibilitySettingsLauncher.launch(intent)
            } catch (e: Exception) {
                Log.w(TAG, "ActivityResult launch failed for accessibility settings", e)
                try {
                    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e2: Exception) {
                    Log.w(TAG, "Could not open accessibility settings", e2)
                    accessibilitySettingsError =
                        "設定画面を開けませんでした。Android設定→ユーザー補助から Voice Clasp を切り替えてください"
                }
            }
        }
        Text(
            text = if (accessibilityEnabled) {
                "ユーザー補助: 有効（Kindle自動／ページ送り・ChatGPT会話モード）"
            } else {
                "ユーザー補助: 無効"
            },
            fontSize = 12.sp,
            color = if (accessibilityEnabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(
                onClick = {
                    accessibilitySettingsError = null
                    if (secureSettingsGranted) {
                        val result = enableRingAccessibility(context)
                        accessibilityEnabled = isRingAccessibilityEnabled(context)
                        if (result == EnableAccessibilityResult.FAILED) {
                            accessibilitySettingsError = "ユーザー補助を有効にできませんでした"
                        }
                    } else {
                        openAccessibilitySettings()
                    }
                },
                enabled = !accessibilityEnabled,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) { Text("有効にする", fontSize = 11.sp) }
            OutlinedButton(
                onClick = {
                    accessibilitySettingsError = null
                    if (secureSettingsGranted) {
                        val result = disableRingAccessibility(context)
                        accessibilityEnabled = isRingAccessibilityEnabled(context)
                        if (result == DisableAccessibilityResult.FAILED) {
                            accessibilitySettingsError = "ユーザー補助を無効にできませんでした"
                        }
                    } else {
                        openAccessibilitySettings()
                    }
                },
                enabled = accessibilityEnabled,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) { Text("無効にする", fontSize = 11.sp) }
            OutlinedButton(
                onClick = ::openAccessibilitySettings,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) { Text("設定画面", fontSize = 11.sp) }
        }
        Text(
            text = if (secureSettingsGranted) {
                "音声で「ユーザー補助を有効／無効にして」と頼めます（Harbor中は「スマホの」を付ける）"
            } else {
                "ボタン・音声で切り替えるには、PCから一度だけ実行: adb shell pm grant " +
                    "${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        accessibilitySettingsError?.let { message ->
            Text(
                text = message,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        com.g150446.voiceclasp.sesame.SesameSettingsSection()

        // AI screen operation: off until switched on here; only Pilot offers it to the LLM.
        val screenAgentPrefs = remember { ScreenAgentPreferences(context) }
        var screenAgentEnabled by remember { mutableStateOf(screenAgentPrefs.enabled()) }
        val screenAgentStatus by ScreenAgentState.status.collectAsState()
        val screenAgentConfirm by ScreenAgentState.pendingConfirm.collectAsState()
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("AIに他アプリの画面操作を許可", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Switch(
                checked = screenAgentEnabled,
                onCheckedChange = {
                    screenAgentEnabled = it
                    screenAgentPrefs.setEnabled(it)
                },
            )
        }
        Text(
            text = "音声で「〇〇アプリで△△して」と頼むと、AIが画面を読んでタップ・入力します（Pilotモード・" +
                "ユーザー補助が有効なとき）。送信・購入・削除などは押す前に確認します。" +
                "銀行・決済・設定アプリは操作しません。",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        screenAgentStatus?.let { status ->
            Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            OutlinedButton(
                onClick = ScreenAgentState::requestStop,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.padding(bottom = 4.dp),
            ) { Text("停止", fontSize = 11.sp) }
        }
        screenAgentConfirm?.let { question ->
            Text(question, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                Button(onClick = { ScreenAgentState.respond(true) }) { Text("実行") }
                OutlinedButton(onClick = { ScreenAgentState.respond(false) }) { Text("中止") }
            }
        }

        Row(
            modifier = Modifier.padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (bleMode && state == VoiceState.RECORDING) {
                Text(text = "(nRF52840 recording)", fontSize = 11.sp, color = Color(0xFF9E9E9E))
            }
            Text(
                text = when {
                    drivingMode == DrivingMode.DRIVING ->
                        "運転モード: " + (recordingTapLabel?.let { "${it}録音（ホスト承認）" } ?: "タップ録音オフ")
                    gestureDetectEnabled ->
                        "通常モード: " + listOfNotNull("ジェスチャー", recordingTapLabel).joinToString(" / ") + "録音"
                    else ->
                        "通常モード: " + (recordingTapLabel?.let { "${it}録音" } ?: "Nodeからの録音オフ")
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 0x40 ack。Node の実効モードはアプリの意図と食い違いうるので、保留中と
            // 不一致のときだけ追記する（未確認・一致時は上の表示のまま変えない）。
            val pending = nodePendingDrivingMode
            val nodeMode = nodeDrivingMode
            if (pending != null) {
                Text(
                    text = if (pending == DrivingMode.DRIVING) "運転へ切替（録音終了後）"
                    else "通常へ切替（録音終了後）",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (nodeMode != null && nodeMode != drivingMode) {
                Text(
                    text = if (nodeMode == DrivingMode.DRIVING) "Node: 運転" else "Node: 通常",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        TapStatusLine(
            label = "シングルタップ",
            count = singleTapStatus.count,
            lastDetectedAtMillis = singleTapStatus.lastDetectedAtMillis,
            displayLocale = displayLocale,
        )
        TapStatusLine(
            label = "ダブルタップ",
            count = doubleTapStatus.count,
            lastDetectedAtMillis = doubleTapStatus.lastDetectedAtMillis,
            displayLocale = displayLocale,
            modifier = Modifier.padding(bottom = 12.dp),
        )

        preferredBleDevice?.let { device ->
            Text(
                text = "Preferred device: ${device.name}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            )
        }

        // The legacy "profile" is only the local-model preset; show what is really in use.
        val sttLabel = ModelDisplayIds.sttShortLabel(context)
        val llmLabel = ModelDisplayIds.llmShortLabel(context)
        val readyLabel = "ASR: $sttLabel / LLM: $llmLabel"
        val coldStart = modelStatus.readiness == ModelReadiness.LOADING ||
            modelStatus.readiness == ModelReadiness.FOUND
        val statusText = if (harborInterpreting) "AIが指示を確認中…" else when (state) {
            VoiceState.READY -> when (modelStatus.readiness) {
                ModelReadiness.READY -> "準備完了（$readyLabel）"
                ModelReadiness.LOADING -> "モデル読み込み中（$readyLabel）…\n初回のため返事が遅くなります"
                ModelReadiness.FOUND -> "検出済み（$readyLabel）\n初回の応答はモデル読み込みのため遅くなります"
                ModelReadiness.MISSING -> "モデル未検出 — 設定を開く"
                ModelReadiness.ERROR -> "モデルエラー — 設定を開く"
            }
            VoiceState.RECORDING -> "Recording (BLE)..."
            VoiceState.TRANSCRIBING -> if (coldStart) {
                "文字起こし中（$sttLabel）…\n初回はモデル読み込みのため時間がかかります"
            } else {
                "文字起こし中（$sttLabel）..."
            }
            VoiceState.RESPONDING -> if (coldStart || modelStatus.lastLoadMs > 30_000L && modelStatus.lastChatMs == 0L) {
                "応答生成中（$llmLabel）…\n初回は遅くなることがあります"
            } else {
                "応答生成中（$llmLabel）..."
            }
            VoiceState.SPEAKING -> "読み上げ中..."
            VoiceState.ERROR -> "Error"
        }
        val statusColor = when (state) {
            VoiceState.RECORDING -> Color(0xFFE53935)
            VoiceState.ERROR -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.primary
        }
        Text(
            text = statusText,
            color = statusColor,
            fontSize = 16.sp,
            modifier = Modifier.padding(bottom = if (coldStart && state == VoiceState.READY) 8.dp else 16.dp)
        )
        if (coldStart && state == VoiceState.READY) {
            Text(
                text = "最初の発話後にモデルを読み込みます（目安 30〜60 秒）。2回目以降は速くなります。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        }

        if (errorMessage.isNotEmpty()) {
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.error,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            )
        }

        if (transcription.isNotEmpty()) {
            Text(
                text = "あなた",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
            )
            Text(
                text = transcription,
                fontSize = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        }

        // The phone response is blank while the AI interprets, so this sits outside the
        // response block below.
        if (harborInterpreting) {
            HarborInterpretingCard(
                transcription = transcription,
                viewModel = viewModel,
                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
            )
        } else if (response.isNotEmpty()) {
            Text(
                text = "AI",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
            )
            val isHarborConfirm = response.contains("シングルタップで実行") ||
                response.contains("ダブルタップで言い直す")
            if (isHarborConfirm) {
                // Card sets this apart from a normal AI response, since it's a pending
                // action awaiting confirmation rather than plain conversational text.
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(text = response, fontSize = 15.sp)
                        HarborConfirmButtons(response = response, viewModel = viewModel)
                    }
                }
            } else {
                Text(
                    text = response,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            bottom = if (
                                modelStatus.debugPipelineTimingEnabled && lastPipelineMs > 0L
                            ) 8.dp else 24.dp
                        )
                )
                if (modelStatus.debugPipelineTimingEnabled && lastPipelineMs > 0L) {
                    Text(
                        text = formatPipelineTiming(lastPipelineMs),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp)
                    )
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(bottom = 12.dp))

        Text(
            text = "操作モード",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                InteractionMode.AI to "Pilot",
                InteractionMode.READER to "リーダー",
                InteractionMode.HARBOR to "Harbor",
                InteractionMode.OPENCLAW to "OpenClaw",
                InteractionMode.EPUB to "EPUB",
            ).forEach { (mode, label) ->
                OutlinedButton(
                    onClick = { viewModel.setInteractionMode(mode) },
                    enabled = interactionMode != mode,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                ) { Text(label, fontSize = 11.sp, maxLines = 1) }
            }
        }
        Text(
            text = "ダブルタップで録音開始 →『グラスモード変更 ハーバー』のように話す → ダブルタップで決定",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Terminal Harbor",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Switch(
                checked = interactionMode == InteractionMode.HARBOR,
                onCheckedChange = viewModel::setHarborModeEnabled,
            )
        }
        Text(
            text = when {
                harborConnectionState.error != null -> harborConnectionState.error!!
                harborConnectionState.connected && harborConnectionState.workspaceName != null ->
                    "接続中: ${harborConnectionState.workspaceName}"
                harborConnectionState.paired ->
                    "ペアリング済み: ${harborConnectionState.deviceName ?: "Terminal Harbor"}"
                else -> "未ペアリング"
            },
            fontSize = 11.sp,
            color = if (harborConnectionState.connected) Color(0xFF43A047)
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val options = GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .enableAutoZoom()
                        .build()
                    GmsBarcodeScanning.getClient(context, options).startScan()
                        .addOnSuccessListener { barcode ->
                            barcode.rawValue?.let(viewModel::pairTerminalHarbor)
                        }
                        .addOnFailureListener { error ->
                            Log.w(TAG, "Terminal Harbor QR scan failed", error)
                        }
                },
            ) { Text("QRでペアリング", fontSize = 11.sp) }
            TextButton(onClick = { showHarborManualEntry = !showHarborManualEntry }) {
                Text(if (showHarborManualEntry) "閉じる" else "URIを手入力", fontSize = 11.sp)
            }
        }
        OutlinedButton(
            onClick = viewModel::openTerminalHarbor,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        ) { Text("Terminal Harborを開く") }
        if (showHarborManualEntry) {
            OutlinedTextField(
                value = harborPairUri,
                onValueChange = { harborPairUri = it },
                label = { Text("harbor://pair URI") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        viewModel.pairTerminalHarbor(harborPairUri)
                        harborPairUri = ""
                        showHarborManualEntry = false
                    },
                    enabled = harborPairUri.isNotBlank(),
                ) { Text("ペアリング") }
                if (harborConnectionState.paired) {
                    TextButton(onClick = viewModel::clearTerminalHarborPairing) {
                        Text("解除")
                    }
                }
            }
        } else if (harborConnectionState.paired) {
            TextButton(
                onClick = viewModel::clearTerminalHarborPairing,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) { Text("Terminal Harborのペアリングを解除", fontSize = 11.sp) }
        }

        HorizontalDivider(modifier = Modifier.padding(bottom = 12.dp))

        Text(
            text = "AI返答の出力先",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "音声", fontSize = 12.sp)
            Switch(
                checked = responseOutputTarget == ResponseOutputTarget.SMART_GLASSES,
                onCheckedChange = { useSmartGlasses ->
                    viewModel.setResponseOutputTarget(
                        if (useSmartGlasses) {
                            ResponseOutputTarget.SMART_GLASSES
                        } else {
                            ResponseOutputTarget.PHONE_AUDIO
                        }
                    )
                },
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            Text(text = "G2", fontSize = 12.sp)
        }

        val glassesStatusText = when {
            !smartGlassesState.connected && !smartGlassesState.linked ->
                "G2プラグイン未接続（Even Hubで起動）"
            !smartGlassesState.connected -> "G2プラグインが応答していません"
            interactionMode == InteractionMode.HARBOR -> "G2でHarborモード中"
            interactionMode == InteractionMode.OPENCLAW -> "G2でOpenClaw会話中"
            interactionMode == InteractionMode.EPUB -> "G2でEPUB表示中"
            smartGlassesState.readingPassthroughActive -> "G2でリーダーモード中"
            smartGlassesState.displaying -> "G2に返答を表示中"
            else -> "G2プラグイン接続済み"
        }
        Text(
            text = smartGlassesState.errorMessage?.takeIf { it.isNotBlank() }
                ?: glassesStatusText,
            fontSize = 11.sp,
            color = if (smartGlassesState.connected) {
                Color(0xFF43A047)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "リーダーモード",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Switch(
                checked = readingPassthroughEnabled,
                onCheckedChange = viewModel::setReadingPassthroughEnabled,
            )
        }
        val readerModeStatus = when {
            !readingPassthroughEnabled && !smartGlassesState.connected ->
                "オフ — G2プラグイン接続中のみONできます"
            !readingPassthroughEnabled -> "オフ"
            !accessibilityEnabled ->
                "待機中 — ユーザー補助を有効にするとKindle自動表示が使えます"
            smartGlassesState.readingPageLoading -> "次ページ取得中…"
            smartGlassesState.readingPassthroughActive ->
                "動作中 ${smartGlassesState.readingPage}/${smartGlassesState.readingPageCount}"
            else -> "待機中 — Kindleを開くと自動で本文を取得します"
        }
        Text(
            text = readerModeStatus,
            fontSize = 11.sp,
            color = when {
                !readingPassthroughEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
                !accessibilityEnabled -> MaterialTheme.colorScheme.error
                else -> Color(0xFF43A047)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        )

        Text(
            text = "タップで録音",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                RecordingTapMode.DOUBLE to "ダブル",
                RecordingTapMode.SINGLE to "シングル",
                RecordingTapMode.OFF to "使わない",
            ).forEach { (mode, label) ->
                FilterChip(
                    selected = recordingTapMode == mode,
                    onClick = { viewModel.setRecordingTapMode(mode) },
                    label = { Text(label) },
                )
            }
        }
        Text(
            text = when (recordingTapMode) {
                RecordingTapMode.DOUBLE ->
                    "G2未接続時はダブルタップで録音開始/終了（接続中はモード別の指示）"
                RecordingTapMode.SINGLE ->
                    "G2未接続時はシングルタップで録音開始/終了（接続中はダブルタップのみで録音、モード別の指示）"
                RecordingTapMode.OFF ->
                    "Nodeのタップでは録音の開始/終了も応答の中断もしません。確認への返答とページ送りは使えます" +
                        if (gestureDetectEnabled) "" else "。今はジェスチャー録音もオフのため、Nodeから録音できません"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "ジェスチャー録音",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Switch(
                checked = gestureDetectEnabled,
                onCheckedChange = viewModel::setGestureDetectEnabled,
            )
        }
        val detectStatus = when {
            !gestureDetectEnabled ->
                "オフ" + recordingTapLabel?.let { " — ${it}のみ（誤認識防止）" }.orEmpty()
            gestureCaptureMode != GestureCaptureMode.OFF -> "動きの収集中は、ジェスチャーで録音しません"
            nodeGestureDetectEnabled == null -> "オン（Node未確認・FW 0.0.95+ が必要）"
            nodeGestureDetectEnabled == true ->
                "オン — 肘を曲げて手を上げ、手のひらを下・外へひねって止めると録音開始。手を下ろすと終了"
            else -> "Nodeがオフを報告（未対応ファームの可能性）"
        }
        Text(
            text = detectStatus,
            fontSize = 11.sp,
            color = if (nodeGestureDetectEnabled == false && gestureDetectEnabled) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        )

        if (gestureDetectEnabled) {
            Text(
                text = "着け方: 手の甲側で、USB-C端子を小指側に。左右どちらの腕でも同じです",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
            GestureTimingControls(
                timing = gestureTiming,
                nodeTiming = nodeGestureTiming,
                nodeConnected = nodeGestureDetectEnabled != null,
                onChange = viewModel::setGestureTiming,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "録音キュー音",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Switch(
                checked = recordingCueEnabled,
                onCheckedChange = viewModel::setRecordingCueEnabled,
            )
        }
        Text(
            text = if (recordingCueEnabled) {
                "オン — 開始・終了でビープ"
            } else {
                "オフ — 開始/終了音なし"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        )

        PebbleSection(
            enabled = pebbleEnabled,
            status = pebbleStatus,
            onEnabledChange = viewModel::setPebbleEnabled,
            onLaunchWatchApp = viewModel::launchPebbleWatchApp,
        )

        GestureCaptureSection(viewModel)

        OutlinedButton(
            onClick = {
                val launchIntent = EVEN_REALITIES_APP_PACKAGES.firstNotNullOfOrNull { pkg ->
                    context.packageManager.getLaunchIntentForPackage(pkg)
                }
                val intent = launchIntent ?: Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=Even%20Realities")
                )
                try {
                    context.startActivity(intent)
                } catch (error: Exception) {
                    Log.w(TAG, "Could not open Even Realities App", error)
                    try {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://www.evenrealities.com/")
                            )
                        )
                    } catch (browserError: Exception) {
                        Log.e(TAG, "Could not open the Even Realities web page", browserError)
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            Text("Even Realities Appを開く")
        }

        Text(
            text = if (bleConnectionState == BleConnectionState.CONNECTED) {
                "BLE デバイスのジェスチャーから録音が始まります"
            } else {
                "音声入力は BLE デバイスのみです。Scan して接続してください"
            },
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = viewModel::startBleScan,
                enabled = bleConnectionState != BleConnectionState.CONNECTING,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (bleConnectionState == BleConnectionState.SCANNING) "Scanning..." else "Scan devices")
            }
            Button(
                onClick = viewModel::connectSelectedBleDevice,
                enabled = selectedBleDeviceAddress != null &&
                    bleConnectionState != BleConnectionState.CONNECTED &&
                    bleConnectionState != BleConnectionState.CONNECTING,
                modifier = Modifier.weight(1f)
            ) {
                Text("Connect")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = viewModel::disconnectBleDevice,
            enabled = bleConnectionState == BleConnectionState.CONNECTED ||
                bleConnectionState == BleConnectionState.CONNECTING,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Disconnect")
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Discovered devices",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )

        if (availableBleDevices.isEmpty()) {
            Text(
                text = if (bleConnectionState == BleConnectionState.SCANNING) {
                    "Searching for BLE devices..."
                } else {
                    "No BLE devices found yet"
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        } else {
            availableBleDevices.forEach { device ->
                val isSelected = device.address == selectedBleDeviceAddress
                val interactionSource = remember(device.address) { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) {
                            viewModel.selectBleDevice(device.address)
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { viewModel.selectBleDevice(device.address) }
                    )
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = device.name, fontSize = 14.sp)
                        Text(
                            text = device.address,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "優先接続: ",
                modifier = Modifier.weight(1f)
            )
            Text(text = "Mac Handy", fontSize = 12.sp)
            Switch(
                checked = connectionPriority == ConnectionPriority.ANDROID,
                onCheckedChange = { isAndroid ->
                    viewModel.setConnectionPriority(
                        if (isAndroid) ConnectionPriority.ANDROID else ConnectionPriority.MAC_HANDY
                    )
                },
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Text(text = "Android", fontSize = 12.sp)
        }
        if (bleConnectionState == BleConnectionState.CONNECTED) {
            Text(
                text = if (isPrimary) "Audio: このデバイスが受信中" else "Audio: Mac Handyが受信中",
                fontSize = 11.sp,
                color = if (isPrimary) Color(0xFF43A047) else Color(0xFFFFA726),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Text(
            text = "モデル: ${modelStatus.profile.displayName} / ${ModelManager.readinessLabel(modelStatus.readiness)}" +
                (modelStatus.modelFileName?.let { " ($it)" } ?: "") +
                if (
                    modelStatus.debugPipelineTimingEnabled &&
                    (modelStatus.lastAsrMs > 0 || modelStatus.lastChatMs > 0)
                ) {
                    "  ASR ${modelStatus.lastAsrMs}ms / Chat ${modelStatus.lastChatMs}ms" +
                        if (modelStatus.lastChatTtftMs > 0) {
                            " / TTFT ${modelStatus.lastChatTtftMs}ms"
                        } else {
                            ""
                        }
                } else {
                    ""
                },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )

        OutlinedButton(
            onClick = {
                context.startActivity(Intent(context, GroqSettingsActivity::class.java))
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("モデル設定")
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = {
                // The chat is OpenClaw's: switch the mode so it talks to the Gateway and loads history.
                if (BleConnectionService.interactionMode.value == InteractionMode.OPENCLAW ||
                    BleConnectionService.setInteractionMode(context, InteractionMode.OPENCLAW)
                ) {
                    AssistantSessionController.beginAppSession(context)
                    context.startActivity(
                        Intent(context, HarnessAssistantActivity::class.java)
                            .putExtra(HarnessAssistantActivity.EXTRA_FULL_SCREEN, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("OpenClawチャット")
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = {
                context.startActivity(Intent(context, EpubLibraryActivity::class.java))
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("EPUBライブラリ")
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = { viewModel.openReminders() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("リマインダー")
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = { viewModel.openHistory() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("履歴")
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = { viewModel.openGestureDiag() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("ジェスチャ診断")
        }
    }
}

/** Collecting training data for the start gesture; nothing is recorded meanwhile. */
@Composable
private fun GestureCaptureSection(viewModel: VoiceViewModel) {
    val mode by viewModel.gestureCaptureMode.collectAsState()
    val nodeMode by viewModel.nodeGestureCaptureMode.collectAsState()
    val condition by viewModel.captureCondition.collectAsState()
    val status by viewModel.captureStatus.collectAsState()
    val drivingMode by BleConnectionService.drivingMode.collectAsState()

    Text(
        text = "ジェスチャーの学習データ",
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth(),
    )
    CaptureChips(
        options = listOf(
            GestureCaptureMode.OFF to "オフ",
            GestureCaptureMode.EVERYDAY to "ふだん",
            GestureCaptureMode.EXAMPLE to "お手本",
        ),
        selected = mode,
        onSelect = viewModel::setGestureCaptureMode,
    )
    if (mode == GestureCaptureMode.EXAMPLE) {
        CaptureChips(
            options = CaptureArm.entries.map { it to it.label },
            selected = condition.arm,
            onSelect = { viewModel.setCaptureCondition(condition.copy(arm = it)) },
        )
        CaptureChips(
            options = CapturePosture.entries.map { it to it.label },
            selected = condition.posture,
            onSelect = { viewModel.setCaptureCondition(condition.copy(posture = it)) },
        )
    }
    val nodeProblem = mode != GestureCaptureMode.OFF && nodeMode != null && nodeMode != mode
    Text(
        text = when {
            mode == GestureCaptureMode.OFF -> "オフ — 動きは保存しません"
            nodeMode == null -> "Nodeが未接続か、応答がありません。今の動きは保存されません"
            nodeProblem -> "Nodeが収集に切り替わっていません（FW 0.0.123+ が必要）"
            drivingMode == DrivingMode.DRIVING -> "運転モード中は収集しません"
            mode == GestureCaptureMode.EVERYDAY ->
                "ふだんどおり過ごしてください。録音開始のジェスチャーはしないでください。音声は録りません"
            else ->
                "手のひら側へ腕を曲げ、手のひらを返して止める動きを、3秒以上あけて繰り返してください。1件ごとに音で知らせます。音声は録りません"
        },
        fontSize = 11.sp,
        color = if (nodeProblem || (mode != GestureCaptureMode.OFF && nodeMode == null)) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "お手本 ${status.counts.examples}/100件・ふだん ${status.counts.everyday}/300件" +
                if (status.counts.missed > 0) "（不成立 ${status.counts.missed}件）" else "",
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = viewModel::undoLastCapture, enabled = status.canUndo) {
            Text("直前を取り消す")
        }
    }
    if (status.message.isNotEmpty()) {
        Text(text = status.message, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun <T> CaptureChips(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = { onSelect(value) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun GestureTimingControls(
    timing: GestureTiming,
    nodeTiming: GestureTiming?,
    nodeConnected: Boolean,
    onChange: (GestureTiming) -> Unit,
) {
    MsSlider(
        label = "ひねった後の静止時間",
        valueMs = timing.holdMs,
        range = GestureTiming.HOLD_MS_RANGE,
        stepMs = GestureTiming.HOLD_STEP_MS,
        format = { "%.1f秒".format(it / 1000f) },
        onCommit = { onChange(timing.copy(holdMs = it)) },
    )
    MsSlider(
        label = "声がないとき終了するまで",
        valueMs = timing.voiceWaitMs,
        range = GestureTiming.VOICE_WAIT_MS_RANGE,
        stepMs = GestureTiming.VOICE_WAIT_STEP_MS,
        format = { "${it / 1000}秒" },
        onCommit = { onChange(timing.copy(voiceWaitMs = it)) },
    )
    Text(
        text = when {
            !nodeConnected -> "Nodeに接続すると反映します"
            nodeTiming == timing -> "Nodeに反映済み（ジェスチャーで始めた録音だけに効きます）"
            else -> "Node未反映（FW 0.0.118+ が必要）"
        },
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    )
}

/** Shows the value while dragging and reports it once, on release. */
@Composable
private fun MsSlider(
    label: String,
    valueMs: Int,
    range: IntRange,
    stepMs: Int,
    format: (Int) -> String,
    onCommit: (Int) -> Unit,
) {
    var position by remember(valueMs) { mutableStateOf(valueMs.toFloat()) }
    val shown = snapMs(position, range, stepMs)
    Text(text = "$label: ${format(shown)}", fontSize = 13.sp)
    Slider(
        value = position,
        onValueChange = { position = it },
        onValueChangeFinished = { onCommit(shown) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = (range.last - range.first) / stepMs - 1,
    )
}

@Composable
fun GestureDiagScreen(
    modifier: Modifier = Modifier,
    viewModel: VoiceViewModel
) {
    BackHandler { viewModel.navigateBack() }

    val live by GestureDiagStore.liveEntries.collectAsState()
    val sessions by GestureDiagStore.sessions.collectAsState()
    val status by GestureDiagStore.statusLine.collectAsState()
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(scrollState)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { viewModel.navigateBack() }) {
                Text("戻る")
            }
            Text(
                text = "ジェスチャ診断",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { viewModel.clearGestureDiag() }) {
                Text("クリア")
            }
        }

        Text(
            text = "FW の 0x30（ライブ）と 0x33–0x35（録音終了バッチ）。" +
                "履歴バッチは GESTURE_DEBUG_HISTORY=1 の OTA のみ。",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        if (status.isNotEmpty()) {
            Text(
                text = status,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        Text(
            text = "バッチセッション (${sessions.size})",
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        if (sessions.isEmpty()) {
            Text(
                text = "（まだバッチなし）",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        } else {
            sessions.take(5).forEach { session ->
                Text(
                    text = "session=${session.sessionId} entries=${session.entries.size}" +
                        if (session.complete) " OK" else " partial",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp)
                )
                session.entries.takeLast(12).forEach { e ->
                    Text(
                        text = e.summaryLine(),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        Text(
            text = "ライブ / 蓄積 (${live.size})",
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        live.takeLast(40).asReversed().forEach { e ->
            Text(
                text = e.summaryLine(),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 1.dp)
            )
        }
    }
}

private val EVEN_REALITIES_APP_PACKAGES = listOf(
    "com.even.sg",
    "com.evenrealities.even",
    "com.evenrealities.app",
    "com.evenrealities.evenapp",
)

@Composable
fun HistoryListScreen(
    modifier: Modifier = Modifier,
    viewModel: VoiceViewModel
) {
    BackHandler { viewModel.navigateBack() }

    val entries by viewModel.historyEntries.collectAsState()
    val historyLocale = LocalConfiguration.current.locales[0]
    val dateFmt = remember(historyLocale) { SimpleDateFormat("yyyy/MM/dd HH:mm", historyLocale) }
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(scrollState),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { viewModel.navigateBack() }) {
                Text("← 戻る")
            }
            Text(
                text = "履歴",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp)
            )
        }

        HorizontalDivider(modifier = Modifier.padding(bottom = 8.dp))

        BulkGestureLabelRow(viewModel = viewModel)

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        if (entries.isEmpty()) {
            Text(
                text = "履歴はまだありません",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 32.dp)
            )
                } else {
            entries.forEach { entry ->
                val previewText = when {
                    entry.isSilent -> "（無音）"
                    entry.errorMessage.isNotEmpty() -> "[エラー] ${entry.errorMessage.take(40)}"
                    entry.transcription.length > 60 -> entry.transcription.take(60) + "…"
                    else -> entry.transcription
                }
                val gestureBadge = buildString {
                    if (entry.gestureDiags.isNotEmpty()) {
                        append(" · ジェスチャ${entry.gestureDiags.size}")
                    }
                    when (entry.gestureLabel) {
                        GestureLabel.INTENTIONAL -> append(" · 意図的")
                        GestureLabel.ACCIDENTAL -> append(" · 誤発火")
                        null -> Unit
                    }
                }
                val interactionSource = remember(entry.id) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) { viewModel.openHistoryDetail(entry) }
                        .padding(vertical = 12.dp)
                ) {
                    Text(
                        text = dateFmt.format(Date(entry.timestamp)) + gestureBadge,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = previewText,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun HistoryDetailScreen(
    modifier: Modifier = Modifier,
    viewModel: VoiceViewModel
) {
    BackHandler { viewModel.navigateBack() }

    val entry = viewModel.selectedHistoryEntry.collectAsState().value ?: return
    val historyLocale = LocalConfiguration.current.locales[0]
    val dateFmt = remember(historyLocale) { SimpleDateFormat("yyyy/MM/dd HH:mm:ss", historyLocale) }
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(scrollState),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.Top
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { viewModel.navigateBack() }) {
                Text("← 戻る")
            }
            Text(
                text = dateFmt.format(Date(entry.timestamp)),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp)
            )
        }

        HorizontalDivider(modifier = Modifier.padding(bottom = 16.dp))

        if (entry.isSilent) {
            Text(
                text = "（音声なし）",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }

        if (entry.transcription.isNotEmpty()) {
            Text(
                text = "あなた",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = entry.transcription,
                fontSize = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        }

        if (entry.response.isNotEmpty()) {
            Text(
                text = "AI",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = entry.response,
                fontSize = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        }

        if (entry.errorMessage.isNotEmpty()) {
            Text(
                text = "エラー",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = entry.errorMessage,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        }

        if (entry.interactionMode.isNotBlank() ||
            entry.sttBackend.isNotBlank() ||
            entry.llmBackend.isNotBlank()
        ) {
            Text(
                text = "デバッグ",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = buildString {
                    if (entry.interactionMode.isNotBlank()) {
                        append("モード: ${entry.interactionMode}")
                        append(if (entry.g2ClientActive) " (G2接続中)" else " (G2未接続)")
                        append('\n')
                    }
                    if (entry.sttBackend.isNotBlank()) {
                        append("ASR: ${entry.sttBackend}")
                        if (entry.sttModel.isNotBlank()) append(" / ${entry.sttModel}")
                        append('\n')
                    }
                    if (entry.llmBackend.isNotBlank()) {
                        append("LLM: ${entry.llmBackend}")
                        if (entry.llmModel.isNotBlank()) append(" / ${entry.llmModel}")
                    }
                }.trimEnd(),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        Text(
            text = "ジェスチャ判定",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        GestureLabelRow(entry = entry, viewModel = viewModel)

        Text(
            text = if (entry.diagsFromNodeBatch) {
                "診断: Node バッチ（末尾のみ）"
            } else {
                "診断: ライブ 0x30（全区間）"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )

        if (entry.gestureDiags.isEmpty()) {
            Text(
                text = "（診断データなし）",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = "${entry.gestureDiags.size} 件（実測と閾値）",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            entry.gestureDiags.forEach { diag ->
                Text(
                    text = diag.historyDetailLine(),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * Labels a run of entries at once, by hour, for today.
 *
 * This mirrors how the classification actually happens: the user knows "the
 * clinic block this morning was all accidental" and would not open twenty
 * entries to say so. Without it the labels needed for training never arrive.
 */
@Composable
private fun BulkGestureLabelRow(
    viewModel: VoiceViewModel,
    modifier: Modifier = Modifier,
) {
    var fromHour by remember { mutableStateOf("10") }
    var toHour by remember { mutableStateOf("12") }
    var status by remember { mutableStateOf("") }

    fun apply(label: GestureLabel?) {
        val from = fromHour.toIntOrNull()
        val to = toHour.toIntOrNull()
        if (from == null || to == null || from !in 0..23 || to !in 0..24 || from >= to) {
            status = "時刻の指定が不正です"
            return
        }
        val day = Calendar.getInstance().apply {
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        day.set(Calendar.HOUR_OF_DAY, from)
        val fromMs = day.timeInMillis
        // Exclusive upper bound so 10-12 and 12-14 cannot both claim an entry.
        day.set(Calendar.HOUR_OF_DAY, 0)
        val toMs = day.timeInMillis + to.toLong() * 3_600_000L - 1L
        val count = viewModel.labelHistoryRange(fromMs, toMs, label)
        status = when {
            count == 0 -> "対象なし"
            label == null -> "${count}件の判定を取り消しました"
            label == GestureLabel.ACCIDENTAL -> "${count}件を誤発火にしました"
            else -> "${count}件を意図的にしました"
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "本日の時間帯を一括判定",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier.padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = fromHour,
                onValueChange = { fromHour = it.filter(Char::isDigit).take(2) },
                label = { Text("開始時", fontSize = 10.sp) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                modifier = Modifier.width(84.dp),
            )
            Text(text = "〜", modifier = Modifier.padding(horizontal = 6.dp))
            OutlinedTextField(
                value = toHour,
                onValueChange = { toHour = it.filter(Char::isDigit).take(2) },
                label = { Text("終了時", fontSize = 10.sp) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                modifier = Modifier.width(84.dp),
            )
        }
        Row(
            modifier = Modifier.padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { apply(GestureLabel.ACCIDENTAL) },
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) { Text("誤発火", fontSize = 12.sp) }
            Spacer(modifier = Modifier.width(6.dp))
            OutlinedButton(
                onClick = { apply(GestureLabel.INTENTIONAL) },
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) { Text("意図的", fontSize = 12.sp) }
            Spacer(modifier = Modifier.width(6.dp))
            TextButton(onClick = { apply(null) }) { Text("取消", fontSize = 12.sp) }
        }
        if (status.isNotEmpty()) {
            Text(
                text = status,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Training label for one attempt. Two explicit buttons rather than a single
 * toggle, so "not yet judged" stays distinguishable from "judged intentional" —
 * an unlabelled entry must never be counted as either class.
 */
@Composable
private fun GestureLabelRow(
    entry: HistoryEntry,
    viewModel: VoiceViewModel,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "判定:",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 6.dp),
        )
        GestureLabelButton(
            text = "意図的",
            selected = entry.gestureLabel == GestureLabel.INTENTIONAL,
            onClick = { viewModel.setGestureLabel(entry, GestureLabel.INTENTIONAL) },
        )
        Spacer(modifier = Modifier.width(6.dp))
        GestureLabelButton(
            text = "誤発火",
            selected = entry.gestureLabel == GestureLabel.ACCIDENTAL,
            onClick = { viewModel.setGestureLabel(entry, GestureLabel.ACCIDENTAL) },
        )
        if (entry.gestureLabel == null) {
            Text(
                text = "未判定",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun GestureLabelButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    if (selected) {
        Button(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(text, fontSize = 12.sp)
        }
    } else {
        OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(text, fontSize = 12.sp)
        }
    }
}

@Composable
private fun TapStatusLine(
    label: String,
    count: Long,
    lastDetectedAtMillis: Long?,
    displayLocale: Locale,
    modifier: Modifier = Modifier,
) {
    val detail = lastDetectedAtMillis?.let { detectedAtMillis ->
        val detectedAt = SimpleDateFormat("HH:mm:ss", displayLocale)
            .format(Date(detectedAtMillis))
        "${count}回（$detectedAt）"
    } ?: "0回（未受信）"
    Text(
        text = "$label: $detail",
        fontSize = 12.sp,
        color = if (lastDetectedAtMillis != null) {
            Color(0xFF43A047)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun HarborDevicesScreen(modifier: Modifier, viewModel: VoiceViewModel) {
    val state by viewModel.harborUiState.collectAsState()
    val context = LocalContext.current
    var uri by remember { mutableStateOf("") }
    var removeId by remember { mutableStateOf<String?>(null) }
    BackHandler { viewModel.navigateBack() }
    removeId?.let { id ->
        AlertDialog(
            onDismissRequest = { removeId = null },
            title = { Text("ペアリングを解除しますか？") },
            text = { Text("このMacの認証鍵を端末から削除します。再接続にはQRペアリングが必要です。") },
            confirmButton = {
                Button(onClick = { viewModel.removeHarborDevice(id); removeId = null }) { Text("解除") }
            },
            dismissButton = { TextButton(onClick = { removeId = null }) { Text("キャンセル") } },
        )
    }
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text("Terminal Harbor", style = MaterialTheme.typography.headlineSmall)
        Text("接続するMac", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(state.devices, key = { it.id }) { device ->
                Row(
                    Modifier.fillMaxWidth().clickable { viewModel.selectHarborDevice(device.id) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (device.active) "● ${device.name}" else device.name)
                        Text(device.endpoint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { removeId = device.id }) { Text("解除") }
                }
                HorizontalDivider()
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedTextField(
            value = uri,
            onValueChange = { uri = it },
            label = { Text("harbor://pair URI") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val options = GmsBarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
                GmsBarcodeScanning.getClient(context, options).startScan()
                    .addOnSuccessListener { it.rawValue?.let(viewModel::pairTerminalHarbor) }
            }) { Text("QRで追加") }
            Button(onClick = { viewModel.pairTerminalHarbor(uri); uri = "" }, enabled = uri.isNotBlank()) {
                Text("URIで追加")
            }
            if (state.devices.isNotEmpty()) {
                val target = state.devices.firstOrNull { it.active } ?: state.devices.first()
                TextButton(onClick = { viewModel.selectHarborDevice(target.id) }) {
                    Text("開く")
                }
            }
        }
    }
}

@Composable
private fun HarborWorkspacesScreen(modifier: Modifier, viewModel: VoiceViewModel) {
    val state by viewModel.harborUiState.collectAsState()
    var showCreate by remember { mutableStateOf(false) }
    var root by remember { mutableStateOf("") }
    var closeId by remember { mutableStateOf<String?>(null) }
    BackHandler { viewModel.navigateBack() }
    LaunchedEffect(Unit) { viewModel.refreshHarborWorkspaces() }
    if (showCreate) AlertDialog(
        onDismissRequest = { showCreate = false },
        title = { Text("新しいworkspace") },
        text = { OutlinedTextField(root, { root = it }, label = { Text("Mac上のフォルダ（省略可）") }) },
        confirmButton = { Button(onClick = { viewModel.createHarborWorkspace(root); showCreate = false }) { Text("作成") } },
        dismissButton = { TextButton(onClick = { showCreate = false }) { Text("キャンセル") } },
    )
    closeId?.let { id ->
        AlertDialog(
            onDismissRequest = { closeId = null },
            title = { Text("workspaceを終了しますか？") },
            text = { Text("すべてのtabと実行中プロセスを終了します。この操作は取り消せません。") },
            confirmButton = { Button(onClick = { viewModel.closeHarborWorkspace(id); closeId = null }) { Text("終了") } },
            dismissButton = { TextButton(onClick = { closeId = null }) { Text("キャンセル") } },
        )
    }
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Workspaces", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = viewModel::showHarborDevices) { Text("Mac切替") }
            TextButton(onClick = viewModel::refreshHarborWorkspaces) { Text("更新") }
        }
        if (state.busy) Text("接続中…")
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(state.workspaces, key = { it.id }) { workspace ->
                Row(
                    Modifier.fillMaxWidth().clickable { viewModel.openHarborWorkspace(workspace.id) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text((if (workspace.selected) "● " else "") + workspace.name)
                        workspace.summary?.let { Text(it, maxLines = 2, fontSize = 12.sp) }
                    }
                    TextButton(onClick = { closeId = workspace.id }) { Text("終了") }
                }
                HorizontalDivider()
            }
        }
        Button(onClick = { showCreate = true }, modifier = Modifier.fillMaxWidth()) { Text("workspaceを作成") }
    }
}

@Composable
private fun HarborWorkspaceScreen(modifier: Modifier, viewModel: VoiceViewModel) {
    val state by viewModel.harborUiState.collectAsState()
    val workspaceId by viewModel.selectedHarborWorkspaceId.collectAsState()
    val transcription by viewModel.transcription.collectAsState()
    val response by viewModel.response.collectAsState()
    val harborInterpreting by viewModel.harborInterpreting.collectAsState()
    val terminalFontSize by viewModel.harborFontSize.collectAsState()
    var instruction by remember { mutableStateOf("") }
    var deepHistory by remember { mutableStateOf(false) }
    var pane by rememberSaveable { mutableStateOf(HarborPaneView.TERMINAL) }
    var keysExpanded by rememberSaveable { mutableStateOf(false) }
    var closeTab by remember { mutableStateOf<HarborTab?>(null) }
    var closeWorkspace by remember { mutableStateOf(false) }
    val terminalScroll = rememberScrollState()
    val planScroll = rememberScrollState()
    val speechLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val text = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!text.isNullOrBlank()) instruction = listOf(instruction, text).filter(String::isNotBlank).joinToString(" ")
    }
    BackHandler { viewModel.navigateBack() }
    LaunchedEffect(workspaceId, deepHistory, pane) {
        // The tab strip and the terminal both come from this call, so it keeps running for
        // the other panes too — just not every second.
        if (deepHistory) {
            viewModel.refreshHarborWorkspace(17_500)
            return@LaunchedEffect
        }
        while (true) {
            viewModel.refreshHarborWorkspace(500)
            delay(if (pane == HarborPaneView.TERMINAL) 1_000 else 5_000)
        }
    }
    // Follow new output only while the user is parked at the bottom. The decision is made
    // when a scroll gesture ends, not when the text changes: deciding on content change
    // races with the growing maxValue and drags the reader back down mid-scroll.
    val terminalText = remember(
        state.screenText, state.plan, state.transcript, state.transcriptAgent,
        state.transcriptWorkspaceId, state.selectedWorkspaceId,
    ) {
        prependHarborExchange(
            inlineHarborPlan(state.screenText, state.plan),
            // Until the new workspace's log arrives, the one held is another workspace's.
            state.transcript.takeIf { state.transcriptWorkspaceId == state.selectedWorkspaceId }
                .orEmpty(),
            state.transcriptAgent,
        )
    }
    val followSlackPx = with(LocalDensity.current) { 24.dp.roundToPx() }
    var followBottom by remember { mutableStateOf(true) }
    LaunchedEffect(terminalScroll, followSlackPx) {
        snapshotFlow { terminalScroll.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) {
                followBottom = terminalScroll.value >= terminalScroll.maxValue - followSlackPx
            }
        }
    }
    LaunchedEffect(terminalText, deepHistory, pane) {
        if (!deepHistory && pane == HarborPaneView.TERMINAL && followBottom) {
            delay(25)
            terminalScroll.scrollTo(terminalScroll.maxValue)
        }
    }
    LaunchedEffect(workspaceId, pane) {
        when (pane) {
            HarborPaneView.PLAN -> viewModel.refreshHarborPlan()
            // An agent answers while the pane is open, so the newest end has to keep
            // arriving; without this the end of the conversation is wherever it stood when
            // the tab was opened. Slower than the terminal: prose, not a spinner.
            // The terminal heads its screen with the last exchange from the same log.
            HarborPaneView.CHAT, HarborPaneView.TERMINAL -> while (true) {
                viewModel.refreshHarborTranscript()
                delay(5_000)
            }
        }
    }
    closeTab?.let { tab ->
        AlertDialog(
            onDismissRequest = { closeTab = null },
            title = { Text("tabを終了しますか？") },
            text = { Text("${tab.title} の${tab.paneCount}個のpaneとプロセスを終了します。") },
            confirmButton = { Button(onClick = { viewModel.closeHarborTab(tab.id); closeTab = null }) { Text("終了") } },
            dismissButton = { TextButton(onClick = { closeTab = null }) { Text("キャンセル") } },
        )
    }
    if (closeWorkspace && workspaceId != null) {
        AlertDialog(
            onDismissRequest = { closeWorkspace = false },
            title = { Text("workspaceを終了しますか？") },
            text = { Text("すべてのtab、pane、実行中プロセスを終了します。この操作は取り消せません。") },
            confirmButton = {
                Button(onClick = {
                    viewModel.closeHarborWorkspace(workspaceId!!)
                    closeWorkspace = false
                    viewModel.navigateBack()
                }) { Text("終了") }
            },
            dismissButton = { TextButton(onClick = { closeWorkspace = false }) { Text("キャンセル") } },
        )
    }
    Column(modifier.fillMaxSize().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.workspaces.firstOrNull { it.id == workspaceId }?.name ?: "Terminal",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { viewModel.setHarborFontSize(terminalFontSize - 1) },
                enabled = terminalFontSize > HarborFontSizePreferences.MIN_SIZE,
                contentPadding = PaddingValues(6.dp),
            ) { Text("A−") }
            Text("$terminalFontSize", fontSize = 11.sp)
            TextButton(
                onClick = { viewModel.setHarborFontSize(terminalFontSize + 1) },
                enabled = terminalFontSize < HarborFontSizePreferences.MAX_SIZE,
                contentPadding = PaddingValues(6.dp),
            ) { Text("A+") }
            if (pane == HarborPaneView.TERMINAL) {
                TextButton(onClick = { deepHistory = !deepHistory }) {
                    Text(if (deepHistory) "Live" else "履歴")
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            HarborPaneView.entries.forEach { choice ->
                TextButton(
                    onClick = { pane = choice },
                    contentPadding = PaddingValues(6.dp),
                ) {
                    Text(
                        choice.label,
                        fontWeight = if (pane == choice) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                onClick = {
                    // Keep the depth the user is looking at: refreshing out of 履歴 used to
                    // drop 17,500 lines back to 500, and the deep fetch is one-shot.
                    when {
                        pane == HarborPaneView.PLAN -> viewModel.refreshHarborPlan()
                        pane == HarborPaneView.CHAT -> viewModel.refreshHarborTranscript()
                        deepHistory -> viewModel.refreshHarborWorkspace(17_500)
                        else -> viewModel.refreshHarborWorkspace()
                    }
                },
            ) { Text("更新") }
            TextButton(onClick = viewModel::createHarborTab) { Text("+Tab") }
            TextButton(onClick = { closeWorkspace = true }) { Text("workspace終了") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            state.tabs.forEach { tab ->
                OutlinedButton(onClick = { viewModel.activateHarborTab(tab.id) }) {
                    Text((if (tab.selected) "● " else "") + tab.title, maxLines = 1)
                }
                if (state.tabs.size > 1) TextButton(onClick = { closeTab = tab }) { Text("×") }
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (harborInterpreting) {
            HarborInterpretingCard(transcription = transcription, viewModel = viewModel)
        } else if (response.contains("シングルタップで実行") || response.contains("ダブルタップで言い直す")) {
            HarborConfirmPrompt(transcription = transcription, response = response, viewModel = viewModel)
        }
        when (pane) {
            HarborPaneView.PLAN -> HarborPlanPane(
                state = state,
                fontSize = terminalFontSize,
                scroll = planScroll,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            HarborPaneView.CHAT -> HarborTranscriptPane(
                state = state,
                fontSize = terminalFontSize,
                onLoadOlder = { viewModel.refreshHarborTranscript(it) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            HarborPaneView.TERMINAL -> HarborMonospaceText(
                text = terminalText.ifEmpty { "出力を待っています…" },
                fontSize = terminalFontSize,
                scroll = terminalScroll,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
        TextButton(
            onClick = { keysExpanded = !keysExpanded },
            contentPadding = PaddingValues(6.dp),
        ) { Text(if (keysExpanded) "キー ▴" else "キー ▾") }
        if (keysExpanded) {
            listOf(
                listOf("left" to "←", "up" to "↑", "down" to "↓", "right" to "→"),
                listOf("escape" to "ESC", "ctrl-c" to "^C"),
                listOf("space" to "SPC", "tab" to "Tab", "shift-tab" to "⇧Tab"),
            ).forEach { keys ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    keys.forEach { (key, label) ->
                        TextButton(
                            onClick = { viewModel.sendHarborKey(key) },
                            contentPadding = PaddingValues(6.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(label) }
                    }
                }
            }
        }
        OutlinedTextField(
            value = instruction,
            onValueChange = { instruction = it },
            label = { Text("指示") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                speechLauncher.launch(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && state.speechHints.isNotEmpty()) {
                        putStringArrayListExtra(
                            android.speech.RecognizerIntent.EXTRA_BIASING_STRINGS,
                            ArrayList(state.speechHints.take(96)),
                        )
                    }
                })
            }) { Text("音声入力") }
            OutlinedButton(
                onClick = {
                    viewModel.sendHarborInstruction(instruction, submit = false)
                    instruction = ""
                },
                enabled = instruction.isNotBlank(),
            ) { Text("貼付") }
            Button(onClick = {
                viewModel.sendHarborInstruction(instruction, submit = true)
                instruction = ""
            }) {
                Text("送信↵")
            }
        }
    }
}

/**
 * Monospace terminal-ish text, with over-long horizontal rules shortened to the width this
 * composable actually has. The column count is measured from the current font size rather
 * than assumed, so `A−`/`A+` and rotation both keep separators on one row.
 */
@Composable
private fun HarborMonospaceText(
    text: String,
    fontSize: Int,
    scroll: ScrollState,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val widthPx = with(density) { maxWidth.toPx() }
        val columns = remember(widthPx, fontSize) {
            val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = fontSize.sp)
            val sampleWidth = measurer.measure(AnnotatedString(RULE_SAMPLE), style).size.width
            if (sampleWidth <= 0 || widthPx <= 0f) {
                HarborTextLayout.FALLBACK_COLUMNS
            } else {
                val charWidth = sampleWidth.toFloat() / RULE_SAMPLE.length
                (widthPx / charWidth).toInt().coerceAtLeast(HarborTextLayout.MIN_KEPT_RUN)
            }
        }
        val shown = remember(text, columns) { HarborTextLayout.collapseRuleRuns(text, columns) }
        Text(
            shown,
            fontFamily = FontFamily.Monospace,
            fontSize = fontSize.sp,
            modifier = Modifier.fillMaxWidth().verticalScroll(scroll),
        )
    }
}

private const val RULE_SAMPLE = "──────────"

/**
 * The agent's plan file, which is a different thing from the terminal screen: the screen only
 * holds what has not scrolled away. When Harbor has no plan to give, the reason is shown on
 * its own — substituting screen text here would pass a partial view off as the plan.
 */
@Composable
private fun HarborPlanPane(
    state: HarborUiState,
    fontSize: Int,
    scroll: ScrollState,
    modifier: Modifier = Modifier,
) {
    val plan = state.plan
    Column(modifier) {
        when {
            state.planError != null -> Text(state.planError, color = MaterialTheme.colorScheme.error)
            plan == null -> Text(if (state.planLoading) "プランを取得しています…" else "プラン未取得")
            !plan.available -> Text(harborPlanReasonText(plan))
            else -> {
                Text(
                    listOfNotNull(
                        "${plan.agent ?: "エージェント"}のプランファイル",
                        plan.updatedAt?.let { "更新 ${harborPlanTimestamp(it)}" },
                    ).joinToString(" · "),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                HarborMonospaceText(
                    text = plan.text,
                    fontSize = fontSize,
                    scroll = scroll,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

/** Which view of a workspace the detail screen is showing. */
private enum class HarborPaneView(val label: String) {
    TERMINAL("端末"),
    PLAN("プラン"),
    CHAT("会話"),
}

/**
 * The conversation with the agent, read from its own session log.
 *
 * The terminal keeps about one repaint of an agent's UI, so scrolling the terminal view back
 * to the instruction behind a reply does not work however many rows are fetched. This pane
 * pages backwards through the log instead, oldest at the top.
 */
@Composable
private fun HarborTranscriptPane(
    state: HarborUiState,
    fontSize: Int,
    onLoadOlder: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val messages = state.transcript
    // A conversation opens on its newest message. The page arrives after the pane does, and
    // scrolling before the list has laid anything out does nothing at all — which left the
    // reader at the oldest message of the page, a long way from where the conversation is.
    var anchored by remember(state.selectedWorkspaceId) { mutableStateOf(false) }
    LaunchedEffect(state.selectedWorkspaceId, messages.size) {
        if (!anchored && messages.isNotEmpty()) {
            val count = snapshotFlow { listState.layoutInfo.totalItemsCount }
                .first { it > 0 }
            listState.scrollToItem(count - 1)
            anchored = true
        }
    }
    // Once anchored, follow new messages only from the bottom, on the same terms as the
    // terminal view: decided when a scroll gesture ends, not when the content changes.
    var followBottom by remember(state.selectedWorkspaceId) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) {
                val info = listState.layoutInfo
                followBottom = info.visibleItemsInfo.lastOrNull()?.index?.let {
                    it >= info.totalItemsCount - 1
                } ?: true
            }
        }
    }
    LaunchedEffect(messages.lastOrNull()?.cursor) {
        if (anchored && followBottom && messages.isNotEmpty()) {
            listState.scrollToItem(listState.layoutInfo.totalItemsCount - 1)
        }
    }

    Column(modifier) {
        val unavailable = state.transcriptUnavailable
        when {
            state.transcriptError != null ->
                Text(state.transcriptError, color = MaterialTheme.colorScheme.error)

            unavailable != null && messages.isEmpty() -> Text(harborTranscriptReasonText(unavailable))

            messages.isEmpty() ->
                Text(if (state.transcriptLoading) "会話を取得しています…" else "会話はまだありません")

            else -> LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                item(key = "older") {
                    when {
                        state.transcriptHasMore && state.transcriptCursor != null -> TextButton(
                            onClick = { onLoadOlder(state.transcriptCursor) },
                            enabled = !state.transcriptLoading,
                        ) {
                            Text(if (state.transcriptLoading) "読み込み中…" else "さらに遡る")
                        }

                        else -> Text(
                            "ここが会話の先頭です",
                            fontSize = 11.sp,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                }
                items(messages, key = { it.cursor }) { message ->
                    HarborTranscriptMessageBlock(message, state.transcriptAgent, fontSize)
                }
            }
        }
    }
}

@Composable
private fun HarborTranscriptMessageBlock(
    message: HarborTranscriptMessage,
    agent: String?,
    fontSize: Int,
) {
    val speaker = if (message.isUser) "あなた" else agent ?: "エージェント"
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(
            listOfNotNull(speaker, message.at?.let(::harborPlanTimestamp)).joinToString(" · "),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (message.isUser) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(
            remember(message.text) { HarborTextLayout.collapseRuleRuns(message.text, 40) },
            fontSize = fontSize.sp,
        )
    }
}

/**
 * Wraps the Harbor confirm prompt in a card so it's visually distinct from the surrounding
 * screen (previously plain Text calls that blended into the background).
 */
@Composable
private fun HarborConfirmPrompt(transcription: String, response: String, viewModel: VoiceViewModel) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("音声指示: $transcription", fontWeight = FontWeight.SemiBold)
            Text(response)
            HarborConfirmButtons(response = response, viewModel = viewModel)
        }
    }
}

/**
 * Shown between the finalized voice instruction and the AI's confirmation message, so the
 * screen does not look idle (or still "transcribing") while the AI interprets the instruction.
 */
@Composable
private fun HarborInterpretingCard(
    transcription: String,
    viewModel: VoiceViewModel,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        modifier = modifier,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("AIが指示を確認中…", fontWeight = FontWeight.SemiBold)
            }
            if (transcription.isNotBlank()) Text("音声指示: $transcription")
            OutlinedButton(onClick = viewModel::cancelHarborInterpreting) { Text("取り消す") }
        }
    }
}

/** Android equivalent of the HarnessNode taps while a Harbor confirm prompt is showing. */
@Composable
private fun HarborConfirmButtons(response: String, viewModel: VoiceViewModel) {
    val canConfirm = response.contains("シングルタップで実行")
    val needsClarification = response.contains("ダブルタップで言い直す")
    if (!canConfirm && !needsClarification) return
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (canConfirm) {
            Button(onClick = viewModel::confirmHarborCommand) { Text("実行") }
            OutlinedButton(onClick = viewModel::cancelHarborCommand) { Text("取り消す") }
        } else {
            Button(onClick = viewModel::cancelHarborCommand) { Text("言い直す") }
        }
    }
}
