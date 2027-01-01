package org.openxtend.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.openxtend.model.WatchInfo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DailyHealthSnapshot(
    val dateKey: String, // yyyy-MM-dd
    val steps: Int = 0,
    val calories: Int = 0,
    val distanceMeters: Int = 0,
    val activeMinutes: Int = 0,
    val standHours: Int = 0,
    val sleepMinutes: Int = 0,
    val lastHr: Int = 0,
    val lastSpo2: Int = 0,
    val lastStress: Int = 0,
    val lastHrTimeMs: Long = 0L,
    val lastSpo2TimeMs: Long = 0L,
    val lastStressTimeMs: Long = 0L,
    val hourlySteps: List<Int> = List(24) { 0 },
    val hrSamples: List<Int> = emptyList()
)

data class WorkoutRecord(
    val id: String,
    val type: String,
    val startedAtMs: Long,
    val durationSec: Int,
    val distanceMeters: Int,
    val calories: Int,
    val avgPaceSecPerKm: Int
)

data class UserProfile(
    val name: String = "Athlete",
    val heightCm: Int = 172,
    val weightKg: Int = 68,
    val age: Int = 25,
    val strideCm: Int = 72,
    val calorieGoal: Int = 500,
    val activeMinGoal: Int = 30,
    val standHourGoal: Int = 12,
    val sleepGoalMin: Int = 480
)

data class WatchShortcutItem(
    val id: String,
    val title: String,
    val visible: Boolean
)

data class AchievementBadge(
    val id: String,
    val title: String,
    val subtitle: String,
    val unlocked: Boolean
)

/**
 * Estimates **active** (Move) calories from steps & body weight.
 * Hardware note (boAt Xtend / iDO `0x02 0xA0`): the watch's raw `calories` field includes
 * resting **BMR accrued since midnight** (e.g. `603 kcal` at 08:57 AM with `0` steps = ~67 kcal/h),
 * so feeding it straight into a `500 kcal Move` ring falsely fills the ring before walking.
 */
fun estimateActiveCalories(steps: Int, weightKg: Int = 68): Int {
    if (steps <= 0) return 0
    return (steps * 0.04f * (weightKg.coerceIn(30, 180) / 70f)).toInt().coerceAtLeast(1)
}

data class UltimateWatchExtras(
    val hrWarningEnabled: Boolean = false,
    val hrWarningThresholdBpm: Int = 165,
    val autoBrightnessEnabled: Boolean = false,
    val brightnessLevel: Int = 3, // 1..5
    val autoSportsEnabled: Boolean = false,
    val callAlertsEnabled: Boolean = true,
    val musicMetaSyncEnabled: Boolean = true,
    val watchNickname: String = "boAt Xtend",
    val deviceLanguage: String = "English",
    val trainingType: String = "Outdoor Run",
    val hiddenDashboardCards: Set<String> = emptySet(),
    val customFacesDesigned: Int = 0,
    val aiQueriesCount: Int = 0
)

/**
 * Local persistence for boAt Wave-equivalent health history, 24h step bars, workouts,
 * user profile/goals, badges/streaks, watch shortcut cards order, and extra settings.
 */
