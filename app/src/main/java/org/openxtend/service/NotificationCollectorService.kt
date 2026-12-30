package org.openxtend.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.openxtend.model.ConnectionStatus
import org.openxtend.model.NotificationApp

class NotificationCollectorService : NotificationListenerService() {

    data class ForwardedNotification(
        val timestampMs: Long,
        val appName: String,
        val title: String,
        val text: String
    )

    companion object {
        private const val TAG = "NotificationCollector"
        private const val DEDUP_WINDOW_MS = 3_000L
        private const val DEDUP_PRUNE_AGE_MS = 10_000L
        private const val MAX_RECENT_NOTIFICATIONS = 25

        private val _recentNotifications = MutableStateFlow<List<ForwardedNotification>>(emptyList())
        val recentNotifications: StateFlow<List<ForwardedNotification>> = _recentNotifications.asStateFlow()

        @Volatile
        var isAppAllowed: ((NotificationApp) -> Boolean)? = null

        @Volatile
        var isDndActive: (() -> Boolean)? = null

        private val dedupLock = Any()
        private val recentFingerprints = HashMap<String, Long>()

        fun recordForwardedNotification(appName: String, title: String, text: String, timestampMs: Long = System.currentTimeMillis()) {
            val entry = ForwardedNotification(
                timestampMs = timestampMs,
                appName = appName,
                title = title,
                text = text
            )
            _recentNotifications.update { current ->
                (listOf(entry) + current).take(MAX_RECENT_NOTIFICATIONS)
            }
        }

        fun clearRecentNotifications() {
            _recentNotifications.value = emptyList()
        }

        private fun isDuplicateAndRecord(pkg: String, title: String, text: String, nowMs: Long): Boolean {
            val key = "$pkg\u0000$title\u0000$text"
            synchronized(dedupLock) {
                if (recentFingerprints.size > 64) {
                    val iterator = recentFingerprints.entries.iterator()
                    while (iterator.hasNext()) {
                        if (nowMs - iterator.next().value > DEDUP_PRUNE_AGE_MS) {
                            iterator.remove()
                        }
                    }
                }
                val previous = recentFingerprints[key]
                if (previous != null && nowMs - previous < DEDUP_WINDOW_MS) {
                    return true
                }
                recentFingerprints[key] = nowMs
                return false
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return

        val packageName = sbn.packageName ?: return
        if (packageName == this.packageName) return

        val extras = sbn.notification?.extras ?: return

        // Skip ongoing/foreground service and group-summary notifications
        val flags = sbn.notification.flags
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        ) return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val linesText = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
            ?.joinToString(" • ")
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: bigText?.takeIf { it.isNotEmpty() }
            ?: linesText.orEmpty()

        if (title.isBlank() && text.isBlank()) return

        val nowMs = System.currentTimeMillis()
        if (isDuplicateAndRecord(packageName, title, text, nowMs)) {
            Log.d(TAG, "Skipping duplicate notification within ${DEDUP_WINDOW_MS}ms: [$packageName] $title")
            return
        }

        if (isDndActive?.invoke() == true) {
            Log.d(TAG, "DND active; suppressing notification: [$packageName] $title")
            return
        }

        val app = mapPackageToApp(packageName)
        if (isAppAllowed?.invoke(app) == false) {
            Log.d(TAG, "App filter blocked ${app.title} ($packageName)")
            return
        }

        Log.d(TAG, "Forwarding notification: [$packageName -> ${app.title}] $title: $text (type=${app.typeId})")

        val bleManager = WatchSyncService.instance?.bleManager ?: return
        if (bleManager.connectionStatus.value != ConnectionStatus.CONNECTED) {
            Log.d(TAG, "Watch disconnected; skipping notification [$packageName] $title")
            return
        }
        bleManager.pushNotification(app.typeId, title, text)
        recordForwardedNotification(
            appName = app.title,
            title = title,
            text = text,
            timestampMs = nowMs
        )
    }

    private fun mapPackageToApp(pkg: String): NotificationApp {
        val lower = pkg.lowercase()
        return when {
            lower.contains("whatsapp") -> NotificationApp.WHATSAPP
            lower.contains("telegram") || lower.contains("challegram") -> NotificationApp.TELEGRAM
            lower.contains("tencent.mm") || lower.contains("wechat") || lower.contains("weixin") -> NotificationApp.WECHAT
            lower.contains("snapchat") -> NotificationApp.SNAPCHAT
            lower.contains("facebook.orca") || lower.contains("facebook.mlite") -> NotificationApp.MESSENGER
            lower.contains("facebook") -> NotificationApp.FACEBOOK
            lower.contains("instagram") -> NotificationApp.INSTAGRAM
            lower.contains("linkedin") -> NotificationApp.LINKEDIN
            lower.contains("skype") -> NotificationApp.SKYPE
            lower.contains("calendar") || lower.contains(".ical") -> NotificationApp.CALENDAR
            lower.contains("twitter") || lower == "com.x.android" || lower.endsWith(".x.android") -> NotificationApp.TWITTER
            lower.contains("gmail") ||
                lower.contains(".email") ||
                lower.contains(".mail") ||
                lower.contains("outlook") ||
                lower.contains("thunderbird") ||
                lower.contains("protonmail") ||
                lower.contains("fsck.k9") -> NotificationApp.EMAIL
            lower.contains("messaging") ||
                lower.contains("mms") ||
                lower.contains(".sms") ||
                lower.startsWith("sms.") ||
                lower.contains("google.android.apps.messaging") -> NotificationApp.SMS
            else -> NotificationApp.GENERIC
        }
    }
}
