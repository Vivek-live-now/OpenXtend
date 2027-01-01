package org.openxtend.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import org.openxtend.data.AchievementBadge
import org.openxtend.data.DailyHealthSnapshot
import org.openxtend.data.UserProfile
import org.openxtend.data.WatchShortcutItem
import org.openxtend.data.WorkoutRecord
import org.openxtend.ui.components.SmartCard
import org.openxtend.ui.theme.AppTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

// -----------------------------------------------------------------------------
// boAt Wave Concentric Activity Goal Rings (kcal / Active min / Stand hrs)
// -----------------------------------------------------------------------------

@Composable
fun ConcentricActivityRingsCard(
    calories: Int,
    calorieGoal: Int,
    activeMin: Int,
    activeMinGoal: Int,
    standHours: Int,
    standGoal: Int,
    totalWatchCalories: Int = 0
) {
    val colors = AppTheme.colors
    val pKcal by animateFloatAsState((calories.toFloat() / calorieGoal.coerceAtLeast(50)).coerceIn(0f, 1f), tween(750, easing = FastOutSlowInEasing), label = "kcalRing")
    val pAct by animateFloatAsState((activeMin.toFloat() / activeMinGoal.coerceAtLeast(5)).coerceIn(0f, 1f), tween(820, easing = FastOutSlowInEasing), label = "actRing")
    val pStand by animateFloatAsState((standHours.toFloat() / standGoal.coerceAtLeast(2)).coerceIn(0f, 1f), tween(900, easing = FastOutSlowInEasing), label = "standRing")

    SmartCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Text("ACTIVITY RINGS", color = colors.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                RingLegendRow(colors.red, "$calories/$calorieGoal kcal", "Move")
                RingLegendRow(colors.secondary, "$activeMin/${activeMinGoal}m", "Exercise")
                RingLegendRow(colors.primary, "$standHours/${standGoal}h", "Stand")
                if (totalWatchCalories > calories) {
                    Text(
                        "Watch total (incl. BMR): $totalWatchCalories kcal",
                        color = colors.textSecondary,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            Box(modifier = Modifier.size(116.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val rings = listOf(
                        Triple(colors.red, pKcal, 0f),
                        Triple(colors.secondary, pAct, 16.dp.toPx()),
                        Triple(colors.primary, pStand, 32.dp.toPx())
                    )
                    val sw = 10.dp.toPx()
                    rings.forEach { (col, prog, inset) ->
                        val tl = Offset(inset + sw / 2f, inset + sw / 2f)
                        val sz = Size(size.width - inset * 2 - sw, size.height - inset * 2 - sw)
                        drawArc(col.copy(alpha = 0.16f), -90f, 360f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
                        if (prog > 0.01f) {
                            drawArc(col, -90f, 360f * prog, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RingLegendRow(dot: Color, value: String, label: String) {
    val colors = AppTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(dot))
        Text(value, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(label, color = colors.textSecondary, fontSize = 10.sp)
    }
}

// -----------------------------------------------------------------------------
// 24-Hour Hourly Step Bar Chart + 7-Day Trend Chart
// -----------------------------------------------------------------------------

@Composable
fun HourlyStepsChartCard(today: DailyHealthSnapshot, distanceMeters: Int) {
    val colors = AppTheme.colors
    val maxVal = (today.hourlySteps.maxOrNull() ?: 0).coerceAtLeast(100)
    SmartCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("${today.steps} Steps", color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                Text("Distance ${"%.2f".format(distanceMeters / 1000f)} km • Today", color = colors.textSecondary, fontSize = 10.5.sp)
            }
            Text("24H", color = colors.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(10.dp))
        Canvas(modifier = Modifier.fillMaxWidth().height(52.dp)) {
            val slot = size.width / 24f
            val barW = (slot * 0.56f).coerceAtLeast(3f)
            today.hourlySteps.forEachIndexed { idx, v ->
                val x = idx * slot + (slot - barW) / 2f
                val h = if (v > 0) (v.toFloat() / maxVal * (size.height - 6f)).coerceAtLeast(4f) else 3f
                drawRoundRect(
                    color = if (v > 0) colors.primary else colors.border,
                    topLeft = Offset(x, size.height - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(3f, 3f)
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("00:00", color = colors.textSecondary, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            Text("12:00", color = colors.textSecondary, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            Text("24:00", color = colors.textSecondary, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
fun HealthMetricSparkCards(
    today: DailyHealthSnapshot,
    lastWorkout: WorkoutRecord?,
    onOpenWorkouts: () -> Unit
) {
    val colors = AppTheme.colors
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // HR Sparkline
            SmartCard(modifier = Modifier.weight(1f)) {
                Text("HR", color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                if (today.lastHrTimeMs > 0L) {
                    Text(timeFmt.format(Date(today.lastHrTimeMs)), color = colors.textSecondary, fontSize = 9.sp)
                }
                Spacer(Modifier.height(6.dp))
                Canvas(modifier = Modifier.fillMaxWidth().height(30.dp)) {
                    val samples = today.hrSamples.ifEmpty { if (today.lastHr > 0) listOf(today.lastHr - 4, today.lastHr, today.lastHr + 2) else emptyList() }
                    if (samples.size >= 2) {
                        val minV = samples.min().toFloat() - 5f
                        val maxV = (samples.max().toFloat() + 5f).coerceAtLeast(minV + 10f)
                        val p = Path()
                        samples.forEachIndexed { idx, v ->
                            val x = idx.toFloat() / (samples.size - 1) * size.width
                            val y = size.height - ((v - minV) / (maxV - minV)) * size.height
                            if (idx == 0) p.moveTo(x, y) else p.lineTo(x, y)
                        }
                        drawPath(p, colors.red, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
                    } else {
                        drawLine(colors.border, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 2.dp.toPx())
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(if (today.lastHr > 0) "${today.lastHr} bpm" else "-- bpm", color = colors.red, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }

            // SpO2 Gauge Bar
            SmartCard(modifier = Modifier.weight(1f)) {
                Text("SpO2", color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                if (today.lastSpo2TimeMs > 0L) {
                    Text(timeFmt.format(Date(today.lastSpo2TimeMs)), color = colors.textSecondary, fontSize = 9.sp)
                }
                Spacer(Modifier.height(14.dp))
                Canvas(modifier = Modifier.fillMaxWidth().height(12.dp)) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(listOf(colors.red, colors.amber, colors.secondary, colors.primary)),
                        size = Size(size.width, 8.dp.toPx()),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                    if (today.lastSpo2 > 0) {
                        val frac = ((today.lastSpo2 - 80f) / 20f).coerceIn(0f, 1f)
                        drawCircle(colors.textPrimary, radius = 5.dp.toPx(), center = Offset(size.width * frac, 4.dp.toPx()))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(if (today.lastSpo2 > 0) "${today.lastSpo2}%" else "--%", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Stress Card
            SmartCard(modifier = Modifier.weight(1f)) {
                Text("Stress", color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                val label = when {
                    today.lastStress <= 0 -> "No data"
                    today.lastStress < 40 -> "Relaxed"
                    today.lastStress < 65 -> "Normal"
                    else -> "High"
                }
                Spacer(Modifier.height(6.dp))
                Text(if (today.lastStress > 0) "${today.lastStress} • $label" else "--", color = colors.secondary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (today.sleepMinutes > 0) "Sleep: ${today.sleepMinutes / 60}h ${today.sleepMinutes % 60}m" else "Sleep: --",
                    color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace
                )
            }

            // Last Workout Card
            SmartCard(modifier = Modifier.weight(1f).clickable { onOpenWorkouts() }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Default.DirectionsRun, null, tint = colors.amber, modifier = Modifier.size(16.dp))
                    Text("Training", color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
                Spacer(Modifier.height(6.dp))
                if (lastWorkout != null) {
                    Text(lastWorkout.type, color = colors.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    Text("${lastWorkout.durationSec / 60}m • ${lastWorkout.calories} kcal", color = colors.amber, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                } else {
                    Text("Start Workout →", color = colors.amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Run • Walk • Cycle", color = colors.textSecondary, fontSize = 9.5.sp)
                }
            }
        }
    }
}

@Composable
fun SevenDayStepsChartCard(days: List<DailyHealthSnapshot>, stepGoal: Int) {
    val colors = AppTheme.colors
    val maxV = maxOf(stepGoal, days.maxOfOrNull { it.steps } ?: 1000).coerceAtLeast(1000)
    SmartCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("7-DAY TREND", color = colors.textSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text("Avg ${days.sumOf { it.steps } / days.size.coerceAtLeast(1)}/d", color = colors.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth().height(58.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
            days.forEach { d ->
                val frac = (d.steps.toFloat() / maxV).coerceIn(0.05f, 1f)
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .width(16.dp)
                            .height((42f * frac).dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (d.steps >= stepGoal) colors.secondary else colors.primary.copy(alpha = 0.7f))
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(d.dateKey.takeLast(2), color = colors.textSecondary, fontSize = 8.5.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Training / Workout Tracker Dialog
// -----------------------------------------------------------------------------

@Composable
fun TrainingTrackerDialog(
    workouts: List<WorkoutRecord>,
    onSaveWorkout: (WorkoutRecord) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    val types = listOf("Outdoor Run", "Outdoor Walk", "Outdoor Cycle", "HIIT", "Strength")
    var selectedType by remember { mutableStateOf(types.first()) }
    var running by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var startedAtMs by remember { mutableStateOf(0L) }

    LaunchedEffect(running) {
        while (running) {
            delay(1000L)
            elapsedSec++
        }
    }

    val estDistM = when (selectedType) {
        "Outdoor Run" -> (elapsedSec * 2.6f).roundToInt()
        "Outdoor Walk" -> (elapsedSec * 1.3f).roundToInt()
        "Outdoor Cycle" -> (elapsedSec * 4.5f).roundToInt()
        else -> 0
    }
    val estKcal = when (selectedType) {
        "Outdoor Run", "HIIT" -> (elapsedSec * 0.16f).roundToInt()
        "Outdoor Cycle" -> (elapsedSec * 0.13f).roundToInt()
        else -> (elapsedSec * 0.08f).roundToInt()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(colors.surface).padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("TRAINING & WORKOUTS", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, null, tint = colors.textSecondary) }
                }
                HorizontalDivider(color = colors.border)

                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        types.forEach { t ->
                            FilterChip(selected = selectedType == t, onClick = { if (!running) selectedType = t }, label = { Text(t, fontSize = 10.5.sp) })
                        }
                    }

                    SmartCard(accentBorder = if (running) colors.secondary else colors.border) {
                        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(selectedType.uppercase(), color = colors.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            Text(
                                text = String.format(Locale.US, "%02d:%02d:%02d", elapsedSec / 3600, (elapsedSec % 3600) / 60, elapsedSec % 60),
                                color = colors.textPrimary, fontSize = 36.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("${"%.2f".format(estDistM / 1000f)} km", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    Text("Est. Dist", color = colors.textSecondary, fontSize = 10.sp)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("$estKcal kcal", color = colors.amber, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    Text("Est. Burn", color = colors.textSecondary, fontSize = 10.sp)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        if (!running && elapsedSec == 0) startedAtMs = System.currentTimeMillis()
                                        running = !running
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = if (running) colors.amber else colors.secondary, contentColor = colors.background),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Icon(if (running) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                                    Spacer(Modifier.width(5.dp))
                                    Text(if (running) "Pause" else if (elapsedSec > 0) "Resume" else "Start", fontWeight = FontWeight.Bold)
                                }
                                if (elapsedSec > 0) {
                                    Button(
                                        onClick = {
                                            running = false
                                            val pace = if (estDistM > 50) (elapsedSec * 1000) / estDistM else 0
                                            onSaveWorkout(WorkoutRecord(UUID.randomUUID().toString().take(8), selectedType, startedAtMs, elapsedSec, estDistM, estKcal, pace))
                                            elapsedSec = 0
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Icon(Icons.Default.Stop, null)
                                        Spacer(Modifier.width(5.dp))
                                        Text("Finish & Save", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    SmartCard {
                        Text("WORKOUT HISTORY (${workouts.size})", color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(8.dp))
                        if (workouts.isEmpty()) {
                            Text("No workouts logged yet. Tap Start above!", color = colors.textSecondary, fontSize = 12.sp)
                        } else {
                            val fmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
                            workouts.take(15).forEachIndexed { idx, w ->
                                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column {
                                        Text(w.type, color = colors.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                        Text(fmt.format(Date(w.startedAtMs)), color = colors.textSecondary, fontSize = 10.sp)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("${w.durationSec / 60}m ${w.durationSec % 60}s • ${w.calories} kcal", color = colors.secondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                        if (w.distanceMeters > 0) Text("${"%.2f".format(w.distanceMeters / 1000f)} km", color = colors.primary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                    }
                                }
                                if (idx < workouts.lastIndex) HorizontalDivider(color = colors.border)
                            }
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// User Profile, Goals, Achievement Badges & Health Report Dialog
// -----------------------------------------------------------------------------

@Composable
fun ProfileAndBadgesDialog(
    profile: UserProfile,
    badges: List<AchievementBadge>,
    streakDays: Int,
    reportText: String,
    onSaveProfile: (UserProfile) -> Unit,
    onShareReport: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    var name by remember(profile) { mutableStateOf(profile.name) }
    var height by remember(profile) { mutableStateOf(profile.heightCm.toString()) }
    var weight by remember(profile) { mutableStateOf(profile.weightKg.toString()) }
    var age by remember(profile) { mutableStateOf(profile.age.toString()) }
    var calGoal by remember(profile) { mutableStateOf(profile.calorieGoal.toString()) }
    var actGoal by remember(profile) { mutableStateOf(profile.activeMinGoal.toString()) }
    var standGoal by remember(profile) { mutableStateOf(profile.standHourGoal.toString()) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(colors.surface).padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("PROFILE, GOALS & BADGES", color = colors.primary, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, null, tint = colors.textSecondary) }
                }
                HorizontalDivider(color = colors.border)

                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SmartCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("ACHIEVEMENTS (${badges.count { it.unlocked }}/${badges.size})", color = colors.amber, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            Text("Streak: ${streakDays}d", color = colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        }
                        Spacer(Modifier.height(8.dp))
                        badges.chunked(2).forEach { pair ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { b ->
                                    Surface(
                                        color = if (b.unlocked) colors.amber.copy(alpha = 0.14f) else colors.surface,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, if (b.unlocked) colors.amber else colors.border),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(Icons.Default.EmojiEvents, null, tint = if (b.unlocked) colors.amber else colors.border, modifier = Modifier.size(18.dp))
                                            Column {
                                                Text(b.title, color = if (b.unlocked) colors.textPrimary else colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                Text(b.subtitle, color = colors.textSecondary, fontSize = 9.sp)
                                            }
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                    }

                    SmartCard {
                        Text("PERSONAL PROFILE & DAILY GOALS", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Display Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = height, onValueChange = { height = it }, label = { Text("Height cm") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = weight, onValueChange = { weight = it }, label = { Text("Weight kg") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = age, onValueChange = { age = it }, label = { Text("Age") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = calGoal, onValueChange = { calGoal = it }, label = { Text("kcal Goal") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = actGoal, onValueChange = { actGoal = it }, label = { Text("Active min") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = standGoal, onValueChange = { standGoal = it }, label = { Text("Stand hrs") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                onSaveProfile(
                                    profile.copy(
                                        name = name.ifBlank { "Athlete" },
                                        heightCm = height.toIntOrNull()?.coerceIn(100, 230) ?: 172,
                                        weightKg = weight.toIntOrNull()?.coerceIn(25, 220) ?: 68,
                                        age = age.toIntOrNull()?.coerceIn(8, 110) ?: 25,
                                        calorieGoal = calGoal.toIntOrNull()?.coerceIn(100, 3000) ?: 500,
                                        activeMinGoal = actGoal.toIntOrNull()?.coerceIn(10, 180) ?: 30,
                                        standHourGoal = standGoal.toIntOrNull()?.coerceIn(4, 18) ?: 12
                                    )
                                )
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Save Profile & Goals", fontWeight = FontWeight.Bold) }
                    }

                    SmartCard {
                        Text("7-DAY HEALTH REPORT", color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(6.dp))
                        Text(reportText, color = colors.textPrimary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onShareReport, border = BorderStroke(1.dp, colors.secondary), modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Share, null, tint = colors.secondary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share Health Report", color = colors.secondary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Watch Shortcuts / Swipe Cards Reorder Dialog (boAt Wave 10-55-07.jpg)
// -----------------------------------------------------------------------------

@Composable
fun ShortcutsReorderDialog(
    initial: List<WatchShortcutItem>,
    onSave: (List<WatchShortcutItem>) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    var list by remember { mutableStateOf(initial) }
    val visibleCount = list.count { it.visible }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(colors.surface).padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("WATCH SHORTCUTS", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text(if (visibleCount < 2) "Tip: watch usually keeps ≥2 cards" else "Saved locally (fw 15 sync pending)", color = if (visibleCount < 2) colors.amber else colors.textSecondary, fontSize = 9.5.sp)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, null, tint = colors.textSecondary) }
                }
                HorizontalDivider(color = colors.border)

                LazyColumn(
                    modifier = Modifier.weight(1f).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(list) { idx, item ->
                        Surface(
                            color = colors.card,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (item.visible) colors.primary.copy(alpha = 0.5f) else colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(item.title, color = if (item.visible) colors.textPrimary else colors.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                IconButton(
                                    enabled = idx > 0,
                                    onClick = {
                                        val m = list.toMutableList()
                                        val it = m.removeAt(idx); m.add(idx - 1, it); list = m
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) { Icon(Icons.Default.ArrowUpward, null, tint = if (idx > 0) colors.primary else colors.border, modifier = Modifier.size(16.dp)) }
                                IconButton(
                                    enabled = idx < list.lastIndex,
                                    onClick = {
                                        val m = list.toMutableList()
                                        val it = m.removeAt(idx); m.add(idx + 1, it); list = m
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) { Icon(Icons.Default.ArrowDownward, null, tint = if (idx < list.lastIndex) colors.primary else colors.border, modifier = Modifier.size(16.dp)) }
                                Switch(
                                    checked = item.visible,
                                    onCheckedChange = { checked ->
                                        list = list.mapIndexed { i, sc -> if (i == idx) sc.copy(visible = checked) else sc }
                                    }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = colors.border)
                Row(modifier = Modifier.fillMaxWidth().background(colors.surface).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(
                        onClick = { onSave(list); onDismiss() },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save Order", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}