class HealthHistoryRepository(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun todayKey(): String = dateFmt.format(Date())

    fun recordLiveTelemetry(info: WatchInfo, nowMs: Long = System.currentTimeMillis()) {
        if (info.liveSteps <= 0 && info.liveHeartRate <= 0 && info.liveSpo2 <= 0 &&
            info.liveStress <= 0 && info.sleepMinutes <= 0
        ) return

        val key = dateFmt.format(Date(nowMs))
        val map = loadHistoryMap().toMutableMap()
        val existing = map[key] ?: DailyHealthSnapshot(dateKey = key)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)

        val hourly = existing.hourlySteps.toMutableList()
        val deltaSteps = (info.liveSteps - existing.steps).coerceAtLeast(0)
        if (deltaSteps > 0) {
            hourly[hour] = hourly[hour] + deltaSteps
        }
        val activeMin = maxOf(existing.activeMinutes, info.liveSteps / 110)
        val standHrs = maxOf(existing.standHours, hourly.count { it >= 80 })
        val hrSamples = if (info.liveHeartRate > 0) {
            (existing.hrSamples + info.liveHeartRate).takeLast(24)
        } else existing.hrSamples

        val updated = existing.copy(
            steps = maxOf(existing.steps, info.liveSteps),
            calories = maxOf(existing.calories, info.liveCalories),
            distanceMeters = maxOf(existing.distanceMeters, info.liveDistanceMeters),
            activeMinutes = activeMin,
            standHours = standHrs,
            sleepMinutes = maxOf(existing.sleepMinutes, info.sleepMinutes),
            lastHr = if (info.liveHeartRate > 0) info.liveHeartRate else existing.lastHr,
            lastSpo2 = if (info.liveSpo2 > 0) info.liveSpo2 else existing.lastSpo2,
            lastStress = if (info.liveStress > 0) info.liveStress else existing.lastStress,
            lastHrTimeMs = if (info.liveHeartRate > 0) nowMs else existing.lastHrTimeMs,
            lastSpo2TimeMs = if (info.liveSpo2 > 0) nowMs else existing.lastSpo2TimeMs,
            lastStressTimeMs = if (info.liveStress > 0) nowMs else existing.lastStressTimeMs,
            hourlySteps = hourly,
            hrSamples = hrSamples
        )
        map[key] = updated
        // Keep last 45 days
        val trimmed = map.entries.sortedByDescending { it.key }.take(45).associate { it.key to it.value }
        saveHistoryMap(trimmed)
    }

    fun getToday(): DailyHealthSnapshot = loadHistoryMap()[todayKey()] ?: DailyHealthSnapshot(dateKey = todayKey())

    fun getRecentDays(days: Int = 7): List<DailyHealthSnapshot> {
        val map = loadHistoryMap()
        val cal = Calendar.getInstance()
        val list = mutableListOf<DailyHealthSnapshot>()
        for (i in (days - 1) downTo 0) {
            val c = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -i) }
            val k = dateFmt.format(c.time)
            list.add(map[k] ?: DailyHealthSnapshot(dateKey = k))
        }
        return list
    }

    fun loadWorkouts(): List<WorkoutRecord> = runCatching {
        val raw = prefs.getString(KEY_WORKOUTS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            WorkoutRecord(
                id = o.optString("id"),
                type = o.optString("type"),
                startedAtMs = o.optLong("startedAtMs"),
                durationSec = o.optInt("durationSec"),
                distanceMeters = o.optInt("distanceMeters"),
                calories = o.optInt("calories"),
                avgPaceSecPerKm = o.optInt("avgPaceSecPerKm")
            )
        }.sortedByDescending { it.startedAtMs }
    }.getOrDefault(emptyList())

    fun saveWorkout(record: WorkoutRecord) {
        val next = (listOf(record) + loadWorkouts()).take(60)
        val arr = JSONArray()
        next.forEach { w ->
            arr.put(
                JSONObject()
                    .put("id", w.id)
                    .put("type", w.type)
                    .put("startedAtMs", w.startedAtMs)
                    .put("durationSec", w.durationSec)
                    .put("distanceMeters", w.distanceMeters)
                    .put("calories", w.calories)
                    .put("avgPaceSecPerKm", w.avgPaceSecPerKm)
            )
        }
        prefs.edit().putString(KEY_WORKOUTS, arr.toString()).apply()
    }

    fun loadProfile(): UserProfile = runCatching {
        val raw = prefs.getString(KEY_PROFILE, null) ?: return UserProfile()
        val o = JSONObject(raw)
        UserProfile(
            name = o.optString("name", "Athlete"),
            heightCm = o.optInt("heightCm", 172),
            weightKg = o.optInt("weightKg", 68),
            age = o.optInt("age", 25),
            strideCm = o.optInt("strideCm", 72),
            calorieGoal = o.optInt("calorieGoal", 500),
            activeMinGoal = o.optInt("activeMinGoal", 30),
            standHourGoal = o.optInt("standHourGoal", 12),
            sleepGoalMin = o.optInt("sleepGoalMin", 480)
        )
    }.getOrDefault(UserProfile())

    fun saveProfile(p: UserProfile) {
        val o = JSONObject()
            .put("name", p.name)
            .put("heightCm", p.heightCm)
            .put("weightKg", p.weightKg)
            .put("age", p.age)
            .put("strideCm", p.strideCm)
            .put("calorieGoal", p.calorieGoal)
            .put("activeMinGoal", p.activeMinGoal)
            .put("standHourGoal", p.standHourGoal)
            .put("sleepGoalMin", p.sleepGoalMin)
        prefs.edit().putString(KEY_PROFILE, o.toString()).apply()
    }

    fun loadShortcuts(): List<WatchShortcutItem> = runCatching {
        val raw = prefs.getString(KEY_SHORTCUTS, null) ?: return DEFAULT_SHORTCUTS
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            WatchShortcutItem(o.optString("id"), o.optString("title"), o.optBoolean("visible", true))
        }.ifEmpty { DEFAULT_SHORTCUTS }
    }.getOrDefault(DEFAULT_SHORTCUTS)

    fun saveShortcuts(items: List<WatchShortcutItem>) {
        val arr = JSONArray()
        items.forEach { it ->
            arr.put(JSONObject().put("id", it.id).put("title", it.title).put("visible", it.visible))
        }
        prefs.edit().putString(KEY_SHORTCUTS, arr.toString()).apply()
    }

    fun loadExtras(): UltimateWatchExtras = runCatching {
        val raw = prefs.getString(KEY_EXTRAS, null) ?: return UltimateWatchExtras()
        val o = JSONObject(raw)
        val hiddenArr = o.optJSONArray("hiddenDashboardCards")
        val hidden = mutableSetOf<String>()
        if (hiddenArr != null) {
            for (i in 0 until hiddenArr.length()) hidden.add(hiddenArr.optString(i))
        }
        UltimateWatchExtras(
            hrWarningEnabled = o.optBoolean("hrWarningEnabled", false),
            hrWarningThresholdBpm = o.optInt("hrWarningThresholdBpm", 165),
            autoBrightnessEnabled = o.optBoolean("autoBrightnessEnabled", false),
            brightnessLevel = o.optInt("brightnessLevel", 3).coerceIn(1, 5),
            autoSportsEnabled = o.optBoolean("autoSportsEnabled", false),
            callAlertsEnabled = o.optBoolean("callAlertsEnabled", true),
            musicMetaSyncEnabled = o.optBoolean("musicMetaSyncEnabled", true),
            watchNickname = o.optString("watchNickname", "boAt Xtend"),
            deviceLanguage = o.optString("deviceLanguage", "English"),
            trainingType = o.optString("trainingType", "Outdoor Run"),
            hiddenDashboardCards = hidden,
            customFacesDesigned = o.optInt("customFacesDesigned", 0),
            aiQueriesCount = o.optInt("aiQueriesCount", 0)
        )
    }.getOrDefault(UltimateWatchExtras())

    fun saveExtras(e: UltimateWatchExtras) {
        val hiddenArr = JSONArray()
        e.hiddenDashboardCards.forEach { hiddenArr.put(it) }
        val o = JSONObject()
            .put("hrWarningEnabled", e.hrWarningEnabled)
            .put("hrWarningThresholdBpm", e.hrWarningThresholdBpm)
            .put("autoBrightnessEnabled", e.autoBrightnessEnabled)
            .put("brightnessLevel", e.brightnessLevel)
            .put("autoSportsEnabled", e.autoSportsEnabled)
            .put("callAlertsEnabled", e.callAlertsEnabled)
            .put("musicMetaSyncEnabled", e.musicMetaSyncEnabled)
            .put("watchNickname", e.watchNickname)
            .put("deviceLanguage", e.deviceLanguage)
            .put("trainingType", e.trainingType)
            .put("hiddenDashboardCards", hiddenArr)
            .put("customFacesDesigned", e.customFacesDesigned)
            .put("aiQueriesCount", e.aiQueriesCount)
        prefs.edit().putString(KEY_EXTRAS, o.toString()).apply()
    }

    fun incrementFacesDesigned() {
        val e = loadExtras()
        saveExtras(e.copy(customFacesDesigned = e.customFacesDesigned + 1))
    }

    fun computeBadges(stepGoal: Int): List<AchievementBadge> {
        val days = getRecentDays(21)
        val workouts = loadWorkouts()
        val extras = loadExtras()
        val today = getToday()
        val activeStreak = computeStepStreak(days, minSteps = 1000)
        return listOf(
            AchievementBadge("first_sync", "First Link", "Synced watch data", days.any { it.steps > 0 || it.lastHr > 0 }),
            AchievementBadge("5k_day", "5K Walker", "5,000+ steps in a day", days.any { it.steps >= 5000 } || today.steps >= 5000),
            AchievementBadge("goal_hit", "Goal Crusher", "Hit daily step goal", days.any { it.steps >= stepGoal }),
            AchievementBadge("streak_7", "7-Day Streak", "7 active days in a row", activeStreak >= 7),
            AchievementBadge("streak_21", "21-Day Habit", "21 active days in a row", activeStreak >= 21),
            AchievementBadge("workout_1", "First Workout", "Logged a training session", workouts.isNotEmpty()),
            AchievementBadge("designer", "Dial Creator", "Built a custom watch face", extras.customFacesDesigned > 0)
        )
    }

    fun computeStepStreak(days: List<DailyHealthSnapshot>, minSteps: Int = 1000): Int {
        var streak = 0
        for (d in days.reversed()) {
            if (d.steps >= minSteps) streak++ else break
        }
        return streak
    }

    fun exportBackupJson(): String = JSONObject()
        .put("profile", prefs.getString(KEY_PROFILE, "{}"))
        .put("shortcuts", prefs.getString(KEY_SHORTCUTS, "[]"))
        .put("extras", prefs.getString(KEY_EXTRAS, "{}"))
        .put("history", prefs.getString(KEY_HISTORY, "{}"))
        .put("workouts", prefs.getString(KEY_WORKOUTS, "[]"))
        .toString()

    fun importBackupJson(raw: String): Result<Unit> = runCatching {
        val o = JSONObject(raw)
        prefs.edit()
            .putString(KEY_PROFILE, o.optString("profile", "{}"))
            .putString(KEY_SHORTCUTS, o.optString("shortcuts", "[]"))
            .putString(KEY_EXTRAS, o.optString("extras", "{}"))
            .putString(KEY_HISTORY, o.optString("history", "{}"))
            .putString(KEY_WORKOUTS, o.optString("workouts", "[]"))
            .apply()
    }

    fun buildHealthReportText(stepGoal: Int): String {
        val p = loadProfile()
        val days = getRecentDays(7)
        val totalSteps = days.sumOf { it.steps }
        val avgSteps = totalSteps / 7
        val totalKcal = days.sumOf { it.calories }
        val workouts = loadWorkouts().take(5)
        return buildString {
            appendLine("OpenXtend 7-Day Health Report (${p.name})")
            appendLine("Total Steps: $totalSteps (avg $avgSteps/day, goal $stepGoal)")
            appendLine("Total Calories: $totalKcal kcal • Recent Workouts: ${workouts.size}")
            days.forEach { d ->
                appendLine("${d.dateKey}: ${d.steps} steps | ${d.calories} kcal | HR=${if (d.lastHr > 0) "${d.lastHr}" else "--"} | SpO2=${if (d.lastSpo2 > 0) "${d.lastSpo2}%" else "--"}")
            }
        }
    }

    private fun loadHistoryMap(): Map<String, DailyHealthSnapshot> = runCatching {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyMap()
        val obj = JSONObject(raw)
        val out = linkedMapOf<String, DailyHealthSnapshot>()
        obj.keys().forEach { k ->
            val o = obj.optJSONObject(k) ?: return@forEach
            val hArr = o.optJSONArray("hourlySteps")
            val hourly = MutableList(24) { idx -> hArr?.optInt(idx, 0) ?: 0 }
            val sArr = o.optJSONArray("hrSamples")
            val samples = if (sArr != null) (0 until sArr.length()).map { sArr.optInt(it) } else emptyList()
            out[k] = DailyHealthSnapshot(
                dateKey = k,
                steps = o.optInt("steps"),
                calories = o.optInt("calories"),
                distanceMeters = o.optInt("distanceMeters"),
                activeMinutes = o.optInt("activeMinutes"),
                standHours = o.optInt("standHours"),
                sleepMinutes = o.optInt("sleepMinutes"),
                lastHr = o.optInt("lastHr"),
                lastSpo2 = o.optInt("lastSpo2"),
                lastStress = o.optInt("lastStress"),
                lastHrTimeMs = o.optLong("lastHrTimeMs"),
                lastSpo2TimeMs = o.optLong("lastSpo2TimeMs"),
                lastStressTimeMs = o.optLong("lastStressTimeMs"),
                hourlySteps = hourly,
                hrSamples = samples
            )
        }
        out
    }.getOrDefault(emptyMap())

    private fun saveHistoryMap(map: Map<String, DailyHealthSnapshot>) {
        val root = JSONObject()
        map.forEach { (k, d) ->
            val hArr = JSONArray(); d.hourlySteps.forEach { hArr.put(it) }
            val sArr = JSONArray(); d.hrSamples.forEach { sArr.put(it) }
            root.put(
                k,
                JSONObject()
                    .put("steps", d.steps)
                    .put("calories", d.calories)
                    .put("distanceMeters", d.distanceMeters)
                    .put("activeMinutes", d.activeMinutes)
                    .put("standHours", d.standHours)
                    .put("sleepMinutes", d.sleepMinutes)
                    .put("lastHr", d.lastHr)
                    .put("lastSpo2", d.lastSpo2)
                    .put("lastStress", d.lastStress)
                    .put("lastHrTimeMs", d.lastHrTimeMs)
                    .put("lastSpo2TimeMs", d.lastSpo2TimeMs)
                    .put("lastStressTimeMs", d.lastStressTimeMs)
                    .put("hourlySteps", hArr)
                    .put("hrSamples", sArr)
            )
        }
        prefs.edit().putString(KEY_HISTORY, root.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "openxtend_health_history"
        private const val KEY_HISTORY = "daily_history_json"
        private const val KEY_WORKOUTS = "workouts_json"
        private const val KEY_PROFILE = "user_profile_json"
        private const val KEY_SHORTCUTS = "watch_shortcuts_json"
        private const val KEY_EXTRAS = "ultimate_extras_json"

        val DEFAULT_SHORTCUTS: List<WatchShortcutItem> = listOf(
            WatchShortcutItem("health", "Health Data", true),
            WatchShortcutItem("hr", "HR", true),
            WatchShortcutItem("stress", "Stress", true),
            WatchShortcutItem("spo2", "SpO2", true),
            WatchShortcutItem("workout", "Last training", true),
            WatchShortcutItem("alexa", "Alexa / Gemini", true),
            WatchShortcutItem("music", "Music Control", false),
            WatchShortcutItem("weather", "Weather", false)
        )
    }
}
