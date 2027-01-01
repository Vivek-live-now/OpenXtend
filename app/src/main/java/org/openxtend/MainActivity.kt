package org.openxtend

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.openxtend.ble.BulkTransferState
import org.openxtend.data.StoredAlarm
import org.openxtend.data.WatchSettingsRepository
import org.openxtend.model.ConnectionStatus
import org.openxtend.model.NotificationApp
import org.openxtend.model.WatchAudioDebugState
import org.openxtend.model.WatchInfo
import org.openxtend.model.WatchSettings
import org.openxtend.service.NotificationCollectorService
import org.openxtend.service.WatchSyncService
import org.openxtend.weather.WeatherService
import java.util.Calendar
import kotlinx.coroutines.launch
import org.openxtend.ui.screens.ControlsScreen
import org.openxtend.ui.screens.DashboardScreen
import org.openxtend.ui.screens.GeminiScreen
import org.openxtend.ui.screens.NotificationsScreen
import org.openxtend.ui.screens.WatchFaceScreen
import org.openxtend.ui.theme.AppTheme
import org.openxtend.ui.theme.AppThemePreset
import org.openxtend.ui.theme.OpenXtendTheme

enum class MainTab(val title: String, val icon: ImageVector) {
    DASHBOARD("Dashboard", Icons.Default.Watch),
    GEMINI("Gemini AI", Icons.Default.AutoAwesome),
    CONTROLS("Controls", Icons.Default.Tune),
    ALERTS("Alerts", Icons.Default.Notifications),
    FACES("Faces", Icons.Default.Palette)
}

class MainActivity : ComponentActivity() {

    private var syncService: WatchSyncService? = null
    private val isBoundState = mutableStateOf(false)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? WatchSyncService.LocalBinder
            syncService = binder?.getService()
            isBoundState.value = true

