package org.openxtend.ui.screens

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.openxtend.model.NotificationApp
import org.openxtend.service.NotificationCollectorService
import org.openxtend.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NotificationsScreen(
    isConnected: Boolean,
    onSendTestNotification: (app: NotificationApp) -> Unit,
    enabledApps: Set<NotificationApp> = NotificationApp.values().toSet(),
    onToggleApp: (NotificationApp, Boolean) -> Unit = { _, _ -> },
    onTestCallAlert: () -> Unit = {},
    onDismissCallAlert: () -> Unit = {},
    onClearHistory: () -> Unit = {},
    recentNotifications: List<NotificationCollectorService.ForwardedNotification> = emptyList(),
    isDndActive: Boolean = false
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasListenerAccess by remember {
        mutableStateOf(isNotificationListenerEnabled(context.packageName, context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasListenerAccess = isNotificationListenerEnabled(context.packageName, context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val allApps = remember { NotificationApp.values().toList() }
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "NOTIFICATION BRIDGE",
                color = AppTheme.colors.primary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }

        // DND Active Warning Banner
        if (isDndActive) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AppTheme.colors.red.copy(alpha = 0.12f)),
                    border = BorderStroke(1.dp, AppTheme.colors.red.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DoNotDisturbOn,
                            contentDescription = null,
                            tint = AppTheme.colors.red,
                            modifier = Modifier.size(24.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DO NOT DISTURB ACTIVE",
                                color = AppTheme.colors.red,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Incoming notifications are currently suppressed and will not be forwarded to the watch.",
                                color = AppTheme.colors.textPrimary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        // Permission Card with Live Status Badge
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                border = BorderStroke(1.dp, AppTheme.colors.border),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ANDROID ACCESS PERMISSION",
                            color = AppTheme.colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )

                        val badgeColor = if (hasListenerAccess) AppTheme.colors.secondary else AppTheme.colors.red
                        val badgeLabel = if (hasListenerAccess) "GRANTED" else "REQUIRED"
                        Surface(
                            color = badgeColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (hasListenerAccess) Icons.Default.CheckCircle else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = badgeLabel,
                                    color = badgeColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "To forward WhatsApp, SMS, Telegram, and Calls to your watch without third-party cloud servers, grant Notification Listener permission.",
                        color = AppTheme.colors.textPrimary,
                        fontSize = 13.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            context.startActivity(intent)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (hasListenerAccess) AppTheme.colors.surface else AppTheme.colors.primary,
                            contentColor = if (hasListenerAccess) AppTheme.colors.primary else AppTheme.colors.background
                        ),
                        border = if (hasListenerAccess) BorderStroke(1.dp, AppTheme.colors.border) else null,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (hasListenerAccess) "Manage Notification Settings" else "Open Notification Settings",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Test Pipeline Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                border = BorderStroke(1.dp, AppTheme.colors.border),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "TEST NOTIFICATION PIPELINE",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Send synthetic BLE packets (CMD 0x05) or incoming call alerts to verify watch rendering & vibration:",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 13.sp
                    )

                    if (!isConnected) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Connect your boAt Xtend to enable test alerts.",
                            color = AppTheme.colors.red,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TestAlertButton(
                            label = "WhatsApp",
                            icon = Icons.Default.Chat,
                            tint = AppTheme.colors.secondary,
                            enabled = isConnected,
                            onClick = { onSendTestNotification(NotificationApp.WHATSAPP) },
                            modifier = Modifier.weight(1f)
                        )
                        TestAlertButton(
                            label = "SMS",
                            icon = Icons.Default.Sms,
                            tint = AppTheme.colors.primary,
                            enabled = isConnected,
                            onClick = { onSendTestNotification(NotificationApp.SMS) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TestAlertButton(
                            label = "Telegram",
                            icon = Icons.Default.Send,
                            tint = AppTheme.colors.primary,
                            enabled = isConnected,
                            onClick = { onSendTestNotification(NotificationApp.TELEGRAM) },
                            modifier = Modifier.weight(1f)
                        )
                        TestAlertButton(
                            label = "Instagram",
                            icon = Icons.Default.PhotoCamera,
                            tint = AppTheme.colors.secondary,
                            enabled = isConnected,
                            onClick = { onSendTestNotification(NotificationApp.INSTAGRAM) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TestAlertButton(
                            label = "Test Call Alert",
                            icon = Icons.Default.Call,
                            tint = AppTheme.colors.secondary,
                            enabled = isConnected,
                            onClick = onTestCallAlert,
                            modifier = Modifier.weight(1f)
                        )
                        TestAlertButton(
                            label = "Dismiss Call",
                            icon = Icons.Default.CallEnd,
                            tint = AppTheme.colors.red,
                            enabled = isConnected,
                            onClick = onDismissCallAlert,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Per-App Filter Toggles Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                border = BorderStroke(1.dp, AppTheme.colors.border),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PER-APP FILTERS",
                            color = AppTheme.colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "${enabledApps.size}/${allApps.size} ON",
                            color = AppTheme.colors.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    allApps.forEachIndexed { index, app ->
                        val isEnabled = enabledApps.contains(app)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = appIcon(app),
                                    contentDescription = null,
                                    tint = if (isEnabled) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = app.title,
                                        color = if (isEnabled) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Watch icon ID ${app.typeId}",
                                        color = AppTheme.colors.textSecondary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            Switch(
                                checked = isEnabled,
                                onCheckedChange = { checked -> onToggleApp(app, checked) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = AppTheme.colors.background,
                                    checkedTrackColor = AppTheme.colors.primary,
                                    uncheckedThumbColor = AppTheme.colors.textSecondary,
                                    uncheckedTrackColor = AppTheme.colors.border
                                )
                            )
                        }
                        if (index < allApps.lastIndex) {
                            HorizontalDivider(
                                color = AppTheme.colors.border,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Recent Forwarded Notifications Log Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                border = BorderStroke(1.dp, AppTheme.colors.border),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "RECENT FORWARDED LOG",
                            color = AppTheme.colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${recentNotifications.size}/25",
                                color = AppTheme.colors.textSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (recentNotifications.isNotEmpty()) {
                                TextButton(
                                    onClick = onClearHistory,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("Clear", color = AppTheme.colors.red, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (recentNotifications.isEmpty()) {
                        Surface(
                            color = AppTheme.colors.surface,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, AppTheme.colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NotificationsNone,
                                    contentDescription = null,
                                    tint = AppTheme.colors.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "No notifications forwarded yet in this session.",
                                    color = AppTheme.colors.textSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    } else {
                        recentNotifications.forEachIndexed { index, entry ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = AppTheme.colors.primary.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(4.dp)
                                    ) {
                                        Text(
                                            text = entry.appName,
                                            color = AppTheme.colors.primary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = timeFormatter.format(Date(entry.timestampMs)),
                                        color = AppTheme.colors.textSecondary,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                if (entry.title.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = entry.title,
                                        color = AppTheme.colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (entry.text.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = entry.text,
                                        color = AppTheme.colors.textSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (index < recentNotifications.lastIndex) {
                                HorizontalDivider(
                                    color = AppTheme.colors.border,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TestAlertButton(
    label: String,
    icon: ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = tint.copy(alpha = 0.16f),
            contentColor = tint,
            disabledContainerColor = AppTheme.colors.surface,
            disabledContentColor = AppTheme.colors.textSecondary
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) tint.copy(alpha = 0.35f) else AppTheme.colors.border
        ),
        shape = RoundedCornerShape(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun isNotificationListenerEnabled(packageName: String, context: android.content.Context): Boolean {
    return NotificationManagerCompat.getEnabledListenerPackages(context).contains(packageName)
}

private fun appIcon(app: NotificationApp): ImageVector = when (app) {
    NotificationApp.SMS -> Icons.Default.Sms
    NotificationApp.EMAIL -> Icons.Default.Email
    NotificationApp.WECHAT -> Icons.Default.Forum
    NotificationApp.SNAPCHAT -> Icons.Default.AutoAwesome
    NotificationApp.FACEBOOK -> Icons.Default.Public
    NotificationApp.TWITTER -> Icons.Default.AlternateEmail
    NotificationApp.WHATSAPP -> Icons.Default.Chat
    NotificationApp.MESSENGER -> Icons.Default.Message
    NotificationApp.INSTAGRAM -> Icons.Default.PhotoCamera
    NotificationApp.LINKEDIN -> Icons.Default.Work
    NotificationApp.CALENDAR -> Icons.Default.CalendarToday
    NotificationApp.SKYPE -> Icons.Default.VideoCall
    NotificationApp.TELEGRAM -> Icons.Default.Send
    NotificationApp.GENERIC -> Icons.Default.Notifications
}
