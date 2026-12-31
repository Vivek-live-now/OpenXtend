package org.openxtend.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import org.openxtend.data.HealthHistoryRepository
import org.openxtend.data.WatchFaceLibraryRepository
import org.openxtend.model.WatchSettings
import org.openxtend.ui.components.ThemeSelectorStrip
import org.openxtend.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ControlsScreen(
    isConnected: Boolean,
    settings: WatchSettings,
    currentTheme: AppThemePreset = AppThemePreset.CYBER_OLED,
    onSelectTheme: (AppThemePreset) -> Unit = {},
    weatherSummary: String = "",
    onToggleRaiseToWake: (Boolean) -> Unit,
    onToggleMusicControl: (Boolean) -> Unit,
    onToggleWeather: (Boolean) -> Unit,
    onPushWeather: () -> Unit,
    onRebootWatch: () -> Unit,
    brightnessPercent: Int = 80,
    onChangeBrightness: (Int) -> Unit = {},
    screenTimeoutSec: Int = 10,
    onChangeScreenTimeout: (Int) -> Unit = {},
    is24Hour: Boolean = true,
    onToggle24Hour: (Boolean) -> Unit = {},
    isMetric: Boolean = true,
    onToggleMetric: (Boolean) -> Unit = {},
    isLeftWrist: Boolean = true,
    onToggleLeftWrist: (Boolean) -> Unit = {},
    continuousHr: Boolean = true,
    onToggleContinuousHr: (Boolean) -> Unit = {},
    continuousSpo2: Boolean = false,
    onToggleContinuousSpo2: (Boolean) -> Unit = {},
    stressMonitoring: Boolean = false,
    onToggleStressMonitoring: (Boolean) -> Unit = {},
    stepGoal: Int = 8000,
    onChangeStepGoal: (Int) -> Unit = {},
    sedentaryEnabled: Boolean = false,
    sedentaryIntervalMin: Int = 60,
    onUpdateSedentary: (Boolean, Int) -> Unit = { _, _ -> },
    drinkWaterEnabled: Boolean = false,
    drinkWaterIntervalMin: Int = 90,
    onUpdateDrinkWater: (Boolean, Int) -> Unit = { _, _ -> },
    dndEnabled: Boolean = false,
    dndStartHour: Int = 22,
    dndEndHour: Int = 7,
    onUpdateDnd: (Boolean, Int, Int) -> Unit = { _, _, _ -> },
    antiLostEnabled: Boolean = false,
    onToggleAntiLost: (Boolean) -> Unit = {},
    alarmStates: List<Triple<Boolean, Int, Int>> = listOf(
        Triple(false, 7, 0),
        Triple(false, 8, 30),
        Triple(false, 22, 0)
    ),
    onUpdateAlarm: (Int, Boolean, Int, Int) -> Unit = { _, _, _, _ -> },
    onToggleCameraMode: (Boolean) -> Unit = {},
    onFindWatch: () -> Unit = {},
    onStopFindWatch: () -> Unit = {},
    onShutdownWatch: () -> Unit = {},
    onFactoryResetWatch: () -> Unit = {},
    autoStopOnDisconnectMin: Int = -1,
    onChangeAutoStopMin: (Int) -> Unit = {},
    onExitApp: () -> Unit = {}
) {
    val context = LocalContext.current
    val historyRepo = remember { HealthHistoryRepository(context) }
    var extras by remember { mutableStateOf(historyRepo.loadExtras()) }
    var shortcuts by remember { mutableStateOf(historyRepo.loadShortcuts()) }
    var showShortcutsDialog by remember { mutableStateOf(false) }
    var showRebootDialog by remember { mutableStateOf(false) }
    var showShutdownDialog by remember { mutableStateOf(false) }
    var showFactoryResetDialog by remember { mutableStateOf(false) }
    val cameraModeEnabled = settings.cameraModeEnabled

    var draftBrightness by remember(brightnessPercent) { mutableStateOf(brightnessPercent.coerceIn(10, 100).toFloat()) }
    var draftStepGoal by remember(stepGoal) { mutableStateOf(stepGoal.coerceIn(2000, 20000).toFloat()) }

    val defaultAlarms = remember {
        listOf(Triple(false, 7, 0), Triple(false, 8, 30), Triple(false, 22, 0))
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "HARDWARE CONTROLS",
                color = AppTheme.colors.primary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }

        item {
            SectionCard(title = "APP APPEARANCE & THEME") {
                ThemeSelectorStrip(
                    selected = currentTheme,
                    onSelect = onSelectTheme
                )
            }
        }

        if (!isConnected) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AppTheme.colors.surface),
                    border = BorderStroke(1.dp, AppTheme.colors.red.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.BluetoothDisabled,
                            contentDescription = null,
                            tint = AppTheme.colors.red,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Connect your boAt Xtend to configure device settings.",
                            color = AppTheme.colors.textSecondary,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }

        // 1. Wrist Gestures & Display
        item {
            SectionCard(title = "WRIST GESTURES & DISPLAY") {
                ControlSwitchRow(
                    icon = Icons.Default.ScreenRotation,
                    title = "Raise to Wake",
                    subtitle = "Turn display on automatically when lifting wrist",
                    checked = settings.raiseToWake,
                    enabled = isConnected,
                    onCheckedChange = onToggleRaiseToWake
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.MusicNote,
                    title = "Music Control",
                    subtitle = "Control phone media playback from watch menu",
                    checked = settings.musicControl,
                    enabled = isConnected,
                    onCheckedChange = onToggleMusicControl
                )

                SectionDivider()

                // Brightness Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.BrightnessHigh,
                            contentDescription = null,
                            tint = if (isConnected) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Screen Brightness",
                            color = AppTheme.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                    }
                    Text(
                        text = "${draftBrightness.roundToInt()}%",
                        color = if (isConnected) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Slider(
                    value = draftBrightness,
                    onValueChange = { draftBrightness = it },
                    onValueChangeFinished = {
                        onChangeBrightness(draftBrightness.roundToInt().coerceIn(10, 100))
                    },
                    valueRange = 10f..100f,
                    enabled = isConnected,
                    colors = SliderDefaults.colors(
                        thumbColor = AppTheme.colors.primary,
                        activeTrackColor = AppTheme.colors.primary,
                        inactiveTrackColor = AppTheme.colors.border,
                        disabledThumbColor = AppTheme.colors.textSecondary,
                        disabledActiveTrackColor = AppTheme.colors.border
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Screen Timeout Chips (disabled for safety — 0x03 0x27 is FACTORY DEFAULT on iDO/A200!)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Timer,
                        contentDescription = null,
                        tint = AppTheme.colors.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Screen Timeout",
                            color = AppTheme.colors.textSecondary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "Disabled for safety (0x03 0x27 is Factory Default on A200)",
                            color = AppTheme.colors.red.copy(alpha = 0.85f),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OptionChipRow(
                    options = listOf(5, 10, 15, 30),
                    selected = screenTimeoutSec,
                    labelFor = { "${it}s" },
                    enabled = false,
                    onSelect = onChangeScreenTimeout
                )

                SectionDivider()

                // Left / Right Wrist
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Watch,
                        contentDescription = null,
                        tint = if (isConnected) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Wearing Hand",
                        color = AppTheme.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OptionChipRow(
                    options = listOf(true, false),
                    selected = isLeftWrist,
                    labelFor = { if (it) "Left Wrist" else "Right Wrist" },
                    enabled = isConnected,
                    onSelect = onToggleLeftWrist
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.Schedule,
                    title = "24-Hour Time",
                    subtitle = "Use 24h clock format on the watch face",
                    checked = is24Hour,
                    enabled = isConnected,
                    onCheckedChange = onToggle24Hour
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.Straighten,
                    title = "Metric Units",
                    subtitle = "km & °C when on, mi & °F when off",
                    checked = isMetric,
                    enabled = isConnected,
                    onCheckedChange = onToggleMetric
                )
            }
        }

        // 2. Health Sensors & Daily Goal
        item {
            SectionCard(title = "HEALTH SENSORS & DAILY GOAL") {
                ControlSwitchRow(
                    icon = Icons.Default.Favorite,
                    title = "Continuous Heart Rate",
                    subtitle = "Periodic optical HR sampling throughout the day",
                    checked = continuousHr,
                    enabled = isConnected,
                    onCheckedChange = onToggleContinuousHr
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.Bloodtype,
                    title = "SpO2 Monitoring",
                    subtitle = "Automated blood oxygen saturation tracking",
                    checked = continuousSpo2,
                    enabled = isConnected,
                    onCheckedChange = onToggleContinuousSpo2
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.SelfImprovement,
                    title = "Stress Monitoring",
                    subtitle = "Continuous HRV-based stress level estimation",
                    checked = stressMonitoring,
                    enabled = isConnected,
                    onCheckedChange = onToggleStressMonitoring
                )

                SectionDivider()

                val snappedGoal = ((draftStepGoal / 500f).roundToInt() * 500).coerceIn(2000, 20000)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.DirectionsWalk,
                            contentDescription = null,
                            tint = if (isConnected) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Daily Step Goal",
                            color = AppTheme.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                    }
                    Text(
                        text = String.format(Locale.US, "%,d steps", snappedGoal),
                        color = if (isConnected) AppTheme.colors.secondary else AppTheme.colors.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Slider(
                    value = draftStepGoal,
                    onValueChange = { draftStepGoal = it },
                    onValueChangeFinished = {
                        val finalGoal = ((draftStepGoal / 500f).roundToInt() * 500).coerceIn(2000, 20000)
                        onChangeStepGoal(finalGoal)
                    },
                    valueRange = 2000f..20000f,
                    steps = 35,
                    enabled = isConnected,
                    colors = SliderDefaults.colors(
                        thumbColor = AppTheme.colors.secondary,
                        activeTrackColor = AppTheme.colors.secondary,
                        inactiveTrackColor = AppTheme.colors.border,
                        activeTickColor = AppTheme.colors.background,
                        inactiveTickColor = AppTheme.colors.border,
                        disabledThumbColor = AppTheme.colors.textSecondary,
                        disabledActiveTrackColor = AppTheme.colors.border
                    )
                )
            }
        }

        // 3. Reminders & Do Not Disturb
        item {
            SectionCard(title = "REMINDERS & DO NOT DISTURB") {
                ControlSwitchRow(
                    icon = Icons.Default.EventSeat,
                    title = "Sedentary Reminder",
                    subtitle = "Vibrate if you stay inactive for too long",
                    checked = sedentaryEnabled,
                    enabled = isConnected,
                    onCheckedChange = { checked -> onUpdateSedentary(checked, sedentaryIntervalMin) }
                )
                Spacer(modifier = Modifier.height(8.dp))
                OptionChipRow(
                    options = listOf(30, 45, 60, 90),
                    selected = sedentaryIntervalMin,
                    labelFor = { "${it}m" },
                    enabled = isConnected && sedentaryEnabled,
                    onSelect = { interval -> onUpdateSedentary(sedentaryEnabled, interval) }
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.WaterDrop,
                    title = "Drink Water Reminder",
                    subtitle = "Periodic hydration alerts on your wrist",
                    checked = drinkWaterEnabled,
                    enabled = isConnected,
                    onCheckedChange = { checked -> onUpdateDrinkWater(checked, drinkWaterIntervalMin) }
                )
                Spacer(modifier = Modifier.height(8.dp))
                OptionChipRow(
                    options = listOf(30, 60, 90, 120),
                    selected = drinkWaterIntervalMin,
                    labelFor = { "${it}m" },
                    enabled = isConnected && drinkWaterEnabled,
                    onSelect = { interval -> onUpdateDrinkWater(drinkWaterEnabled, interval) }
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.DoNotDisturbOn,
                    title = "Do Not Disturb",
                    subtitle = "Mute watch alerts and raise-to-wake during quiet hours",
                    checked = dndEnabled,
                    enabled = isConnected,
                    onCheckedChange = { checked -> onUpdateDnd(checked, dndStartHour, dndEndHour) }
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HourStepper(
                        label = "START",
                        hour = dndStartHour,
                        enabled = isConnected && dndEnabled,
                        onChangeHour = { newHour -> onUpdateDnd(dndEnabled, newHour, dndEndHour) },
                        modifier = Modifier.weight(1f)
                    )
                    HourStepper(
                        label = "END",
                        hour = dndEndHour,
                        enabled = isConnected && dndEnabled,
                        onChangeHour = { newHour -> onUpdateDnd(dndEnabled, dndStartHour, newHour) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 4. Watch Alarms
        item {
            SectionCard(title = "WATCH ALARMS") {
                for (index in 0 until 3) {
                    val state = alarmStates.getOrElse(index) { defaultAlarms[index] }
                    AlarmRow(
                        index = index,
                        initialEnabled = state.first,
                        initialHour = state.second,
                        initialMinute = state.third,
                        enabled = isConnected,
                        onApply = { alarmEnabled, hour, minute ->
                            onUpdateAlarm(index, alarmEnabled, hour, minute)
                        }
                    )
                    if (index < 2) {
                        SectionDivider()
                    }
                }
            }
        }

        // 5. Weather & Forecast
        item {
            SectionCard(title = "WEATHER & FORECAST") {
                ControlSwitchRow(
                    icon = Icons.Default.WbSunny,
                    title = "Weather on Watch",
                    subtitle = "Enable real-time weather display on boAt Xtend",
                    checked = settings.weatherEnabled,
                    enabled = isConnected,
                    onCheckedChange = onToggleWeather
                )

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = onPushWeather,
                    enabled = isConnected && settings.weatherEnabled,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AppTheme.colors.primary,
                        contentColor = AppTheme.colors.background,
                        disabledContainerColor = AppTheme.colors.surface,
                        disabledContentColor = AppTheme.colors.textSecondary
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CloudSync, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Push Current Weather Now", fontWeight = FontWeight.Bold)
                }

                if (weatherSummary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Status: $weatherSummary",
                        color = AppTheme.colors.primary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // 6. Quick Tools & Power
        item {
            SectionCard(title = "QUICK TOOLS & POWER") {
                ControlSwitchRow(
                    icon = Icons.Default.CameraAlt,
                    title = "Camera Shutter Mode",
                    subtitle = "Show remote shutter trigger button on watch screen",
                    checked = cameraModeEnabled,
                    enabled = isConnected,
                    onCheckedChange = { checked ->
                        onToggleCameraMode(checked)
                    }
                )

                SectionDivider()

                ControlSwitchRow(
                    icon = Icons.Default.PhonelinkLock,
                    title = "Anti-Lost Alert",
                    subtitle = "Disabled — 0x03 0x22 is Wrist L/R on ID206/A200",
                    checked = antiLostEnabled,
                    enabled = false,
                    onCheckedChange = onToggleAntiLost
                )

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onFindWatch,
                        enabled = isConnected,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppTheme.colors.primary.copy(alpha = 0.16f),
                            contentColor = AppTheme.colors.primary,
                            disabledContainerColor = AppTheme.colors.surface,
                            disabledContentColor = AppTheme.colors.textSecondary
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isConnected) AppTheme.colors.primary.copy(alpha = 0.4f) else AppTheme.colors.border
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Vibration, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Find Watch", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onStopFindWatch,
                        enabled = isConnected,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.colors.red),
                        border = BorderStroke(1.dp, if (isConnected) AppTheme.colors.red.copy(alpha = 0.45f) else AppTheme.colors.border)
                    ) {
                        Text("Stop", fontWeight = FontWeight.Bold)
                    }
                }

                SectionDivider()

                Text(
                    text = "DEVICE MANAGEMENT",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )

                Spacer(modifier = Modifier.height(10.dp))

                DangerActionButton(
                    label = "Reboot Watch (F0 01)",
                    icon = Icons.Default.RestartAlt,
                    enabled = isConnected,
                    onClick = { showRebootDialog = true }
                )

                Spacer(modifier = Modifier.height(8.dp))

                DangerActionButton(
                    label = "Shutdown Watch (F0 03)",
                    icon = Icons.Default.PowerSettingsNew,
                    enabled = isConnected,
                    onClick = { showShutdownDialog = true }
                )

                Spacer(modifier = Modifier.height(8.dp))

                DangerActionButton(
                    label = "Factory Reset Watch (F0 02)",
                    icon = Icons.Default.DeleteForever,
                    enabled = isConnected,
                    onClick = { showFactoryResetDialog = true }
                )
            }
        }

        // 7. Ultimate boAt Wave Extras (Shortcuts, Auto-Brightness, Sports, Language, Backup)
        item {
            SectionCard(title = "SHORTCUTS, SPORTS & DEVICE EXTRAS") {
                OutlinedButton(
                    onClick = { showShortcutsDialog = true },
                    border = BorderStroke(1.dp, AppTheme.colors.primary.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.ViewAgenda, null, tint = AppTheme.colors.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Watch Shortcuts Order (${shortcuts.count { it.visible }} shown)", color = AppTheme.colors.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                SectionDivider()
                ControlSwitchRow(
                    icon = Icons.Default.BrightnessAuto,
                    title = "Auto Screen Brightness",
                    subtitle = "Saved locally (fw 15 sync pending)",
                    checked = extras.autoBrightnessEnabled,
                    enabled = true,
                    onCheckedChange = { v -> extras = extras.copy(autoBrightnessEnabled = v).also(historyRepo::saveExtras) }
                )
                Spacer(Modifier.height(8.dp))
                OptionChipRow(
                    options = listOf(1, 2, 3, 4, 5),
                    selected = extras.brightnessLevel,
                    labelFor = { "L$it" },
                    enabled = true,
                    onSelect = { lvl ->
                        extras = extras.copy(brightnessLevel = lvl).also(historyRepo::saveExtras)
                        if (isConnected) onChangeBrightness(lvl * 20)
                    }
                )
                SectionDivider()
                ControlSwitchRow(
                    icon = Icons.Default.FavoriteBorder,
                    title = "HR High Alert (${extras.hrWarningThresholdBpm} bpm)",
                    subtitle = "Local phone alert (0x03 0x30 watch cmd blocked for safety)",
                    checked = extras.hrWarningEnabled,
                    enabled = true,
                    onCheckedChange = { v -> extras = extras.copy(hrWarningEnabled = v).also(historyRepo::saveExtras) }
                )
                Slider(
                    value = extras.hrWarningThresholdBpm.toFloat(),
                    onValueChange = { bpm -> extras = extras.copy(hrWarningThresholdBpm = bpm.roundToInt()) },
                    onValueChangeFinished = { historyRepo.saveExtras(extras) },
                    valueRange = 110f..200f,
                    enabled = extras.hrWarningEnabled
                )
                SectionDivider()
                ControlSwitchRow(
                    icon = Icons.Default.DirectionsRun,
                    title = "Auto Sports Recognition",
                    subtitle = "Saved locally • Default: ${extras.trainingType}",
                    checked = extras.autoSportsEnabled,
                    enabled = true,
                    onCheckedChange = { v -> extras = extras.copy(autoSportsEnabled = v).also(historyRepo::saveExtras) }
                )
                SectionDivider()
                Text("Device Language (local preference)", color = AppTheme.colors.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(6.dp))
                OptionChipRow(
                    options = listOf("English", "Hindi", "Spanish"),
                    selected = extras.deviceLanguage,
                    labelFor = { it },
                    enabled = true,
                    onSelect = { lang -> extras = extras.copy(deviceLanguage = lang).also(historyRepo::saveExtras) }
                )
                SectionDivider()
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val json = historyRepo.exportBackupJson()
                            WatchFaceLibraryRepository.shareFile(
                                context,
                                "openxtend_backup.json",
                                json.toByteArray(),
                                "application/json"
                            )
                        },
                        border = BorderStroke(1.dp, AppTheme.colors.secondary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Backup, null, tint = AppTheme.colors.secondary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Backup JSON", color = AppTheme.colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, historyRepo.buildHealthReportText(stepGoal))
                            }
                            context.startActivity(Intent.createChooser(intent, "Share Health Report"))
                        },
                        border = BorderStroke(1.dp, AppTheme.colors.primary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, null, tint = AppTheme.colors.primary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Health Report", color = AppTheme.colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Auto-Stop App on Watch Disconnect:", color = AppTheme.colors.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(6.dp))
                OptionChipRow(
                    options = listOf(-1, 0, 2, 5),
                    selected = autoStopOnDisconnectMin,
                    labelFor = { when (it) { -1 -> "Never"; 0 -> "Now"; else -> "${it}m" } },
                    enabled = true,
                    onSelect = onChangeAutoStopMin
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onExitApp,
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.red.copy(alpha = 0.18f), contentColor = AppTheme.colors.red),
                    border = BorderStroke(1.dp, AppTheme.colors.red.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PowerSettingsNew, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Exit App & Stop Background Service", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "OpenXtend v3.3.0 Motion & Fonts • 100% Local & Open Source",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (showShortcutsDialog) {
        ShortcutsReorderDialog(
            initial = shortcuts,
            onSave = { next ->
                shortcuts = next
                historyRepo.saveShortcuts(next)
            },
            onDismiss = { showShortcutsDialog = false }
        )
    }

    if (showRebootDialog) {
        ConfirmPowerDialog(
            title = "Reboot boAt Xtend?",
            message = "This sends hardware reboot command F0 01 to the Realtek MCU. The watch will disconnect briefly and restart.",
            confirmLabel = "Reboot",
            onConfirm = {
                showRebootDialog = false
                onRebootWatch()
            },
            onDismiss = { showRebootDialog = false }
        )
    }

    if (showShutdownDialog) {
        ConfirmPowerDialog(
            title = "Shutdown boAt Xtend?",
            message = "This sends power-off command F0 03. You will need to press the side button or connect the charger to turn the watch back on.",
            confirmLabel = "Shutdown",
            onConfirm = {
                showShutdownDialog = false
                onShutdownWatch()
            },
            onDismiss = { showShutdownDialog = false }
        )
    }

    if (showFactoryResetDialog) {
        ConfirmPowerDialog(
            title = "Factory Reset boAt Xtend?",
            message = "This sends wipe command F0 02 and erases all local watch data, alarms, and pairing state. This cannot be undone.",
            confirmLabel = "Factory Reset",
            onConfirm = {
                showFactoryResetDialog = false
                onFactoryResetWatch()
            },
            onDismiss = { showFactoryResetDialog = false }
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
        border = BorderStroke(1.dp, AppTheme.colors.border),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                color = AppTheme.colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(color = AppTheme.colors.border, modifier = Modifier.padding(vertical = 12.dp))
}

@Composable
private fun ControlSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.padding(end = 8.dp)) {
                Text(
                    text = title,
                    color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
                Text(
                    text = subtitle,
                    color = AppTheme.colors.textSecondary,
                    fontSize = 12.sp
                )
            }
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AppTheme.colors.background,
                checkedTrackColor = AppTheme.colors.primary,
                uncheckedThumbColor = AppTheme.colors.textSecondary,
                uncheckedTrackColor = AppTheme.colors.border,
                disabledCheckedThumbColor = AppTheme.colors.background,
                disabledCheckedTrackColor = AppTheme.colors.border,
                disabledUncheckedThumbColor = AppTheme.colors.textSecondary,
                disabledUncheckedTrackColor = AppTheme.colors.surface
            )
        )
    }
}

@Composable
private fun <T> OptionChipRow(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Surface(
                onClick = { onSelect(option) },
                enabled = enabled,
                color = when {
                    isSelected && enabled -> AppTheme.colors.primary.copy(alpha = 0.2f)
                    isSelected -> AppTheme.colors.border.copy(alpha = 0.45f)
                    else -> AppTheme.colors.surface
                },
                border = BorderStroke(
                    1.dp,
                    if (isSelected && enabled) AppTheme.colors.primary else AppTheme.colors.border
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelFor(option),
                        color = if (isSelected && enabled) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun HourStepper(
    label: String,
    hour: Int,
    enabled: Boolean,
    onChangeHour: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = AppTheme.colors.surface,
        border = BorderStroke(1.dp, AppTheme.colors.border),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                color = AppTheme.colors.textSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactStepperButton(
                    icon = Icons.Default.Remove,
                    enabled = enabled,
                    onClick = { onChangeHour((hour + 23) % 24) }
                )
                Text(
                    text = String.format(Locale.US, "%02d:00", hour.coerceIn(0, 23)),
                    color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                CompactStepperButton(
                    icon = Icons.Default.Add,
                    enabled = enabled,
                    onClick = { onChangeHour((hour + 1) % 24) }
                )
            }
        }
    }
}

@Composable
private fun AlarmRow(
    index: Int,
    initialEnabled: Boolean,
    initialHour: Int,
    initialMinute: Int,
    enabled: Boolean,
    onApply: (Boolean, Int, Int) -> Unit
) {
    var draftEnabled by remember(index, initialEnabled) { mutableStateOf(initialEnabled) }
    var draftHour by remember(index, initialHour) { mutableStateOf(initialHour.coerceIn(0, 23)) }
    var draftMinute by remember(index, initialMinute) { mutableStateOf(initialMinute.coerceIn(0, 59)) }
    val isDirty = draftEnabled != initialEnabled || draftHour != initialHour || draftMinute != initialMinute

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Alarm,
                    contentDescription = null,
                    tint = if (enabled && draftEnabled) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Alarm ${index + 1}" + if (isDirty) " • Unsaved" else "",
                    color = if (isDirty) AppTheme.colors.secondary else if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }

            Switch(
                checked = draftEnabled,
                onCheckedChange = { draftEnabled = it },
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = AppTheme.colors.background,
                    checkedTrackColor = AppTheme.colors.primary,
                    uncheckedThumbColor = AppTheme.colors.textSecondary,
                    uncheckedTrackColor = AppTheme.colors.border
                )
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = AppTheme.colors.surface,
                border = BorderStroke(1.dp, AppTheme.colors.border),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CompactStepperButton(
                        icon = Icons.Default.Remove,
                        enabled = enabled,
                        onClick = { draftHour = (draftHour + 23) % 24 }
                    )
                    Text(
                        text = String.format(Locale.US, "%02d", draftHour),
                        color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    CompactStepperButton(
                        icon = Icons.Default.Add,
                        enabled = enabled,
                        onClick = { draftHour = (draftHour + 1) % 24 }
                    )

                    Text(
                        text = ":",
                        color = AppTheme.colors.primary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )

                    CompactStepperButton(
                        icon = Icons.Default.Remove,
                        enabled = enabled,
                        onClick = { draftMinute = (draftMinute + 59) % 60 }
                    )
                    Text(
                        text = String.format(Locale.US, "%02d", draftMinute),
                        color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    CompactStepperButton(
                        icon = Icons.Default.Add,
                        enabled = enabled,
                        onClick = { draftMinute = (draftMinute + 1) % 60 }
                    )
                }
            }

            Button(
                onClick = { onApply(draftEnabled, draftHour, draftMinute) },
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppTheme.colors.primary.copy(alpha = 0.2f),
                    contentColor = AppTheme.colors.primary,
                    disabledContainerColor = AppTheme.colors.surface,
                    disabledContentColor = AppTheme.colors.textSecondary
                ),
                border = BorderStroke(
                    1.dp,
                    if (enabled) AppTheme.colors.primary.copy(alpha = 0.45f) else AppTheme.colors.border
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Apply", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CompactStepperButton(
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = AppTheme.colors.card,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, AppTheme.colors.border),
        modifier = Modifier.size(28.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun DangerActionButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = AppTheme.colors.red.copy(alpha = 0.16f),
            contentColor = AppTheme.colors.red,
            disabledContainerColor = AppTheme.colors.surface,
            disabledContentColor = AppTheme.colors.textSecondary
        ),
        border = BorderStroke(
            1.dp,
            if (enabled) AppTheme.colors.red.copy(alpha = 0.35f) else AppTheme.colors.border
        ),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(icon, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(label, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ConfirmPowerDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = AppTheme.colors.textPrimary) },
        text = { Text(message, color = AppTheme.colors.textSecondary) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = AppTheme.colors.red, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = AppTheme.colors.textSecondary)
            }
        },
        containerColor = AppTheme.colors.card
    )
}
