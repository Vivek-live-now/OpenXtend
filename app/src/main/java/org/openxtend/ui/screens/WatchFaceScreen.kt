package org.openxtend.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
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
import org.openxtend.data.HealthHistoryRepository
import org.openxtend.data.SavedFaceEntry
import org.openxtend.data.WatchFaceLibraryRepository
import org.openxtend.ui.components.CollapsibleSmartSection
import org.openxtend.ui.components.FluidStatusBadge
import org.openxtend.ui.theme.*
import org.openxtend.watchface.*

private data class AccentSwatch(
    val label: String,
    val primaryHex: String,
    val secondaryHex: String,
    val color: Color
)

private val AccentSwatches = listOf(
    AccentSwatch("Gold", "#FFD54F", "#FF8A80", Color(0xFFFFD54F)),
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
    watchIs24Hour: Boolean = true,
    transferState: BulkTransferState = BulkTransferState(),
    installedDials: List<WatchDialEntry> = emptyList(),
    dialListStatus: String = "Connect & tap Fetch Faces first",
    isFetchingDials: Boolean = false,
    hasFetchedDials: Boolean = false,
    dialListMaxSize: Long = 0L,
    screenInfoSummary: String = "",
    onFetchDials: (() -> Unit)? = null,
    onSwitchDial: ((String) -> Unit)? = null,
    onDeleteDial: ((String) -> Unit)? = null,
    onSetWallpaperStyle: ((location: Int, hideType: Int, widgetType: Int, timeColor: Int) -> Unit)? = null,
    onSyncTimeFormat: ((Boolean) -> Unit)? = null,
    onSyncWeatherNow: (() -> Unit)? = null,
    onProbeD1: ((fileName: String, payloadSize: Int, targetSlot: String, compression: Int, fileType: Int, prepareSlot: Boolean, onResult: (Boolean, String) -> Unit) -> Unit)? = null,
    onFlashBytes: ((fileName: String, data: ByteArray, targetSlot: String, sendSetFileInfo: Boolean, compression: Int, fileType: Int, prepareSlot: Boolean, wallpaperLoc: Int?, wallpaperColor: Int, wallpaperHideType: Int, wallpaperWidgetType: Int) -> Unit)? = null,
    onCancelFlash: (() -> Unit)? = null,
    onDismissTransfer: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = AppTheme.colors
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
    var probeNameMode by remember { mutableIntStateOf(4) } // 4=Auto Unique, 5=wallpaper.z, 0=custom1.iwf.lz, 1=iwf.lz, 2=custom1.iwf, 3=selectedSlot
    var probePrepareSlot by remember { mutableStateOf(false) }
    var switcherPreviewSize by remember { mutableStateOf(120 to 140) } // ~33KB RAW, matches witch2.iwf.lz preview_2.bmp (33,504 B)
    var switcherPreviewExt by remember { mutableStateOf("bmp") }
    var switcherPreviewStem by remember { mutableStateOf("preview") }
    var previewFormat by remember { mutableIntStateOf(NativeIwfBuilder.FORMAT_ARGB565) } // 0x85 vs 0x05 (pure RGB565 opaque)
    var iwfVersion by remember { mutableIntStateOf(1) } // 1 or 2 (witch2.iwf.lz uses 2)
    var editorProject by remember { mutableStateOf<ImportedWatchProject?>(null) }
    var showAdvancedTools by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var showNativeFlashDialog by remember { mutableStateOf(false) }
    var pendingDeleteDial by remember { mutableStateOf<String?>(null) }
    var pendingUnsafeFile by remember { mutableStateOf<Triple<String, ByteArray, String>?>(null) }
    var pendingInspectedBinary by remember { mutableStateOf<Triple<String, ByteArray, InspectedIwfBinary>?>(null) }
    var importedProject by remember { mutableStateOf<ImportedWatchProject?>(null) }
    var adaptImportedToId206 by remember { mutableStateOf(true) }
    var importedPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var customPhotoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pendingMainPhotoCrop by remember { mutableStateOf<Bitmap?>(null) }
    var showFinalProjectOnHero by remember { mutableStateOf(true) }
    val faceLibrary = remember { WatchFaceLibraryRepository(context) }
    val historyRepo = remember { HealthHistoryRepository(context) }
    var savedFaces by remember { mutableStateOf(faceLibrary.listFaces()) }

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

    val activeExt = if (d1Compression == 0x02) ".iwf.lz" else ".iwf"
    val autoUniqueName = remember(config.name, installedDials, activeExt) {
        NativeIwfBuilder.suggestUniqueDialName(config.name, installedDials.map { it.name }, activeExt)
    }
    val resolvedUploadName = when (probeNameMode) {
        4 -> autoUniqueName
        5 -> "wallpaper.z"
        0 -> "custom1.iwf.lz"
        1 -> "iwf.lz"
        2 -> "custom1.iwf"
        else -> selectedTargetSlot.ifBlank { autoUniqueName }
    }
    val isWallpaperZMode = resolvedUploadName.equals("wallpaper.z", ignoreCase = true)
    val effectivePrepareSlot = probePrepareSlot && !isWallpaperZMode
    val previewFileName = "$switcherPreviewStem.$switcherPreviewExt"
    val stockDialCount = installedDials.count { it.name.startsWith("local_", ignoreCase = true) }
    val customDialCount = installedDials.size - stockDialCount

    val isTransferring = transferState.state in setOf(
        TransferState.PREPARING,
        TransferState.TRANSFERRING,
        TransferState.VERIFYING
    )

    // Tick the live OLED preview (550ms for animated sprites, 1s with seconds, 15s idle)
    val isAnimatableStyle = config.style == WatchFaceStyle.DESIGNER_SHOWCASE || config.style == WatchFaceStyle.SAIYAN_AURA
    LaunchedEffect(config.showSeconds, config.animateArtwork, config.style) {
        val intervalMs = when {
            config.animateArtwork && isAnimatableStyle -> 550L
            config.showSeconds -> 1000L
            else -> 15_000L
        }
        while (true) {
            delay(intervalMs)
            clockTick++
        }
    }

    val previewBitmap = remember(
        config,
        clockTick,
        displaySteps,
        displayHr,
        displayBattery,
        displayTempC,
        customPhotoBitmap
    ) {
        val animFrame = if (config.animateArtwork && isAnimatableStyle) {
            clockTick % 4
        } else {
            0
        }
        WatchFaceGenerator.renderPreviewBitmap(
            config = config,
            steps = displaySteps,
            heartRate = displayHr,
            batteryPercent = displayBattery,
            tempC = displayTempC,
            customPhoto = customPhotoBitmap,
            animFrame = animFrame
        )
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isWorking = true
            try {
                val decoded = withContext(Dispatchers.IO) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val src = ImageDecoder.createSource(context.contentResolver, uri)
                        ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            decoder.isMutableRequired = true
                        }
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    } ?: throw IllegalStateException("Unable to decode image")
                }
                pendingMainPhotoCrop = decoded
            } catch (e: Exception) {
                actionMessage = "Photo load failed: ${e.message}" to true
            } finally {
                isWorking = false
            }
        }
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
                } else if (!validation.kind.isHardwareSafe) {
                    if (!isConnected) {
                        actionMessage = "Invalid/non-native: ${validation.summary}" to true
                    } else {
                        pendingUnsafeFile = Triple(fileName, bytes, validation.summary)
                    }
                } else {
                    val inspected = withContext(Dispatchers.IO) {
                        IwfContainerCodec.inspectIwfBinary(bytes)
                    }
                    if (inspected != null) {
                        pendingInspectedBinary = Triple(fileName, bytes, inspected)
                    } else if (!isConnected) {
                        actionMessage = "Validated: ${validation.summary}. Connect watch to flash." to false
                    } else if (onFlashBytes == null) {
                        actionMessage = "Loaded $fileName (${bytes.size} B), flash handler not attached." to true
                    } else if (!hasFetchedDials && installedDials.isEmpty()) {
                        actionMessage = "Fetch installed watch faces first (limited watch storage — pick a slot to replace)." to true
                    } else {
                        val slot = selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() }
                        actionMessage = "Verified ${validation.summary}. Uploading to replace ${slot.ifBlank { "default slot" }}..." to false
                        onFlashBytes(fileName, bytes, slot, sendD1SetFileInfo, d1Compression, d1FileType, effectivePrepareSlot, null, 0xFFFFFF, 0, 1)
                    }
                }
            } catch (e: Exception) {
                actionMessage = "File read failed: ${e.message}" to true
            } finally {
                isWorking = false
            }
        }
    }

    LaunchedEffect(importedProject, adaptImportedToId206, displaySteps, displayHr, displayBattery, displayTempC) {
        val proj = importedProject
        if (proj == null) {
            importedPreviewBitmap = null
        } else {
            importedPreviewBitmap = withContext(Dispatchers.IO) {
                IwfContainerCodec.renderProjectPreviewBitmap(
                    project = proj,
                    adaptToId206 = adaptImportedToId206,
                    steps = displaySteps,
                    heartRate = displayHr,
                    batteryPercent = displayBattery,
                    tempC = displayTempC
                )
            }
        }
    }

    val zipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isWorking = true
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val zipBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Unable to read ZIP file")
                    IwfContainerCodec.parseProjectZip(zipBytes)
                }
                importedProject = parsed
                adaptImportedToId206 = true
                showFinalProjectOnHero = true
                actionMessage = "Loaded VeryWatchTool project '${parsed.projectName}' (${parsed.sourceDeviceId} ${parsed.sourceWidth}×${parsed.sourceHeight}, ${parsed.widgetSummaries.size} widgets)" to false
            } catch (e: Exception) {
                actionMessage = "Project ZIP load failed: ${e.message}" to true
            } finally {
                isWorking = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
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
                    color = colors.primary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "240×280 (ID206) • CLOUD-DIAL STUDIO + .IWF.LZ",
                    color = colors.textSecondary,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            FluidStatusBadge(
                label = if (isConnected) "LINKED" else "OFFLINE",
                accent = if (isConnected) colors.secondary else colors.red,
                pulse = isConnected
            )
        }

        // Live 240x240 Watch Bezel Preview
        Card(
            colors = CardDefaults.cardColors(containerColor = colors.card),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val heroBmp = if (showFinalProjectOnHero && importedPreviewBitmap != null) {
                    importedPreviewBitmap!!
                } else {
                    previewBitmap
                }
                val showingFinal = showFinalProjectOnHero && importedProject != null && importedPreviewBitmap != null
                WatchBezelPreview(
                    bitmap = heroBmp,
                    accentHex = config.primaryColorHex
                )
                if (importedProject != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StudioToggleChip(
                            label = "★ Final Project",
                            selected = showFinalProjectOnHero,
                            accent = AppTheme.colors.secondary,
                            onClick = { showFinalProjectOnHero = true }
                        )
                        StudioToggleChip(
                            label = "Studio Preset",
                            selected = !showFinalProjectOnHero,
                            accent = AppTheme.colors.primary,
                            onClick = { showFinalProjectOnHero = false }
                        )
                        OutlinedButton(
                            onClick = { editorProject = importedProject },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, AppTheme.colors.primary)
                        ) {
                            Text("Edit", color = AppTheme.colors.primary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(
                    text = if (showingFinal) {
                        val proj = importedProject!!
                        "FINAL PREVIEW: ${proj.projectName.uppercase()} • ${proj.widgetSummaries.size} LAYERS • ${proj.subFolderImages.size} FONTS"
                    } else {
                        "${config.name.uppercase()} • ${config.style.displayName.uppercase()} • " +
                            when {
                                allLiveTelemetry -> "LIVE WATCH DATA"
                                anyLiveTelemetry -> "LIVE + PREVIEW FALLBACKS"
                                else -> "PREVIEW DATA"
                            }
                    },
                    color = AppTheme.colors.textSecondary,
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
                    color = if (installedDials.isNotEmpty()) AppTheme.colors.secondary else AppTheme.colors.textSecondary,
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
                    border = BorderStroke(1.dp, AppTheme.colors.primary.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    if (isFetchingDials) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = AppTheme.colors.primary
                        )
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = AppTheme.colors.primary, modifier = Modifier.size(15.dp))
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Fetch", fontSize = 11.sp, color = AppTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                }
            }

            if (installedDials.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "$stockDialCount stock + $customDialCount custom — boAt Xtend allows ~2–3 custom + wallpaper.z (Auto Unique avoids colliding names):",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(6.dp))
                installedDials.forEach { dial ->
                    val isSelected = selectedTargetSlot == dial.name
                    Surface(
                        color = if (isSelected) AppTheme.colors.primary.copy(alpha = 0.12f) else AppTheme.colors.surface,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isSelected) AppTheme.colors.primary else AppTheme.colors.border),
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
                                        selectedColor = AppTheme.colors.primary,
                                        unselectedColor = AppTheme.colors.textSecondary
                                    ),
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = dial.name,
                                        color = AppTheme.colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = "type=${dial.dialType}" +
                                            if (dial.isActiveReported) " • reported active*" else "",
                                        color = AppTheme.colors.textSecondary,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                TextButton(
                                    onClick = { onSwitchDial?.invoke(dial.name) },
                                    enabled = isConnected && !isTransferring,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("Use", color = AppTheme.colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                if (!dial.name.startsWith("local_", ignoreCase = true) && onDeleteDial != null) {
                                    IconButton(
                                        onClick = { pendingDeleteDial = dial.name },
                                        enabled = isConnected && !isTransferring,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete ${dial.name}",
                                            tint = AppTheme.colors.red,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    text = (if (dialListMaxSize > 0L) "Reported maxSize=$dialListMaxSize • " else "") +
                        (if (screenInfoSummary.isNotBlank()) "Screen: $screenInfoSummary • " else "") +
                        "*Active flag may stay stale. Delete a custom face if D1 01 0E (full) appears.",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            pendingDeleteDial?.let { dialName ->
                AlertDialog(
                    onDismissRequest = { pendingDeleteDial = null },
                    title = { Text("Delete Watch Face?", color = AppTheme.colors.red) },
                    text = {
                        Text(
                            "Send V3 0x0008 (operate=2) to delete \"$dialName\" from the watch and free storage space?\n\n" +
                                "The face list will refresh automatically after deletion.",
                            color = AppTheme.colors.textPrimary,
                            fontSize = 13.sp
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                pendingDeleteDial = null
                                onDeleteDial?.invoke(dialName)
                            }
                        ) {
                            Text("Delete", color = AppTheme.colors.red, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDeleteDial = null }) {
                            Text("Cancel", color = AppTheme.colors.textSecondary)
                        }
                    },
                    containerColor = AppTheme.colors.card
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            CollapsibleSmartSection(
                title = "ADVANCED & DIAGNOSTICS",
                subtitle = "$resolvedUploadName • preview=${if (previewFormat == NativeIwfBuilder.FORMAT_RGB565) "0x05" else "0x85"} • v$iwfVersion",
                icon = Icons.Default.Tune,
                expanded = showAdvancedTools,
                onToggle = { showAdvancedTools = !showAdvancedTools }
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Send D1 08 pre-info (unsupported on fw 15 — keep OFF)",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = sendD1SetFileInfo,
                    onCheckedChange = { sendD1SetFileInfo = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.primary,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surface,
                        uncheckedBorderColor = AppTheme.colors.border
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
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                StudioToggleChip(
                    label = "0x02 FastLZ (.iwf.lz)",
                    selected = d1Compression == 0x02,
                    accent = AppTheme.colors.primary,
                    modifier = Modifier.weight(1f),
                    onClick = { d1Compression = 0x02 }
                )
                StudioToggleChip(
                    label = "0x00 Raw (.iwf)",
                    selected = d1Compression == 0x00,
                    accent = AppTheme.colors.primary,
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
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                listOf(0xFF to "0xFF", 0x01 to "0x01", 0x02 to "0x02").forEach { (ft, lbl) ->
                    StudioToggleChip(
                        label = lbl,
                        selected = d1FileType == ft,
                        accent = AppTheme.colors.primary,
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
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                StudioToggleChip(
                    label = "1024 B (ID206)",
                    selected = fastLzBlockSize == 1024,
                    accent = AppTheme.colors.secondary,
                    modifier = Modifier.weight(1f),
                    onClick = { fastLzBlockSize = 1024 }
                )
                StudioToggleChip(
                    label = "4096 B",
                    selected = fastLzBlockSize == 4096,
                    accent = AppTheme.colors.primary,
                    modifier = Modifier.weight(1f),
                    onClick = { fastLzBlockSize = 4096 }
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Probe name (no data sent — safe D1 01 check):",
                color = AppTheme.colors.textSecondary,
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
                listOf(
                    4 to "Auto Unique ($autoUniqueName)",
                    5 to "wallpaper.z (3rd Photo Slot)",
                    0 to "custom1.iwf.lz",
                    1 to "iwf.lz",
                    2 to "custom1.iwf",
                    3 to slotLabel
                ).forEach { (mode, lbl) ->
                    FilterChip(
                        selected = probeNameMode == mode,
                        onClick = { probeNameMode = mode },
                        label = { Text(lbl, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace) }
                    )
                }
            }
            Text(
                text = "Next upload filename: $resolvedUploadName",
                color = AppTheme.colors.secondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            )
            if (isWallpaperZMode) {
                Text(
                    text = "wallpaper.z mode: builds makePhoto 240×280 RAW\\0 FastLZ (no iwf\\0, op=3 OFF) + V3 0x0032 style",
                    color = AppTheme.colors.primary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            } else {
                Text(
                    text = "Switcher preview thumbnail ($previewFileName ${switcherPreviewSize.first}×${switcherPreviewSize.second}):",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        (120 to 140) to "120×140 (33K)",
                        (144 to 168) to "144×168 (48K)",
                        (156 to 182) to "156×182 (57K)",
                        (168 to 196) to "168×196 (66K)",
                        (240 to 280) to "240×280"
                    ).forEach { (dims, lbl) ->
                        FilterChip(
                            selected = switcherPreviewSize == dims,
                            onClick = { switcherPreviewSize = dims },
                            label = { Text(lbl, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                    listOf("bmp" to ".bmp", "png" to ".png").forEach { (ext, lbl) ->
                        FilterChip(
                            selected = switcherPreviewExt == ext,
                            onClick = { switcherPreviewExt = ext },
                            label = { Text(lbl, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                    listOf("preview" to "preview.*", "preview_2" to "preview_2.*").forEach { (stem, lbl) ->
                        FilterChip(
                            selected = switcherPreviewStem == stem,
                            onClick = { switcherPreviewStem = stem },
                            label = { Text(lbl, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Preview pixel format & iwf.json version (test black carousel preview on fw 15):",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StudioToggleChip(
                        label = "fmt 0x85 (ARGB565)",
                        selected = previewFormat == NativeIwfBuilder.FORMAT_ARGB565,
                        accent = AppTheme.colors.primary,
                        modifier = Modifier.weight(1f),
                        onClick = { previewFormat = NativeIwfBuilder.FORMAT_ARGB565 }
                    )
                    StudioToggleChip(
                        label = "fmt 0x05 (RGB565)",
                        selected = previewFormat == NativeIwfBuilder.FORMAT_RGB565,
                        accent = AppTheme.colors.secondary,
                        modifier = Modifier.weight(1f),
                        onClick = { previewFormat = NativeIwfBuilder.FORMAT_RGB565 }
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StudioToggleChip(
                        label = "iwf.json v1",
                        selected = iwfVersion == 1,
                        accent = AppTheme.colors.primary,
                        modifier = Modifier.weight(1f),
                        onClick = { iwfVersion = 1 }
                    )
                    StudioToggleChip(
                        label = "iwf.json v2 (witch2)",
                        selected = iwfVersion == 2,
                        accent = AppTheme.colors.secondary,
                        modifier = Modifier.weight(1f),
                        onClick = { iwfVersion = 2 }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isWallpaperZMode) {
                        "V3 0x0008 op=3 forced OFF for wallpaper.z"
                    } else {
                        "Include V3 0x0008 op=3 before upload/probe"
                    },
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = effectivePrepareSlot,
                    enabled = !isWallpaperZMode,
                    onCheckedChange = { probePrepareSlot = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.primary,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surface,
                        uncheckedBorderColor = AppTheme.colors.border
                    )
                )
            }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        isWorking = true
                        val built = withContext(Dispatchers.IO) {
                            if (isWallpaperZMode) {
                                NativeIwfBuilder.buildWallpaperZFromPhoto(
                                    config = config,
                                    customPhoto = customPhotoBitmap,
                                    blockSize = fastLzBlockSize
                                )
                            } else {
                                NativeIwfBuilder.buildFromWatchFaceConfig(
                                    config = config,
                                    blockSize = fastLzBlockSize,
                                    customPhoto = customPhotoBitmap,
                                    previewWidth = switcherPreviewSize.first,
                                    previewHeight = switcherPreviewSize.second,
                                    previewFileName = previewFileName,
                                    previewFormat = previewFormat,
                                    iwfVersion = iwfVersion
                                )
                            }
                        }
                        val useBytes = if (d1Compression == 0x02) built.compressedIwfLz else built.rawIwf
                        val pName = resolvedUploadName
                        val slot = if (effectivePrepareSlot) selectedTargetSlot else ""
                        probeResult = "Probing D1 01 (NO data sent)..." to false
                        actionMessage = "Probing D1 01 (NO data sent): type=0x${"%02X".format(d1FileType)} comp=0x${"%02X".format(d1Compression)} size=${useBytes.size} name=$pName..." to false
                        onProbeD1?.invoke(pName, useBytes.size, slot, d1Compression, d1FileType, effectivePrepareSlot) { ok, msg ->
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
                border = BorderStroke(1.dp, AppTheme.colors.secondary.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.NetworkCheck, contentDescription = null, tint = AppTheme.colors.secondary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Safe D1 01 Probe (No Data Sent)", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.colors.secondary)
            }
            probeResult?.let { (msg, isErr) ->
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    color = (if (isErr) AppTheme.colors.red else AppTheme.colors.secondary).copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isErr) AppTheme.colors.red else AppTheme.colors.secondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = if (isErr) AppTheme.colors.red else AppTheme.colors.secondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(8.dp)
                    )
                }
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
                    val accent = parseComposeColor(preset.primaryColorHex, AppTheme.colors.primary)
                    Surface(
                        color = if (selected) accent.copy(alpha = 0.14f) else AppTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) accent else AppTheme.colors.border
                        ),
                        modifier = Modifier
                            .width(146.dp)
                            .clickable {
                                config = preset
                                if (preset.style == WatchFaceStyle.PHOTO_WALLPAPER) {
                                    probeNameMode = 5
                                } else if (probeNameMode == 5) {
                                    probeNameMode = 4
                                }
                            }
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
                                    color = AppTheme.colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = preset.preset.subtitle,
                                color = AppTheme.colors.textSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // 8 Additional Editable Cloud-Dial Templates (16 total presets!)
        SectionCard(title = "ULTIMATE TEMPLATES (+8 • TAP TO EDIT)") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioTemplates.TEMPLATES.forEach { tmpl ->
                    val accent = parseComposeColor(tmpl.accentHex, AppTheme.colors.primary)
                    Surface(
                        color = AppTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .width(138.dp)
                            .clickable {
                                scope.launch {
                                    isWorking = true
                                    val built = withContext(Dispatchers.IO) {
                                        StudioTemplates.buildTemplateProject(tmpl.id, customPhotoBitmap)
                                    }
                                    isWorking = false
                                    importedProject = built
                                    showFinalProjectOnHero = true
                                    editorProject = built
                                    historyRepo.incrementFacesDesigned()
                                    actionMessage = "Opened '${tmpl.name}' in Ultimate Editor!" to false
                                }
                            }
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(accent))
                                Text(tmpl.name, color = AppTheme.colors.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(tmpl.subtitle, color = AppTheme.colors.textSecondary, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Saved Watch Faces Library
        if (savedFaces.isNotEmpty() || importedProject != null) {
            SectionCard(title = "SAVED FACES LIBRARY (${savedFaces.size})") {
                importedProject?.let { proj ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val entry = withContext(Dispatchers.IO) {
                                        faceLibrary.saveFace(proj, importedPreviewBitmap)
                                    }
                                    savedFaces = faceLibrary.listFaces()
                                    historyRepo.incrementFacesDesigned()
                                    actionMessage = "Saved '${entry.name}' to local Face Library!" to false
                                }
                            },
                            border = BorderStroke(1.dp, AppTheme.colors.secondary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.BookmarkAdd, null, tint = AppTheme.colors.secondary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Save Current", color = AppTheme.colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                val bmp = importedPreviewBitmap ?: return@OutlinedButton
                                scope.launch {
                                    val png = withContext(Dispatchers.IO) {
                                        WatchFaceLibraryRepository.renderBezelMockupPng(bmp, proj.projectName)
                                    }
                                    WatchFaceLibraryRepository.shareFile(context, "${proj.projectName}_mockup.png", png, "image/png")
                                }
                            },
                            border = BorderStroke(1.dp, AppTheme.colors.primary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Share, null, tint = AppTheme.colors.primary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Share Mockup", color = AppTheme.colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (savedFaces.isNotEmpty()) Spacer(Modifier.height(8.dp))
                }
                if (savedFaces.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        savedFaces.forEach { entry ->
                            val thumb = remember(entry.thumbPath) {
                                runCatching { BitmapFactory.decodeFile(entry.thumbPath) }.getOrNull()
                            }
                            Surface(
                                color = AppTheme.colors.surface,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, AppTheme.colors.border),
                                modifier = Modifier.width(104.dp).clickable {
                                    scope.launch {
                                        val loaded = withContext(Dispatchers.IO) { faceLibrary.loadProject(entry) }
                                        if (loaded != null) {
                                            importedProject = loaded
                                            showFinalProjectOnHero = true
                                            actionMessage = "Loaded '${entry.name}' from Library!" to false
                                        }
                                    }
                                }
                            ) {
                                Column(modifier = Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    thumb?.let {
                                        Image(bitmap = it.asImageBitmap(), contentDescription = entry.name, modifier = Modifier.width(72.dp).height(84.dp).clip(RoundedCornerShape(8.dp)))
                                    }
                                    Text(entry.name, color = AppTheme.colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    val loaded = withContext(Dispatchers.IO) { faceLibrary.loadProject(entry) }
                                                    if (loaded != null) {
                                                        importedProject = loaded
                                                        showFinalProjectOnHero = true
                                                        editorProject = loaded
                                                    }
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                        ) { Text("Edit", color = AppTheme.colors.primary, fontSize = 9.5.sp) }
                                        TextButton(
                                            onClick = {
                                                faceLibrary.deleteFace(entry.id)
                                                savedFaces = faceLibrary.listFaces()
                                            },
                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                        ) { Text("Del", color = AppTheme.colors.red, fontSize = 9.5.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Style Chips (Designer Showcase full-width + 2-column grid)
        SectionCard(title = "LAYOUT STYLE") {
            val featuredStyle = WatchFaceStyle.DESIGNER_SHOWCASE
            val otherStyles = WatchFaceStyle.entries.filter { it != featuredStyle }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioToggleChip(
                    label = "★ ${featuredStyle.displayName} (Showcase)",
                    selected = config.style == featuredStyle,
                    accent = Color(0xFFFFD54F),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        config = config.copy(style = featuredStyle)
                        if (probeNameMode == 5) probeNameMode = 4
                    }
                )
                otherStyles.chunked(2).forEach { rowStyles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowStyles.forEach { style ->
                            StudioToggleChip(
                                label = style.displayName,
                                selected = config.style == style,
                                accent = AppTheme.colors.primary,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    config = config.copy(style = style)
                                    if (style == WatchFaceStyle.PHOTO_WALLPAPER) {
                                        probeNameMode = 5
                                    } else if (probeNameMode == 5) {
                                        probeNameMode = 4
                                    }
                                }
                            )
                        }
                        if (rowStyles.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            if (config.style == WatchFaceStyle.ANALOG_CLASSIC) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = AppTheme.colors.border, thickness = 1.dp)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "ANALOG DIAL, NEEDLES & PHOTO BACKGROUND",
                    color = AppTheme.colors.primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { photoPickerLauncher.launch("image/*") },
                        border = BorderStroke(1.dp, AppTheme.colors.primary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = AppTheme.colors.primary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (customPhotoBitmap == null) "Pick Photo BG" else "Change Photo BG",
                            color = AppTheme.colors.primary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (customPhotoBitmap != null) {
                        OutlinedButton(
                            onClick = { customPhotoBitmap = null },
                            border = BorderStroke(1.dp, AppTheme.colors.border),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Clear", color = AppTheme.colors.textSecondary, fontSize = 11.5.sp)
                        }
                    }
                }
                if (customPhotoBitmap != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Photo Dim Scrim: ${(config.analogBgDim * 100).toInt()}% (keeps hands legible)",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Slider(
                        value = config.analogBgDim,
                        onValueChange = { config = config.copy(analogBgDim = it) },
                        valueRange = 0f..0.8f,
                        colors = SliderDefaults.colors(thumbColor = AppTheme.colors.primary, activeTrackColor = AppTheme.colors.primary)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text("Dial Face Style:", color = AppTheme.colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AnalogDialStyle.entries.forEach { d ->
                        FilterChip(
                            selected = config.analogDialStyleId == d.id,
                            onClick = { config = config.copy(analogDialStyleId = d.id) },
                            label = { Text(d.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text("Needle / Hand Style:", color = AppTheme.colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AnalogHandStyle.entries.forEach { hs ->
                        FilterChip(
                            selected = config.analogHandStyleId == hs.id,
                            onClick = { config = config.copy(analogHandStyleId = hs.id) },
                            label = { Text(hs.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                }
            }

            if (config.style == WatchFaceStyle.PHOTO_WALLPAPER) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = AppTheme.colors.border, thickness = 1.dp)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "CUSTOM PHOTO (3RD SLOT: wallpaper.z)",
                    color = AppTheme.colors.primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { photoPickerLauncher.launch("image/*") },
                        border = BorderStroke(1.dp, AppTheme.colors.primary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = AppTheme.colors.primary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (customPhotoBitmap == null) "Pick Gallery Photo" else "Change Photo",
                            color = AppTheme.colors.primary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (customPhotoBitmap != null) {
                        OutlinedButton(
                            onClick = { customPhotoBitmap = null },
                            border = BorderStroke(1.dp, AppTheme.colors.border),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Reset", color = AppTheme.colors.textSecondary, fontSize = 11.5.sp)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Clock Position (V3 0x0032 3×3 grid — 0 is invalid on fw 15):",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        listOf(1 to "TL", 2 to "TC", 3 to "TR"),
                        listOf(4 to "ML", 5 to "C", 6 to "MR"),
                        listOf(7 to "BL", 8 to "BC", 9 to "BR")
                    ).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowItems.forEach { (loc, lbl) ->
                                StudioToggleChip(
                                    label = "$lbl ($loc)",
                                    selected = config.wallpaperGridLocation == loc,
                                    accent = AppTheme.colors.secondary,
                                    modifier = Modifier.weight(1f),
                                    onClick = { config = config.copy(wallpaperGridLocation = loc) }
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Sub-Widget (above/below clock):",
                    color = AppTheme.colors.textSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        1 to "Date/Day",
                        2 to "Steps",
                        3 to "Dist",
                        4 to "Cal",
                        5 to "HR",
                        6 to "Battery"
                    ).forEach { (wType, wLbl) ->
                        FilterChip(
                            selected = config.wallpaperWidgetType == wType,
                            onClick = { config = config.copy(wallpaperWidgetType = wType, wallpaperHideWidget = false) },
                            label = { Text(wLbl, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Show sub-widget (hide_type=${if (config.wallpaperHideWidget) 1 else 0})",
                        color = AppTheme.colors.textPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Switch(
                        checked = !config.wallpaperHideWidget,
                        onCheckedChange = { show -> config = config.copy(wallpaperHideWidget = !show) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppTheme.colors.background,
                            checkedTrackColor = AppTheme.colors.primary,
                            uncheckedThumbColor = AppTheme.colors.textSecondary,
                            uncheckedTrackColor = AppTheme.colors.surface,
                            uncheckedBorderColor = AppTheme.colors.border
                        )
                    )
                }
                if (onSetWallpaperStyle != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = {
                            val rgb = runCatching {
                                android.graphics.Color.parseColor(config.primaryColorHex) and 0x00FFFFFF
                            }.getOrDefault(0xFFFFFF)
                            val hideType = if (config.wallpaperHideWidget) 1 else 0
                            onSetWallpaperStyle(config.wallpaperGridLocation, hideType, config.wallpaperWidgetType, rgb)
                            actionMessage = "Applied V3 0x0032 style (loc=${config.wallpaperGridLocation}, widget=${config.wallpaperWidgetType}, hide=$hideType)" to false
                        },
                        enabled = isConnected && !isWorking && !isTransferring,
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.primary, contentColor = AppTheme.colors.background),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Apply Style Now (No Re-Flash Needed)", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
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
                                color = if (isSelected) AppTheme.colors.textPrimary else AppTheme.colors.border,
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
                                tint = AppTheme.colors.background,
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
                placeholder = { Text("OPENXTEND", color = AppTheme.colors.textSecondary) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AppTheme.colors.primary,
                    unfocusedBorderColor = AppTheme.colors.border,
                    focusedTextColor = AppTheme.colors.textPrimary,
                    unfocusedTextColor = AppTheme.colors.textPrimary,
                    focusedLabelColor = AppTheme.colors.primary,
                    unfocusedLabelColor = AppTheme.colors.textSecondary,
                    cursorColor = AppTheme.colors.primary,
                    focusedContainerColor = AppTheme.colors.surface,
                    unfocusedContainerColor = AppTheme.colors.surface
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Widget Toggles + Clock Switches
        SectionCard(title = "WIDGETS & CLOCK") {
            val widgets = WatchFaceWidget.entries
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                widgets.chunked(3).forEach { rowWidgets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowWidgets.forEach { widget ->
                            val enabled = widget in config.enabledWidgets
                            StudioToggleChip(
                                label = widget.displayName,
                                selected = enabled,
                                accent = AppTheme.colors.secondary,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val next = if (enabled) config.enabledWidgets - widget else config.enabledWidgets + widget
                                    config = config.copy(enabledWidgets = next)
                                }
                            )
                        }
                        repeat(3 - rowWidgets.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = AppTheme.colors.border, thickness = 1.dp)
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "24-Hour Clock (pushes 0x03 0x11 on flash)",
                    color = AppTheme.colors.textPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                Switch(
                    checked = config.is24Hour,
                    onCheckedChange = { config = config.copy(is24Hour = it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.primary,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surface,
                        uncheckedBorderColor = AppTheme.colors.border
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
                    color = AppTheme.colors.textPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace
                )
                Switch(
                    checked = config.showSeconds,
                    onCheckedChange = { config = config.copy(showSeconds = it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.primary,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surface,
                        uncheckedBorderColor = AppTheme.colors.border
                    )
                )
            }

            if (config.style == WatchFaceStyle.DESIGNER_SHOWCASE || config.style == WatchFaceStyle.SAIYAN_AURA) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (config.style == WatchFaceStyle.SAIYAN_AURA) {
                                "Animate Saiyan Aura ('anima')"
                            } else {
                                "Animate Cat Eyes ('anima')"
                            },
                            color = Color(0xFFFFD54F),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = if (config.style == WatchFaceStyle.SAIYAN_AURA) {
                                "fw 15 confirmed static on frame 0 (turn=0/1 tested) — OFF keeps SSJ Gold"
                            } else {
                                "fw 15 confirmed static on frame 0 (turn=0/1 tested; keeps static artwork)"
                            },
                            color = AppTheme.colors.textSecondary,
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = config.animateArtwork,
                        onCheckedChange = { config = config.copy(animateArtwork = it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppTheme.colors.background,
                            checkedTrackColor = Color(0xFFFFD54F),
                            uncheckedThumbColor = AppTheme.colors.textSecondary,
                            uncheckedTrackColor = AppTheme.colors.surface,
                            uncheckedBorderColor = AppTheme.colors.border
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                color = AppTheme.colors.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, AppTheme.colors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Watch: HR=${if (watchHeartRate > 0) "$watchHeartRate" else "--"} • Steps=$watchSteps • Weather=${watchTempC?.let { "${it}°C" } ?: "Not synced"} • Format=${if (watchIs24Hour) "24h" else "12h"}",
                        color = AppTheme.colors.textSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    OutlinedButton(
                        onClick = {
                            onSyncTimeFormat?.invoke(config.is24Hour)
                            onSyncWeatherNow?.invoke()
                            actionMessage = "Pushed ${if (config.is24Hour) "24h" else "12h"} format + syncing live weather..." to false
                        },
                        enabled = isConnected && !isWorking && !isTransferring,
                        border = BorderStroke(1.dp, AppTheme.colors.primary.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, tint = AppTheme.colors.primary, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Sync ${if (config.is24Hour) "24h" else "12h"} Clock & Weather Now",
                            color = AppTheme.colors.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Imported VeryWatchTool / CloudDialMake Project Card
        importedProject?.let { proj ->
            SectionCard(title = "IMPORTED PROJECT (CLOUDDIALMAKE)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(108.dp)
                            .height(126.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black)
                            .border(1.dp, AppTheme.colors.primary.copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = importedPreviewBitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Imported project preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), color = AppTheme.colors.primary)
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = proj.projectName,
                            color = AppTheme.colors.primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Src: ${proj.sourceDeviceId} (${proj.sourceWidth}×${proj.sourceHeight})\n" +
                                "Widgets: ${proj.widgetSummaries.size} • Fonts: ${proj.subFolderImages.size} • Root imgs: ${proj.rootImages.size}" +
                                (WatchFaceAssetStudio.countUnusedAssets(proj).let { (uf, ur) ->
                                    if (uf > 0 || ur > 0) "\nUnused: $uf font(s), $ur img(s) (auto-cleaned on flash)" else ""
                                }),
                            color = AppTheme.colors.textSecondary,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        if (proj.warnings.isNotEmpty()) {
                            Text(
                                text = proj.warnings.joinToString("\n• ", prefix = "• "),
                                color = Color(0xFFFFD54F),
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Adapt layout & assets to 240×280 (ID206)",
                        color = AppTheme.colors.textPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = adaptImportedToId206,
                        onCheckedChange = { adaptImportedToId206 = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppTheme.colors.background,
                            checkedTrackColor = AppTheme.colors.primary,
                            uncheckedThumbColor = AppTheme.colors.textSecondary,
                            uncheckedTrackColor = AppTheme.colors.surface,
                            uncheckedBorderColor = AppTheme.colors.border
                        )
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isWorking = true
                                val res = withContext(Dispatchers.IO) {
                                    val bundle = IwfContainerCodec.compileProjectToNativeIwf(
                                        project = proj,
                                        adaptToId206 = adaptImportedToId206,
                                        previewWidth = switcherPreviewSize.first,
                                        previewHeight = switcherPreviewSize.second,
                                        previewFileName = previewFileName,
                                        blockSize = fastLzBlockSize,
                                        previewFormat = previewFormat,
                                        iwfVersion = iwfVersion
                                    )
                                    NativeIwfBuilder.saveBundleToDownloads(context, bundle)
                                        .map { bundle to it }
                                }
                                isWorking = false
                                actionMessage = res.fold(
                                    onSuccess = { (bundle, paths) ->
                                        "Compiled '${proj.projectName}' (-${bundle.compressionRatioPercent}%):\n• ${paths.first}\n• ${paths.second}" to false
                                    },
                                    onFailure = { "Compile failed: ${it.message}" to true }
                                )
                            }
                        },
                        enabled = !isWorking && !isTransferring,
                        border = BorderStroke(1.dp, AppTheme.colors.secondary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save .iwf.lz", color = AppTheme.colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                if (!hasFetchedDials && installedDials.isEmpty()) {
                                    actionMessage = "Fetch installed watch faces first before flashing." to true
                                    return@launch
                                }
                                isWorking = true
                                val compiled = withContext(Dispatchers.IO) {
                                    runCatching {
                                        IwfContainerCodec.compileProjectToNativeIwf(
                                            project = proj,
                                            adaptToId206 = adaptImportedToId206,
                                            previewWidth = switcherPreviewSize.first,
                                            previewHeight = switcherPreviewSize.second,
                                            previewFileName = previewFileName,
                                            blockSize = fastLzBlockSize,
                                            previewFormat = previewFormat,
                                            iwfVersion = iwfVersion
                                        )
                                    }
                                }
                                isWorking = false
                                compiled.fold(
                                    onSuccess = { bundle ->
                                        val uploadName = NativeIwfBuilder.suggestUniqueDialName(
                                            proj.projectName,
                                            installedDials.map { it.name },
                                            activeExt
                                        )
                                        val payload = if (d1Compression == 0x02) bundle.compressedIwfLz else bundle.rawIwf
                                        val slot = if (effectivePrepareSlot) selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() } else ""
                                        actionMessage = "Flashing compiled '$uploadName' (${payload.size} B, ${bundle.fileCount} assets)..." to false
                                        onFlashBytes?.invoke(uploadName, payload, slot, sendD1SetFileInfo, d1Compression, d1FileType, effectivePrepareSlot, null, 0xFFFFFF, 0, 1)
                                    },
                                    onFailure = { err ->
                                        actionMessage = "Compile failed: ${err.message}" to true
                                    }
                                )
                            }
                        },
                        enabled = isConnected && !isWorking && !isTransferring,
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.primary, contentColor = AppTheme.colors.background),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Flash Project", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { importedProject = null },
                        border = BorderStroke(1.dp, AppTheme.colors.border),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Close", color = AppTheme.colors.textSecondary, fontSize = 11.sp)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = { editorProject = proj },
                    enabled = !isWorking && !isTransferring,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary.copy(alpha = 0.16f),
                        contentColor = colors.primary
                    ),
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Edit Face: Images • Fonts • Colors • Analog", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Actions Card
        SectionCard(title = "EXPORT & SIDELOAD") {
            actionMessage?.let { (msg, isError) ->
                Surface(
                    color = (if (isError) AppTheme.colors.red else AppTheme.colors.secondary).copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isError) AppTheme.colors.red else AppTheme.colors.secondary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Text(
                        text = msg,
                        color = if (isError) AppTheme.colors.red else AppTheme.colors.secondary,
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
                            val bundle = if (isWallpaperZMode) {
                                NativeIwfBuilder.buildWallpaperZFromPhoto(
                                    config = config,
                                    customPhoto = customPhotoBitmap,
                                    blockSize = fastLzBlockSize
                                )
                            } else {
                                NativeIwfBuilder.buildFromWatchFaceConfig(
                                    config = config,
                                    blockSize = fastLzBlockSize,
                                    customPhoto = customPhotoBitmap,
                                    previewWidth = switcherPreviewSize.first,
                                    previewHeight = switcherPreviewSize.second,
                                    previewFileName = previewFileName,
                                    previewFormat = previewFormat,
                                    iwfVersion = iwfVersion
                                )
                            }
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
                    containerColor = AppTheme.colors.secondary,
                    contentColor = AppTheme.colors.background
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
                    containerColor = AppTheme.colors.primary,
                    contentColor = AppTheme.colors.background,
                    disabledContainerColor = AppTheme.colors.surface,
                    disabledContentColor = AppTheme.colors.textSecondary
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isConnected) {
                        "Flash Native → $resolvedUploadName"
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
                    title = { Text("Flash Native Watch Face?", color = AppTheme.colors.primary) },
                    text = {
                        val pName = resolvedUploadName
                        val op3Note = if (effectivePrepareSlot) "ON (${selectedTargetSlot.ifBlank { "none" }})" else "OFF (new slot)"
                        val buildDesc = if (isWallpaperZMode) {
                            "Builds a native 240×280 single RAW\\0 FastLZ photo wallpaper (makePhoto::makeFile, no iwf\\0) and sends V3 0x0032 clock style afterwards:\n"
                        } else {
                            "Builds a native 240×280 `iwf\\0` watch face for \"${config.style.displayName}\" ($previewFileName ${switcherPreviewSize.first}×${switcherPreviewSize.second}) and uploads as:\n"
                        }
                        Text(
                            buildDesc +
                                "• name=$pName, fileType=0x${"%02X".format(d1FileType)}, comp=0x${"%02X".format(d1Compression)}, blk=${fastLzBlockSize}B\n" +
                                "• V3 0x0008 op=3: $op3Note\n\n" +
                                "Includes all enabled widgets plus Seconds & AM/PM. Use Auto Unique to keep multiple custom faces installed (or wallpaper.z for the 3rd photo slot).",
                            color = AppTheme.colors.textPrimary,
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
                                        val bundle = if (isWallpaperZMode) {
                                            NativeIwfBuilder.buildWallpaperZFromPhoto(
                                                config = config,
                                                customPhoto = customPhotoBitmap,
                                                blockSize = fastLzBlockSize
                                            )
                                        } else {
                                            NativeIwfBuilder.buildFromWatchFaceConfig(
                                                config = config,
                                                blockSize = fastLzBlockSize,
                                                customPhoto = customPhotoBitmap,
                                                previewWidth = switcherPreviewSize.first,
                                                previewHeight = switcherPreviewSize.second,
                                                previewFileName = previewFileName,
                                                previewFormat = previewFormat,
                                                iwfVersion = iwfVersion
                                            )
                                        }
                                        val data = if (d1Compression == 0x02) bundle.compressedIwfLz else bundle.rawIwf
                                        resolvedUploadName to data
                                    }
                                    isWorking = false
                                    onSyncTimeFormat?.invoke(config.is24Hour)
                                    if (onFlashBytes != null) {
                                        val slot = if (effectivePrepareSlot) selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() } else ""
                                        val wpColor = runCatching {
                                            android.graphics.Color.parseColor(config.primaryColorHex) and 0x00FFFFFF
                                        }.getOrDefault(0xFFFFFF)
                                        actionMessage = "Flashing native $pName (${bytes.size} B, ${if (config.is24Hour) "24h" else "12h"}, blk=${fastLzBlockSize}B, type=0x${"%02X".format(d1FileType)}, comp=0x${"%02X".format(d1Compression)}, op3=${if (effectivePrepareSlot) "ON" else "OFF"})..." to false
                                        onFlashBytes(
                                            pName,
                                            bytes,
                                            slot,
                                            sendD1SetFileInfo,
                                            d1Compression,
                                            d1FileType,
                                            effectivePrepareSlot,
                                            if (isWallpaperZMode) config.wallpaperGridLocation else null,
                                            wpColor,
                                            if (config.wallpaperHideWidget) 1 else 0,
                                            config.wallpaperWidgetType
                                        )
                                    }
                                }
                            }
                        ) {
                            Text("Flash Now", color = AppTheme.colors.primary, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showNativeFlashDialog = false }) {
                            Text("Cancel", color = AppTheme.colors.textSecondary)
                        }
                    },
                    containerColor = AppTheme.colors.card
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
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.colors.textPrimary),
                border = BorderStroke(1.dp, AppTheme.colors.border),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Download, contentDescription = null, tint = AppTheme.colors.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Export Preview PNG + IWF1 (Local Only)", fontSize = 11.5.sp)
            }

            Text(
                text = "All 5 styles (Neko Designer, Digital Stacked, Digital Center, HUD Tactical, Analog Classic) compile to native 240×280 iwf\\0. Digital & Neko faces bake RGB565 gradients + glow directly into glyphs and include Date, Week, Steps, HR, Battery, Weather, Seconds & AM/PM!",
                color = AppTheme.colors.textSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 6.dp)
            )

            pendingUnsafeFile?.let { (fileName, bytes, summary) ->
                AlertDialog(
                    onDismissRequest = { pendingUnsafeFile = null },
                    title = { Text("Non-Native .iwf Rejected", color = AppTheme.colors.red) },
                    text = {
                        Text(
                            "$summary\n\nTarget slot: ${selectedTargetSlot.ifBlank { "(none)" }}\n\nSending a non-native file can be rejected with D1 02 09 or wedge the watch.",
                            color = AppTheme.colors.textPrimary,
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
                                onFlashBytes?.invoke(fileName, bytes, slot, sendD1SetFileInfo, d1Compression, d1FileType, effectivePrepareSlot, null, 0xFFFFFF, 0, 1)
                            }
                        ) {
                            Text("Force Send", color = AppTheme.colors.red, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingUnsafeFile = null }) {
                            Text("Cancel", color = AppTheme.colors.textSecondary)
                        }
                    },
                    containerColor = AppTheme.colors.card
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    scope.launch {
                        isWorking = true
                        val res = withContext(Dispatchers.IO) {
                            runCatching {
                                IwfContainerCodec.projectFromStudioConfig(config, customPhotoBitmap)
                            }
                        }
                        isWorking = false
                        res.fold(
                            onSuccess = { proj ->
                                importedProject = proj
                                showFinalProjectOnHero = true
                                editorProject = proj
                            },
                            onFailure = { err ->
                                actionMessage = "Editor open failed: ${err.message}" to true
                            }
                        )
                    }
                },
                enabled = !isWorking && !isTransferring,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary.copy(alpha = 0.16f),
                    contentColor = colors.primary
                ),
                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Edit, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Open Widget Editor (Cloud-Dial)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    scope.launch {
                        isWorking = true
                        val res = withContext(Dispatchers.IO) {
                            val zipBytes = IwfContainerCodec.exportStudioConfigAsProjectZip(config, customPhotoBitmap)
                            IwfContainerCodec.saveProjectZipToDownloads(context, config.name, zipBytes)
                        }
                        isWorking = false
                        actionMessage = res.fold(
                            onSuccess = { path -> "Exported VeryWatchTool/CloudDialMake project ZIP:\n• $path" to false },
                            onFailure = { err -> "ZIP export failed: ${err.message}" to true }
                        )
                    }
                },
                enabled = !isWorking && !isTransferring,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.colors.textPrimary),
                border = BorderStroke(1.dp, AppTheme.colors.primary.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.FolderZip, contentDescription = null, tint = AppTheme.colors.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Export Editable .zip (VeryWatchTool)", fontSize = 11.5.sp, color = AppTheme.colors.primary, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    zipPickerLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                },
                enabled = !isWorking && !isTransferring,
                border = BorderStroke(1.dp, AppTheme.colors.primary.copy(alpha = 0.75f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.colors.textPrimary),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Archive, contentDescription = null, tint = AppTheme.colors.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Import Project .zip (CloudDialMake)", fontWeight = FontWeight.SemiBold, color = AppTheme.colors.primary)
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    filePickerLauncher.launch(arrayOf("*/*"))
                },
                enabled = !isWorking && !isTransferring,
                border = BorderStroke(1.dp, AppTheme.colors.border),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.colors.textPrimary),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, tint = AppTheme.colors.secondary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Inspect / Flash Local .iwf / .iwf.lz", fontWeight = FontWeight.SemiBold)
            }

            pendingInspectedBinary?.let { (fileName, origBytes, info) ->
                val previewBmp = remember(info) { info.previewBitmap() ?: info.bgBitmap() }
                AlertDialog(
                    onDismissRequest = { pendingInspectedBinary = null },
                    title = { Text("Inspected: ${info.name}", color = AppTheme.colors.primary, fontSize = 16.sp) },
                    text = {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.verticalScroll(rememberScrollState())
                        ) {
                            if (previewBmp != null) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .width(120.dp)
                                        .height(140.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.Black)
                                        .border(1.dp, AppTheme.colors.primary.copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        bitmap = previewBmp.asImageBitmap(),
                                        contentDescription = "Embedded watch face preview",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Text(
                                text = "File: $fileName\n" +
                                    "Device: ${info.deviceId} • Assets: ${info.fileCount} • v${info.version}\n" +
                                    "Size: ${origBytes.size} B (raw ${info.rawSize} B)" +
                                    (if (info.isSinglePhotoZ) " • Single RAW\\0 Photo" else ""),
                                color = AppTheme.colors.textPrimary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (info.widgetSummaries.isNotEmpty()) {
                                Text(
                                    text = "Widgets (${info.widgetSummaries.size}): " +
                                        info.widgetSummaries.take(8).joinToString(", "),
                                    color = AppTheme.colors.textSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            if (info.warnings.isNotEmpty()) {
                                Text(
                                    text = info.warnings.joinToString("\n• ", prefix = "⚠ "),
                                    color = Color(0xFFFFD54F),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = {
                                    pendingInspectedBinary = null
                                    scope.launch {
                                        isWorking = true
                                        val res = withContext(Dispatchers.IO) {
                                            val zipBytes = IwfContainerCodec.exportInspectedIwfToProjectZip(info)
                                            IwfContainerCodec.saveProjectZipToDownloads(context, info.name, zipBytes)
                                        }
                                        isWorking = false
                                        actionMessage = res.fold(
                                            onSuccess = { path -> "Unpacked .iwf to editable ZIP:\n• $path" to false },
                                            onFailure = { err -> "Unpack failed: ${err.message}" to true }
                                        )
                                    }
                                }
                            ) {
                                Text("Export .zip", color = AppTheme.colors.secondary, fontWeight = FontWeight.Bold)
                            }
                            TextButton(
                                enabled = isConnected && onFlashBytes != null && !isTransferring,
                                onClick = {
                                    pendingInspectedBinary = null
                                    if (!hasFetchedDials && installedDials.isEmpty()) {
                                        actionMessage = "Fetch installed watch faces first (limited watch storage — pick a slot to replace)." to true
                                        return@TextButton
                                    }
                                    val slot = if (effectivePrepareSlot) selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() } else ""
                                    val (sendName, sendBytes, sendComp) = if (d1Compression == 0x02 && !info.isCompressedLz && !info.isSinglePhotoZ) {
                                        val lzBytes = FastLz.compressBlocks(origBytes, fastLzBlockSize)
                                        val lzName = if (fileName.endsWith(".lz", ignoreCase = true)) fileName else "$fileName.lz"
                                        Triple(lzName, lzBytes, 0x02)
                                    } else {
                                        Triple(fileName, origBytes, if (info.isCompressedLz || info.isSinglePhotoZ) 0x02 else 0x00)
                                    }
                                    val sizeKb = (sendBytes.size + 1023) / 1024
                                    val sizeNote = if (dialListMaxSize > 0L && sizeKb > dialListMaxSize) {
                                        " (WARNING: ${sizeKb}KB > max=${dialListMaxSize}KB!)"
                                    } else ""
                                    actionMessage = "Flashing inspected $sendName (${sendBytes.size} B)$sizeNote..." to false
                                    onFlashBytes?.invoke(sendName, sendBytes, slot, sendD1SetFileInfo, sendComp, d1FileType, effectivePrepareSlot, null, 0xFFFFFF, 0, 1)
                                }
                            ) {
                                Text("Flash", color = AppTheme.colors.primary, fontWeight = FontWeight.Bold)
                            }
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingInspectedBinary = null }) {
                            Text("Close", color = AppTheme.colors.textSecondary)
                        }
                    },
                    containerColor = AppTheme.colors.card
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "• Verified live on boAt Xtend fw 15: CloudDialMake iwf\\0 + RAW\\0 RGB565 BE + 1024 B FastLZ (.iwf.lz) flashed & rendered!\n" +
                    "• Auto Unique picks a fresh name (e.g. neko_1.iwf.lz, solar_1.iwf.lz) so multiple custom faces can coexist alongside wallpaper.z\n" +
                    "• Delete a custom face (trash icon above) if D1 01 0E (storage full) appears • Keep D1 08 OFF on fw 15",
                color = AppTheme.colors.textSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
    pendingMainPhotoCrop?.let { srcBmp ->
        ImageCropAdjustDialog(
            sourceBitmap = srcBmp,
            targetWidth = 240,
            targetHeight = 280,
            title = if (config.style == WatchFaceStyle.ANALOG_CLASSIC) "ANALOG PHOTO BG" else "CROP WATCH PHOTO",
            onDismiss = {
                pendingMainPhotoCrop = null
                srcBmp.recycle()
            },
            onApply = { cropped ->
                pendingMainPhotoCrop = null
                srcBmp.recycle()
                customPhotoBitmap = cropped
                if (config.style == WatchFaceStyle.ANALOG_CLASSIC) {
                    actionMessage = "Cropped photo applied as Analog Classic background!" to false
                } else {
                    if (config.style != WatchFaceStyle.PHOTO_WALLPAPER) {
                        val photoPreset = presets.firstOrNull { it.style == WatchFaceStyle.PHOTO_WALLPAPER }
                        config = photoPreset ?: config.copy(style = WatchFaceStyle.PHOTO_WALLPAPER)
                    }
                    probeNameMode = 5 // auto-select wallpaper.z (3rd slot)
                    actionMessage = "Photo cropped & adjusted to 240×280 for wallpaper.z (3rd slot)!" to false
                }
            }
        )
    }

    editorProject?.let { editing ->
        CloudDialEditorDialog(
            initialProject = editing,
            adaptToId206 = adaptImportedToId206,
            isConnected = isConnected,
            watchMaxSizeKb = if (dialListMaxSize > 0L) dialListMaxSize.toInt() else 512,
            onDismiss = { editorProject = null },
            onProjectUpdated = { updated ->
                editorProject = updated
                importedProject = updated
            },
            onSaveZip = { proj ->
                scope.launch {
                    isWorking = true
                    val res = withContext(Dispatchers.IO) {
                        val zipBytes = IwfContainerCodec.exportProjectToZip(proj)
                        IwfContainerCodec.saveProjectZipToDownloads(context, proj.projectName, zipBytes)
                    }
                    isWorking = false
                    actionMessage = res.fold(
                        onSuccess = { path -> "Saved edited project ZIP:\n• $path" to false },
                        onFailure = { err -> "ZIP save failed: ${err.message}" to true }
                    )
                }
            },
            onSaveIwfLz = { proj ->
                scope.launch {
                    isWorking = true
                    val res = withContext(Dispatchers.IO) {
                        val bundle = IwfContainerCodec.compileProjectToNativeIwf(
                            project = proj,
                            adaptToId206 = adaptImportedToId206,
                            previewWidth = switcherPreviewSize.first,
                            previewHeight = switcherPreviewSize.second,
                            previewFileName = previewFileName,
                            blockSize = fastLzBlockSize,
                            previewFormat = previewFormat,
                            iwfVersion = iwfVersion
                        )
                        NativeIwfBuilder.saveBundleToDownloads(context, bundle)
                            .map { bundle to it }
                    }
                    isWorking = false
                    actionMessage = res.fold(
                        onSuccess = { (bundle, paths) ->
                            "Compiled edited '${proj.projectName}' (-${bundle.compressionRatioPercent}%):\n• ${paths.first}\n• ${paths.second}" to false
                        },
                        onFailure = { err -> "Compile failed: ${err.message}" to true }
                    )
                }
            },
            onFlashProject = { proj ->
                editorProject = null
                importedProject = proj
                scope.launch {
                    if (!hasFetchedDials && installedDials.isEmpty()) {
                        actionMessage = "Fetch installed watch faces first before flashing." to true
                        return@launch
                    }
                    isWorking = true
                    val compiled = withContext(Dispatchers.IO) {
                        runCatching {
                            IwfContainerCodec.compileProjectToNativeIwf(
                                project = proj,
                                adaptToId206 = adaptImportedToId206,
                                previewWidth = switcherPreviewSize.first,
                                previewHeight = switcherPreviewSize.second,
                                previewFileName = previewFileName,
                                blockSize = fastLzBlockSize,
                                previewFormat = previewFormat,
                                iwfVersion = iwfVersion
                            )
                        }
                    }
                    isWorking = false
                    compiled.fold(
                        onSuccess = { bundle ->
                            val uploadName = NativeIwfBuilder.suggestUniqueDialName(
                                proj.projectName,
                                installedDials.map { it.name },
                                activeExt
                            )
                            val payload = if (d1Compression == 0x02) bundle.compressedIwfLz else bundle.rawIwf
                            val slot = if (effectivePrepareSlot) selectedTargetSlot.ifBlank { installedDials.lastOrNull()?.name.orEmpty() } else ""
                            actionMessage = "Flashing edited '$uploadName' (${payload.size} B, ${bundle.fileCount} assets)..." to false
                            onFlashBytes?.invoke(uploadName, payload, slot, sendD1SetFileInfo, d1Compression, d1FileType, effectivePrepareSlot, null, 0xFFFFFF, 0, 1)
                        },
                        onFailure = { err ->
                            actionMessage = "Compile failed: ${err.message}" to true
                        }
                    )
                }
            }
        )
    }
}

@Composable
private fun WatchBezelPreview(
    bitmap: android.graphics.Bitmap,
    accentHex: String
) {
    val accent = parseComposeColor(accentHex, AppTheme.colors.primary)
    Box(contentAlignment = Alignment.Center) {
        // Subtle ambient halo tinted to the active watch face accent
        Box(
            modifier = Modifier
                .size(264.dp)
                .clip(RoundedCornerShape(48.dp))
                .background(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.22f), Color.Transparent)
                    )
                )
        )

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
                        listOf(accent.copy(alpha = 0.7f), AppTheme.colors.border, accent.copy(alpha = 0.25f))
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
        TransferState.COMPLETE -> AppTheme.colors.secondary
        TransferState.ERROR -> AppTheme.colors.red
        else -> AppTheme.colors.primary
    }
    val percent = (transferState.progress * 100f).toInt().coerceIn(0, 100)

    Card(
        colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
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
                    color = AppTheme.colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            LinearProgressIndicator(
                progress = { transferState.progress.coerceIn(0f, 1f) },
                color = accent,
                trackColor = AppTheme.colors.surface,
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
                    color = AppTheme.colors.textPrimary,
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
                            color = AppTheme.colors.red,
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
                            color = AppTheme.colors.textSecondary,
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
                    color = AppTheme.colors.textSecondary,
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
        colors = CardDefaults.cardColors(containerColor = AppTheme.colors.card),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AppTheme.colors.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                color = AppTheme.colors.textSecondary,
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
        color = if (selected) accent.copy(alpha = 0.16f) else AppTheme.colors.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (selected) accent else AppTheme.colors.border),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) accent else AppTheme.colors.textSecondary,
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
