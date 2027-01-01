package org.openxtend.ui.screens

import android.bluetooth.BluetoothDevice
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.content.Intent
import org.openxtend.data.HealthHistoryRepository
import org.openxtend.data.estimateActiveCalories
import org.openxtend.model.ConnectionStatus
import org.openxtend.model.WatchInfo
import org.openxtend.ui.components.AnimatedMetricRing
import org.openxtend.ui.components.FluidStatusBadge
import org.openxtend.ui.components.RadarPulseWatchBadge
import org.openxtend.ui.components.SmartCard
import org.openxtend.ui.components.ThemeSelectorStrip
import org.openxtend.ui.theme.AppTheme
import org.openxtend.ui.theme.AppThemePreset

@Composable
fun DashboardScreen(
    connectionStatus: ConnectionStatus,
    watchInfo: WatchInfo,
    discoveredDevices: List<BluetoothDevice>,
    isFindPhoneRinging: Boolean = false,
    currentTheme: AppThemePreset = AppThemePreset.CYBER_OLED,
    onSelectTheme: (AppThemePreset) -> Unit = {},
    stepGoal: Int = 8000,
    onStopFindPhone: () -> Unit = {},
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectDevice: (BluetoothDevice) -> Unit,
    onDisconnect: () -> Unit,
    onPairWatch: () -> Unit,
    onSyncNow: () -> Unit,
    onFindWatch: () -> Unit,
    onStopFindWatch: () -> Unit = {},
    onExitApp: () -> Unit = {}
) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    val historyRepo = remember { HealthHistoryRepository(context) }
    var todaySnap by remember { mutableStateOf(historyRepo.getToday()) }
    var recentDays by remember { mutableStateOf(historyRepo.getRecentDays(7)) }
    var workouts by remember { mutableStateOf(historyRepo.loadWorkouts()) }
    var profile by remember { mutableStateOf(historyRepo.loadProfile()) }
    var showWorkouts by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }

    LaunchedEffect(watchInfo.liveSteps, watchInfo.liveHeartRate, watchInfo.liveSpo2, watchInfo.liveStress, watchInfo.sleepMinutes) {
        historyRepo.recordLiveTelemetry(watchInfo)
        todaySnap = historyRepo.getToday()
        recentDays = historyRepo.getRecentDays(7)
    }

    val isConnected = connectionStatus == ConnectionStatus.CONNECTED
    val isScanning = connectionStatus == ConnectionStatus.SCANNING
    val isConnecting = connectionStatus == ConnectionStatus.CONNECTING

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        colors.primary.copy(alpha = 0.08f),
                        colors.background,
                        colors.background
                    )
                )
            ),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top App Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "OPENXTEND",
                        color = colors.primary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Smart Companion • boAt Xtend (ID206)",
                        color = colors.textSecondary,
                        fontSize = 11.5.sp
                    )
                }

                val (chipColor, text, pulse) = when (connectionStatus) {
                    ConnectionStatus.CONNECTED -> Triple(colors.secondary, "CONNECTED", true)
                    ConnectionStatus.CONNECTING -> Triple(colors.primary, "CONNECTING", true)
                    ConnectionStatus.SCANNING -> Triple(colors.primary, "SCANNING", true)
                    ConnectionStatus.DISCONNECTED -> Triple(colors.red, "OFFLINE", false)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FluidStatusBadge(label = text, accent = chipColor, pulse = pulse)
                    IconButton(onClick = onExitApp, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = "Exit OpenXtend", tint = colors.red, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }

        // Quick boAt Wave Hub Row: Workouts • Profile & Badges
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { showWorkouts = true },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.6f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.DirectionsRun, null, tint = colors.secondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Workouts (${workouts.size})", color = colors.secondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { showProfile = true },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.6f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.EmojiEvents, null, tint = colors.amber, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Profile & Badges", color = colors.amber, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (isFindPhoneRinging) {
            item {
                SmartCard(accentBorder = colors.red) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "FIND PHONE ACTIVE",
                                color = colors.red,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = "Your watch is ringing this phone.",
                                color = colors.textPrimary,
                                fontSize = 12.sp
                            )
                        }
                        Button(
                            onClick = onStopFindPhone,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.red,
                                contentColor = colors.background
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Stop", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Hero Device Link & Radar Badge Card
        item {
            SmartCard(
                accentBorder = when {
                    isConnected -> colors.secondary.copy(alpha = 0.45f)
                    isScanning || isConnecting -> colors.primary.copy(alpha = 0.5f)
                    else -> colors.border
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RadarPulseWatchBadge(
                        isConnected = isConnected,
                        isActive = isScanning || isConnecting,
                        accent = if (isConnected) colors.secondary else colors.primary,
                        size = 76.dp
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "DEVICE LINK",
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        if (isConnected) {
                            Text(
                                text = watchInfo.deviceName,
                                color = colors.textPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "FW v${watchInfo.firmwareVersion} • ID 0x${watchInfo.deviceId.toString(16).uppercase()}",
                                color = colors.primary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (watchInfo.deviceAddress.isNotBlank()) {
                                Text(
                                    text = watchInfo.deviceAddress,
                                    color = colors.textSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        } else if (isConnecting) {
                            Text(
                                text = "Connecting...",
                                color = colors.primary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = watchInfo.deviceName.ifBlank { "boAt Xtend" },
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                        } else if (isScanning) {
                            Text(
                                text = "Scanning BLE...",
                                color = colors.primary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${discoveredDevices.size} device(s) nearby",
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                        } else {
                            Text(
                                text = "No Watch Linked",
                                color = colors.textPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Turn on Bluetooth & scan nearby.",
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (isConnected) {
                    if (!watchInfo.isPaired) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.amber.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = colors.amber, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        "UNPAIRED WATCH DETECTED",
                                        color = colors.amber,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    "iDO watches lock out step data and disconnect until paired.",
                                    color = colors.textPrimary,
                                    fontSize = 12.sp
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = onPairWatch,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.amber,
                                        contentColor = colors.background
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Pair Watch (Accept ✓ on screen)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.secondary.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.secondary, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Paired & Bonded • Persistent Link Active",
                                    color = colors.secondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = onDisconnect,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text("Disconnect", color = colors.red, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else if (isConnecting) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.red.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.red),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel Connection", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else if (isScanning) {
                    Button(
                        onClick = onStopScan,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.background
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = colors.background,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Stop Scanning", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = onStartScan,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.background
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.BluetoothSearching, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Scan for boAt Xtend", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Discovered Devices list (during scan)
        if (isScanning && discoveredDevices.isNotEmpty()) {
            item {
                Text(
                    text = "DISCOVERED DEVICES",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            items(discoveredDevices) { device ->
                Surface(
                    color = colors.card,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onConnectDevice(device) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            @Suppress("MissingPermission")
                            Text(device.name ?: "Unknown Watch", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                            Text(device.address, color = colors.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                        Text("Connect →", color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        // Live Animated Ring Telemetry Dashboard
        if (isConnected) {
            item {
                val goal = stepGoal.coerceAtLeast(1000)
                val stepProgress = watchInfo.liveSteps.toFloat() / goal.toFloat()
                val hrProgress = if (watchInfo.liveHeartRate > 0) {
                    ((watchInfo.liveHeartRate - 40f) / 140f).coerceIn(0.05f, 1f)
                } else 0f
                val batProgress = (watchInfo.batteryPercent / 100f).coerceIn(0f, 1f)

                SmartCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "LIVE TELEMETRY",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        if (watchInfo.batteryMv > 0) {
                            Text(
                                text = "${watchInfo.batteryMv} mV • ${if (watchInfo.isCharging) "CHARGING" else "BATTERY"}",
                                color = colors.primary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        AnimatedMetricRing(
                            progress = batProgress,
                            valueText = "${watchInfo.batteryPercent}%",
                            label = if (watchInfo.isCharging) "CHARGING" else "BATTERY",
                            accent = if (watchInfo.isLowPower) colors.red else colors.primary,
                            icon = if (watchInfo.isCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                            ringSize = 94.dp
                        )
                        AnimatedMetricRing(
                            progress = stepProgress,
                            valueText = if (watchInfo.liveSteps > 0 || watchInfo.lastSyncEpoch > 0L) "${watchInfo.liveSteps}" else "--",
                            label = "STEPS / ${goal / 1000}K",
                            accent = colors.secondary,
                            icon = Icons.Default.DirectionsWalk,
                            ringSize = 94.dp
                        )
                        AnimatedMetricRing(
                            progress = hrProgress,
                            valueText = if (watchInfo.liveHeartRate > 0) "${watchInfo.liveHeartRate}" else "--",
                            label = "HEART BPM",
                            accent = colors.red,
                            icon = Icons.Default.Favorite,
                            ringSize = 94.dp
                        )
                    }

                    HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MiniMetricTile(
                            value = if (watchInfo.liveSpo2 > 0) "${watchInfo.liveSpo2}%" else "--",
                            label = "SpO2",
                            valueColor = colors.primary,
                            modifier = Modifier.weight(1f)
                        )
                        MiniMetricTile(
                            value = if (watchInfo.liveStress > 0) "${watchInfo.liveStress}" else "--",
                            label = "Stress",
                            valueColor = colors.secondary,
                            modifier = Modifier.weight(1f)
                        )
                        MiniMetricTile(
                            value = if (watchInfo.sleepMinutes > 0) "${watchInfo.sleepMinutes / 60}h ${watchInfo.sleepMinutes % 60}m" else "--",
                            label = "Sleep",
                            valueColor = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        MiniMetricTile(
                            value = run {
                                val steps = maxOf(watchInfo.liveSteps, todaySnap.steps)
                                val active = estimateActiveCalories(steps, profile.weightKg)
                                if (active > 0 || watchInfo.liveCalories > 0) "$active" else "--"
                            },
                            label = "kcal",
                            valueColor = colors.amber,
                            modifier = Modifier.weight(1f)
                        )
                        MiniMetricTile(
                            value = if (watchInfo.liveDistanceMeters > 0) "%.1fkm".format(watchInfo.liveDistanceMeters / 1000f) else "--",
                            label = "Dist",
                            valueColor = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Quick Actions
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onSyncNow,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primary.copy(alpha = 0.16f),
                                contentColor = colors.primary
                            ),
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.5f))
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync All", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = onFindWatch,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.secondary.copy(alpha = 0.16f),
                                contentColor = colors.secondary
                            ),
                            border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.5f))
                        ) {
                            Icon(Icons.Default.RingVolume, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Find Watch", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = onStopFindWatch,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.red),
                            border = BorderStroke(1.dp, colors.red.copy(alpha = 0.45f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text("Stop", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (watchInfo.lastSyncStatus.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.surface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Status: ${watchInfo.lastSyncStatus}",
                                color = colors.primary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }

        // boAt Wave Health History: Concentric Rings + 24h Bars + Sparklines + 7-Day Trend
        item {
            ConcentricActivityRingsCard(
                calories = estimateActiveCalories(maxOf(watchInfo.liveSteps, todaySnap.steps), profile.weightKg),
                calorieGoal = profile.calorieGoal,
                activeMin = todaySnap.activeMinutes,
                activeMinGoal = profile.activeMinGoal,
                standHours = todaySnap.standHours,
                standGoal = profile.standHourGoal,
                totalWatchCalories = maxOf(watchInfo.liveCalories, todaySnap.calories)
            )
        }
        item {
            HourlyStepsChartCard(
                today = todaySnap,
                distanceMeters = maxOf(watchInfo.liveDistanceMeters, todaySnap.distanceMeters)
            )
        }
        item {
            HealthMetricSparkCards(
                today = todaySnap,
                lastWorkout = workouts.firstOrNull(),
                onOpenWorkouts = { showWorkouts = true }
            )
        }
        item {
            SevenDayStepsChartCard(days = recentDays, stepGoal = stepGoal)
        }

        // Theme Studio Selector Strip
        item {
            SmartCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "APP THEME",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = currentTheme.displayName.uppercase(),
                        color = colors.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                ThemeSelectorStrip(
                    selected = currentTheme,
                    onSelect = onSelectTheme
                )
            }
        }
    }

    if (showWorkouts) {
        TrainingTrackerDialog(
            workouts = workouts,
            onSaveWorkout = { w ->
                historyRepo.saveWorkout(w)
                workouts = historyRepo.loadWorkouts()
            },
            onDismiss = { showWorkouts = false }
        )
    }

    if (showProfile) {
        val badges = remember(workouts, recentDays, stepGoal) { historyRepo.computeBadges(stepGoal) }
        val streak = remember(recentDays) { historyRepo.computeStepStreak(historyRepo.getRecentDays(21)) }
        val report = remember(workouts, recentDays, profile) { historyRepo.buildHealthReportText(stepGoal) }
        ProfileAndBadgesDialog(
            profile = profile,
            badges = badges,
            streakDays = streak,
            reportText = report,
            onSaveProfile = { p ->
                historyRepo.saveProfile(p)
                profile = p
            },
            onShareReport = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                context.startActivity(Intent.createChooser(intent, "Share Health Report"))
            },
            onDismiss = { showProfile = false }
        )
    }
}

@Composable
private fun MiniMetricTile(
    value: String,
    label: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(
            text = value,
            color = valueColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
        Text(label, color = colors.textSecondary, fontSize = 10.sp)
    }
}
