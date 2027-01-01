package org.openxtend.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.openxtend.R
import org.openxtend.ai.GeminiQuotaSaver
import org.openxtend.ai.GeminiTurnResult
import org.openxtend.ai.JarvisDefaults
import org.openxtend.ai.JarvisStore
import org.openxtend.ai.PhoneAppTarget
import org.openxtend.ai.PhoneMediaCommand
import org.openxtend.ai.PhoneRingerMode
import org.openxtend.ai.ReminderKind
import org.openxtend.ai.SystemPanelTarget
import org.openxtend.ai.WatchVoiceAction
import org.openxtend.ai.WatchVoiceActions
import org.openxtend.ai.WatchVoiceContext
import org.openxtend.ai.WatchVoiceSetting
import java.util.concurrent.TimeUnit
import org.openxtend.ble.IdoBleManager
import org.openxtend.data.HealthHistoryRepository
import org.openxtend.data.StoredAlarm
import org.openxtend.data.WatchSettingsRepository
import org.openxtend.model.ConnectionStatus
import org.openxtend.util.AudioUtils
import org.openxtend.util.WatchAudioPlayer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class WatchSyncService : Service() {

    companion object {
        const val CHANNEL_ID = "openxtend_sync_channel"
        const val NOTIFICATION_ID = 101
        const val ACTION_EXIT_APP = "org.openxtend.ACTION_EXIT_APP"

        var instance: WatchSyncService? = null
            private set
    }

    private val binder = LocalBinder()
    lateinit var bleManager: IdoBleManager
        private set
    lateinit var settingsRepository: WatchSettingsRepository
        private set
    val audioPlayer = WatchAudioPlayer()

    private val _isFindPhoneRinging = MutableStateFlow(false)
    val isFindPhoneRinging: StateFlow<Boolean> = _isFindPhoneRinging.asStateFlow()
    private val findPhoneLock = Any()
    private var findPhoneRingtone: Ringtone? = null
    private var findPhoneVibrator: android.os.Vibrator? = null
    private var findPhoneStartedAtMs: Long = 0L
    private var findPhoneAutoStopJob: Job? = null
    private var disconnectAutoStopJob: Job? = null
    private var everConnected = false
    @Volatile
    private var isExiting = false

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var geminiService: org.openxtend.ai.GeminiService
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false

    inner class LocalBinder : Binder() {
        fun getService(): WatchSyncService = this@WatchSyncService
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsRepository = WatchSettingsRepository(applicationContext)
        bleManager = IdoBleManager(applicationContext)
        geminiService = org.openxtend.ai.GeminiService(applicationContext)

        // Restore persisted voice assistant preferences
        bleManager.updateAudioDebugSettings(
            liveMonitorEnabled = settingsRepository.voiceLiveMonitor,
            debugOnlyMode = settingsRepository.voiceDebugOnly,
            speakReplyEnabled = settingsRepository.speakReplyEnabled,
            nativeAlexaReplyEnabled = settingsRepository.nativeAlexaReplyEnabled,
            mirrorReplyToWatch = settingsRepository.mirrorReplyToWatch
        )

        tts = TextToSpeech(applicationContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                tts?.language = Locale.getDefault()
            }
        }

        // Hook NotificationCollectorService filtering to persisted settings & DND window
        NotificationCollectorService.isAppAllowed = { app ->
            app.name in settingsRepository.enabledNotificationAppNames
        }
        NotificationCollectorService.isDndActive = {
            val cal = Calendar.getInstance()
            settingsRepository.isCurrentlyInDnd(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        }

        // Hook Find Phone alarm & vibration (start, explicit stop, and 2-byte toggle)
        bleManager.onFindPhoneRequested = {
            serviceScope.launch { startFindPhoneAlarm() }
        }
        bleManager.onFindPhoneStopped = {
            serviceScope.launch { stopFindPhoneAlarm(notifyWatch = false) }
        }
        bleManager.onFindPhoneToggled = {
            serviceScope.launch { toggleFindPhoneFromWatch() }
        }

        // Hook Watch Music Control events (Play/Pause, Next, Prev, Vol+/Vol-)
        bleManager.onMusicControlEvent = { action ->
            handleWatchMusicControl(action)
        }

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildForegroundNotification("Disconnected"))

        bleManager.onWatchConnected = {
            pushPersistedSettingsToWatch()
        }

        serviceScope.launch {
            bleManager.connectionStatus.collectLatest { status ->
                val statusText = when (status) {
                    ConnectionStatus.CONNECTED -> "Connected"
                    ConnectionStatus.CONNECTING -> "Connecting..."
                    ConnectionStatus.SCANNING -> "Scanning for Xtend..."
                    ConnectionStatus.DISCONNECTED -> "Disconnected"
                }
                val notification = buildForegroundNotification(statusText)
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(NOTIFICATION_ID, notification)

                if (status == ConnectionStatus.CONNECTED) {
                    serviceScope.launch {
                        try {
                            val weatherService = org.openxtend.weather.WeatherService(applicationContext)
                            if (settingsRepository.weatherEnabled) {
                                kotlinx.coroutines.delay(3500)
                                val first = weatherService.syncWeatherToWatch(bleManager)
                                if (first.isFailure) {
                                    android.util.Log.w("WatchSyncService", "Initial weather sync failed (${first.exceptionOrNull()?.message}), retrying once in 6s...")
                                    kotlinx.coroutines.delay(6000)
                                    if (bleManager.connectionStatus.value == ConnectionStatus.CONNECTED) {
                                        weatherService.syncWeatherToWatch(bleManager)
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("WatchSyncService", "Auto weather sync skipped: ${e.message}")
                        }
                    }
                }
            }
        }

        // Live Watch Microphone Monitor -> Speaker Streaming
        bleManager.onWatchAudioStreamStart = {
            audioPlayer.stopPlayback()
            val dbg = bleManager.audioDebugState.value
            if (dbg.liveMonitorEnabled) {
                audioPlayer.startLiveStream(dbg.sampleRate)
            }
        }

        bleManager.onWatchAudioChunkReceived = { chunk, _ ->
            val dbg = bleManager.audioDebugState.value
            if (dbg.liveMonitorEnabled) {
                audioPlayer.writeLiveChunk(
                    rawChunk = chunk,
                    sampleRate = dbg.sampleRate,
                    mode = dbg.decodeMode,
                    headerSkipBytes = dbg.headerSkipPerPacket
                )
            }
        }

        // Automatic Watch Microphone -> Gemini AI Voice Assistant Pipeline
        bleManager.onWatchAudioReceived = { audioBytes ->
            audioPlayer.stopLiveStream()
            val dbg = bleManager.audioDebugState.value
            if (dbg.debugOnlyMode) {
                android.util.Log.i("WatchSyncService", "Debug-only mode ON: captured ${audioBytes.size} B (${dbg.decodeMode.label}), skipping Gemini auto-send.")
            } else {
                val payload = if (dbg.headerSkipPerPacket > 0) {
                    bleManager.getCapturedRawBytes(dbg.headerSkipPerPacket)
                } else {
                    audioBytes
                }
                val rawPcm = AudioUtils.decodeToPcm16Le(payload, dbg.decodeMode)
                sendAudioToGemini(rawPcm, sampleRate = dbg.sampleRate)
            }
        }
    }

    fun playLastCapture() {
        val dbg = bleManager.audioDebugState.value
        val raw = bleManager.getCapturedRawBytes(dbg.headerSkipPerPacket)
        if (raw.isEmpty()) {
            bleManager.setAudioStatusNote("Nothing captured to play yet")
            return
        }
        audioPlayer.stopLiveStream()
        val pcm = AudioUtils.normalizePcm16Le(AudioUtils.decodeToPcm16Le(raw, dbg.decodeMode))
        if (pcm.isEmpty()) {
            bleManager.setAudioStatusNote("Decoded PCM buffer is empty")
            return
        }
        bleManager.setAudioStatusNote("Playing ${pcm.size} B @ ${dbg.sampleRate}Hz (${dbg.decodeMode.label})")
        audioPlayer.playPcm(pcm, dbg.sampleRate) { isPlaying ->
            bleManager.setAudioPlaybackState(isPlaying)
        }
    }

    fun stopAudioPlayback() {
        audioPlayer.stopLiveStream()
        audioPlayer.stopPlayback()
        bleManager.setAudioPlaybackState(false)
    }

    fun sendLastCaptureToGemini() {
        val dbg = bleManager.audioDebugState.value
        val raw = bleManager.getCapturedRawBytes(dbg.headerSkipPerPacket)
        val rawPcm = AudioUtils.decodeToPcm16Le(raw, dbg.decodeMode)
        bleManager.setAudioStatusNote("Preparing ${rawPcm.size} B PCM for Gemini...")
        sendAudioToGemini(rawPcm, sampleRate = dbg.sampleRate)
    }

    private fun sendAudioToGemini(rawPcmBytes: ByteArray, sampleRate: Int = bleManager.audioDebugState.value.sampleRate) {
        serviceScope.launch {
            try {
                if (rawPcmBytes.isNotEmpty()) {
                    val skipReason = GeminiQuotaSaver.shouldSkipAudio(rawPcmBytes, sampleRate)
                    if (skipReason != null) {
                        val durMs = (rawPcmBytes.size / 2L) * 1000L / sampleRate.coerceAtLeast(1)
                        val note = "Skipped Gemini (${skipReason.label}: ${"%.1f".format(durMs / 1000f)}s) — saved 1 API call"
                        android.util.Log.i("WatchSyncService", note)
                        geminiService.recordSavedCall(note)
                        bleManager.setAudioStatusNote(note)
                        return@launch
                    }
                }

                android.util.Log.i("WatchSyncService", "Watch mic audio received (${rawPcmBytes.size} B). Processing with Gemini...")
                val watchCtx = buildVoiceContext()
                val replyResult = if (rawPcmBytes.isNotEmpty()) {
                    val trimmedRaw = AudioUtils.trimSilencePcm16Le(rawPcmBytes, sampleRate)
                    val trimmed = if (trimmedRaw.isNotEmpty()) trimmedRaw else rawPcmBytes
                    val normalized = AudioUtils.normalizePcm16Le(trimmed)
                    val savedMs = ((rawPcmBytes.size - trimmed.size) / 2L) * 1000L / sampleRate.coerceAtLeast(1)
                    if (savedMs > 200L) {
                        bleManager.setAudioStatusNote("Trimmed ${"%.1f".format(savedMs / 1000f)}s silence — asking Gemini...")
                    } else {
                        bleManager.setAudioStatusNote("Asking Gemini...")
                    }
                    val wav = AudioUtils.wrapPcmToWav(normalized, sampleRate = sampleRate)
                    geminiService.askGeminiAudioWithTools(wav, "audio/wav", watchCtx)
                } else {
                    geminiService.askGeminiWithTools(
                        "The user pressed the voice assistant button on their boAt Xtend watch. Give a friendly 10-word tactical prompt.",
                        watchCtx
                    )
                }

                replyResult.onSuccess { turn ->
                    val answer = when (turn) {
                        is GeminiTurnResult.TextReply -> turn.text
                        is GeminiTurnResult.ActionCall -> {
                            val confirm = executeWatchVoiceActions(turn.actions)
                            if (turn.spokenTranscript.isNotBlank()) "${turn.spokenTranscript}\n$confirm" else confirm
                        }
                    }
                    val src = geminiService.lastCallSourceNote
                    val kindTag = if (turn is GeminiTurnResult.ActionCall) " • ACTION" else ""
                    val statusSuffix = if (src.isNotBlank()) " • $src$kindTag" else kindTag
                    android.util.Log.i("WatchSyncService", "Gemini answered for watch ($src$kindTag): $answer")
                    bleManager.setLastGeminiReply(answer, src + kindTag)
                    val dbg = bleManager.audioDebugState.value
                    val extra = buildList {
                        if (dbg.nativeAlexaReplyEnabled) add("sending V3 0x0016")
                        if (dbg.mirrorReplyToWatch) add("sent banner")
                        if (dbg.speakReplyEnabled) add("speaking")
                    }.joinToString(", ")
                    val extraNote = if (extra.isNotEmpty()) " • $extra" else ""
                    bleManager.setAudioStatusNote("Gemini replied (${answer.length} chars)$statusSuffix$extraNote")
                    if (dbg.nativeAlexaReplyEnabled || dbg.mirrorReplyToWatch) {
                        bleManager.pushVoiceResponse(
                            replyText = answer,
                            useNativeV3 = dbg.nativeAlexaReplyEnabled,
                            useBannerFallback = dbg.mirrorReplyToWatch
                        )
                    }
                    if (dbg.speakReplyEnabled) {
                        speakReplyAloud(answer)
                    }
                }.onFailure { err ->
                    val errMsg = err.message ?: "Unknown error"
                    android.util.Log.e("WatchSyncService", "Gemini error: $errMsg")
                    bleManager.setAudioStatusNote("Gemini error: $errMsg")
                }
            } catch (e: Exception) {
                android.util.Log.e("WatchSyncService", "Exception in watch voice processing", e)
                bleManager.setAudioStatusNote("Voice exception: ${e.message}")
            }
        }
    }

    private fun buildVoiceContext(): WatchVoiceContext {
        val jarvisStore = JarvisStore(applicationContext)
        val cfg = jarvisStore.loadConfig()
        val healthRepo = runCatching { HealthHistoryRepository(applicationContext) }.getOrNull()
        val weightKg = runCatching { healthRepo?.loadProfile()?.weightKg }.getOrNull() ?: 68
        val liveAlarms = bleManager.watchAlarms.value.filter { it.active && it.enabled }
        val summaries = if (liveAlarms.isNotEmpty()) {
            liveAlarms.map { a ->
                val t = WatchVoiceActions.formatAlarmTime(a.hour, a.minute)
                val rep = if ((a.repeatDaysMask and 0x7F) == 0x7F) " daily" else ""
                val lbl = if (a.name.isNotBlank()) " (${a.name})" else ""
                "Slot ${a.id}: $t$rep$lbl"
            }
        } else {
            settingsRepository.alarms.filter { it.enabled }.map { a ->
                val t = WatchVoiceActions.formatAlarmTime(a.hour, a.minute)
                val rep = if ((a.repeatMask and 0x7F) == 0x7F) " daily" else ""
                "Slot ${a.index + 1}: $t$rep"
            }
        }
        val healthTrend = if (cfg.includeHealthTrend && healthRepo != null) {
            runCatching {
                val days = healthRepo.getRecentDays(7)
                val activeDays = days.filter { it.steps > 0 }
                val avgSteps = if (activeDays.isNotEmpty()) activeDays.map { it.steps }.average().toInt() else 0
                val sleepDays = days.filter { it.sleepMinutes > 0 }
                val avgSleepMin = if (sleepDays.isNotEmpty()) sleepDays.map { it.sleepMinutes }.average().toInt() else 0
                val hrDays = days.filter { it.lastHr > 0 }
                val avgHr = if (hrDays.isNotEmpty()) hrDays.map { it.lastHr }.average().toInt() else 0
                val workouts = healthRepo.loadWorkouts().size
                buildList {
                    if (avgSteps > 0) add("avgSteps=$avgSteps")
                    if (avgSleepMin > 0) add("avgSleep=${avgSleepMin / 60}h${avgSleepMin % 60}m")
                    if (avgHr > 0) add("avgHR=$avgHr")
                    if (workouts > 0) add("workouts=$workouts")
                }.joinToString(", ")
            }.getOrDefault("")
        } else ""

        val notifSummary = if (cfg.includeNotifications) {
            val list = NotificationCollectorService.recentNotifications.value.take(5)
            list.joinToString(" | ") { "${it.appName} ${it.title}: ${it.text.take(45)}" }
        } else ""

        return WatchVoiceContext(
            watchInfo = bleManager.watchInfo.value,
            installedDialNames = bleManager.installedDials.value.map { it.name },
            alarmSummaries = summaries,
            healthTrendSummary = healthTrend,
            recentNotificationsSummary = notifSummary,
            memoryNotes = jarvisStore.loadNotes().take(8).mapIndexed { i, n -> "${i + 1}) ${n.text}" },
            availableModes = jarvisStore.loadModes().map { it.name },
            availableWebhooks = jarvisStore.loadWebhooks().map { it.name },
            userName = cfg.userName,
            persona = cfg.persona,
            customPersonaPrompt = cfg.customPersonaPrompt,
            language = cfg.language,
            maxWords = cfg.maxWords,
            weightKg = weightKg,
            enableWatchTools = true
        )
    }

    suspend fun askTextPromptWithTools(prompt: String): Result<String> {
        val res = geminiService.askGeminiWithTools(prompt, buildVoiceContext())
        return res.map { turn ->
            val reply = when (turn) {
                is GeminiTurnResult.TextReply -> turn.text
                is GeminiTurnResult.ActionCall -> executeWatchVoiceActions(turn.actions)
            }
            val src = geminiService.lastCallSourceNote +
                when (turn) {
                    is GeminiTurnResult.ActionCall -> if (turn.actions.size > 1) " • ${turn.actions.size} ACTIONS" else " • ACTION"
                    is GeminiTurnResult.TextReply -> if (turn.grounded) " • SEARCH" else ""
                }
            bleManager.setLastGeminiReply(reply, src)
            reply
        }
    }

    suspend fun executeModeByName(name: String): String {
        return executeWatchVoiceAction(WatchVoiceAction.ActivateMode(name))
    }

    suspend fun triggerWebhookByName(name: String): String {
        return executeWatchVoiceAction(WatchVoiceAction.TriggerWebhook(name))
    }

    suspend fun executeWatchVoiceActions(actions: List<WatchVoiceAction>): String {
        if (actions.isEmpty()) return "No actions to run."
        val replies = mutableListOf<String>()
        for (a in actions.take(6)) {
            replies.add(executeWatchVoiceAction(a))
        }
        return replies.joinToString(" ")
    }

    /**
     * Executes a validated [WatchVoiceAction] on the connected watch/phone and returns
     * a crisp local confirmation string (zero second Gemini API call!).
     */
    suspend fun executeWatchVoiceAction(action: WatchVoiceAction): String {
        val jarvisStore = JarvisStore(applicationContext)
        val weightKg = runCatching { HealthHistoryRepository(applicationContext).loadProfile().weightKg }.getOrDefault(68)
        return when (action) {
            is WatchVoiceAction.ToggleSetting -> {
                val on = action.enabled
                val stateLabel = if (on) "enabled" else "disabled"
                when (action.setting) {
                    WatchVoiceSetting.DND -> {
                        settingsRepository.doNotDisturb = on
                        bleManager.setDoNotDisturb(
                            on,
                            settingsRepository.dndStartHour,
                            settingsRepository.dndStartMin,
                            settingsRepository.dndEndHour,
                            settingsRepository.dndEndMin
                        )
                    }
                    WatchVoiceSetting.RAISE_TO_WAKE -> {
                        settingsRepository.raiseToWake = on
                        bleManager.setRaiseToWake(on)
                    }
                    WatchVoiceSetting.MUSIC_CONTROL -> {
                        settingsRepository.musicControl = on
                        bleManager.setMusicControl(on)
                    }
                    WatchVoiceSetting.CONTINUOUS_HR -> {
                        settingsRepository.continuousHr = on
                        bleManager.setContinuousHeartRate(on)
                    }
                    WatchVoiceSetting.CONTINUOUS_SPO2 -> {
                        settingsRepository.continuousSpo2 = on
                        bleManager.setContinuousSpo2(on)
                    }
                    WatchVoiceSetting.STRESS_MONITORING -> {
                        settingsRepository.stressMonitoring = on
                        bleManager.setStressMonitoring(on)
                    }
                    WatchVoiceSetting.METRIC_UNITS -> {
                        settingsRepository.isMetric = on
                        bleManager.setUnits(on, settingsRepository.is24Hour)
                    }
                    WatchVoiceSetting.CLOCK_24H -> {
                        settingsRepository.is24Hour = on
                        bleManager.setUnits(settingsRepository.isMetric, on)
                    }
                }
                "${action.setting.label} $stateLabel."
            }
            is WatchVoiceAction.SetBrightness -> {
                val pct = action.levelPercent.coerceIn(10, 100)
                settingsRepository.brightnessPercent = pct
                bleManager.setDisplayBrightness(pct)
                "Brightness set to $pct%."
            }
            is WatchVoiceAction.SwitchWatchFace -> {
                val installed = bleManager.installedDials.value.map { it.name }
                if (installed.isEmpty()) {
                    bleManager.fetchWatchFaces()
                    "Fetching installed faces. Try again in a moment."
                } else {
                    val matched = WatchVoiceActions.matchWatchFaceName(action.faceName, installed)
                    if (matched != null) {
                        bleManager.switchWatchFace(matched)
                        "Switching watch face to $matched."
                    } else {
                        "No watch face matched '${action.faceName}'."
                    }
                }
            }
            is WatchVoiceAction.GetTelemetry -> {
                WatchVoiceActions.formatTelemetryReply(action.metric, bleManager.watchInfo.value, weightKg)
            }
            is WatchVoiceAction.SetReminderSchedule -> {
                when (action.kind) {
                    ReminderKind.SEDENTARY -> {
                        settingsRepository.sedentaryEnabled = action.enabled
                        settingsRepository.sedentaryIntervalMin = action.intervalMinutes
                        bleManager.setSedentaryReminder(action.enabled, action.intervalMinutes)
                    }
                    ReminderKind.DRINK_WATER -> {
                        settingsRepository.drinkWaterEnabled = action.enabled
                        settingsRepository.drinkWaterIntervalMin = action.intervalMinutes
                        bleManager.setDrinkWaterReminder(action.enabled, action.intervalMinutes)
                    }
                }
                if (action.enabled) {
                    "${action.kind.label} on (every ${action.intervalMinutes} min)."
                } else {
                    "${action.kind.label} turned off."
                }
            }
            is WatchVoiceAction.SetWatchAlarm -> {
                val repeatMask = if (action.repeatDaily) 0x7F else 0x00
                val ack = bleManager.updateAlarmSlotV3(
                    index = action.slot,
                    enabled = action.enabled,
                    hour = action.hour,
                    minute = action.minute,
                    repeatMask = repeatMask,
                    name = action.name
                )
                val timeStr = WatchVoiceActions.formatAlarmTime(action.hour, action.minute)
                if (ack?.isSuccess == true) {
                    val existing = settingsRepository.alarms.toMutableList()
                    existing.removeAll { it.index == action.slot }
                    existing.add(StoredAlarm(action.slot, action.enabled, action.hour, action.minute, repeatMask))
                    settingsRepository.alarms = existing.sortedBy { it.index }
                    if (action.enabled) {
                        "Watch alarm set for $timeStr${if (action.repeatDaily) " daily" else ""}."
                    } else {
                        "Watch alarm ${action.slot + 1} turned off."
                    }
                } else {
                    "Couldn't set alarm on watch (${if (ack == null) "no V3 0x000E ACK" else "err=${ack.statusCode}"})."
                }
            }
            is WatchVoiceAction.FindPhone -> {
                startFindPhoneAlarm()
                "Ringing your phone."
            }
            is WatchVoiceAction.FindWatch -> {
                bleManager.findWatch()
                "Buzzing your watch."
            }
            is WatchVoiceAction.SyncWatch -> {
                bleManager.syncWatch(settingsRepository.continuousHr, settingsRepository.weatherEnabled)
                "Syncing watch now."
            }

            // Phone Control Tools
            is WatchVoiceAction.ControlPhoneMedia -> executePhoneMedia(action.command)
            is WatchVoiceAction.SetFlashlight -> setTorchEnabled(action.enabled)
            is WatchVoiceAction.GetPhoneBattery -> readPhoneBatterySummary()
            is WatchVoiceAction.SetPhoneTimer -> launchPhoneTimer(action.seconds, action.label)
            is WatchVoiceAction.SetPhoneAlarm -> launchPhoneAlarm(action.hour, action.minute, action.label)
            is WatchVoiceAction.GetNotifications -> formatRecentNotifications(action.count)
            is WatchVoiceAction.ReplyLastNotification -> NotificationCollectorService.sendQuickReply(applicationContext, action.message, action.sender)
            is WatchVoiceAction.SetRingerMode -> executeSetRingerMode(action.mode)
            is WatchVoiceAction.OpenSystemPanel -> launchSystemPanel(action.panel)
            is WatchVoiceAction.GetCalendarEvents -> readUpcomingCalendarEvents(action.daysAhead)
            is WatchVoiceAction.OpenPhoneApp -> launchPhoneApp(action.app)
            is WatchVoiceAction.WebSearch -> {
                val res = geminiService.askWebSearch(action.query, buildVoiceContext())
                res.fold(
                    onSuccess = { it },
                    onFailure = { "Search failed: ${it.message?.take(120) ?: "unavailable"}" }
                )
            }

            // Memory, Modes & Smart Home Tools
            is WatchVoiceAction.SaveNote -> {
                val note = jarvisStore.addNote(action.text)
                if (note != null) "Saved note: ${note.text}." else "Note was empty."
            }
            is WatchVoiceAction.ListNotes -> {
                val all = jarvisStore.loadNotes()
                val filtered = if (action.query.isBlank()) all else all.filter { it.text.contains(action.query, true) }
                if (filtered.isEmpty()) {
                    "No saved notes${if (action.query.isNotBlank()) " matching '${action.query}'" else ""}."
                } else {
                    filtered.take(4).mapIndexed { i, n -> "${i + 1}. ${n.text}" }.joinToString(" | ")
                }
            }
            is WatchVoiceAction.DeleteNote -> {
                val removed = jarvisStore.deleteNoteByQueryOrIndex(action.queryOrIndex)
                if (removed != null) "Deleted note: ${removed.text}." else "No matching note found."
            }
            is WatchVoiceAction.ActivateMode -> {
                val mode = JarvisDefaults.matchMode(action.name, jarvisStore.loadModes())
                    ?: return "No mode named '${action.name}'."
                val done = mutableListOf<String>()
                mode.dnd?.let {
                    settingsRepository.doNotDisturb = it
                    bleManager.setDoNotDisturb(
                        it, settingsRepository.dndStartHour, settingsRepository.dndStartMin,
                        settingsRepository.dndEndHour, settingsRepository.dndEndMin
                    )
                    done.add("DND ${if (it) "on" else "off"}")
                }
                mode.raiseToWake?.let {
                    settingsRepository.raiseToWake = it
                    bleManager.setRaiseToWake(it)
                    done.add("Raise ${if (it) "on" else "off"}")
                }
                mode.musicControl?.let {
                    settingsRepository.musicControl = it
                    bleManager.setMusicControl(it)
                    done.add("Music ${if (it) "on" else "off"}")
                }
                mode.continuousHr?.let {
                    settingsRepository.continuousHr = it
                    bleManager.setContinuousHeartRate(it)
                }
                mode.brightnessPercent?.let {
                    val pct = it.coerceIn(10, 100)
                    settingsRepository.brightnessPercent = pct
                    bleManager.setDisplayBrightness(pct)
                    done.add("Bri $pct%")
                }
                if (mode.alarmHour != null && mode.alarmMinute != null) {
                    val ack = bleManager.updateAlarmSlotV3(0, true, mode.alarmHour, mode.alarmMinute, 0x00, mode.name)
                    if (ack?.isSuccess == true) {
                        done.add("Alarm ${WatchVoiceActions.formatAlarmTime(mode.alarmHour, mode.alarmMinute)}")
                    }
                }
                if (mode.webhookName.isNotBlank()) {
                    done.add(executeWebhook(jarvisStore, mode.webhookName))
                }
                "${mode.name} mode active: ${done.joinToString(", ").ifEmpty { "applied" }}."
            }
            is WatchVoiceAction.TriggerWebhook -> executeWebhook(jarvisStore, action.name)
        }
    }

    private fun executePhoneMedia(command: PhoneMediaCommand): String {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun sendKey(keyCode: Int) {
            val now = SystemClock.uptimeMillis()
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
        return when (command) {
            PhoneMediaCommand.PLAY -> { sendKey(KeyEvent.KEYCODE_MEDIA_PLAY); "Playing music." }
            PhoneMediaCommand.PAUSE -> { sendKey(KeyEvent.KEYCODE_MEDIA_PAUSE); "Music paused." }
            PhoneMediaCommand.PLAY_PAUSE -> { sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); "Toggled playback." }
            PhoneMediaCommand.NEXT -> { sendKey(KeyEvent.KEYCODE_MEDIA_NEXT); "Skipped to next track." }
            PhoneMediaCommand.PREVIOUS -> { sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); "Previous track." }
            PhoneMediaCommand.VOLUME_UP -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Volume up."
            }
            PhoneMediaCommand.VOLUME_DOWN -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Volume down."
            }
            PhoneMediaCommand.MUTE -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                "Toggled mute."
            }
        }
    }

    private fun setTorchEnabled(enabled: Boolean): String {
        return try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull()
            if (cameraId == null) return "No flashlight found on phone."
            cm.setTorchMode(cameraId, enabled)
            if (enabled) "Flashlight turned on." else "Flashlight turned off."
        } catch (e: Exception) {
            "Flashlight unavailable: ${e.message}"
        }
    }

    private fun readPhoneBatterySummary(): String {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return "Phone battery unavailable."
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0) (level * 100) / scale else -1
        return if (pct >= 0) "Phone battery: $pct%${if (charging) " (charging)" else ""}." else "Phone battery unavailable."
    }

    private fun launchIntentSafely(intent: Intent, label: String, verbPrefix: String = "Opening"): String {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val canLaunchFromBg = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(this)
        return try {
            if (canLaunchFromBg) {
                startActivity(intent)
                "$verbPrefix $label."
            } else {
                // Android 10+ / Realme UI blocks background Service startActivity without Overlay permission.
                // Post an instant clickable notification fallback AND still try startActivity in case foreground.
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                } else PendingIntent.FLAG_UPDATE_CURRENT
                val pi = PendingIntent.getActivity(this, label.hashCode(), intent, flags)
                val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle("Open $label")
                    .setContentText("Tap to open $label (grant App Launch in JARVIS for instant launch).")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build()
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .notify(9000 + (label.hashCode() and 0xFF), notif)
                runCatching { startActivity(intent) }
                "Sent $label launch alert (allow 'App Launch' overlay in JARVIS for auto-open)."
            }
        } catch (e: Exception) {
            "Couldn't open $label."
        }
    }

    private fun launchPhoneTimer(seconds: Int, label: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceIn(5, 86_400))
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        }
        val mins = seconds / 60
        val rem = seconds % 60
        val dur = if (mins > 0 && rem > 0) "${mins}m ${rem}s" else if (mins > 0) "${mins}m" else "${rem}s"
        return launchIntentSafely(intent, "$dur timer", verbPrefix = "Phone timer set:")
    }

    private fun launchPhoneAlarm(hour: Int, minute: Int, label: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        }
        return launchIntentSafely(intent, "${WatchVoiceActions.formatAlarmTime(hour, minute)} alarm", verbPrefix = "Phone alarm set:")
    }

    private fun formatRecentNotifications(count: Int): String {
        val items = NotificationCollectorService.recentNotifications.value.take(count.coerceIn(1, 10))
        if (items.isEmpty()) return "No recent notifications."
        return items.joinToString(" | ") { "${it.appName} ${it.title}: ${it.text.take(40)}" }.take(215)
    }

    private fun executeSetRingerMode(mode: PhoneRingerMode): String {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return try {
            when (mode) {
                PhoneRingerMode.NORMAL -> {
                    audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    "Phone ringer set to Normal."
                }
                PhoneRingerMode.VIBRATE -> {
                    audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    "Phone set to Vibrate."
                }
                PhoneRingerMode.SILENT -> {
                    if (!nm.isNotificationPolicyAccessGranted) {
                        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { startActivity(intent) }
                        "Grant Do Not Disturb access on phone for Silent mode."
                    } else {
                        audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                        "Phone set to Silent."
                    }
                }
            }
        } catch (e: Exception) {
            "Couldn't change ringer mode: ${e.message?.take(40)}"
        }
    }

    private fun launchSystemPanel(panel: SystemPanelTarget): String {
        val intent = when (panel) {
            SystemPanelTarget.WIFI -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else Intent(Settings.ACTION_WIFI_SETTINGS)
            SystemPanelTarget.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            SystemPanelTarget.HOTSPOT -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            SystemPanelTarget.AIRPLANE -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            SystemPanelTarget.DISPLAY -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            SystemPanelTarget.SOUND -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_VOLUME)
            } else Intent(Settings.ACTION_SOUND_SETTINGS)
            SystemPanelTarget.BATTERY -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            SystemPanelTarget.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
        }
        return launchIntentSafely(intent, "${panel.label} settings", verbPrefix = "Opened")
    }

    private fun readUpcomingCalendarEvents(daysAhead: Int): String {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Grant Calendar permission in JARVIS settings to read events."
        }
        return try {
            val startMs = System.currentTimeMillis()
            val endMs = startMs + daysAhead.coerceIn(1, 14) * 24L * 60L * 60L * 1000L
            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            android.content.ContentUris.appendId(builder, startMs)
            android.content.ContentUris.appendId(builder, endMs)
            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN
            )
            val timeFmt = java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault())
            val lines = mutableListOf<String>()
            contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && lines.size < 4) {
                    val title = cursor.getString(0)?.trim().orEmpty().ifEmpty { "Event" }
                    val begin = cursor.getLong(1)
                    lines.add("${timeFmt.format(java.util.Date(begin))}: ${title.take(30)}")
                }
            }
            if (lines.isEmpty()) "No calendar events in the next $daysAhead day(s)." else lines.joinToString(" | ")
        } catch (e: Exception) {
            "Couldn't read calendar: ${e.message?.take(40)}"
        }
    }

    private fun launchPhoneApp(app: PhoneAppTarget): String {
        return try {
            val intent = when (app) {
                PhoneAppTarget.CAMERA -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                PhoneAppTarget.MAPS -> packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                PhoneAppTarget.SPOTIFY -> packageManager.getLaunchIntentForPackage("com.spotify.music")
                PhoneAppTarget.YOUTUBE -> packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                PhoneAppTarget.YT_MUSIC -> packageManager.getLaunchIntentForPackage("com.google.android.apps.youtube.music")
                PhoneAppTarget.WHATSAPP -> packageManager.getLaunchIntentForPackage("com.whatsapp")
                PhoneAppTarget.TELEGRAM -> packageManager.getLaunchIntentForPackage("org.telegram.messenger")
                PhoneAppTarget.INSTAGRAM -> packageManager.getLaunchIntentForPackage("com.instagram.android")
                PhoneAppTarget.CHROME -> packageManager.getLaunchIntentForPackage("com.android.chrome")
                PhoneAppTarget.GMAIL -> packageManager.getLaunchIntentForPackage("com.google.android.gm")
                PhoneAppTarget.MESSAGES -> packageManager.getLaunchIntentForPackage("com.google.android.apps.messaging")
                    ?: Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_MESSAGING) }
                PhoneAppTarget.PHONE -> Intent(Intent.ACTION_DIAL)
                PhoneAppTarget.CLOCK -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
                PhoneAppTarget.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
                PhoneAppTarget.CALCULATOR -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
                PhoneAppTarget.CALENDAR -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            } ?: return "${app.label} app is not installed."
            launchIntentSafely(intent, app.label, verbPrefix = "Opening")
        } catch (e: Exception) {
            "Couldn't open ${app.label}."
        }
    }

    private suspend fun executeWebhook(store: JarvisStore, query: String): String = withContext(Dispatchers.IO) {
        val hook = JarvisDefaults.matchWebhook(query, store.loadWebhooks())
            ?: return@withContext "No webhook matched '$query'."
        if (!JarvisDefaults.isValidWebhookUrl(hook.url)) {
            return@withContext "Webhook '${hook.name}' has invalid URL."
        }
        try {
            val httpClient = OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
            val reqBuilder = Request.Builder().url(hook.url)
            if (hook.bearerToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${hook.bearerToken.trim()}")
            }
            if (hook.method.equals("GET", true)) {
                reqBuilder.get()
            } else {
                val payload = hook.bodyJson.ifBlank { "{}" }
                reqBuilder.post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    "Triggered ${hook.name} (OK)."
                } else {
                    "Webhook ${hook.name} failed (HTTP ${resp.code})."
                }
            }
        } catch (e: Exception) {
            "Webhook ${hook.name} error: ${e.message?.take(40) ?: "network"}"
        }
    }

    fun saveLastCapture(asWav: Boolean): Result<String> {
        return try {
            val dbg = bleManager.audioDebugState.value
            val raw = bleManager.getCapturedRawBytes(dbg.headerSkipPerPacket)
            if (raw.isEmpty()) {
                return Result.failure(IllegalStateException("No captured audio bytes to save."))
            }
            val payload = if (asWav) {
                val pcm = AudioUtils.normalizePcm16Le(AudioUtils.decodeToPcm16Le(raw, dbg.decodeMode))
                AudioUtils.wrapPcmToWav(pcm, sampleRate = dbg.sampleRate)
            } else {
                // Save exact unmodified bytes when exporting RAW for reverse engineering
                bleManager.getCapturedRawBytes(0)
            }
            val ext = if (asWav) "wav" else "raw"
            val mime = if (asWav) "audio/wav" else "application/octet-stream"
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "openxtend_watch_${stamp}.${ext}"

            val location = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/OpenXtend")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return Result.failure(IllegalStateException("Could not create MediaStore entry."))
                contentResolver.openOutputStream(uri)?.use { it.write(payload) }
                    ?: return Result.failure(IllegalStateException("Could not open output stream."))
                "Downloads/OpenXtend/$fileName"
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "OpenXtend")
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                outFile.writeBytes(payload)
                outFile.absolutePath
            }

            bleManager.setAudioStatusNote("Saved ${payload.size} B -> $location")
            Result.success(location)
        } catch (e: Exception) {
            bleManager.setAudioStatusNote("Save failed: ${e.message}")
            Result.failure(e)
        }
    }

    fun toggleFindPhoneFromWatch() {
        val shouldStop = synchronized(findPhoneLock) {
            _isFindPhoneRinging.value && (System.currentTimeMillis() - findPhoneStartedAtMs) > 1500L
        }
        if (shouldStop) {
            stopFindPhoneAlarm(notifyWatch = false)
        } else {
            startFindPhoneAlarm()
        }
    }

    fun startFindPhoneAlarm() {
        synchronized(findPhoneLock) {
            stopFindPhoneLocked()
            _isFindPhoneRinging.value = true
            findPhoneStartedAtMs = System.currentTimeMillis()
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                val ring = RingtoneManager.getRingtone(applicationContext, uri)
                if (ring != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        ring.isLooping = true
                    }
                    findPhoneRingtone = ring
                    ring.play()
                }
            } catch (_: Exception) {
            }
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                }
                findPhoneVibrator = vibrator
                val pattern = longArrayOf(0, 500, 300, 500, 300, 500)
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } catch (_: Exception) {
            }
            findPhoneAutoStopJob = serviceScope.launch {
                kotlinx.coroutines.delay(30_000L)
                stopFindPhoneAlarm(notifyWatch = true)
            }
        }
    }

    fun stopFindPhoneAlarm(notifyWatch: Boolean = true) {
        synchronized(findPhoneLock) {
            stopFindPhoneLocked()
        }
        if (notifyWatch) {
            bleManager.stopFindPhone()
        }
    }

    private fun stopFindPhoneLocked() {
        findPhoneAutoStopJob?.cancel()
        findPhoneAutoStopJob = null
        _isFindPhoneRinging.value = false
        try {
            findPhoneRingtone?.stop()
        } catch (_: Exception) {
        }
        findPhoneRingtone = null
        try {
            findPhoneVibrator?.cancel()
        } catch (_: Exception) {
        }
        findPhoneVibrator = null
    }

    private fun pushPersistedSettingsToWatch() {
        val saved = settingsRepository.load()
        bleManager.setRaiseToWake(saved.raiseToWake)
        bleManager.setMusicControl(saved.musicControl)
        bleManager.setDisplayBrightness(saved.brightnessPercent)
        bleManager.setUnits(saved.isMetric, saved.is24Hour)
        bleManager.setWristHand(saved.isLeftWrist)
        bleManager.setStepGoal(saved.stepGoal)
        bleManager.setContinuousHeartRate(saved.continuousHr)
        bleManager.setContinuousSpo2(saved.continuousSpo2)
        bleManager.setStressMonitoring(saved.stressMonitoring)
        bleManager.setSedentaryReminder(saved.sedentaryEnabled, saved.sedentaryIntervalMin)
        bleManager.setDrinkWaterReminder(saved.drinkWaterEnabled, saved.drinkWaterIntervalMin)
        bleManager.setDoNotDisturb(saved.doNotDisturb, saved.dndStartHour, saved.dndStartMin, saved.dndEndHour, saved.dndEndMin)
        serviceScope.launch { bleManager.fetchWatchAlarms() }
    }

    private fun speakReplyAloud(answer: String) {
        if (!ttsReady) return
        val spoken = answer
            .lineSequence()
            .filterNot { it.trimStart().startsWith("Heard:", ignoreCase = true) }
            .joinToString(" ")
            .trim()
            .ifEmpty { answer }
        tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "openxtend_gemini_reply")
    }

    /**
     * Verified iDO music control mapping from `orangebrush/angelfit` `protocol_val.h` / `protocol_exec.c`:
     * - `0x00`, `0x01` = MUSIC_START (Play)
     * - `0x02` = MUSIC_PAUSE (Pause)
     * - `0x03` = MUSIC_STOP (Stop)
     * - `0x04` = MUSIC_LAST (Previous track)
     * - `0x05` = MUSIC_NEXT (Next track)
     * - `0x08` = VOLUME_UP
     * - `0x09` = VOLUME_DOWN
     */
    private fun handleWatchMusicControl(action: Int) {
        if (!settingsRepository.musicControl) return
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        when (action) {
            0x00, 0x01 -> dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PLAY)
            0x02 -> dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PAUSE)
            0x03 -> dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_STOP)
            0x04 -> dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            0x05 -> dispatchMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_NEXT)
            0x08 -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            0x09 -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun dispatchMediaKey(audioManager: AudioManager, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXIT_APP) {
            exitServiceNow()
            return START_NOT_STICKY
        }
        val currentStatus = bleManager.connectionStatus.value
        val info = bleManager.watchInfo.value
        val text = if (currentStatus == ConnectionStatus.CONNECTED) {
            everConnected = true
            disconnectAutoStopJob?.cancel()
            "Connected • ${info.batteryPercent}% (${info.batteryMv} mV)"
        } else {
            currentStatus.name.lowercase().replaceFirstChar { it.uppercase() }
        }
        serviceScope.launch {
            bleManager.connectionStatus.collectLatest { st ->
                if (isExiting) return@collectLatest
                if (st == ConnectionStatus.CONNECTED) {
                    everConnected = true
                    disconnectAutoStopJob?.cancel()
                } else if (st == ConnectionStatus.DISCONNECTED && everConnected) {
                    val waitMin = settingsRepository.autoStopOnDisconnectMin
                    if (waitMin >= 0) {
                        disconnectAutoStopJob?.cancel()
                        disconnectAutoStopJob = serviceScope.launch {
                            if (waitMin > 0) kotlinx.coroutines.delay(waitMin * 60_000L)
                            if (bleManager.connectionStatus.value == ConnectionStatus.DISCONNECTED) {
                                exitServiceNow()
                            }
                        }
                    }
                }
            }
        }
        startForeground(NOTIFICATION_ID, buildForegroundNotification(text))
        return START_STICKY
    }

    fun exitServiceNow() {
        isExiting = true
        disconnectAutoStopJob?.cancel()
        stopFindPhoneAlarm()
        runCatching { bleManager.disconnect() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        stopFindPhoneAlarm()
        NotificationCollectorService.isAppAllowed = null
        NotificationCollectorService.isDndActive = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        audioPlayer.release()
        bleManager.release()
        serviceScope.cancel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "OpenXtend Watch Link",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Maintains persistent connection with your boAt Xtend"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(statusText: String): Notification {
        val exitIntent = Intent(this, WatchSyncService::class.java).apply { action = ACTION_EXIT_APP }
        val exitFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else PendingIntent.FLAG_UPDATE_CURRENT
        val exitPending = PendingIntent.getService(this, 99, exitIntent, exitFlags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("OpenXtend")
            .setContentText("Status: $statusText")
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Exit", exitPending)
            .build()
    }
}