            // Set up watch event listeners (e.g. Find My Phone, Camera Shutter & Voice Assistant)
            syncService?.bleManager?.onFindPhoneRequested = {
                syncService?.startFindPhoneAlarm()
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Watch triggered: Find Phone!", Toast.LENGTH_LONG).show()
                }
            }
            syncService?.bleManager?.onFindPhoneStopped = {
                syncService?.stopFindPhoneAlarm(notifyWatch = false)
            }
            syncService?.bleManager?.onFindPhoneToggled = {
                syncService?.toggleFindPhoneFromWatch()
            }
            syncService?.bleManager?.onCameraShutterTriggered = {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Watch Camera Shutter triggered!", Toast.LENGTH_SHORT).show()
                }
            }
            syncService?.bleManager?.onVoiceAssistantTriggered = { key, _ ->
                // Real boAt Xtend mic start is key=0x02 (0x11 0x02 mSBC); 0x01 arrives as status/stop on fw 15.
                if (key == 0x02) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Listening on watch mic — Speak now", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            syncService?.bleManager?.onStatusMessage = { msg ->
                runOnUiThread {
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            syncService = null
            isBoundState.value = false
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (allGranted) {
            Toast.makeText(this, "Permissions granted", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checkAndRequestPermissions()

        val serviceIntent = Intent(this, WatchSyncService::class.java)
        ContextCompat.startForegroundService(this, serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        setContent {
            val settingsRepo = remember { WatchSettingsRepository(applicationContext) }
            var currentThemePreset by remember {
                mutableStateOf(AppThemePreset.fromId(settingsRepo.appThemeId))
            }
            OpenXtendTheme(themePreset = currentThemePreset) {
                MainContent(
                    settingsRepo = settingsRepo,
                    currentThemePreset = currentThemePreset,
                    onSelectTheme = { preset ->
                        currentThemePreset = preset
                        settingsRepo.appThemeId = preset.id
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        syncService?.bleManager?.let { ble ->
            ble.onFindPhoneRequested = { syncService?.startFindPhoneAlarm() }
            ble.onFindPhoneStopped = { syncService?.stopFindPhoneAlarm(notifyWatch = false) }
            ble.onFindPhoneToggled = { syncService?.toggleFindPhoneFromWatch() }
            ble.onCameraShutterTriggered = null
            ble.onVoiceAssistantTriggered = null
            ble.onStatusMessage = null
        }
        if (isBoundState.value) {
            unbindService(serviceConnection)
            isBoundState.value = false
        }
    }

    private fun checkAndRequestPermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val needed = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    @Composable
    private fun MainContent(
        settingsRepo: WatchSettingsRepository,
        currentThemePreset: AppThemePreset,
        onSelectTheme: (AppThemePreset) -> Unit
    ) {
        val colors = AppTheme.colors
        val isBound by isBoundState
        val stateHolder = rememberSaveableStateHolder()
        var currentTab by remember { mutableStateOf(MainTab.DASHBOARD) }
        var settings by remember {
            val saved = settingsRepo.load()
            val mappedApps = saved.enabledNotificationAppNames.mapNotNull { name ->
                NotificationApp.values().firstOrNull { it.name == name }
            }.toSet()
            mutableStateOf(
                WatchSettings(
                    raiseToWake = saved.raiseToWake,
                    musicControl = saved.musicControl,
                    weatherEnabled = saved.weatherEnabled,
                    doNotDisturb = saved.doNotDisturb,
                    dndStartHour = saved.dndStartHour,
                    dndEndHour = saved.dndEndHour,
                    sedentaryEnabled = saved.sedentaryEnabled,
                    sedentaryIntervalMin = saved.sedentaryIntervalMin,
                    drinkWaterEnabled = saved.drinkWaterEnabled,
                    drinkWaterIntervalMin = saved.drinkWaterIntervalMin,
                    continuousHr = saved.continuousHr,
                    continuousSpo2 = saved.continuousSpo2,
                    stressMonitoring = saved.stressMonitoring,
                    stepGoal = saved.stepGoal,
                    brightnessPercent = saved.brightnessPercent,
                    screenTimeoutSec = saved.screenTimeoutSec,
                    is24Hour = saved.is24Hour,
                    isMetric = saved.isMetric,
                    isLeftWrist = saved.isLeftWrist,
                    antiLostEnabled = saved.antiLostEnabled,
                    enabledNotificationApps = mappedApps
                )
            )
        }
        var alarmStates by remember {
            val savedAlarms = settingsRepo.alarms
            val padded = (0 until 3).map { idx ->
                val found = savedAlarms.firstOrNull { it.index == idx }
                if (found != null) Triple(found.enabled, found.hour, found.minute) else Triple(false, 7 + idx, 0)
            }
            mutableStateOf(padded)
        }
        val weatherService = remember { WeatherService(applicationContext) }
        var weatherSummary by remember { mutableStateOf(weatherService.getLastWeatherSummary()) }
        val coroutineScope = rememberCoroutineScope()

        val boundService = if (isBound) syncService else null
        val connectionStatus by (boundService?.bleManager?.connectionStatus?.collectAsState()
            ?: remember { mutableStateOf(ConnectionStatus.DISCONNECTED) })
        val watchInfo by (boundService?.bleManager?.watchInfo?.collectAsState()
            ?: remember { mutableStateOf(WatchInfo()) })
        val discoveredDevices by (boundService?.bleManager?.discoveredDevices?.collectAsState()
            ?: remember { mutableStateOf(emptyList()) })
        val audioDebugState by (boundService?.bleManager?.audioDebugState?.collectAsState()
            ?: remember { mutableStateOf(WatchAudioDebugState()) })
        val gattSummary by (boundService?.bleManager?.gattSummary?.collectAsState()
            ?: remember { mutableStateOf("Not discovered yet") })
        val gattDump by (boundService?.bleManager?.gattDump?.collectAsState()
            ?: remember { mutableStateOf("") })
        val bulkTransferState by (boundService?.bleManager?.bulkTransferState?.collectAsState()
            ?: remember { mutableStateOf(BulkTransferState()) })
        val installedDials by (boundService?.bleManager?.installedDials?.collectAsState()
            ?: remember { mutableStateOf(emptyList()) })
        val dialListMaxSize by (boundService?.bleManager?.dialListMaxSize?.collectAsState()
            ?: remember { mutableStateOf(0L) })
        val screenInfoSummary by (boundService?.bleManager?.screenInfoSummary?.collectAsState()
            ?: remember { mutableStateOf("") })
        val dialListStatus by (boundService?.bleManager?.dialListStatus?.collectAsState()
            ?: remember { mutableStateOf("Connect & tap Fetch Faces first") })
        val isFetchingDials by (boundService?.bleManager?.isFetchingDials?.collectAsState()
            ?: remember { mutableStateOf(false) })
        val hasFetchedDials by (boundService?.bleManager?.hasFetchedDials?.collectAsState()
            ?: remember { mutableStateOf(false) })
        val isFindPhoneRinging by (boundService?.isFindPhoneRinging?.collectAsState()
            ?: remember { mutableStateOf(false) })
        val recentNotifications by NotificationCollectorService.recentNotifications.collectAsState()

        var autoStopMin by remember { mutableIntStateOf(settingsRepo.autoStopOnDisconnectMin) }
        val exitAppAction: () -> Unit = {
            boundService?.exitServiceNow() ?: stopService(Intent(this@MainActivity, WatchSyncService::class.java))
            finishAndRemoveTask()
        }
        var dndNow by remember {
            val cal = Calendar.getInstance()
            mutableStateOf(settingsRepo.isCurrentlyInDnd(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)))
        }
        LaunchedEffect(settings.doNotDisturb, settings.dndStartHour, settings.dndEndHour) {
            while (true) {
                val cal = Calendar.getInstance()
                dndNow = settingsRepo.isCurrentlyInDnd(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
                kotlinx.coroutines.delay(30_000L)
            }
        }

        Scaffold(
            containerColor = colors.background,
            bottomBar = {
                Column(modifier = Modifier.background(colors.surface)) {
                    HorizontalDivider(color = colors.border, thickness = 1.dp)
                    NavigationBar(
                        containerColor = colors.surface,
                        tonalElevation = 0.dp
                    ) {
                        MainTab.values().forEach { tab ->
                            val isSelected = currentTab == tab
                            val iconScale by animateFloatAsState(
                                targetValue = if (isSelected) 1.14f else 1f,
                                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                                label = "navScale_${tab.name}"
                            )
                            NavigationBarItem(
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = tab.title,
                                        modifier = Modifier.scale(iconScale)
                                    )
                                },
                                label = { Text(tab.title, maxLines = 1) },
                                selected = isSelected,
                                onClick = { currentTab = tab },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = colors.primary,
                                    selectedTextColor = colors.primary,
                                    unselectedIconColor = colors.textSecondary,
                                    unselectedTextColor = colors.textSecondary,
                                    indicatorColor = colors.primary.copy(alpha = 0.16f)
                                )
                            )
                        }
                    }
                }
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background)
                    .padding(paddingValues)
            ) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 16 * dir })
                            .togetherWith(
                                fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 16 * dir }
                            )
                    },
                    label = "tabTransition"
                ) { tab ->
                    stateHolder.SaveableStateProvider(tab.name) {
                        when (tab) {
                            MainTab.DASHBOARD -> DashboardScreen(
                                connectionStatus = connectionStatus,
                                watchInfo = watchInfo,
                                discoveredDevices = discoveredDevices,
                                isFindPhoneRinging = isFindPhoneRinging,
                                currentTheme = currentThemePreset,
                                onSelectTheme = onSelectTheme,
                                stepGoal = settings.stepGoal,
                                onStopFindPhone = { boundService?.stopFindPhoneAlarm() },
                        onStartScan = { boundService?.bleManager?.startScan() },
                        onStopScan = { boundService?.bleManager?.stopScan() },
                        onConnectDevice = { device -> boundService?.bleManager?.connect(device) },
                        onDisconnect = { boundService?.bleManager?.disconnect() },
                        onPairWatch = { boundService?.bleManager?.pairWatch() },
                        onSyncNow = {
                            val ble = boundService?.bleManager
                            if (ble != null) {
                                ble.syncWatch(settings.continuousHr, settings.weatherEnabled)
                                ble.setUnits(settings.isMetric, settings.is24Hour)
                                if (settings.weatherEnabled) {
                                    coroutineScope.launch {
                                        weatherService.syncWeatherToWatch(ble)
                                            .onSuccess { msg -> weatherSummary = msg }
                                    }
                                }
                            }
                        },
                        onFindWatch = { boundService?.bleManager?.findWatch() },
                        onStopFindWatch = { boundService?.bleManager?.stopFindWatch() },
                        onExitApp = exitAppAction
                    )
                    MainTab.GEMINI -> GeminiScreen(
                        isConnected = (connectionStatus == ConnectionStatus.CONNECTED),
                        watchInfo = watchInfo,
                        audioDebugState = audioDebugState,
                        gattSummary = gattSummary,
                        gattDump = gattDump,
                        onCopyGattDump = {
                            if (gattDump.isNotBlank()) {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("OpenXtend GATT Dump", gattDump))
                                Toast.makeText(this@MainActivity, "Copied GATT dump!", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onRefreshGatt = {
                            syncService?.bleManager?.refreshGattDump()
                            Toast.makeText(this@MainActivity, "Refreshing GATT & capabilities...", Toast.LENGTH_SHORT).show()
                        },
                        onSendToWatch = { replyText ->
                            syncService?.bleManager?.pushVoiceResponse(replyText, forceNative = true)
                        },
                        onToggleLiveMonitor = { enabled ->
                            settingsRepo.voiceLiveMonitor = enabled
                            boundService?.bleManager?.updateAudioDebugSettings(liveMonitorEnabled = enabled)
                            if (!enabled) boundService?.audioPlayer?.stopLiveStream()
                        },
                        onToggleDebugOnly = { enabled ->
                            settingsRepo.voiceDebugOnly = enabled
                            boundService?.bleManager?.updateAudioDebugSettings(debugOnlyMode = enabled)
                        },
                        onToggleSpeakReply = { enabled ->
                            settingsRepo.speakReplyEnabled = enabled
                            boundService?.bleManager?.updateAudioDebugSettings(speakReplyEnabled = enabled)
                        },
                        onToggleNativeAlexaReply = { enabled ->
                            settingsRepo.nativeAlexaReplyEnabled = enabled
                            boundService?.bleManager?.updateAudioDebugSettings(nativeAlexaReplyEnabled = enabled)
                        },
                        onToggleMirrorReply = { enabled ->
                            settingsRepo.mirrorReplyToWatch = enabled
                            boundService?.bleManager?.updateAudioDebugSettings(mirrorReplyToWatch = enabled)
                        },
                        onClearVoiceHistory = {
                            boundService?.bleManager?.clearVoiceHistory()
                        },
                        onChangeSampleRate = { rate ->
                            syncService?.bleManager?.updateAudioDebugSettings(sampleRate = rate)
                        },
                        onChangeDecodeMode = { mode ->
                            syncService?.bleManager?.updateAudioDebugSettings(decodeMode = mode)
                        },
                        onChangeHeaderSkip = { skip ->
                            syncService?.bleManager?.updateAudioDebugSettings(headerSkipPerPacket = skip)
                        },
                        onPlayCapture = { syncService?.playLastCapture() },
                        onStopPlayback = { syncService?.stopAudioPlayback() },
                        onToggleManualCapture = {
                            val svc = syncService ?: return@GeminiScreen
                            if (audioDebugState.isManualCapture) {
                                svc.audioPlayer.stopLiveStream()
                                svc.bleManager.stopManualAudioCapture()
                            } else {
                                svc.bleManager.startManualAudioCapture()
                            }
                        },
                        onClearCapture = {
                            syncService?.stopAudioPlayback()
                            syncService?.bleManager?.clearAudioCapture()
                        },
                        onSaveWav = {
                            val res = syncService?.saveLastCapture(asWav = true)
                            val msg = res?.fold(
                                onSuccess = { "Saved WAV: $it" },
                                onFailure = { "Save failed: ${it.message}" }
                            ) ?: "Service not ready"
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                        },
                        onSaveRaw = {
                            val res = syncService?.saveLastCapture(asWav = false)
                            val msg = res?.fold(
                                onSuccess = { "Saved RAW: $it" },
                                onFailure = { "Save failed: ${it.message}" }
                            ) ?: "Service not ready"
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                        },
                        onCopyHexDump = {
                            val dump = syncService?.bleManager?.buildAudioHexDump().orEmpty()
                            if (dump.isNotBlank()) {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("OpenXtend Audio Hex Dump", dump))
                                Toast.makeText(this@MainActivity, "Copied packet hex dump!", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onSendCaptureToGemini = {
                            syncService?.sendLastCaptureToGemini()
                        }
                    )
                    MainTab.CONTROLS -> ControlsScreen(
                        isConnected = (connectionStatus == ConnectionStatus.CONNECTED),
                        settings = settings,
                        currentTheme = currentThemePreset,
                        onSelectTheme = onSelectTheme,
                        weatherSummary = if (watchInfo.lastWeatherSummary.isNotBlank()) watchInfo.lastWeatherSummary else weatherSummary,
                        onToggleRaiseToWake = { enabled ->
                            settings = settings.copy(raiseToWake = enabled)
                            settingsRepo.raiseToWake = enabled
                            syncService?.bleManager?.setRaiseToWake(enabled)
                        },
                        onToggleMusicControl = { enabled ->
                            settings = settings.copy(musicControl = enabled)
                            settingsRepo.musicControl = enabled
                            syncService?.bleManager?.setMusicControl(enabled)
                        },
                        onToggleWeather = { enabled ->
                            settings = settings.copy(weatherEnabled = enabled)
                            settingsRepo.weatherEnabled = enabled
                            weatherService.setWeatherEnabled(enabled)
                            syncService?.bleManager?.setWeatherSwitch(enabled)
                        },
                        onPushWeather = {
                            val ble = syncService?.bleManager
                            if (ble != null) {
                                coroutineScope.launch {
                                    val res = weatherService.syncWeatherToWatch(ble)
                                    if (res.isSuccess) {
                                        weatherSummary = res.getOrDefault("")
                                        Toast.makeText(this@MainActivity, "Weather synced: $weatherSummary", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(this@MainActivity, "Failed to sync weather", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        onRebootWatch = {
                            syncService?.bleManager?.rebootWatch()
                        },
                        brightnessPercent = settings.brightnessPercent,
                        onChangeBrightness = { level ->
                            settings = settings.copy(brightnessPercent = level)
                            settingsRepo.brightnessPercent = level
                            syncService?.bleManager?.setDisplayBrightness(level)
                        },
                        screenTimeoutSec = settings.screenTimeoutSec,
                        onChangeScreenTimeout = { sec ->
                            settings = settings.copy(screenTimeoutSec = sec)
                            settingsRepo.screenTimeoutSec = sec
                            syncService?.bleManager?.setScreenTimeout(sec)
                        },
                        is24Hour = settings.is24Hour,
                        onToggle24Hour = { is24 ->
                            settings = settings.copy(is24Hour = is24)
                            settingsRepo.is24Hour = is24
                            syncService?.bleManager?.setUnits(settings.isMetric, is24)
                        },
                        isMetric = settings.isMetric,
                        onToggleMetric = { metric ->
                            settings = settings.copy(isMetric = metric)
                            settingsRepo.isMetric = metric
                            syncService?.bleManager?.setUnits(metric, settings.is24Hour)
                        },
                        isLeftWrist = settings.isLeftWrist,
                        onToggleLeftWrist = { isLeft ->
                            settings = settings.copy(isLeftWrist = isLeft)
                            settingsRepo.isLeftWrist = isLeft
                            syncService?.bleManager?.setWristHand(isLeft)
                        },
                        continuousHr = settings.continuousHr,
                        onToggleContinuousHr = { enabled ->
                            settings = settings.copy(continuousHr = enabled)
                            settingsRepo.continuousHr = enabled
                            syncService?.bleManager?.setContinuousHeartRate(enabled)
                        },
                        continuousSpo2 = settings.continuousSpo2,
                        onToggleContinuousSpo2 = { enabled ->
                            settings = settings.copy(continuousSpo2 = enabled)
                            settingsRepo.continuousSpo2 = enabled
                            syncService?.bleManager?.setContinuousSpo2(enabled)
                        },
                        stressMonitoring = settings.stressMonitoring,
                        onToggleStressMonitoring = { enabled ->
                            settings = settings.copy(stressMonitoring = enabled)
                            settingsRepo.stressMonitoring = enabled
                            syncService?.bleManager?.setStressMonitoring(enabled)
                        },
                        stepGoal = settings.stepGoal,
                        onChangeStepGoal = { goal ->
                            settings = settings.copy(stepGoal = goal)
                            settingsRepo.stepGoal = goal
                            syncService?.bleManager?.setStepGoal(goal)
                        },
                        sedentaryEnabled = settings.sedentaryEnabled,
                        sedentaryIntervalMin = settings.sedentaryIntervalMin,
                        onUpdateSedentary = { enabled, interval ->
                            settings = settings.copy(sedentaryEnabled = enabled, sedentaryIntervalMin = interval)
                            settingsRepo.sedentaryEnabled = enabled
                            settingsRepo.sedentaryIntervalMin = interval
                            syncService?.bleManager?.setSedentaryReminder(enabled, interval)
                        },
                        drinkWaterEnabled = settings.drinkWaterEnabled,
                        drinkWaterIntervalMin = settings.drinkWaterIntervalMin,
                        onUpdateDrinkWater = { enabled, interval ->
                            settings = settings.copy(drinkWaterEnabled = enabled, drinkWaterIntervalMin = interval)
                            settingsRepo.drinkWaterEnabled = enabled
                            settingsRepo.drinkWaterIntervalMin = interval
                            syncService?.bleManager?.setDrinkWaterReminder(enabled, interval)
                        },
                        dndEnabled = settings.doNotDisturb,
                        dndStartHour = settings.dndStartHour,
                        dndEndHour = settings.dndEndHour,
                        onUpdateDnd = { enabled, startH, endH ->
                            settings = settings.copy(doNotDisturb = enabled, dndStartHour = startH, dndEndHour = endH)
                            settingsRepo.doNotDisturb = enabled
                            settingsRepo.dndStartHour = startH
                            settingsRepo.dndEndHour = endH
                            syncService?.bleManager?.setDoNotDisturb(enabled, startH, 0, endH, 0)
                        },
                        antiLostEnabled = settings.antiLostEnabled,
                        onToggleAntiLost = { enabled ->
                            settings = settings.copy(antiLostEnabled = enabled)
                            settingsRepo.antiLostEnabled = enabled
                            syncService?.bleManager?.setAntiLost(enabled)
                        },
                        alarmStates = alarmStates,
                        onUpdateAlarm = { idx, enabled, hour, min ->
                            alarmStates = alarmStates.toMutableList().apply {
                                if (idx in indices) this[idx] = Triple(enabled, hour, min)
                            }
                            settingsRepo.alarms = alarmStates.mapIndexed { i, t ->
                                StoredAlarm(index = i, enabled = t.first, hour = t.second, minute = t.third)
                            }
                            syncService?.bleManager?.setAlarm(idx, enabled, hour, min)
                        },
                        onToggleCameraMode = { enabled ->
                            settings = settings.copy(cameraModeEnabled = enabled)
                            syncService?.bleManager?.setCameraMode(enabled)
                        },
                        onFindWatch = {
                            boundService?.bleManager?.findWatch()
                        },
                        onStopFindWatch = {
                            boundService?.bleManager?.stopFindWatch()
                        },
                        onShutdownWatch = {
                            boundService?.bleManager?.shutdownWatch()
                        },
                        onFactoryResetWatch = {
                            boundService?.bleManager?.factoryResetWatch()
                        },
                        autoStopOnDisconnectMin = autoStopMin,
                        onChangeAutoStopMin = { mins ->
                            autoStopMin = mins
                            settingsRepo.autoStopOnDisconnectMin = mins
                        },
                        onExitApp = exitAppAction
                    )
                    MainTab.ALERTS -> {
                        NotificationsScreen(
                            isConnected = (connectionStatus == ConnectionStatus.CONNECTED),
                            onSendTestNotification = { app ->
                                boundService?.bleManager?.pushNotification(
                                    typeId = app.typeId,
                                    sender = "OpenXtend",
                                    message = "Test ${app.title} alert on boAt Xtend!"
                                )
                            },
                            enabledApps = settings.enabledNotificationApps,
                            onToggleApp = { app, enabled ->
                                val updated = if (enabled) {
                                    settings.enabledNotificationApps + app
                                } else {
                                    settings.enabledNotificationApps - app
                                }
                                settings = settings.copy(enabledNotificationApps = updated)
                                settingsRepo.enabledNotificationAppNames = updated.map { it.name }.toSet()
                            },
                            onTestCallAlert = {
                                boundService?.bleManager?.pushCallAlert("OpenXtend Call")
                            },
                            onDismissCallAlert = {
                                boundService?.bleManager?.dismissCall()
                            },
                            onClearHistory = {
                                NotificationCollectorService.clearRecentNotifications()
                            },
                            recentNotifications = recentNotifications,
                            isDndActive = dndNow
                        )
                    }
                    MainTab.FACES -> WatchFaceScreen(
                        isConnected = (connectionStatus == ConnectionStatus.CONNECTED),
                        watchSteps = watchInfo.liveSteps,
                        watchHeartRate = watchInfo.liveHeartRate,
                        watchBattery = watchInfo.batteryPercent,
                        watchTempC = watchInfo.lastWeatherTempC,
                        watchIs24Hour = settings.is24Hour,
                        onSyncTimeFormat = { is24 ->
                            settings = settings.copy(is24Hour = is24)
                            settingsRepo.is24Hour = is24
                            boundService?.bleManager?.setUnits(settings.isMetric, is24)
                        },
                        onSyncWeatherNow = {
                            coroutineScope.launch {
                                val ble = boundService?.bleManager ?: return@launch
                                weatherService.syncWeatherToWatch(ble)
                            }
                        },
                        transferState = bulkTransferState,
                        installedDials = installedDials,
                        dialListStatus = dialListStatus,
                        dialListMaxSize = dialListMaxSize,
                        screenInfoSummary = screenInfoSummary,
                        isFetchingDials = isFetchingDials,
                        hasFetchedDials = hasFetchedDials,
                        onFetchDials = {
                            boundService?.bleManager?.fetchWatchFaces()
                        },
                        onSwitchDial = { name ->
                            boundService?.bleManager?.switchWatchFace(name)
                        },
                        onDeleteDial = { name ->
                            boundService?.bleManager?.deleteWatchFace(name)
                        },
                        onSetWallpaperStyle = { location, hideType, widgetType, colorRgb ->
                            boundService?.bleManager?.setWallpaperDialStyle(
                                location = location,
                                hideType = hideType,
                                timeColor = colorRgb,
                                widgetType = widgetType,
                                widgetIconColor = colorRgb,
                                widgetNumColor = colorRgb
                            )
                        },
                        onProbeD1 = { fileName, payloadSize, targetSlot, compression, fileType, prepareSlot, onResult ->
                            boundService?.bleManager?.probeD1Announce(
                                payloadSize = payloadSize,
                                fileName = fileName,
                                compression = compression,
                                fileType = fileType,
                                targetSlot = targetSlot,
                                prepareSlotReplace = prepareSlot,
                                onResult = { ok, msg -> runOnUiThread { onResult(ok, msg) } }
                            )
                        },
                        onFlashBytes = { fileName, data, targetSlot, sendSetFileInfo, compression, fileType, prepareSlot, wallpaperLoc, wallpaperColor, wallpaperHideType, wallpaperWidgetType ->
                            boundService?.bleManager?.flashWatchFace(
                                fileName = fileName,
                                data = data,
                                targetSlot = targetSlot,
                                prepareSlotReplace = prepareSlot,
                                sendSetFileInfo = sendSetFileInfo,
                                compression = compression,
                                fileType = fileType,
                                wallpaperLocation = wallpaperLoc,
                                wallpaperTimeColor = wallpaperColor,
                                wallpaperHideType = wallpaperHideType,
                                wallpaperWidgetType = wallpaperWidgetType
                            )
                        },
                        onCancelFlash = {
                            boundService?.bleManager?.cancelWatchFaceTransfer()
                        },
                        onDismissTransfer = {
                            boundService?.bleManager?.bulkTransferManager?.reset()
                        }
                    )
                }
                }
                }
            }
        }
    }
}
