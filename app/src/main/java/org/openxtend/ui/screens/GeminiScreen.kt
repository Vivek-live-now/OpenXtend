package org.openxtend.ui.screens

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
    var quotaSummary by remember { mutableStateOf(geminiService.getQuotaStatusSummary()) }

    LaunchedEffect(audioDebugState.lastStatusNote, lastResponse) {
        quotaSummary = geminiService.getQuotaStatusSummary()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(16.dp),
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
                        color = AccentCyan,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Smart AI Assistant for boAt Xtend",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AccentCyan.copy(alpha = 0.15f),
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AccentCyan))
                ) {
                    Text(
                        text = "WATCH MIC ENABLED",
                        color = AccentCyan,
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
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                shape = RoundedCornerShape(12.dp),
                border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AccentCyan.copy(alpha = 0.5f)))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "WATCH HARDWARE MIC ACTIVE",
                            color = AccentCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "1. Long press the side button or swipe to Alexa on your boAt Xtend.\n2. Speak directly into your watch's microphone hole.\n3. Enable Live Monitor below to hear the raw stream live in the app, inspect BLE packets, or replay/export WAV.",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        // Live GATT & Alexa Service Inspector Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(12.dp),
                border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(SurfaceBorder))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "GATT & ALEXA INSPECTOR",
                                color = AccentCyan,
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
                        color = if (gattSummary.contains("AMA 0xFE03 FOUND")) AccentGreen else TextPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )

                    Text(
                        text = "Note: Verified iDO opcodes do NOT include 0x12/0x13 — OpenXtend now subscribes to ALL vendor & AMA (0xFE03) notify UUIDs. Copy GATT dump after connecting to find your exact Alexa channel.",
                        color = TextSecondary,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )

                    if (gattDump.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = DarkBackground,
                            border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(SurfaceBorder)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = gattDump.lines().take(18).joinToString("\n"),
                                color = AccentCyan,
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
                onToggleLiveMonitor = onToggleLiveMonitor,
                onToggleDebugOnly = onToggleDebugOnly,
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

        // API Key Configuration Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "GEMINI API CONFIGURATION",
                        color = TextSecondary,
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
                        isError = apiKey.startsWith("gen-lang-client", ignoreCase = true),
                        supportingText = {
                            if (apiKey.startsWith("gen-lang-client", ignoreCase = true)) {
                                Text(
                                    "⚠️ This is a Project ID. Enter your API Key from aistudio.google.com/apikey",
                                    color = AccentRed,
                                    fontSize = 11.sp
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentCyan,
                            unfocusedBorderColor = SurfaceBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            errorBorderColor = AccentRed,
                            errorTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = {
                            geminiService.saveApiKey(apiKey)
                            isApiKeySaved = apiKey.isNotBlank()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, tint = DarkBackground)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isApiKeySaved) "API Key Saved" else "Save Key", color = DarkBackground, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = quotaSummary,
                        color = TextSecondary,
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
                color = TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )

            Spacer(modifier = Modifier.height(8.dp))

            val quickPrompts = listOf(
                "🌅 Give me a 2-line energizing morning brief and focus tip.",
                "🏃 Provide an energetic workout encouragement quote in 15 words.",
                "💡 Tell me one fascinating science fact in 20 words.",
                "🧘 30-second breathwork guidance for quick stress relief."
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                quickPrompts.forEach { q ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SurfaceDark,
                        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(SurfaceBorder)),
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
                                color = TextPrimary,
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
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "MANUAL BEAM TO WRIST",
                        color = TextSecondary,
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
                            focusedBorderColor = AccentCyan,
                            unfocusedBorderColor = SurfaceBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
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
                                val result = geminiService.askGemini(prompt, watchInfo)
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
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(color = DarkBackground, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Thinking...", color = DarkBackground, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        } else {
                            Icon(Icons.Default.Send, contentDescription = null, tint = DarkBackground)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Ask & Beam to Watch", color = DarkBackground, fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
                    color = AccentRed.copy(alpha = 0.15f),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(AccentRed))
                ) {
                    Text(
                        text = "Error: $errorMessage",
                        color = AccentRed,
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
                    colors = CardDefaults.cardColors(containerColor = CardBackground),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "BEAMED TO WRIST",
                                color = AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )

                            if (isConnected) {
                                Button(
                                    onClick = { onSendToWatch(lastResponse) },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan.copy(alpha = 0.2f), contentColor = AccentCyan),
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
                            color = SurfaceDark,
                            border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(SurfaceBorder)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = lastResponse,
                                color = TextPrimary,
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
    onToggleLiveMonitor: (Boolean) -> Unit,
    onToggleDebugOnly: (Boolean) -> Unit,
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
    val badgeColor = when (state.streamState) {
        AudioStreamState.RECORDING -> AccentRed
        AudioStreamState.COMPLETE -> AccentGreen
        AudioStreamState.IDLE -> TextSecondary
    }
    val badgeText = when (state.streamState) {
        AudioStreamState.RECORDING -> if (state.isManualCapture) "MANUAL REC" else "STREAMING"
        AudioStreamState.COMPLETE -> "CAPTURED"
        AudioStreamState.IDLE -> "IDLE"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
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
                        tint = AccentCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "AUDIO STREAM DEBUG",
                        color = TextPrimary,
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
                    color = if (state.streamState == AudioStreamState.RECORDING) AccentGreen else AccentCyan,
                    trackColor = SurfaceDark
                )
                Text(
                    text = state.formatHint,
                    color = TextSecondary,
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
                    Text("Live Monitor (Speaker)", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Play watch mic stream as packets arrive", color = TextSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = state.liveMonitorEnabled,
                    onCheckedChange = onToggleLiveMonitor,
                    colors = SwitchDefaults.colors(checkedTrackColor = AccentCyan, checkedThumbColor = DarkBackground)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Debug Only (Skip Auto Gemini)", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text("Listen & inspect without calling Gemini API", color = TextSecondary, fontSize = 10.sp)
                }
                Switch(
                    checked = state.debugOnlyMode,
                    onCheckedChange = onToggleDebugOnly,
                    colors = SwitchDefaults.colors(checkedTrackColor = AccentGreen, checkedThumbColor = DarkBackground)
                )
            }

            // Stats Surface
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = SurfaceDark,
                border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(SurfaceBorder)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "BULK (0x0AF2): ${state.bulkPacketCount}p / ${state.bulkByteCount}B",
                            color = AccentCyan,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "NORM (11 02): ${state.normalPacketCount}p / ${state.normalByteCount}B",
                            color = AccentGreen,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "TOTAL: ${state.totalCapturedBytes} B • ${"%.1f".format(state.captureDurationMs / 1000f)}s",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "IDLE BULK: ${state.idleBulkPacketCount}",
                            color = if (state.idleBulkPacketCount > 0) AccentRed else TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            // Format tuning selectors
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DECODE FORMAT & HEADER SKIP", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)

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
                    Text("Skip/pkt:", color = TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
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
                        containerColor = if (state.isPlayingBack) AccentRed else AccentGreen
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = if (state.isPlayingBack) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = DarkBackground,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (state.isPlayingBack) "Stop" else "Play",
                        color = DarkBackground,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                Button(
                    onClick = onToggleManualCapture,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isManualCapture) AccentRed else AccentCyan
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = if (state.isManualCapture) Icons.Default.StopCircle else Icons.Default.FiberManualRecord,
                        contentDescription = null,
                        tint = DarkBackground,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (state.isManualCapture) "Stop Rec" else "Manual Rec",
                        color = DarkBackground,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                OutlinedButton(
                    onClick = onClearCapture,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Clear", tint = TextSecondary, modifier = Modifier.size(18.dp))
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

            if (state.lastGeminiReply.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SurfaceDark,
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(AccentCyan.copy(alpha = 0.6f))),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "GEMINI REPLY",
                            color = AccentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = state.lastGeminiReply,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            if (state.lastStatusNote.isNotBlank()) {
                Text(
                    text = state.lastStatusNote,
                    color = AccentCyan,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Recent BLE Packet Hex Log
            if (state.recentPackets.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = DarkBackground,
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(SurfaceBorder)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "RECENT PACKETS (${state.recentPackets.size}, newest first)",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        state.recentPackets.take(12).forEach { entry ->
                            val srcColor = when (entry.source) {
                                AudioPacketSource.BULK -> AccentCyan
                                AudioPacketSource.NORMAL -> AccentGreen
                                AudioPacketSource.CONTROL -> AccentRed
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

