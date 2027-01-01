package org.openxtend.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.core.content.ContextCompat
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.openxtend.ai.JarvisDefaults
import org.openxtend.ai.JarvisLanguage
import org.openxtend.ai.JarvisMode
import org.openxtend.ai.JarvisPersona
import org.openxtend.ai.JarvisStore
import org.openxtend.ai.JarvisWebhook
import org.openxtend.service.WatchSyncService
import org.openxtend.ui.theme.AppTheme

@Composable
fun JarvisExtremeCard(
    onStatusFeedback: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val store = remember { JarvisStore(context) }
    val scope = rememberCoroutineScope()

    var expanded by remember { mutableStateOf(false) }
    var cfg by remember { mutableStateOf(store.loadConfig()) }
    var notes by remember { mutableStateOf(store.loadNotes()) }
    var modes by remember { mutableStateOf(store.loadModes()) }
    var webhooks by remember { mutableStateOf(store.loadWebhooks()) }

    var newNoteText by remember { mutableStateOf("") }
    var newHookName by remember { mutableStateOf("") }
    var newHookUrl by remember { mutableStateOf("") }
    var newHookMethod by remember { mutableStateOf("POST") }
    var newHookToken by remember { mutableStateOf("") }
    var showAddWebhook by remember { mutableStateOf(false) }
    var hasCalendarPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        )
    }
    val calendarPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCalendarPerm = granted
        onStatusFeedback(if (granted) "Calendar access granted." else "Calendar permission denied.")
    }

    fun updateCfg(updated: org.openxtend.ai.JarvisConfig) {
        cfg = updated
        store.saveConfig(updated)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
        shape = RoundedCornerShape(12.dp),
        border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.secondary.copy(alpha = 0.55f)))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AppTheme.colors.secondary, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "JARVIS EXTREME BRAIN",
                            color = AppTheme.colors.secondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        val badges = buildList {
                            add("26 TOOLS")
                            if (cfg.multiTurnEnabled) add("MEM")
                            if (cfg.offlineFastPathEnabled) add("FAST")
                            if (cfg.searchGroundingEnabled) add("SEARCH")
                            if (notes.isNotEmpty()) add("${notes.size} NOTES")
                            if (webhooks.isNotEmpty()) add("${webhooks.size} HOOKS")
                        }.joinToString(" • ")
                        Text(
                            text = badges,
                            color = AppTheme.colors.textSecondary,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(if (expanded) "Hide" else "Configure", color = AppTheme.colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Icon(
                        if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = AppTheme.colors.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Always-visible 1-tap Mode Macro strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                modes.forEach { mode ->
                    AssistChip(
                        onClick = {
                            scope.launch {
                                val svc = WatchSyncService.instance
                                if (svc != null) {
                                    onStatusFeedback(svc.executeModeByName(mode.name))
                                } else {
                                    onStatusFeedback("Connect watch service to run ${mode.name} mode.")
                                }
                            }
                        },
                        label = { Text(mode.name, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        leadingIcon = {
                            Icon(
                                when (mode.name.lowercase()) {
                                    "sleep" -> Icons.Default.Bedtime
                                    "focus" -> Icons.Default.CenterFocusStrong
                                    "gym" -> Icons.Default.FitnessCenter
                                    "morning" -> Icons.Default.WbSunny
                                    else -> Icons.Default.Bolt
                                },
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = AppTheme.colors.secondary
                            )
                        }
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(color = AppTheme.colors.border)

                    // Name & Persona
                    OutlinedTextField(
                        value = cfg.userName,
                        onValueChange = { updateCfg(cfg.copy(userName = it)) },
                        label = { Text("Your Name (optional)") },
                        placeholder = { Text("e.g. Vivek") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("PERSONA", color = AppTheme.colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        JarvisPersona.entries.forEach { p ->
                            FilterChip(
                                selected = cfg.persona == p,
                                onClick = { updateCfg(cfg.copy(persona = p)) },
                                label = { Text(p.label, fontSize = 11.sp) }
                            )
                        }
                    }
                    if (cfg.persona == JarvisPersona.CUSTOM) {
                        OutlinedTextField(
                            value = cfg.customPersonaPrompt,
                            onValueChange = { updateCfg(cfg.copy(customPersonaPrompt = it)) },
                            label = { Text("Custom Persona Prompt") },
                            placeholder = { Text("e.g. Speak like a concise pirate captain...") },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Text("LANGUAGE & LENGTH", color = AppTheme.colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        JarvisLanguage.entries.forEach { l ->
                            FilterChip(
                                selected = cfg.language == l,
                                onClick = { updateCfg(cfg.copy(language = l)) },
                                label = { Text(l.label, fontSize = 11.sp) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(25, 35, 60).forEach { w ->
                            FilterChip(
                                selected = cfg.maxWords == w,
                                onClick = { updateCfg(cfg.copy(maxWords = w)) },
                                label = { Text("≤${w}w", fontSize = 11.sp) }
                            )
                        }
                    }

                    // Intelligence Toggles
                    JarvisToggleRow("Multi-Turn Memory (3m thread)", cfg.multiTurnEnabled) {
                        updateCfg(cfg.copy(multiTurnEnabled = it))
                    }
                    if (cfg.multiTurnEnabled) {
                        OutlinedButton(
                            onClick = {
                                JarvisStore.conversationMemory.clear()
                                onStatusFeedback("Conversation memory cleared.")
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reset Chat Thread", fontSize = 11.sp)
                        }
                    }
                    JarvisToggleRow("Offline Fast-Path (0 API calls)", cfg.offlineFastPathEnabled) {
                        updateCfg(cfg.copy(offlineFastPathEnabled = it))
                    }
                    JarvisToggleRow("Google Search Grounding (live web)", cfg.searchGroundingEnabled) {
                        updateCfg(cfg.copy(searchGroundingEnabled = it))
                    }
                    JarvisToggleRow("7-Day Health Trend Context", cfg.includeHealthTrend) {
                        updateCfg(cfg.copy(includeHealthTrend = it))
                    }
                    JarvisToggleRow("Recent Notifications Digest", cfg.includeNotifications) {
                        updateCfg(cfg.copy(includeNotifications = it))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (!hasCalendarPerm) {
                                    calendarPermLauncher.launch(Manifest.permission.READ_CALENDAR)
                                } else {
                                    onStatusFeedback("Calendar access already granted.")
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (hasCalendarPerm) "Calendar OK" else "Grant Calendar", fontSize = 10.5.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.VolumeOff, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Silent Access", fontSize = 10.5.sp)
                        }
                    }
                    val hasOverlay = remember(expanded) {
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
                    }
                    OutlinedButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (hasOverlay) "Instant App Launch: Allowed" else "Allow Instant App Launch (Overlay)",
                            fontSize = 10.5.sp
                        )
                    }

                    HorizontalDivider(color = AppTheme.colors.border)

                    // Long-Term Memory Notes
                    Text(
                        "MEMORY BANK (${notes.size})",
                        color = AppTheme.colors.primary,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newNoteText,
                            onValueChange = { newNoteText = it },
                            placeholder = { Text("e.g. Parked at B2 / Coffee black", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (newNoteText.isNotBlank()) {
                                    store.addNote(newNoteText)
                                    notes = store.loadNotes()
                                    newNoteText = ""
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) { Text("Add", fontSize = 11.sp) }
                    }
                    notes.take(6).forEach { note ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "• ${note.text}",
                                color = AppTheme.colors.textPrimary,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    store.saveNotes(notes.filterNot { it.id == note.id })
                                    notes = store.loadNotes()
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Delete note", tint = AppTheme.colors.red, modifier = Modifier.size(14.dp))
                            }
                        }
                    }

                    HorizontalDivider(color = AppTheme.colors.border)

                    // Smart Home / PC Webhooks
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "SMART HOME WEBHOOKS (${webhooks.size})",
                            color = AppTheme.colors.primary,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = { showAddWebhook = !showAddWebhook },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text(if (showAddWebhook) "Close" else "+ Add", fontSize = 11.sp, color = AppTheme.colors.secondary)
                        }
                    }
                    if (showAddWebhook) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = newHookName,
                                onValueChange = { newHookName = it },
                                label = { Text("Trigger Name") },
                                placeholder = { Text("e.g. bedroom lights") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = newHookUrl,
                                onValueChange = { newHookUrl = it },
                                label = { Text("HTTP(S) URL") },
                                placeholder = { Text("https://ntfy.sh/my-topic") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("POST", "GET").forEach { m ->
                                    FilterChip(
                                        selected = newHookMethod == m,
                                        onClick = { newHookMethod = m },
                                        label = { Text(m, fontSize = 10.sp) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = newHookToken,
                                onValueChange = { newHookToken = it },
                                label = { Text("Bearer Token (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    if (newHookName.isNotBlank() && JarvisDefaults.isValidWebhookUrl(newHookUrl)) {
                                        val updated = webhooks + JarvisWebhook(
                                            name = newHookName.trim(),
                                            url = newHookUrl.trim(),
                                            method = newHookMethod,
                                            bearerToken = newHookToken.trim()
                                        )
                                        store.saveWebhooks(updated)
                                        webhooks = store.loadWebhooks()
                                        newHookName = ""
                                        newHookUrl = ""
                                        newHookToken = ""
                                        showAddWebhook = false
                                    } else {
                                        onStatusFeedback("Enter a trigger name and valid http(s):// URL.")
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Save Webhook", fontSize = 12.sp) }
                        }
                    }
                    webhooks.forEach { hook ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${hook.name} (${hook.method})", color = AppTheme.colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(hook.url.take(44), color = AppTheme.colors.textSecondary, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                            }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val svc = WatchSyncService.instance
                                        if (svc != null) {
                                            onStatusFeedback(svc.triggerWebhookByName(hook.name))
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) { Text("Test", fontSize = 10.sp) }
                            IconButton(
                                onClick = {
                                    store.saveWebhooks(webhooks.filterNot { it.id == hook.id })
                                    webhooks = store.loadWebhooks()
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete webhook", tint = AppTheme.colors.red, modifier = Modifier.size(14.dp))
                            }
                        }
                    }

                    Text(
                        text = "Safety: 03 27 (Factory Default), F0 01/02/03 (Reboot/Reset/Shutdown), 03 22 (Wrist L/R), 03 30 (Notifications), and Delete Watch Face remain permanently blocked from AI tools.",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 9.5.sp,
                        lineHeight = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun JarvisToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = AppTheme.colors.textPrimary, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
