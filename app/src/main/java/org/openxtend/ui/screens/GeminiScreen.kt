package org.openxtend.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.openxtend.ai.GeminiService
import org.openxtend.model.AudioDecodeMode
import org.openxtend.model.AudioPacketSource
import org.openxtend.model.AudioStreamState
import org.openxtend.model.WatchAudioDebugState
import org.openxtend.model.WatchInfo
import org.openxtend.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GeminiScreen(
    isConnected: Boolean,
    watchInfo: WatchInfo = WatchInfo(),
    audioDebugState: WatchAudioDebugState = WatchAudioDebugState(),
    gattSummary: String = "Not discovered yet",
    gattDump: String = "",
    onCopyGattDump: () -> Unit = {},
    onRefreshGatt: () -> Unit = {},
    onSendToWatch: (String) -> Unit,
    onToggleLiveMonitor: (Boolean) -> Unit = {},
    onToggleDebugOnly: (Boolean) -> Unit = {},
    onToggleSpeakReply: (Boolean) -> Unit = {},
    onToggleNativeAlexaReply: (Boolean) -> Unit = {},
    onToggleMirrorReply: (Boolean) -> Unit = {},
    onClearVoiceHistory: () -> Unit = {},
    onChangeSampleRate: (Int) -> Unit = {},
    onChangeDecodeMode: (AudioDecodeMode) -> Unit = {},
    onChangeHeaderSkip: (Int) -> Unit = {},
    onPlayCapture: () -> Unit = {},
    onStopPlayback: () -> Unit = {},
    onToggleManualCapture: () -> Unit = {},
    onClearCapture: () -> Unit = {},
    onSaveWav: () -> Unit = {},
    onSaveRaw: () -> Unit = {},
    onCopyHexDump: () -> Unit = {},
    onSendCaptureToGemini: () -> Unit = {}
) {
    val context = LocalContext.current
    val geminiService = remember { GeminiService(context) }
    val scope = rememberCoroutineScope()

    var apiKey by remember { mutableStateOf(geminiService.getApiKey()) }
    var prompt by remember { mutableStateOf("") }
    var lastResponse by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isApiKeySaved by remember { mutableStateOf(apiKey.isNotBlank()) }
    var showApiKey by remember { mutableStateOf(false) }
    var showDebugTools by remember { mutableStateOf(false) }
    var quotaSummary by remember { mutableStateOf(geminiService.getQuotaStatusSummary()) }
    val historyTimeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LaunchedEffect(audioDebugState.lastStatusNote, lastResponse) {
        quotaSummary = geminiService.getQuotaStatusSummary()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "GEMINI ON WRIST",
                        color = AppTheme.colors.primary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Smart AI Assistant for boAt Xtend",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AppTheme.colors.primary.copy(alpha = 0.15f),
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.primary))
                ) {
                    Text(
                        text = if (isConnected) "MIC READY" else "OFFLINE",
                        color = if (isConnected) AppTheme.colors.primary else AppTheme.colors.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Watch Microphone Guide Banner
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.surface),
                shape = RoundedCornerShape(12.dp),
                border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.primary.copy(alpha = 0.5f)))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = AppTheme.colors.primary, modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "WATCH HARDWARE MIC ACTIVE",
                            color = AppTheme.colors.primary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "1. Swipe to Alexa on your boAt Xtend (uses 0x11 0x10 login reply + 0x11 0x02 mSBC 16kHz mic stream).\n2. Speak your question — Gemini Flash-Lite transcribes and answers automatically.\n3. Replies send directly to the watch's Alexa screen via V3 0x0016 (not as a notification banner unless enabled below).",
                        color = AppTheme.colors.textPrimary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        // JARVIS Extreme Brain (Modes, Memory, Persona, Search Grounding, Webhooks)
        item {
            JarvisExtremeCard(
                onStatusFeedback = { msg ->
                    lastResponse = msg
                    if (isConnected) {
                        onSendToWatch(msg)
                    }
                }
            )
        }

        // Live GATT & Alexa Service Inspector Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                shape = RoundedCornerShape(12.dp),
                border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.border))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null, tint = AppTheme.colors.primary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "GATT & ALEXA INSPECTOR",
                                color = AppTheme.colors.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = onRefreshGatt,
                                enabled = isConnected,
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Refresh", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = onCopyGattDump,
                                enabled = gattDump.isNotBlank(),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Copy GATT", fontSize = 11.sp)
                            }
                        }
                    }

                    Text(
                        text = gattSummary,
                        color = if (gattSummary.contains("AMA 0xFE03 FOUND")) AppTheme.colors.secondary else AppTheme.colors.textPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )

                    Text(
                        text = "Confirmed on boAt Xtend (ID206): NO 0xFE03 AMA service — voice runs over 0x0AF0 using 0x11 (11 10 -> 11 02 mSBC -> 11 03 -> 11 08). Replies use native V3 0x0016 (protocol_v3_voice_reply_txt_send from protocol_c); 0x05 0x03 banner is optional fallback.",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )

                    if (gattDump.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = AppTheme.colors.background,
                            border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.border)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = gattDump.lines().take(40).joinToString("\n"),
                                color = AppTheme.colors.primary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 13.sp,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .horizontalScroll(rememberScrollState())
                            )
                        }
                    }
                }
            }
        }

        // Watch Audio Stream & Debug Card
        item {
            WatchAudioDebugCard(
                state = audioDebugState,
                expanded = showDebugTools,
                onToggleExpanded = { showDebugTools = !showDebugTools },
                onToggleLiveMonitor = onToggleLiveMonitor,
                onToggleDebugOnly = onToggleDebugOnly,
                onToggleSpeakReply = onToggleSpeakReply,
                onToggleNativeAlexaReply = onToggleNativeAlexaReply,
                onToggleMirrorReply = onToggleMirrorReply,
                onChangeSampleRate = onChangeSampleRate,
                onChangeDecodeMode = onChangeDecodeMode,
                onChangeHeaderSkip = onChangeHeaderSkip,
                onPlayCapture = onPlayCapture,
                onStopPlayback = onStopPlayback,
                onToggleManualCapture = onToggleManualCapture,
                onClearCapture = onClearCapture,
                onSaveWav = onSaveWav,
                onSaveRaw = onSaveRaw,
                onCopyHexDump = onCopyHexDump,
                onSendCaptureToGemini = onSendCaptureToGemini
            )
        }

        // Recent Voice Q&A History
        if (audioDebugState.voiceHistory.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                    shape = RoundedCornerShape(12.dp),
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.border))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "VOICE HISTORY (${audioDebugState.voiceHistory.size})",
                                color = AppTheme.colors.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            TextButton(
                                onClick = onClearVoiceHistory,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("Clear", color = AppTheme.colors.red, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        audioDebugState.voiceHistory.forEachIndexed { idx, entry ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = AppTheme.colors.surface,
                                border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.border)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = historyTimeFmt.format(Date(entry.timestampMs)) +
                                                if (entry.source.isNotBlank()) " • ${entry.source}" else "",
                                            color = AppTheme.colors.textSecondary,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        TextButton(
                                            onClick = {
                                                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cb.setPrimaryClip(ClipData.newPlainText("Gemini Reply", entry.replyText))
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text("Copy", color = AppTheme.colors.primary, fontSize = 10.sp)
                                        }
                                    }
                                    Text(
                                        text = entry.replyText,
                                        color = AppTheme.colors.textPrimary,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                            if (idx < audioDebugState.voiceHistory.lastIndex) {
                                Spacer(modifier = Modifier.height(2.dp))
                            }
                        }
                    }
                }
            }
        }

        // API Key Configuration Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "GEMINI API CONFIGURATION",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { 
                            apiKey = it
                            isApiKeySaved = false
                        },
                        label = { Text("Gemini API Key") },
                        placeholder = { Text("Paste API key from AI Studio...") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                                    tint = AppTheme.colors.textSecondary
                                )
                            }
                        },
                        isError = apiKey.startsWith("gen-lang-client", ignoreCase = true),
                        supportingText = {
                            if (apiKey.startsWith("gen-lang-client", ignoreCase = true)) {
                                Text(
                                    "⚠️ This is a Project ID. Enter your API Key from aistudio.google.com/apikey",
                                    color = AppTheme.colors.red,
                                    fontSize = 11.sp
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AppTheme.colors.primary,
                            unfocusedBorderColor = AppTheme.colors.border,
                            focusedTextColor = AppTheme.colors.textPrimary,
                            unfocusedTextColor = AppTheme.colors.textPrimary,
                            errorBorderColor = AppTheme.colors.red,
                            errorTextColor = AppTheme.colors.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = {
                            geminiService.saveApiKey(apiKey)
                            isApiKeySaved = apiKey.isNotBlank() && !apiKey.startsWith("gen-lang-client", ignoreCase = true)
                        },
                        enabled = !apiKey.startsWith("gen-lang-client", ignoreCase = true),
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.primary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, tint = AppTheme.colors.background)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isApiKeySaved) "API Key Saved" else "Save Key", color = AppTheme.colors.background, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = quotaSummary,
                        color = AppTheme.colors.textSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // Quick AI Prompt Chips
        item {
            Text(
                text = "QUICK AI TELEMETRY & BRIEFINGS",
                color = AppTheme.colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )

            Spacer(modifier = Modifier.height(8.dp))

            val quickPrompts = listOf(
                "🌙 Good night mode",
                "📨 Any messages?",
                "📊 Summarize my 7-day health trend in 25 words.",
                "🔋 Phone battery & watch steps",
                "🧘 30-second breathwork guidance for quick stress relief."
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                quickPrompts.forEach { q ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = AppTheme.colors.surface,
                        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(AppTheme.colors.border)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TextButton(
                            onClick = {
                                prompt = q
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = q,
                                color = AppTheme.colors.textPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        // Ask Prompt Card (Manual fallback)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "MANUAL BEAM TO WRIST",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("What should Gemini beam to your watch?") },
                        placeholder = { Text("e.g. Summarize today's goals...") },
                        maxLines = 3,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AppTheme.colors.primary,
                            unfocusedBorderColor = AppTheme.colors.border,
                            focusedTextColor = AppTheme.colors.textPrimary,
                            unfocusedTextColor = AppTheme.colors.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            if (prompt.isBlank()) return@Button
                            isLoading = true
                            errorMessage = null
                            scope.launch {
                                val svc = org.openxtend.service.WatchSyncService.instance
                                val result = if (svc != null) {
                                    svc.askTextPromptWithTools(prompt)
                                } else {
                                    geminiService.askGemini(prompt, watchInfo)
                                }
                                isLoading = false
                                quotaSummary = geminiService.getQuotaStatusSummary()
                                result.onSuccess { reply ->
                                    lastResponse = reply
                                    if (isConnected) {
                                        onSendToWatch(reply)
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.localizedMessage ?: "Unknown error"
                                }
                            }
                        },
                        enabled = !isLoading && prompt.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.secondary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(color = AppTheme.colors.background, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Thinking...", color = AppTheme.colors.background, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        } else {
                            Icon(Icons.Default.Send, contentDescription = null, tint = AppTheme.colors.background)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Ask & Beam to Watch", color = AppTheme.colors.background, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Error message if any
        if (errorMessage != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AppTheme.colors.red.copy(alpha = 0.15f),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(AppTheme.colors.red))
                ) {
                    Text(
                        text = "Error: $errorMessage",
                        color = AppTheme.colors.red,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // Response Card
        if (lastResponse.isNotBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isConnected) "MIRRORED TO WRIST" else "GEMINI REPLY (OFFLINE)",
                                color = AppTheme.colors.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )

                            if (isConnected) {
                                Button(
                                    onClick = { onSendToWatch(lastResponse) },
                                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.primary.copy(alpha = 0.2f), contentColor = AppTheme.colors.primary),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Resend", fontSize = 11.sp)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = AppTheme.colors.surface,
                            border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(AppTheme.colors.border)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = lastResponse,
                                color = AppTheme.colors.textPrimary,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchAudioDebugCard(
    state: WatchAudioDebugState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleLiveMonitor: (Boolean) -> Unit,
    onToggleDebugOnly: (Boolean) -> Unit,
    onToggleSpeakReply: (Boolean) -> Unit,
    onToggleNativeAlexaReply: (Boolean) -> Unit,
    onToggleMirrorReply: (Boolean) -> Unit,
    onChangeSampleRate: (Int) -> Unit,
    onChangeDecodeMode: (AudioDecodeMode) -> Unit,
    onChangeHeaderSkip: (Int) -> Unit,
    onPlayCapture: () -> Unit,
    onStopPlayback: () -> Unit,
    onToggleManualCapture: () -> Unit,
    onClearCapture: () -> Unit,
    onSaveWav: () -> Unit,
    onSaveRaw: () -> Unit,
    onCopyHexDump: () -> Unit,
    onSendCaptureToGemini: () -> Unit
) {
    var showAllPackets by remember { mutableStateOf(false) }
    val badgeColor = when (state.streamState) {
        AudioStreamState.RECORDING -> AppTheme.colors.red
        AudioStreamState.COMPLETE -> AppTheme.colors.secondary
        AudioStreamState.IDLE -> AppTheme.colors.textSecondary
    }
    val badgeText = when (state.streamState) {
        AudioStreamState.RECORDING -> if (state.isManualCapture) "MANUAL REC" else "STREAMING"
        AudioStreamState.COMPLETE -> "CAPTURED"
        AudioStreamState.IDLE -> "IDLE"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
        shape = RoundedCornerShape(12.dp),
        border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(badgeColor.copy(alpha = 0.45f)))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = AppTheme.colors.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "AUDIO STREAM DEBUG",
                        color = AppTheme.colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(badgeColor))
                ) {
                    Text(
                        text = badgeText,
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Live Audio Level Meter
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { state.liveLevel.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (state.streamState == AudioStreamState.RECORDING) AppTheme.colors.secondary else AppTheme.colors.primary,
                    trackColor = AppTheme.colors.surface
                )
                Text(
                    text = state.formatHint,
                    color = AppTheme.colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Mode Toggles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live Monitor (Speaker)", color = AppTheme.colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Play watch mic stream as packets arrive", color = AppTheme.colors.textSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = state.liveMonitorEnabled,
                    onCheckedChange = onToggleLiveMonitor,
                    colors = SwitchDefaults.colors(checkedTrackColor = AppTheme.colors.primary, checkedThumbColor = AppTheme.colors.background)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Native Alexa Screen (V3 0x0016)", color = AppTheme.colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Send reply directly to the watch Alexa screen (not notification)", color = AppTheme.colors.textSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = state.nativeAlexaReplyEnabled,
                    onCheckedChange = onToggleNativeAlexaReply,
                    colors = SwitchDefaults.colors(checkedTrackColor = AppTheme.colors.secondary, checkedThumbColor = AppTheme.colors.background)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Notification Banner Fallback (0x05 0x03)", color = AppTheme.colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Optional: also push answer as a generic notification banner", color = AppTheme.colors.textSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = state.mirrorReplyToWatch,
                    onCheckedChange = onToggleMirrorReply,
                    colors = SwitchDefaults.colors(checkedTrackColor = AppTheme.colors.primary, checkedThumbColor = AppTheme.colors.background)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Speak Reply Aloud (Phone TTS)", color = AppTheme.colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Read Gemini answer via phone speaker or earbuds", color = AppTheme.colors.textSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = state.speakReplyEnabled,
                    onCheckedChange = onToggleSpeakReply,
                    colors = SwitchDefaults.colors(checkedTrackColor = AppTheme.colors.secondary, checkedThumbColor = AppTheme.colors.background)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Debug Only (Skip Auto Gemini)", color = AppTheme.colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Listen & inspect without calling Gemini API", color = AppTheme.colors.textSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = state.debugOnlyMode,
                    onCheckedChange = onToggleDebugOnly,
                    colors = SwitchDefaults.colors(checkedTrackColor = AppTheme.colors.secondary, checkedThumbColor = AppTheme.colors.background)
                )
            }

            OutlinedButton(
                onClick = onToggleExpanded,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (expanded) "Hide Audio Tuning & Packet Log" else "Show Audio Tuning & Packet Log",
                    fontSize = 11.sp
                )
            }

            if (expanded) {

            // Stats Surface
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = AppTheme.colors.surface,
                border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.border)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "BULK (0x0AF2): ${state.bulkPacketCount}p / ${state.bulkByteCount}B",
                            color = AppTheme.colors.primary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "NORM (11 02): ${state.normalPacketCount}p / ${state.normalByteCount}B",
                            color = AppTheme.colors.secondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "TOTAL: ${state.totalCapturedBytes} B • ${"%.1f".format(state.captureDurationMs / 1000f)}s",
                            color = AppTheme.colors.textPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "IDLE BULK: ${state.idleBulkPacketCount}",
                            color = if (state.idleBulkPacketCount > 0) AppTheme.colors.red else AppTheme.colors.textSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            // Format tuning selectors
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DECODE FORMAT & HEADER SKIP", color = AppTheme.colors.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(16000, 8000).forEach { rate ->
                        FilterChip(
                            selected = state.sampleRate == rate,
                            onClick = { onChangeSampleRate(rate) },
                            label = { Text("${rate / 1000} kHz", fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                    AudioDecodeMode.values().forEach { mode ->
                        FilterChip(
                            selected = state.decodeMode == mode,
                            onClick = { onChangeDecodeMode(mode) },
                            label = { Text(mode.label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Skip/pkt:", color = AppTheme.colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    listOf(0, 1, 2, 4).forEach { skip ->
                        FilterChip(
                            selected = state.headerSkipPerPacket == skip,
                            onClick = { onChangeHeaderSkip(skip) },
                            label = { Text("${skip}B", fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                }
            }

            // Primary Playback & Capture Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { if (state.isPlayingBack) onStopPlayback() else onPlayCapture() },
                    enabled = state.totalCapturedBytes > 0 || state.isPlayingBack,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isPlayingBack) AppTheme.colors.red else AppTheme.colors.secondary
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = if (state.isPlayingBack) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = AppTheme.colors.background,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (state.isPlayingBack) "Stop" else "Play",
                        color = AppTheme.colors.background,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                Button(
                    onClick = onToggleManualCapture,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isManualCapture) AppTheme.colors.red else AppTheme.colors.primary
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = if (state.isManualCapture) Icons.Default.StopCircle else Icons.Default.FiberManualRecord,
                        contentDescription = null,
                        tint = AppTheme.colors.background,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (state.isManualCapture) "Stop Rec" else "Manual Rec",
                        color = AppTheme.colors.background,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                OutlinedButton(
                    onClick = onClearCapture,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Clear", tint = AppTheme.colors.textSecondary, modifier = Modifier.size(18.dp))
                }
            }

            // Export & Gemini test buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onSaveWav,
                    enabled = state.totalCapturedBytes > 0,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save WAV", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = onSaveRaw,
                    enabled = state.totalCapturedBytes > 0,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save RAW", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = onCopyHexDump,
                    enabled = state.recentPackets.isNotEmpty(),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy Hex", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = onSendCaptureToGemini,
                    enabled = state.totalCapturedBytes > 0,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Test Gemini", fontSize = 11.sp)
                }
            }
            } // end if (expanded)

            if (state.lastGeminiReply.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AppTheme.colors.surface,
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.primary.copy(alpha = 0.6f))),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "GEMINI REPLY",
                            color = AppTheme.colors.primary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = state.lastGeminiReply,
                            color = AppTheme.colors.textPrimary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            if (state.lastStatusNote.isNotBlank()) {
                Text(
                    text = state.lastStatusNote,
                    color = AppTheme.colors.primary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Recent BLE Packet Hex Log
            if (expanded && state.recentPackets.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AppTheme.colors.background,
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AppTheme.colors.border)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "RECENT PACKETS (${state.recentPackets.size}, newest first)",
                                color = AppTheme.colors.textSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            if (state.recentPackets.size > 12) {
                                TextButton(
                                    onClick = { showAllPackets = !showAllPackets },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                ) {
                                    Text(
                                        text = if (showAllPackets) "Less" else "All ${state.recentPackets.size}",
                                        color = AppTheme.colors.primary,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                        val shown = if (showAllPackets) state.recentPackets else state.recentPackets.take(12)
                        shown.forEach { entry ->
                            val srcColor = when (entry.source) {
                                AudioPacketSource.BULK -> AppTheme.colors.primary
                                AudioPacketSource.NORMAL -> AppTheme.colors.secondary
                                AudioPacketSource.CONTROL -> AppTheme.colors.red
                            }
                            Text(
                                text = "+${entry.elapsedMs}ms [${entry.source.tag}] ${entry.length}B  ${entry.hexPreview}",
                                color = srcColor,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 13.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

