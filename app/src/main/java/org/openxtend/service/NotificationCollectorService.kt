package org.openxtend.service

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.openxtend.data.WatchSettingsRepository
import org.openxtend.model.ConnectionStatus
import org.openxtend.model.NotificationApp

class NotificationCollectorService : NotificationListenerService() {

    data class ForwardedNotification(
        val timestampMs: Long,
        val appName: String,
        val title: String,
        val text: String
    )

    data class ReplyTarget(
        val timestampMs: Long,
        val appName: String,
        val sender: String,
        val packageName: String,
        val pendingIntent: PendingIntent,
        val remoteInput: RemoteInput
    )

    companion object {
        private const val TAG = "NotificationCollector"
        private const val DEDUP_WINDOW_MS = 3_000L
        private const val DEDUP_PRUNE_AGE_MS = 10_000L
        private const val MAX_RECENT_NOTIFICATIONS = 25
        private const val MAX_REPLY_TARGETS = 10

        private val _recentNotifications = MutableStateFlow<List<ForwardedNotification>>(emptyList())
        val recentNotifications: StateFlow<List<ForwardedNotification>> = _recentNotifications.asStateFlow()

        private val replyTargetsLock = Any()
        private val replyTargets = mutableListOf<ReplyTarget>()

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
            WatchSettingsRepository.recordNotification(appName, title, text, timestampMs)
        }

        fun clearRecentNotifications() {
            _recentNotifications.value = emptyList()
            WatchSettingsRepository.clearNotificationHistory()
            synchronized(replyTargetsLock) {
                replyTargets.clear()
            }
        }

        private fun recordReplyTarget(target: ReplyTarget) {
            synchronized(replyTargetsLock) {
                replyTargets.removeAll { it.packageName == target.packageName && it.sender.equals(target.sender, ignoreCase = true) }
                replyTargets.add(0, target)
                while (replyTargets.size > MAX_REPLY_TARGETS) {
                    replyTargets.removeAt(replyTargets.lastIndex)
                }
            }
        }

        fun sendQuickReply(context: Context, message: String, senderHint: String = ""): String {
            val cleanMsg = message.trim()
            if (cleanMsg.isEmpty()) return "Reply message was empty."
            val target = synchronized(replyTargetsLock) {
                if (senderHint.isBlank()) {
                    replyTargets.firstOrNull()
                } else {
                    val hint = senderHint.trim()
                    replyTargets.firstOrNull {
                        it.sender.contains(hint, ignoreCase = true) ||
                            it.appName.contains(hint, ignoreCase = true)
                    }
                }
            } ?: return if (senderHint.isBlank()) {
                "No replyable notification found."
            } else {
                "No replyable message from '$senderHint'."
            }

            return try {
                val fillIn = Intent()
                val bundle = Bundle().apply {
                    putCharSequence(target.remoteInput.resultKey, cleanMsg)
                }
                RemoteInput.addResultsToIntent(arrayOf(target.remoteInput), fillIn, bundle)
                target.pendingIntent.send(context, 0, fillIn)
                "Replied to ${target.sender.ifBlank { target.appName }}: $cleanMsg"
            } catch (e: Exception) {
                "Couldn't send reply: ${e.message?.take(40) ?: "expired"}"
            }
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

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return

        val flags = notification.flags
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

        val app = mapPackageToApp(packageName)

        // Capture RemoteInput for native quick-reply (WhatsApp, Telegram, SMS, Signal, etc.)
        notification.actions?.firstOrNull { action ->
            action.actionIntent != null && !action.remoteInputs.isNullOrEmpty()
        }?.let { action ->
            val ri = action.remoteInputs?.firstOrNull()
            val pendingIntent = action.actionIntent
            if (ri != null && pendingIntent != null) {
                recordReplyTarget(
                    ReplyTarget(
                        timestampMs = nowMs,
                        appName = app.title,
                        sender = title,
                        packageName = packageName,
                        pendingIntent = pendingIntent,
                        remoteInput = ri
                    )
                )
            }
        }

        // Always record into recent history so JARVIS "Any messages?" works reliably
        recordForwardedNotification(
            appName = app.title,
            title = title,
            text = text,
            timestampMs = nowMs
        )

        if (isDndActive?.invoke() == true) {
            Log.d(TAG, "DND active; suppressing watch forward: [$packageName] $title")
            return
        }

        if (isAppAllowed?.invoke(app) == false) {
            Log.d(TAG, "App filter blocked ${app.title} ($packageName)")
            return
        }

        Log.d(TAG, "Forwarding notification: [$packageName -> ${app.title}] $title: $text (type=${app.typeId})")

        val bleManager = WatchSyncService.instance?.bleManager ?: return
        if (bleManager.connectionStatus.value != ConnectionStatus.CONNECTED) {
            Log.d(TAG, "Watch disconnected; skipping BLE push [$packageName] $title")
            return
        }
        bleManager.pushNotification(app.typeId, title, text)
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
