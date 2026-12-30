package org.openxtend.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openxtend.ble.BulkTransferState
import org.openxtend.ble.IdoBulkTransferManager
import org.openxtend.ble.TransferState
import org.openxtend.ble.WatchDialEntry
import org.openxtend.ui.theme.*
import org.openxtend.watchface.*

private data class AccentSwatch(
    val label: String,
    val primaryHex: String,
    val secondaryHex: String,
    val color: Color
)

private val AccentSwatches = listOf(
    AccentSwatch("Cyan", "#00E5FF", "#F0F4F8", Color(0xFF00E5FF)),
    AccentSwatch("Green", "#00E676", "#00E5FF", Color(0xFF00E676)),
    AccentSwatch("Amber", "#FFB300", "#FFE082", Color(0xFFFFB300)),
    AccentSwatch("Red", "#FF5252", "#FF8A80", Color(0xFFFF5252)),
    AccentSwatch("Purple", "#B388FF", "#00E5FF", Color(0xFFB388FF)),
    AccentSwatch("White", "#F0F4F8", "#00E5FF", Color(0xFFF0F4F8))
)

@Composable
fun WatchFaceScreen(
    isConnected: Boolean,
    watchSteps: Int = 0,
    watchHeartRate: Int = 0,
    watchBattery: Int = 0,
    watchTempC: Int? = null,
    transferState: BulkTransferState = BulkTransferState(),
    installedDials: List<WatchDialEntry> = emptyList(),
    dialListStatus: String = "Connect & tap Fetch Faces first",
    isFetchingDials: Boolean = false,
    hasFetchedDials: Boolean = false,
    dialListMaxSize: Long = 0L,
    onFetchDials: (() -> Unit)? = null,
    onSwitchDial: ((String) -> Unit)? = null,
    onProbeD1: ((fileName: String, payloadSize: Int, targetSlot: String, compression: Int, fileType: Int, prepareSlot: Boolean, onResult: (Boolean, String) -> Unit) -> Unit)? = null,
    onFlashBytes: ((fileName: String, data: ByteArray, targetSlot: String, sendSetFileInfo: Boolean, compression: Int, fileType: Int) -> Unit)? = null,
    onCancelFlash: (() -> Unit)? = null,
    onDismissTransfer: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val presets = remember { presetConfigs() }

    var config by remember { mutableStateOf(presets.first()) }
    var clockTick by remember { mutableIntStateOf(0) }
    var actionMessage by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // message to isError
    var isWorking by remember { mutableStateOf(false) }
    var selectedTargetSlot by remember { mutableStateOf("") }
    var sendD1SetFileInfo by remember { mutableStateOf(false) }
    var d1Compression by remember { mutableIntStateOf(0x02) }
    var d1FileType by remember { mutableIntStateOf(0xFF) }
    var fastLzBlockSize by remember { mutableIntStateOf(FastLz.DEFAULT_BLOCK_SIZE) }
    var probeNameMode by remember { mutableIntStateOf(0) } // 0=custom1.iwf.lz, 1=iwf.lz, 2=custom1.iwf, 3=selectedSlot
    var probePrepareSlot by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var showNativeFlashDialog by remember { mutableStateOf(false) }
    var pendingUnsafeFile by remember { mutableStateOf<Triple<String, ByteArray, String>?>(null) }

    LaunchedEffect(installedDials) {
        if (installedDials.isNotEmpty() && installedDials.none { it.name == selectedTargetSlot }) {
            // Default to the last installed slot so the user can change it safely
            selectedTargetSlot = installedDials.last().name
        }
    }

    val allLiveTelemetry = watchSteps > 0 && watchHeartRate > 0 && watchBattery > 0 && watchTempC != null
    val anyLiveTelemetry = watchSteps > 0 || watchHeartRate > 0 || watchBattery > 0 || watchTempC != null
    val displaySteps = if (watchSteps > 0) watchSteps else 6842
    val displayHr = if (watchHeartRate > 0) watchHeartRate else 74
    val displayBattery = if (watchBattery > 0) watchBattery else 86
    val displayTempC = watchTempC ?: 27

    val isTransferring = transferState.state in setOf(
        TransferState.PREPARING,
        TransferState.TRANSFERRING,
        TransferState.VERIFYING
    )

    // Tick the live OLED preview every second (or 15s when seconds are hidden)
    LaunchedEffect(config.showSeconds) {
        val intervalMs = if (config.showSeconds) 1000L else 15_000L
        while (true) {
            delay(intervalMs)
            clockTick++
        }
    }

    val previewBitmap = remember(config, clockTick, displaySteps, displayHr, displayBattery, displayTempC) {
        WatchFaceGenerator.renderPreviewBitmap(
            config = config,
            steps = displaySteps,
            heartRate = displayHr,
            batteryPercent = displayBattery,
            tempC = displayTempC
        )
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isWorking = true
            try {
                val (fileName, bytes) = withContext(Dispatchers.IO) {
                    val name = queryFileName(context, uri) ?: "selected_face.iwf"
                    val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Unable to read selected file")
                    name to data
                }
                val validation = IdoBulkTransferManager.validateIwfContainer(bytes)
                if (bytes.isEmpty()) {
                    actionMessage = "Selected file is empty." to true
                } else if (!isConnected) {
                    actionMessage = "Validated: ${validation.summary}. Connect watch to flash." to false
                } else if (onFlashBytes == null) {
                    actionMessage = "Loaded $fileName (${bytes.size} B), flash handler not attached." to true
                } else if (!hasFetchedDials && installedDials.isEmpty()) {
                    actionMessage = "Fetch installed watch faces first (limited watch storage — pick a slot to replace)." to true
                } else if (!validation.kind.isHardwareSafe) {
                    pendingUnsafeFile = Triple(fileName, bytes, validation.summary)
                } else {
                    val slot = selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() }
                    val sizeKb = (bytes.size + 1023) / 1024
                    val sizeNote = if (dialListMaxSize > 0L && sizeKb > dialListMaxSize) {
                        " (WARNING: ${sizeKb}KB > max=${dialListMaxSize}KB!)"
                    } else ""
                    actionMessage = "Verified ${validation.summary}$sizeNote. Uploading to replace ${slot.ifBlank { "default slot" }}..." to false
                    onFlashBytes(fileName, bytes, slot, sendD1SetFileInfo, d1Compression, d1FileType)
                }
            } catch (e: Exception) {
                actionMessage = "File read failed: ${e.message}" to true
            } finally {
                isWorking = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "WATCH FACE STUDIO",
                    color = AccentCyan,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "240×280 (ID206) • .IWF / .IWF.LZ SIDELOADER",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Surface(
                color = if (isConnected) AccentGreen.copy(alpha = 0.14f) else SurfaceDark,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, if (isConnected) AccentGreen else SurfaceBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (isConnected) AccentGreen else AccentRed)
                    )
                    Text(
                        text = if (isConnected) "LINKED" else "OFFLINE",
                        color = if (isConnected) AccentGreen else TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // Live 240x240 Watch Bezel Preview
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBackground),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WatchBezelPreview(
                    bitmap = previewBitmap,
                    accentHex = config.primaryColorHex
                )
                Text(
                    text = "${config.name.uppercase()} • ${config.style.displayName.uppercase()} • " +
                        when {
                            allLiveTelemetry -> "LIVE WATCH DATA"
                            anyLiveTelemetry -> "LIVE + PREVIEW FALLBACKS"
                            else -> "PREVIEW DATA"
                        },
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Transfer Progress Card (visible whenever state != IDLE)
        if (transferState.state != TransferState.IDLE) {
            TransferProgressCard(
                transferState = transferState,
                isTransferring = isTransferring,
                onCancel = onCancelFlash,
                onDismiss = onDismissTransfer
            )
        }

        // Installed Watch Faces Card (V3 0x0006 / 0x0008) — MUST fetch before replacing limited slots
        SectionCard(title = "INSTALLED WATCH FACES (V3 0x0006)") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = dialListStatus,
                    color = if (installedDials.isNotEmpty()) AccentGreen else TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { onFetchDials?.invoke() },
                    enabled = isConnected && !isFetchingDials && !isTransferring,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    if (isFetchingDials) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = AccentCyan
                        )
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(15.dp))
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Fetch", fontSize = 11.sp, color = TextPrimary, fontWeight = FontWeight.Bold)
                }
            }

            if (installedDials.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Select which watch slot to replace (storage is limited):",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(6.dp))
                installedDials.forEach { dial ->
                    val isSelected = selectedTargetSlot == dial.name
                    Surface(
                        color = if (isSelected) AccentCyan.copy(alpha = 0.12f) else SurfaceDark,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isSelected) AccentCyan else SurfaceBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable { selectedTargetSlot = dial.name }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedTargetSlot = dial.name },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = AccentCyan,
                                        unselectedColor = TextSecondary
                                    ),
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = dial.name,
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = "type=${dial.dialType}" +
                                            if (dial.isActiveReported) " • reported active*" else "",
                                        color = TextSecondary,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            TextButton(
                                onClick = { onSwitchDial?.invoke(dial.name) },
                                enabled = isConnected && !isTransferring,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("Use", color = AccentGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Text(
                    text = (if (dialListMaxSize > 0L) "Reported maxSize=$dialListMaxSize • " else "") +
                        "*iDO firmware active flag may stay stale; verify on watch screen.",
                    color = TextSecondary,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Send D1 08 pre-info (unsupported on fw 15 — keep OFF)",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = sendD1SetFileInfo,
                    onCheckedChange = { sendD1SetFileInfo = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DarkBackground,
                        checkedTrackColor = AccentCyan,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = SurfaceDark,
                        uncheckedBorderColor = SurfaceBorder
                    )
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "D1 type:",
                    color = TextSecondary,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                StudioToggleChip(
                    label = "0x02 FastLZ (.iwf.lz)",
                    selected = d1Compression == 0x02,
                    accent = AccentCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { d1Compression = 0x02 }
                )
                StudioToggleChip(
                    label = "0x00 Raw (.iwf)",
                    selected = d1Compression == 0x00,
                    accent = AccentCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { d1Compression = 0x00 }
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "fileType:",
                    color = TextSecondary,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                listOf(0xFF to "0xFF", 0x01 to "0x01", 0x02 to "0x02").forEach { (ft, lbl) ->
                    StudioToggleChip(
                        label = lbl,
                        selected = d1FileType == ft,
                        accent = AccentCyan,
                        modifier = Modifier.weight(1f),
                        onClick = { d1FileType = ft }
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "FastLZ blk:",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                StudioToggleChip(
                    label = "1024 B (ID206)",
                    selected = fastLzBlockSize == 1024,
                    accent = AccentGreen,
                    modifier = Modifier.weight(1f),
                    onClick = { fastLzBlockSize = 1024 }
                )
                StudioToggleChip(
                    label = "4096 B",
                    selected = fastLzBlockSize == 4096,
                    accent = AccentCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { fastLzBlockSize = 4096 }
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Probe name (no data sent — safe D1 01 check):",
                color = TextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val slotLabel = selectedTargetSlot.ifBlank { "slot" }
                listOf(0 to "custom1.iwf.lz", 1 to "iwf.lz", 2 to "custom1.iwf", 3 to slotLabel).forEach { (mode, lbl) ->
                    FilterChip(
                        selected = probeNameMode == mode,
                        onClick = { probeNameMode = mode },
                        label = { Text(lbl, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace) }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Include V3 0x0008 op=3 before probe",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Switch(
                    checked = probePrepareSlot,
                    onCheckedChange = { probePrepareSlot = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DarkBackground,
                        checkedTrackColor = AccentCyan,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = SurfaceDark,
                        uncheckedBorderColor = SurfaceBorder
                    )
                )
            }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        isWorking = true
                        val built = withContext(Dispatchers.IO) {
                            NativeIwfBuilder.buildFromWatchFaceConfig(config, blockSize = fastLzBlockSize)
                        }
                        val useBytes = if (d1Compression == 0x02) built.compressedIwfLz else built.rawIwf
                        val pName = when (probeNameMode) {
                            0 -> "custom1.iwf.lz"
                            1 -> "iwf.lz"
                            2 -> "custom1.iwf"
                            else -> selectedTargetSlot.ifBlank { if (d1Compression == 0x02) "custom1.iwf.lz" else "custom1.iwf" }
                        }
                        val slot = if (probePrepareSlot) selectedTargetSlot else ""
                        probeResult = "Probing D1 01 (NO data sent)..." to false
                        actionMessage = "Probing D1 01 (NO data sent): type=0x${"%02X".format(d1FileType)} comp=0x${"%02X".format(d1Compression)} size=${useBytes.size} name=$pName..." to false
                        onProbeD1?.invoke(pName, useBytes.size, slot, d1Compression, d1FileType, probePrepareSlot) { ok, msg ->
                            isWorking = false
                            probeResult = msg to !ok
                            actionMessage = msg to !ok
                        } ?: run {
                            isWorking = false
                            probeResult = "Probe handler not attached" to true
                            actionMessage = "Probe handler not attached" to true
                        }
                    }
                },
                enabled = isConnected && !isWorking && !isTransferring,
                border = BorderStroke(1.dp, AccentGreen.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.NetworkCheck, contentDescription = null, tint = AccentGreen, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Safe D1 01 Probe (No Data Sent)", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AccentGreen)
            }
            probeResult?.let { (msg, isErr) ->
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    color = (if (isErr) AccentRed else AccentGreen).copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isErr) AccentRed else AccentGreen),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = if (isErr) AccentRed else AccentGreen,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }
        SectionCard(title = "PRESETS") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                presets.forEach { preset ->
                    val selected = config.preset == preset.preset
                    val accent = parseComposeColor(preset.primaryColorHex, AccentCyan)
                    Surface(
                        color = if (selected) accent.copy(alpha = 0.14f) else SurfaceDark,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) accent else SurfaceBorder
                        ),
                        modifier = Modifier
                            .width(146.dp)
                            .clickable { config = preset }
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                )
                                Text(
                                    text = preset.name,
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = preset.preset.subtitle,
                                color = TextSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Style Chips (2x2 clean grid)
        SectionCard(title = "LAYOUT STYLE") {
            val styles = WatchFaceStyle.entries
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    styles.take(2).forEach { style ->
                        StudioToggleChip(
                            label = style.displayName,
                            selected = config.style == style,
                            accent = AccentCyan,
                            modifier = Modifier.weight(1f),
                            onClick = { config = config.copy(style = style) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    styles.drop(2).forEach { style ->
                        StudioToggleChip(
                            label = style.displayName,
                            selected = config.style == style,
                            accent = AccentCyan,
                            modifier = Modifier.weight(1f),
                            onClick = { config = config.copy(style = style) }
                        )
                    }
                }
            }
        }

        // Accent Swatches + Custom Label
        SectionCard(title = "ACCENT & LABEL") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AccentSwatches.forEach { swatch ->
                    val isSelected = config.primaryColorHex.equals(swatch.primaryHex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) TextPrimary else SurfaceBorder,
                                shape = CircleShape
                            )
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(swatch.color)
                            .clickable {
                                config = config.copy(
                                    primaryColorHex = swatch.primaryHex,
                                    secondaryColorHex = swatch.secondaryHex
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = swatch.label,
                                tint = DarkBackground,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = config.customLabel,
                onValueChange = { input ->
                    config = config.copy(customLabel = input.take(16))
                },
                label = {
                    Text("Custom Label (max 16)", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                },
                singleLine = true,
                placeholder = { Text("OPENXTEND", color = TextSecondary) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = SurfaceBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedLabelColor = AccentCyan,
                    unfocusedLabelColor = TextSecondary,
                    cursorColor = AccentCyan,
                    focusedContainerColor = SurfaceDark,
                    unfocusedContainerColor = SurfaceDark
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Widget Toggles + Clock Switches
        SectionCard(title = "WIDGETS & CLOCK") {
            val widgets = WatchFaceWidget.entries
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    widgets.take(3).forEach { widget ->
                        val enabled = widget in config.enabledWidgets
                        StudioToggleChip(
                            label = widget.displayName,
                            selected = enabled,
                            accent = AccentGreen,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val next = if (enabled) config.enabledWidgets - widget else config.enabledWidgets + widget
                                config = config.copy(enabledWidgets = next)
                            }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    widgets.drop(3).forEach { widget ->
                        val enabled = widget in config.enabledWidgets
                        StudioToggleChip(
                            label = widget.displayName,
                            selected = enabled,
                            accent = AccentGreen,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val next = if (enabled) config.enabledWidgets - widget else config.enabledWidgets + widget
                                config = config.copy(enabledWidgets = next)
                            }
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = SurfaceBorder, thickness = 1.dp)
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "24-Hour Clock",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace
                )
                Switch(
                    checked = config.is24Hour,
                    onCheckedChange = { config = config.copy(is24Hour = it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DarkBackground,
                        checkedTrackColor = AccentCyan,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = SurfaceDark,
                        uncheckedBorderColor = SurfaceBorder
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Show Seconds",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace
                )
                Switch(
                    checked = config.showSeconds,
                    onCheckedChange = { config = config.copy(showSeconds = it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DarkBackground,
                        checkedTrackColor = AccentCyan,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = SurfaceDark,
                        uncheckedBorderColor = SurfaceBorder
                    )
                )
            }
        }

        // Actions Card
        SectionCard(title = "EXPORT & SIDELOAD") {
            actionMessage?.let { (msg, isError) ->
                Surface(
                    color = (if (isError) AccentRed else AccentGreen).copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isError) AccentRed else AccentGreen),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Text(
                        text = msg,
                        color = if (isError) AccentRed else AccentGreen,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Button(
                onClick = {
                    scope.launch {
                        isWorking = true
                        val res = withContext(Dispatchers.IO) {
                            val bundle = NativeIwfBuilder.buildFromWatchFaceConfig(config, blockSize = fastLzBlockSize)
                            val saved = NativeIwfBuilder.saveBundleToDownloads(context, bundle)
                            saved.map { Triple(bundle, it.first, it.second) }
                        }
                        isWorking = false
                        actionMessage = res.fold(
                            onSuccess = { (bundle, p1, p2) ->
                                val rawOk = IdoBulkTransferManager.validateIwfContainer(bundle.rawIwf).summary
                                val lzOk = IdoBulkTransferManager.validateIwfContainer(bundle.compressedIwfLz).summary
                                "Native CloudDialMake 240×280 saved (-${bundle.compressionRatioPercent}%):\n• $p1 ($rawOk)\n• $p2 ($lzOk)" to false
                            },
                            onFailure = { err ->
                                "Native build failed: ${err.message}" to true
                            }
                        )
                    }
                },
                enabled = !isWorking && !isTransferring,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentGreen,
                    contentColor = DarkBackground
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Build, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Save Native .iwf + .iwf.lz (240×280)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = { showNativeFlashDialog = true },
                enabled = isConnected && !isWorking && !isTransferring,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentCyan,
                    contentColor = DarkBackground,
                    disabledContainerColor = SurfaceDark,
                    disabledContentColor = TextSecondary
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isConnected) {
                        val ext = if (d1Compression == 0x02) ".iwf.lz" else ".iwf"
                        "Flash Native $ext → ${selectedTargetSlot.ifBlank { "default" }}"
                    } else {
                        "Connect Watch to Flash Native"
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            if (showNativeFlashDialog) {
                AlertDialog(
                    onDismissRequest = { showNativeFlashDialog = false },
                    title = { Text("Flash Native Analog Face?", color = AccentCyan) },
                    text = {
                        val ext = if (d1Compression == 0x02) ".iwf.lz" else ".iwf"
                        val pName = when (probeNameMode) {
                            0 -> "custom1.iwf.lz"
                            1 -> "iwf.lz"
                            2 -> "custom1.iwf"
                            else -> selectedTargetSlot.ifBlank { "custom1$ext" }
                        }
                        Text(
                            "Builds a CloudDialMake-exact 240×280 native `iwf\\0` analog face (RAW\\0 RGB565 BE + 4bpp hands) and uploads with:\n" +
                                "• fileType=0x${"%02X".format(d1FileType)}, comp=0x${"%02X".format(d1Compression)}, name=$pName, blk=${fastLzBlockSize}B\n" +
                                "• targetSlot=${selectedTargetSlot.ifBlank { "(none)" }}\n\n" +
                                "Ensure a watch-face slot is free (D1 01 0E = full storage!) and D1 08 stays OFF on fw 15. Keep watch charged & close to phone.",
                            color = TextPrimary,
                            fontSize = 12.5.sp
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showNativeFlashDialog = false
                                scope.launch {
                                    isWorking = true
                                    val (pName, bytes) = withContext(Dispatchers.IO) {
                                        val bundle = NativeIwfBuilder.buildFromWatchFaceConfig(config, blockSize = fastLzBlockSize)
                                        val data = if (d1Compression == 0x02) bundle.compressedIwfLz else bundle.rawIwf
                                        val nm = when (probeNameMode) {
                                            0 -> "custom1.iwf.lz"
                                            1 -> "iwf.lz"
                                            2 -> "custom1.iwf"
                                            else -> selectedTargetSlot.ifBlank {
                                                if (d1Compression == 0x02) bundle.lzFileName else bundle.iwfFileName
                                            }
                                        }
                                        nm to data
                                    }
                                    isWorking = false
                                    if (onFlashBytes != null) {
                                        val slot = selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() }
                                        actionMessage = "Flashing native $pName (${bytes.size} B, blk=${fastLzBlockSize}B, type=0x${"%02X".format(d1FileType)}, comp=0x${"%02X".format(d1Compression)})..." to false
                                        onFlashBytes(pName, bytes, slot, sendD1SetFileInfo, d1Compression, d1FileType)
                                    }
                                }
                            }
                        ) {
                            Text("Flash Now", color = AccentCyan, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showNativeFlashDialog = false }) {
                            Text("Cancel", color = TextSecondary)
                        }
                    },
                    containerColor = CardBackground
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    scope.launch {
                        isWorking = true
                        val res = withContext(Dispatchers.IO) {
                            WatchFaceGenerator.saveWatchFaceFiles(context, config)
                        }
                        isWorking = false
                        actionMessage = res.fold(
                            onSuccess = { (iwfPath, pngPath) ->
                                "Saved:\n• $iwfPath\n• $pngPath" to false
                            },
                            onFailure = { err ->
                                "Save failed: ${err.message}" to true
                            }
                        )
                    }
                },
                enabled = !isWorking && !isTransferring,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                border = BorderStroke(1.dp, SurfaceBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Download, contentDescription = null, tint = AccentCyan)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Save Preview IWF1 + PNG", fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(8.dp))

            var showSyntheticWarning by remember { mutableStateOf(false) }

            Button(
                onClick = { showSyntheticWarning = true },
                enabled = isConnected && !isWorking && !isTransferring,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentCyan,
                    contentColor = DarkBackground,
                    disabledContainerColor = SurfaceDark,
                    disabledContentColor = TextSecondary
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Bolt, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isConnected) {
                        if (selectedTargetSlot.isNotBlank()) "Flash Preview → $selectedTargetSlot"
                        else "Flash Custom Face to Watch"
                    } else {
                        "Connect Watch to Flash"
                    },
                    fontWeight = FontWeight.Bold
                )
            }

            if (showSyntheticWarning) {
                AlertDialog(
                    onDismissRequest = { showSyntheticWarning = false },
                    title = { Text("Warning: Experimental Format", color = AccentRed) },
                    text = {
                        Text(
                            "Real iDO/VeryFit firmware expects a native `iwf\\0` dial container compiled with CloudDialMake. Sending the experimental `IWF1` preview container will be rejected (D1 02 09 / D1 03 0B) or risk a watch boot loop.\n\n" +
                                (if (installedDials.isEmpty()) "Also: Fetch Watch Faces above first so you know which slot is being replaced.\n\n" else "Target slot to replace: ${selectedTargetSlot.ifBlank { "(none)" }}\n\n") +
                                "For safe hardware testing, use \"Pick Local .iwf / .iwf.lz\" with a genuine `iwf\\0` watch face.",
                            color = TextPrimary,
                            fontSize = 13.sp
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showSyntheticWarning = false
                                scope.launch {
                                    isWorking = true
                                    val (fileName, bytes) = withContext(Dispatchers.IO) {
                                        val bmp = WatchFaceGenerator.renderPreviewBitmap(
                                            config = config,
                                            steps = displaySteps,
                                            heartRate = displayHr,
                                            batteryPercent = displayBattery,
                                            tempC = displayTempC
                                        )
                                        val pkg = WatchFaceGenerator.buildIwfPackage(config, bmp)
                                        "${WatchFaceGenerator.sanitizeFileName(config.name)}.iwf" to pkg
                                    }
                                    isWorking = false
                                    if (onFlashBytes == null) {
                                        actionMessage = "Generated $fileName (${bytes.size} B), flash handler not attached." to true
                                    } else {
                                        val slot = selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() }
                                        actionMessage = "Flashing experimental $fileName (${bytes.size} B) on 0x0AF6..." to false
                                        onFlashBytes(fileName, bytes, slot, sendD1SetFileInfo, d1Compression, d1FileType)
                                    }
                                }
                            }
                        ) {
                            Text("Send Anyway", color = AccentRed, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showSyntheticWarning = false }) {
                            Text("Cancel", color = TextSecondary)
                        }
                    },
                    containerColor = CardBackground
                )
            }

            pendingUnsafeFile?.let { (fileName, bytes, summary) ->
                AlertDialog(
                    onDismissRequest = { pendingUnsafeFile = null },
                    title = { Text("Non-Native .iwf Rejected", color = AccentRed) },
                    text = {
                        Text(
                            "$summary\n\nTarget slot: ${selectedTargetSlot.ifBlank { "(none)" }}\n\nSending a non-native file can be rejected with D1 02 09 or wedge the watch.",
                            color = TextPrimary,
                            fontSize = 13.sp
                        )
                    },
                    confirmButton = {
                        TextButton(
                            enabled = isConnected && onFlashBytes != null,
                            onClick = {
                                pendingUnsafeFile = null
                                val slot = selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() }
                                actionMessage = "Sending unverified $fileName (${bytes.size} B)..." to false
                                onFlashBytes?.invoke(fileName, bytes, slot, sendD1SetFileInfo, d1Compression, d1FileType)
                            }
                        ) {
                            Text("Force Send", color = AccentRed, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingUnsafeFile = null }) {
                            Text("Cancel", color = TextSecondary)
                        }
                    },
                    containerColor = CardBackground
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    filePickerLauncher.launch(arrayOf("*/*"))
                },
                enabled = !isWorking && !isTransferring,
                border = BorderStroke(1.dp, SurfaceBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, tint = AccentGreen)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Pick Local .iwf / .iwf.lz", fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "• Native format: CloudDialMake flat iwf\\0 + 40B TOC + RAW\\0 RGB565 BE\n" +
                    "• FastLZ (.iwf.lz): 4B BE chunk len + level-2, 1024 B default block (ID206/A200 — 4096 B triggered D1 02 10)\n" +
                    "• Hardware note: Delete an existing face first if D1 01 0E appears (storage full → D1 01 00 once freed); keep D1 08 OFF on fw 15\n" +
                    "• Checksum: Additive u32 LE byte sum (NOT CRC32) • Batch ACK verified",
                color = TextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun WatchBezelPreview(
    bitmap: android.graphics.Bitmap,
    accentHex: String
) {
    val accent = parseComposeColor(accentHex, AccentCyan)
    Box(contentAlignment = Alignment.Center) {
        // Metallic side crown button
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = 8.dp)
                .width(10.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF3A4150))
                .border(1.dp, Color(0xFF555E70), RoundedCornerShape(4.dp))
        )

        // Outer metallic bezel
        Box(
            modifier = Modifier
                .size(240.dp)
                .clip(RoundedCornerShape(36.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF2B313E), Color(0xFF12151B), Color(0xFF262C38))
                    )
                )
                .border(
                    width = 2.dp,
                    brush = Brush.linearGradient(
                        listOf(accent.copy(alpha = 0.7f), SurfaceBorder, accent.copy(alpha = 0.25f))
                    ),
                    shape = RoundedCornerShape(36.dp)
                )
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "240x240 watch face preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black)
            )
        }
    }
}

@Composable
private fun TransferProgressCard(
    transferState: BulkTransferState,
    isTransferring: Boolean,
    onCancel: (() -> Unit)?,
    onDismiss: (() -> Unit)? = null
) {
    val accent = when (transferState.state) {
        TransferState.COMPLETE -> AccentGreen
        TransferState.ERROR -> AccentRed
        else -> AccentCyan
    }
    val percent = (transferState.progress * 100f).toInt().coerceIn(0, 100)

    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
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
                    text = (if (transferState.verifiedByWatch) "VERIFIED • " else "") + "${transferState.state.name} • $percent%",
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "${transferState.bytesSent}/${transferState.totalBytes} B",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            LinearProgressIndicator(
                progress = { transferState.progress.coerceIn(0f, 1f) },
                color = accent,
                trackColor = SurfaceDark,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = transferState.statusMessage.ifBlank { transferState.fileName },
                    color = TextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isTransferring && onCancel != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "CANCEL",
                            color = AccentRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                } else if (!isTransferring && onDismiss != null &&
                    (transferState.state == TransferState.COMPLETE || transferState.state == TransferState.ERROR)
                ) {
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "DISMISS",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
            if (transferState.lastAckHex.isNotBlank()) {
                Text(
                    text = "Last ACK: ${transferState.lastAckHex}",
                    color = TextSecondary,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, SurfaceBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                color = TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun StudioToggleChip(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.16f) else SurfaceDark,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (selected) accent else SurfaceBorder),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) accent else TextSecondary,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun parseComposeColor(hex: String, fallback: Color): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex.trim().let { if (it.startsWith("#")) it else "#$it" }))
    } catch (_: Exception) {
        fallback
    }
}

private fun queryFileName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}
