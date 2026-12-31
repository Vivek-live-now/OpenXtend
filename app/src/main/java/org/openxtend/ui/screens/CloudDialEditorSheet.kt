package org.openxtend.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openxtend.data.WatchFaceLibraryRepository
import org.openxtend.ui.components.SmartCard
import org.openxtend.ui.theme.AppTheme
import org.openxtend.watchface.ImportedWatchProject
import org.openxtend.watchface.IwfContainerCodec
import org.openxtend.watchface.ProjectIssueLevel
import org.openxtend.watchface.StudioFontStyle
import org.openxtend.watchface.WatchFaceAssetStudio
import org.openxtend.watchface.WatchFaceMotionStudio
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class EditorTab(val label: String) {
    CANVAS("Canvas"),
    ASSETS("Assets"),
    FONTS("Fonts"),
    ANALOG("Analog"),
    MOTION("Motion"),
    LAYERS("Layers"),
    JSON("JSON"),
    CHECK("Check")
}

private val EditorColorSwatches = listOf(
    0xFFFFFFFF.toInt() to Color.White,
    0xFF22D3EE.toInt() to Color(0xFF22D3EE),
    0xFF10B981.toInt() to Color(0xFF10B981),
    0xFFF59E0B.toInt() to Color(0xFFF59E0B),
    0xFFFFD54F.toInt() to Color(0xFFFFD54F),
    0xFFFB7185.toInt() to Color(0xFFFB7185),
    0xFFA78BFA.toInt() to Color(0xFFA78BFA),
    0xFF60A5FA.toInt() to Color(0xFF60A5FA)
)

@Composable
fun CloudDialEditorDialog(
    initialProject: ImportedWatchProject,
    adaptToId206: Boolean,
    isConnected: Boolean,
    watchMaxSizeKb: Int = 512,
    onDismiss: () -> Unit,
    onProjectUpdated: (ImportedWatchProject) -> Unit,
    onSaveZip: (ImportedWatchProject) -> Unit,
    onSaveIwfLz: (ImportedWatchProject) -> Unit,
    onFlashProject: (ImportedWatchProject) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = AppTheme.colors

    var project by remember { mutableStateOf(initialProject) }
    var undoStack by remember { mutableStateOf<List<ImportedWatchProject>>(emptyList()) }
    var redoStack by remember { mutableStateOf<List<ImportedWatchProject>>(emptyList()) }
    var activeTab by remember { mutableStateOf(EditorTab.CANVAS) }
    var selectedIdx by remember { mutableIntStateOf(0) }
    var showAddWidgetDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    // Canvas UX options (auto-lock full-screen watch/time layers to avoid accidental X=-2 drags!)
    var showGrid by remember { mutableStateOf(false) }
    var snapToCenter by remember { mutableStateOf(true) }
    var showSelBox by remember { mutableStateOf(true) }
    var lockedIndices by remember {
        val root = runCatching { IwfContainerCodec.parseJson(initialProject.iwfJsonRaw) as? Map<*, *> }.getOrNull()
        val list = (root?.get("item") as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        mutableStateOf(
            list.mapIndexedNotNull { i, m -> if (m["widget"]?.toString() == "watch") i else null }.toSet()
        )
    }
    var pendingCropBitmap by remember { mutableStateOf<Triple<Bitmap, String, Boolean>?>(null) } // bmp, key, isAddNew
    var simLiveTick by remember { mutableStateOf(false) }
    var colorGlowOnBake by remember { mutableStateOf(false) }
    var useBakeGradient by remember { mutableStateOf(false) }
    var bakeGradientSec by remember { mutableIntStateOf(0xFFFB7185.toInt()) }

    // Persistent Studio drafts (survive tab switches & auto-remember per widget!)
    var fontDraft by remember { mutableStateOf(FontEditorDraft()) }
    var perWidgetFontDrafts by remember { mutableStateOf<Map<Int, FontEditorDraft>>(emptyMap()) }
    var copiedFontDraft by remember { mutableStateOf<FontEditorDraft?>(null) }
    var analogDraft by remember { mutableStateOf(AnalogEditorDraft()) }
    var motionDraft by remember { mutableStateOf(MotionEditorDraft()) }

    // Custom font import state
    var customTypeface by remember { mutableStateOf<Typeface?>(null) }
    var customFontName by remember { mutableStateOf<String?>(null) }

    // Root image picker target state
    var pendingImageTarget by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // key to isBg
    var pendingAddNewRootImage by remember { mutableStateOf(false) }

    // Telemetry simulator state
    var simHour by remember { mutableIntStateOf(10) }
    var simMin by remember { mutableIntStateOf(8) }
    var simSec by remember { mutableIntStateOf(36) }
    var simSteps by remember { mutableIntStateOf(6842) }
    var simHr by remember { mutableIntStateOf(74) }
    var simBat by remember { mutableIntStateOf(86) }
    var simTemp by remember { mutableIntStateOf(27) }

    // Raw JSON editor buffers
    var iwfJsonDraft by remember(project.iwfJsonRaw) { mutableStateOf(project.iwfJsonRaw) }
    var fontJsonDraft by remember(project.fontJsonRaw) { mutableStateOf(project.fontJsonRaw ?: "{\"item\":[]}") }
    var jsonFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var widgetSearch by remember { mutableStateOf("") }
    var widgetCategory by remember { mutableStateOf("All") }

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    fun pushProject(updated: ImportedWatchProject, recordUndo: Boolean = true) {
        if (recordUndo) {
            undoStack = (undoStack + project).takeLast(14)
            redoStack = emptyList()
        }
        project = updated
        onProjectUpdated(updated)
    }

    fun showToastStatus(msg: String) {
        statusBanner = msg
    }

    LaunchedEffect(statusBanner) {
        if (statusBanner != null) {
            delay(2800L)
            statusBanner = null
        }
    }

    LaunchedEffect(simLiveTick) {
        while (simLiveTick) {
            delay(1000L)
            simSec = (simSec + 1) % 60
            if (simSec == 0) {
                simMin = (simMin + 1) % 60
                if (simMin == 0) simHour = (simHour + 1) % 24
            }
        }
    }

    val estLzKb = remember(project, adaptToId206) {
        (IwfContainerCodec.estimateCompiledLzBytes(project, adaptToId206) / 1024).coerceAtLeast(1)
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) {
            pendingImageTarget = null
            pendingAddNewRootImage = false
            return@rememberLauncherForActivityResult
        }
        val target = pendingImageTarget
        val addNew = pendingAddNewRootImage
        pendingImageTarget = null
        pendingAddNewRootImage = false
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val src = ImageDecoder.createSource(context.contentResolver, uri)
                        ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            decoder.isMutableRequired = true
                        }
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    } ?: throw IllegalStateException("Cannot decode selected image")
                    decoded
                }
            }
            result.fold(
                onSuccess = { decoded ->
                    val key = target?.first ?: "bg.png"
                    if (target?.second == true) {
                        // Open interactive Pan/Pinch-to-Zoom Image Adjuster & Cropper for 240x280 BG!
                        pendingCropBitmap = Triple(decoded, key, false)
                    } else {
                        val pngBytes = withContext(Dispatchers.IO) {
                            val maxDim = maxOf(decoded.width, decoded.height)
                            val scale = if (addNew && maxDim > 240) 240f / maxDim else 1f
                            val sw = (decoded.width * scale).roundToInt().coerceAtLeast(8)
                            val sh = (decoded.height * scale).roundToInt().coerceAtLeast(8)
                            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(decoded, sw, sh, true) else decoded
                            val bytes = if (addNew) WatchFaceAssetStudio.bitmapToPng(scaled) else {
                                val existing = project.rootImages[key]?.let { WatchFaceAssetStudio.decodePng(it) }
                                val tw = existing?.width ?: sw.coerceAtMost(240)
                                val th = existing?.height ?: sh.coerceAtMost(280)
                                existing?.recycle()
                                WatchFaceAssetStudio.cropResizeToPng(decoded, tw, th)
                            }
                            if (scaled !== decoded) scaled.recycle()
                            decoded.recycle()
                            bytes
                        }
                        val nextRoots = project.rootImages.toMutableMap()
                        if (addNew) {
                            var n = 1
                            var candidate = "sticker_$n.png"
                            while (nextRoots.containsKey(candidate)) { n++; candidate = "sticker_$n.png" }
                            nextRoots[candidate] = pngBytes
                            @Suppress("UNCHECKED_CAST")
                            val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
                            val nextJson = if (root != null) {
                                @Suppress("UNCHECKED_CAST")
                                val list = (root["item"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { root["item"] = it }
                                val b = WatchFaceAssetStudio.decodePng(pngBytes)
                                val iw = (b?.width ?: 64).coerceAtMost(240)
                                val ih = (b?.height ?: 64).coerceAtMost(280)
                                b?.recycle()
                                list.add(
                                    linkedMapOf<String, Any?>(
                                        "widget" to "custom", "type" to "icon", "bg" to candidate,
                                        "x" to (240 - iw) / 2, "y" to (280 - ih) / 2, "w" to iw, "h" to ih
                                    )
                                )
                                selectedIdx = list.lastIndex
                                IwfContainerCodec.stringifyJson(root)
                            } else project.iwfJsonRaw
                            pushProject(project.copy(iwfJsonRaw = nextJson, rootImages = nextRoots))
                            showToastStatus("Added $candidate as root image & icon layer!")
                        } else {
                            nextRoots[key] = pngBytes
                            pushProject(project.copy(rootImages = nextRoots))
                            showToastStatus("Replaced $key!")
                        }
                    }
                },
                onFailure = { err -> showToastStatus("Image import failed: ${err.message}") }
            )
        }
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val tmpFile = File(context.cacheDir, "studio_custom_font_${System.currentTimeMillis()}.ttf")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmpFile.outputStream().use { out -> input.copyTo(out) }
                    } ?: throw IllegalStateException("Cannot read font file")
                    val tf = Typeface.createFromFile(tmpFile)
                    val label = uri.lastPathSegment?.substringAfterLast('/')?.take(18) ?: "custom.ttf"
                    tf to label
                }
            }
            res.fold(
                onSuccess = { (tf, label) ->
                    customTypeface = tf
                    customFontName = label
                    showToastStatus("Loaded custom font: $label")
                },
                onFailure = { err -> showToastStatus("Font load failed: ${err.message}") }
            )
        }
    }

    val customFramesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val picked = uris.take(10)
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val bmps = picked.mapNotNull { u ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            val src = ImageDecoder.createSource(context.contentResolver, u)
                            ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                                decoder.isMutableRequired = true
                            }
                        } else {
                            context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) }
                        }
                    }
                    if (bmps.isEmpty()) throw IllegalStateException("No decodable images selected")
                    val updated = WatchFaceMotionStudio.applyFlipbookBitmapsToProject(
                        project = project,
                        uniqueFrames = bmps,
                        folderTag = "anim_my",
                        sizePx = motionDraft.flipSizePx,
                        posX = motionDraft.flipX,
                        posY = motionDraft.flipY,
                        maskLeftDigit = motionDraft.maskLeftDigit,
                        maskColor = motionDraft.maskColor,
                        useExperimentalSecondLo = motionDraft.useExperimentalSecondLo
                    )
                    bmps.forEach { it.recycle() }
                    updated to bmps.size
                }
            }
            res.fold(
                onSuccess = { (updated, count) ->
                    pushProject(updated)
                    showToastStatus("Created custom $count-frame second flipbook!")
                },
                onFailure = { err -> showToastStatus("Frame import failed: ${err.message}") }
            )
        }
    }

    val parsedRoot = remember(project.iwfJsonRaw) {
        runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
    }
    @Suppress("UNCHECKED_CAST")
    val items: List<MutableMap<String, Any?>> = remember(project.iwfJsonRaw) {
        (parsedRoot?.get("item") as? List<*>)?.mapNotNull { it as? MutableMap<String, Any?> }.orEmpty()
    }
    val safeSelectedIdx = selectedIdx.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val selectedItem = items.getOrNull(safeSelectedIdx)
    val issues = remember(project, adaptToId206) {
        IwfContainerCodec.validateProject(project, adaptToId206)
    }

    LaunchedEffect(safeSelectedIdx) {
        val saved = perWidgetFontDrafts[safeSelectedIdx]
        if (saved != null) {
            fontDraft = saved
        } else if (selectedItem != null) {
            val hSeed = ((selectedItem["h"] as? Number)?.toInt() ?: 46).coerceIn(10, 110)
            val fgHex = selectedItem["fgcolor"]?.toString() ?: "0xFFFFFFFF"
            val fgSeed = runCatching {
                val c = fgHex.removePrefix("0x").removePrefix("0X").removePrefix("#")
                val v = c.toLong(16)
                if (c.length <= 6) (0xFF000000L or v).toInt() else v.toInt()
            }.getOrDefault(AndroidColor.WHITE)
            val fontName = selectedItem["font"]?.toString().orEmpty().lowercase()
            val guessedStyle = StudioFontStyle.entries.firstOrNull {
                fontName.contains(it.id.take(4))
            } ?: fontDraft.style
            fontDraft = fontDraft.copy(
                style = guessedStyle,
                glyphHeight = hSeed,
                primaryColor = fgSeed
            )
        }
    }

    fun commitRoot(newRoot: Map<String, Any?>, recordUndo: Boolean = true) {
        val nextJson = IwfContainerCodec.stringifyJson(newRoot)
        val nextItems = (newRoot["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        val summaries = nextItems.map { item ->
            "${item["widget"]}/${item["type"]} @ (${(item["x"] as? Number)?.toInt() ?: 0},${(item["y"] as? Number)?.toInt() ?: 0})"
        }
        pushProject(project.copy(iwfJsonRaw = nextJson, widgetSummaries = summaries), recordUndo)
    }

    fun mutateItem(index: Int, recordUndo: Boolean = true, transform: (MutableMap<String, Any?>) -> Unit) {
        @Suppress("UNCHECKED_CAST")
        val copy = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull() ?: return
        @Suppress("UNCHECKED_CAST")
        val list = copy["item"] as? MutableList<Any?> ?: return
        if (index !in list.indices) return
        @Suppress("UNCHECKED_CAST")
        val target = list[index] as? MutableMap<String, Any?> ?: return
        transform(target)
        commitRoot(copy, recordUndo)
    }

    LaunchedEffect(project, adaptToId206, safeSelectedIdx, activeTab, simHour, simMin, simSec, simSteps, simHr, simBat, simTemp, showGrid, showSelBox) {
        previewBitmap = withContext(Dispatchers.IO) {
            IwfContainerCodec.renderProjectPreviewBitmap(
                project = project,
                adaptToId206 = adaptToId206,
                steps = simSteps,
                heartRate = simHr,
                batteryPercent = simBat,
                tempC = simTemp,
                selectedWidgetIndex = if (showSelBox && (activeTab == EditorTab.CANVAS || activeTab == EditorTab.FONTS)) safeSelectedIdx else -1,
                previewHour = simHour,
                previewMin = simMin,
                previewSec = simSec,
                showGrid = activeTab == EditorTab.CANVAS && showGrid
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = colors.background,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header with Rename + Undo/Redo + Close
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { showRenameDialog = true }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = project.projectName,
                                color = colors.primary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(Icons.Default.Edit, contentDescription = "Rename", tint = colors.textSecondary, modifier = Modifier.size(13.dp))
                        }
                        Text(
                            text = "${items.size} layers • ${project.rootImages.size} imgs • ${project.subFolderImages.size} fonts",
                            color = colors.textSecondary,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                val entry = withContext(Dispatchers.IO) {
                                    WatchFaceLibraryRepository(context).saveFace(project, previewBitmap)
                                }
                                showToastStatus("Saved '${entry.name}' to Face Library!")
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = "Save to Library", tint = colors.secondary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            val bmp = previewBitmap ?: return@IconButton
                            scope.launch {
                                runCatching {
                                    val png = withContext(Dispatchers.IO) {
                                        WatchFaceLibraryRepository.renderBezelMockupPng(bmp, project.projectName)
                                    }
                                    WatchFaceLibraryRepository.shareFile(context, "${project.projectName}_mockup.png", png, "image/png")
                                }.onFailure { showToastStatus("Share failed: ${it.message}") }
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = "Share Mockup", tint = colors.primary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        enabled = undoStack.isNotEmpty(),
                        onClick = {
                            val prev = undoStack.last()
                            undoStack = undoStack.dropLast(1)
                            redoStack = (redoStack + project).takeLast(14)
                            project = prev
                            onProjectUpdated(prev)
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Default.Undo, contentDescription = "Undo", tint = if (undoStack.isNotEmpty()) colors.amber else colors.border, modifier = Modifier.size(19.dp))
                    }
                    IconButton(
                        enabled = redoStack.isNotEmpty(),
                        onClick = {
                            val next = redoStack.last()
                            redoStack = redoStack.dropLast(1)
                            undoStack = (undoStack + project).takeLast(14)
                            project = next
                            onProjectUpdated(next)
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Default.Redo, contentDescription = "Redo", tint = if (redoStack.isNotEmpty()) colors.secondary else colors.border, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                    }
                }
                HorizontalDivider(color = colors.border, thickness = 1.dp)

                // Scrollable 7-tab pill bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EditorTab.entries.forEach { tab ->
                        val isSel = tab == activeTab
                        val badge = if (tab == EditorTab.CHECK) {
                            val errs = issues.count { it.level != ProjectIssueLevel.OK }
                            if (errs > 0) " ($errs)" else " ✓"
                        } else ""
                        Surface(
                            color = if (isSel) colors.primary.copy(alpha = 0.16f) else colors.card,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (isSel) colors.primary else colors.border),
                            modifier = Modifier.clickable { activeTab = tab }
                        ) {
                            Text(
                                text = tab.label + badge,
                                color = if (isSel) colors.primary else colors.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                // Inline action confirmation banner
                statusBanner?.let { msg ->
                    Surface(
                        color = colors.secondary.copy(alpha = 0.16f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            color = colors.secondary,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }

                // Main tab content
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
                        label = "editorTab"
                    ) { tab ->
                        when (tab) {
                            EditorTab.CANVAS -> {
                                var dragAccumX by remember { mutableFloatStateOf(0f) }
                                var dragAccumY by remember { mutableFloatStateOf(0f) }
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // Canvas toolbar: Grid + Snap + Box + Live Tick
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Tap • Drag",
                                            color = colors.textSecondary,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            FilterChip(
                                                selected = showGrid,
                                                onClick = { showGrid = !showGrid },
                                                label = { Text("Grid", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) },
                                                leadingIcon = { Icon(Icons.Default.GridOn, null, Modifier.size(13.dp)) }
                                            )
                                            FilterChip(
                                                selected = snapToCenter,
                                                onClick = { snapToCenter = !snapToCenter },
                                                label = { Text("Snap", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                            )
                                            FilterChip(
                                                selected = showSelBox,
                                                onClick = { showSelBox = !showSelBox },
                                                label = { Text(if (showSelBox) "Box" else "Clean", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                            )
                                            FilterChip(
                                                selected = simLiveTick,
                                                onClick = { simLiveTick = !simLiveTick },
                                                label = { Text(if (simLiveTick) "⏸" else "▶", fontSize = 10.sp) }
                                            )
                                        }
                                    }

                                    // Interactive tap-to-select & drag watch preview
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        Box(
                                            modifier = Modifier
                                                .width(216.dp)
                                                .height(252.dp)
                                                .clip(RoundedCornerShape(28.dp))
                                                .background(Color.Black)
                                                .border(2.dp, colors.primary.copy(alpha = 0.65f), RoundedCornerShape(28.dp))
                                                .pointerInput(project.iwfJsonRaw, adaptToId206) {
                                                    detectTapGestures { offset ->
                                                        val hit = IwfContainerCodec.hitTestWidgetIndex(
                                                            project = project,
                                                            adaptToId206 = adaptToId206,
                                                            tapX = offset.x * (240f / 216f),
                                                            tapY = offset.y * (280f / 252f)
                                                        )
                                                        if (hit >= 0) selectedIdx = hit
                                                    }
                                                }
                                                .pointerInput(safeSelectedIdx, items.size, snapToCenter, lockedIndices) {
                                                    detectDragGestures(
                                                        onDragStart = {
                                                            dragAccumX = 0f
                                                            dragAccumY = 0f
                                                            if (safeSelectedIdx !in lockedIndices) {
                                                                undoStack = (undoStack + project).takeLast(14)
                                                                redoStack = emptyList()
                                                            }
                                                        },
                                                        onDrag = { change, dragAmount ->
                                                            change.consume()
                                                            if (safeSelectedIdx in lockedIndices) return@detectDragGestures
                                                            dragAccumX += dragAmount.x
                                                            dragAccumY += dragAmount.y
                                                            val dxPx = (dragAccumX * (240f / 216f)).roundToInt()
                                                            val dyPx = (dragAccumY * (280f / 252f)).roundToInt()
                                                            if (dxPx != 0 || dyPx != 0) {
                                                                dragAccumX -= dxPx * (216f / 240f)
                                                                dragAccumY -= dyPx * (252f / 280f)
                                                                mutateItem(safeSelectedIdx, recordUndo = false) { it ->
                                                                    val curX = (it["x"] as? Number)?.toInt() ?: 0
                                                                    val curY = (it["y"] as? Number)?.toInt() ?: 0
                                                                    val w = (it["w"] as? Number)?.toInt() ?: 0
                                                                    var nx = (curX + dxPx).coerceIn(-20, 240)
                                                                    val ny = (curY + dyPx).coerceIn(-20, 280)
                                                                    if (snapToCenter && abs((nx + w / 2) - 120) <= 3) {
                                                                        nx = 120 - w / 2
                                                                    }
                                                                    it["x"] = nx
                                                                    it["y"] = ny
                                                                }
                                                            }
                                                        }
                                                    )
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            previewBitmap?.let { bmp ->
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = "Interactive watch face canvas",
                                                    contentScale = ContentScale.FillBounds,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }
                                        }
                                    }

                                    // Layer selector strip
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        items.forEachIndexed { i, it ->
                                            val sel = i == safeSelectedIdx
                                            Surface(
                                                color = if (sel) colors.primary.copy(alpha = 0.16f) else colors.card,
                                                shape = RoundedCornerShape(8.dp),
                                                border = BorderStroke(1.dp, if (sel) colors.primary else colors.border),
                                                modifier = Modifier.clickable { selectedIdx = i }
                                            ) {
                                                Text(
                                                    text = "#$i ${it["type"]}",
                                                    color = if (sel) colors.primary else colors.textSecondary,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Property Inspector with REAL BITMAP COLOR RE-BAKING!
                                    if (selectedItem != null) {
                                        val ix = (selectedItem["x"] as? Number)?.toInt() ?: 0
                                        val iy = (selectedItem["y"] as? Number)?.toInt() ?: 0
                                        val iw = (selectedItem["w"] as? Number)?.toInt() ?: 40
                                        val ih = (selectedItem["h"] as? Number)?.toInt() ?: 20
                                        val align = selectedItem["align"]?.toString() ?: "left"
                                        val fgHex = selectedItem["fgcolor"]?.toString() ?: "0xFFFFFFFF"
                                        val curArgb = runCatching {
                                            val c = fgHex.removePrefix("0x").removePrefix("0X").removePrefix("#")
                                            val v = c.toLong(16)
                                            if (c.length <= 6) (0xFF000000L or v).toInt() else v.toInt()
                                        }.getOrDefault(AndroidColor.WHITE)

                                        SmartCard {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "INSPECTOR: ${selectedItem["widget"]} / ${selectedItem["type"]}",
                                                        color = colors.primary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = FontFamily.Monospace,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    val activeFontName = selectedItem["font"]?.toString().orEmpty()
                                                    Text(
                                                        text = if (activeFontName.isNotBlank()) "font=$activeFontName • ${iw}×${ih}" else "($ix,$iy) • ${iw}×${ih}",
                                                        color = colors.textSecondary,
                                                        fontSize = 9.5.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Row {
                                                    IconButton(
                                                        onClick = {
                                                            @Suppress("UNCHECKED_CAST")
                                                            val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                            @Suppress("UNCHECKED_CAST")
                                                            val list = copy["item"] as MutableList<Any?>
                                                            val dup = IwfContainerCodec.parseJson(IwfContainerCodec.stringifyJson(list[safeSelectedIdx]))
                                                            list.add(safeSelectedIdx + 1, dup)
                                                            commitRoot(copy)
                                                            selectedIdx = safeSelectedIdx + 1
                                                        },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(Icons.Default.ContentCopy, "Duplicate", tint = colors.secondary, modifier = Modifier.size(15.dp))
                                                    }
                                                    IconButton(
                                                        onClick = {
                                                            @Suppress("UNCHECKED_CAST")
                                                            val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                            @Suppress("UNCHECKED_CAST")
                                                            val list = copy["item"] as MutableList<Any?>
                                                            list.removeAt(safeSelectedIdx)
                                                            commitRoot(copy)
                                                            selectedIdx = (safeSelectedIdx - 1).coerceAtLeast(0)
                                                        },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(Icons.Default.Delete, "Delete", tint = colors.red, modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(4.dp))

                                            // Fine ±1px Nudge + Quick Centering
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                IconButton(onClick = { mutateItem(safeSelectedIdx) { it["x"] = ix - 1 } }, modifier = Modifier.size(30.dp)) {
                                                    Icon(Icons.Default.KeyboardArrowLeft, null, tint = colors.primary)
                                                }
                                                IconButton(onClick = { mutateItem(safeSelectedIdx) { it["y"] = iy - 1 } }, modifier = Modifier.size(30.dp)) {
                                                    Icon(Icons.Default.KeyboardArrowUp, null, tint = colors.primary)
                                                }
                                                IconButton(onClick = { mutateItem(safeSelectedIdx) { it["y"] = iy + 1 } }, modifier = Modifier.size(30.dp)) {
                                                    Icon(Icons.Default.KeyboardArrowDown, null, tint = colors.primary)
                                                }
                                                IconButton(onClick = { mutateItem(safeSelectedIdx) { it["x"] = ix + 1 } }, modifier = Modifier.size(30.dp)) {
                                                    Icon(Icons.Default.KeyboardArrowRight, null, tint = colors.primary)
                                                }
                                                Spacer(Modifier.weight(1f))
                                                OutlinedButton(
                                                    onClick = { mutateItem(safeSelectedIdx) { it["x"] = (240 - iw) / 2 } },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) { Text("Center X", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                                OutlinedButton(
                                                    onClick = { mutateItem(safeSelectedIdx) { it["y"] = (280 - ih) / 2 } },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) { Text("Center Y", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            // 9-Point Anchor Snap + Lock + Z-Order Front/Back
                                            Row(
                                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val isLocked = safeSelectedIdx in lockedIndices
                                                FilterChip(
                                                    selected = isLocked,
                                                    onClick = {
                                                        lockedIndices = if (isLocked) lockedIndices - safeSelectedIdx else lockedIndices + safeSelectedIdx
                                                    },
                                                    label = { Text(if (isLocked) "Locked" else "Lock", fontSize = 9.5.sp) }
                                                )
                                                OutlinedButton(
                                                    onClick = {
                                                        @Suppress("UNCHECKED_CAST")
                                                        val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                        @Suppress("UNCHECKED_CAST")
                                                        val list = copy["item"] as MutableList<Any?>
                                                        if (safeSelectedIdx < list.lastIndex) {
                                                            val m = list.removeAt(safeSelectedIdx)
                                                            list.add(m)
                                                            commitRoot(copy)
                                                            selectedIdx = list.lastIndex
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) { Text("Front", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                                OutlinedButton(
                                                    onClick = {
                                                        @Suppress("UNCHECKED_CAST")
                                                        val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                        @Suppress("UNCHECKED_CAST")
                                                        val list = copy["item"] as MutableList<Any?>
                                                        if (safeSelectedIdx > 0) {
                                                            val m = list.removeAt(safeSelectedIdx)
                                                            list.add(0, m)
                                                            commitRoot(copy)
                                                            selectedIdx = 0
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) { Text("Back", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                                listOf(
                                                    "TL" to (12 to 12), "TC" to ((240 - iw) / 2 to 12), "TR" to (228 - iw to 12),
                                                    "C" to ((240 - iw) / 2 to (280 - ih) / 2),
                                                    "BL" to (12 to 268 - ih), "BC" to ((240 - iw) / 2 to 268 - ih), "BR" to (228 - iw to 268 - ih)
                                                ).forEach { (lbl, pos) ->
                                                    OutlinedButton(
                                                        onClick = { mutateItem(safeSelectedIdx) { it["x"] = pos.first; it["y"] = pos.second } },
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) { Text(lbl, fontSize = 9.sp, fontFamily = FontFamily.Monospace) }
                                                }
                                            }

                                            PropSlider("X", ix, -60..280) { v -> mutateItem(safeSelectedIdx, false) { it["x"] = v } }
                                            PropSlider("Y", iy, -60..280) { v -> mutateItem(safeSelectedIdx, false) { it["y"] = v } }
                                            PropSlider("W", iw, 4..280) { v -> mutateItem(safeSelectedIdx, false) { it["w"] = v } }
                                            PropSlider("H", ih, 4..280) { v -> mutateItem(safeSelectedIdx, false) { it["h"] = v } }

                                            Spacer(Modifier.height(4.dp))
                                            // Group Nudge (Time) & Quick Auto-Arrange Layouts
                                            Row(
                                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("Group:", color = colors.textSecondary, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                                                val timeTypes = setOf("time", "hour", "min", "second", "apm")
                                                listOf("↑ Time" to (0 to -4), "↓ Time" to (0 to 4), "← Time" to (-4 to 0), "→ Time" to (4 to 0)).forEach { (lbl, d) ->
                                                    OutlinedButton(
                                                        onClick = {
                                                            @Suppress("UNCHECKED_CAST")
                                                            val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                            (copy["item"] as? List<*>)?.forEach { elem ->
                                                                val m = elem as? MutableMap<String, Any?> ?: return@forEach
                                                                if (m["type"]?.toString() in timeTypes) {
                                                                    m["x"] = ((m["x"] as? Number)?.toInt() ?: 0) + d.first
                                                                    m["y"] = ((m["y"] as? Number)?.toInt() ?: 0) + d.second
                                                                }
                                                            }
                                                            commitRoot(copy)
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) { Text(lbl, fontSize = 9.sp, fontFamily = FontFamily.Monospace) }
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        @Suppress("UNCHECKED_CAST")
                                                        val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                        val dataTypes = setOf("step", "heartrate", "calorie", "distance", "weather")
                                                        val dataItems = (copy["item"] as? List<*>)?.mapNotNull { it as? MutableMap<String, Any?> }?.filter { it["type"]?.toString() in dataTypes }.orEmpty()
                                                        if (dataItems.isNotEmpty()) {
                                                            val step = 220 / dataItems.size
                                                            dataItems.forEachIndexed { idx, m ->
                                                                m["x"] = 10 + idx * step
                                                                m["y"] = 248
                                                            }
                                                            commitRoot(copy)
                                                            showToastStatus("Auto-arranged data bar at bottom!")
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) { Text("Bottom Bar", fontSize = 9.sp, fontFamily = FontFamily.Monospace) }
                                            }

                                            Spacer(Modifier.height(6.dp))
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf("left", "center", "right").forEach { a ->
                                                    val sel = align.equals(a, ignoreCase = true)
                                                    Surface(
                                                        color = if (sel) colors.secondary.copy(alpha = 0.16f) else colors.surface,
                                                        shape = RoundedCornerShape(8.dp),
                                                        border = BorderStroke(1.dp, if (sel) colors.secondary else colors.border),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clickable { mutateItem(safeSelectedIdx) { it["align"] = a } }
                                                    ) {
                                                        Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                                            Text(a.uppercase(), color = if (sel) colors.secondary else colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                                        }
                                                    }
                                                }
                                            }

                                            // REAL BITMAP COLOR RE-BAKING (fixes color not changing on fw 15!)
                                            Spacer(Modifier.height(10.dp))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "COLOR (RE-BAKES BITMAPS)",
                                                    color = colors.primary,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    FilterChip(
                                                        selected = useBakeGradient,
                                                        onClick = { useBakeGradient = !useBakeGradient },
                                                        label = { Text("Grad", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                                    )
                                                    FilterChip(
                                                        selected = colorGlowOnBake,
                                                        onClick = { colorGlowOnBake = !colorGlowOnBake },
                                                        label = { Text("Glow", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                                                    )
                                                }
                                            }
                                            StudioColorRow("Widget Color (30+ & Hex)", curArgb) { argb ->
                                                scope.launch {
                                                    val sec = if (useBakeGradient) bakeGradientSec else argb
                                                    val updated = withContext(Dispatchers.IO) {
                                                        WatchFaceAssetStudio.recolorWidgetAssets(
                                                            project = project,
                                                            widgetIndex = safeSelectedIdx,
                                                            primaryColor = argb,
                                                            secondaryColor = sec,
                                                            glow = colorGlowOnBake
                                                        )
                                                    }
                                                    pushProject(updated)
                                                    showToastStatus("Baked color onto widget #$safeSelectedIdx!")
                                                }
                                            }
                                            if (useBakeGradient) {
                                                Spacer(Modifier.height(6.dp))
                                                StudioColorRow("Gradient Bottom Color", bakeGradientSec) { sec ->
                                                    bakeGradientSec = sec
                                                    scope.launch {
                                                        val updated = withContext(Dispatchers.IO) {
                                                            WatchFaceAssetStudio.recolorWidgetAssets(
                                                                project = project,
                                                                widgetIndex = safeSelectedIdx,
                                                                primaryColor = curArgb,
                                                                secondaryColor = sec,
                                                                glow = colorGlowOnBake
                                                            )
                                                        }
                                                        pushProject(updated)
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        val updated = withContext(Dispatchers.IO) {
                                                            WatchFaceAssetStudio.recolorAllFontsAndHands(
                                                                project = project,
                                                                primaryColor = curArgb,
                                                                secondaryColor = if (useBakeGradient) bakeGradientSec else curArgb,
                                                                glow = colorGlowOnBake
                                                            )
                                                        }
                                                        pushProject(updated)
                                                        showToastStatus("Applied color across all fonts & hands!")
                                                    }
                                                },
                                                border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.7f)),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text("Apply Current Color to All Fonts & Hands", color = colors.secondary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                            }

                                            // Weather unit / quick font jump
                                            if (selectedItem["type"]?.toString() == "weather") {
                                                Spacer(Modifier.height(6.dp))
                                                val curStyle = (selectedItem["style"] as? Number)?.toInt() ?: 2
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    FilterChip(selected = curStyle != 3, onClick = { mutateItem(safeSelectedIdx) { it["style"] = 2 } }, label = { Text("°C", fontSize = 10.sp) })
                                                    FilterChip(selected = curStyle == 3, onClick = { mutateItem(safeSelectedIdx) { it["style"] = 3 } }, label = { Text("°F", fontSize = 10.sp) })
                                                }
                                            }
                                            if (selectedItem.containsKey("content")) {
                                                Spacer(Modifier.height(8.dp))
                                                var contentDraft by remember(safeSelectedIdx, selectedItem["content"]) {
                                                    mutableStateOf(selectedItem["content"]?.toString().orEmpty())
                                                }
                                                OutlinedTextField(
                                                    value = contentDraft,
                                                    onValueChange = {
                                                        contentDraft = it
                                                        mutateItem(safeSelectedIdx, false) { m -> m["content"] = it }
                                                    },
                                                    label = { Text("Content", fontSize = 10.sp) },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            if (selectedItem["font"]?.toString()?.isNotBlank() == true) {
                                                Spacer(Modifier.height(6.dp))
                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            val fname = selectedItem["font"]?.toString().orEmpty()
                                                            val updated = WatchFaceAssetStudio.tightenWidgetFontSpacing(project, safeSelectedIdx, 1)
                                                            pushProject(updated)
                                                            showToastStatus("Tightened spacing on '$fname'!")
                                                        },
                                                        border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.8f)),
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                        shape = RoundedCornerShape(8.dp),
                                                        modifier = Modifier.weight(0.9f)
                                                    ) { Text("Tighten", fontSize = 10.sp, color = colors.amber, fontWeight = FontWeight.Bold) }
                                                    OutlinedButton(
                                                        onClick = { activeTab = EditorTab.FONTS },
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                        shape = RoundedCornerShape(8.dp),
                                                        modifier = Modifier.weight(1.1f)
                                                    ) { Text("Font Studio →", fontSize = 10.sp, color = colors.primary) }
                                                    OutlinedButton(
                                                        onClick = { activeTab = EditorTab.ASSETS },
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                        shape = RoundedCornerShape(8.dp),
                                                        modifier = Modifier.weight(0.9f)
                                                    ) { Text("Images →", fontSize = 10.sp, color = colors.secondary) }
                                                }
                                            }
                                        }
                                    }

                                    // Telemetry Simulator
                                    SmartCard {
                                        Text(
                                            text = "PREVIEW SIMULATOR",
                                            color = colors.textSecondary,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        PropSlider("Hour", simHour, 0..23) { simHour = it }
                                        PropSlider("Min", simMin, 0..59) { simMin = it }
                                        PropSlider("Sec", simSec, 0..59) { simSec = it }
                                        PropSlider("Steps", simSteps, 0..15000) { simSteps = it }
                                        PropSlider("HR", simHr, 45..180) { simHr = it }
                                        PropSlider("Bat%", simBat, 0..100) { simBat = it }
                                        PropSlider("Temp°C", simTemp, -10..48) { simTemp = it }
                                    }
                                }
                            }

                            EditorTab.ASSETS -> EditorAssetsTab(
                                project = project,
                                onUpdateProject = { pushProject(it) },
                                onPickImageForKey = { key, isBg ->
                                    pendingImageTarget = key to isBg
                                    pendingAddNewRootImage = false
                                    imagePickerLauncher.launch("image/*")
                                },
                                onOpenFullCropperForKey = { key ->
                                    val bytes = project.rootImages[key] ?: return@EditorAssetsTab
                                    val bmp = WatchFaceAssetStudio.decodePng(bytes) ?: return@EditorAssetsTab
                                    pendingCropBitmap = Triple(bmp, key, false)
                                },
                                onExportRawPng = {
                                    val bmp = previewBitmap ?: return@EditorAssetsTab
                                    scope.launch {
                                        runCatching {
                                            val png = withContext(Dispatchers.IO) { WatchFaceAssetStudio.bitmapToPng(bmp) }
                                            WatchFaceLibraryRepository.shareFile(context, "${project.projectName}_raw_240x280.png", png, "image/png")
                                        }.onFailure { showToastStatus("Export failed: ${it.message}") }
                                    }
                                },
                                onAddNewRootImage = {
                                    pendingImageTarget = null
                                    pendingAddNewRootImage = true
                                    imagePickerLauncher.launch("image/*")
                                },
                                onStatus = ::showToastStatus
                            )

                            EditorTab.FONTS -> EditorFontsTab(
                                project = project,
                                selectedWidgetIndex = safeSelectedIdx,
                                draft = fontDraft,
                                onDraftChange = { next ->
                                    fontDraft = next
                                    perWidgetFontDrafts = perWidgetFontDrafts + (safeSelectedIdx to next)
                                },
                                copiedStyle = copiedFontDraft,
                                onCopyStyle = { copied ->
                                    copiedFontDraft = copied
                                    showToastStatus("Copied ${copied.style.label} style (${copied.glyphHeight}px, gap ${copied.digitSpacingPx}px)")
                                },
                                onPasteStyle = {
                                    val c = copiedFontDraft ?: return@EditorFontsTab
                                    fontDraft = c
                                    perWidgetFontDrafts = perWidgetFontDrafts + (safeSelectedIdx to c)
                                    showToastStatus("Pasted ${c.style.label} style onto #$safeSelectedIdx")
                                },
                                liveFacePreview = previewBitmap,
                                customTypeface = customTypeface,
                                customFontName = customFontName,
                                onImportTtf = { fontPickerLauncher.launch(arrayOf("*/*")) },
                                onUpdateProject = { pushProject(it) },
                                onStatus = ::showToastStatus
                            )

                            EditorTab.ANALOG -> EditorAnalogTab(
                                project = project,
                                draft = analogDraft,
                                onDraftChange = { analogDraft = it },
                                onUpdateProject = { pushProject(it) },
                                onPickBgPhoto = {
                                    val bgKey = (parsedRoot?.get("bkground") as? String).orEmpty().ifBlank { "bg.png" }
                                    pendingImageTarget = bgKey to true
                                    pendingAddNewRootImage = false
                                    imagePickerLauncher.launch("image/*")
                                },
                                onStatus = ::showToastStatus
                            )

                            EditorTab.MOTION -> EditorMotionTab(
                                project = project,
                                draft = motionDraft,
                                onDraftChange = { motionDraft = it },
                                onPickCustomFrames = { customFramesLauncher.launch("image/*") },
                                onUpdateProject = { pushProject(it) },
                                onStatus = ::showToastStatus
                            )

                            EditorTab.LAYERS -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(14.dp)
                                ) {
                                    Button(
                                        onClick = { showAddWidgetDialog = true },
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Add Widget (29 Cloud-Dial Types)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        itemsIndexed(items) { i, it ->
                                            val sel = i == safeSelectedIdx
                                            Surface(
                                                color = if (sel) colors.primary.copy(alpha = 0.12f) else colors.card,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, if (sel) colors.primary else colors.border),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { selectedIdx = i; activeTab = EditorTab.CANVAS }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = "#$i ${it["widget"]} / ${it["type"]}",
                                                            color = colors.textPrimary,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = FontFamily.Monospace
                                                        )
                                                        Text(
                                                            text = "(${it["x"]},${it["y"]}) ${it["w"]}×${it["h"]}" +
                                                                (it["font"]?.let { f -> " • font=$f" }.orEmpty()),
                                                            color = colors.textSecondary,
                                                            fontSize = 10.sp,
                                                            fontFamily = FontFamily.Monospace
                                                        )
                                                    }
                                                    Row {
                                                        IconButton(
                                                            enabled = i > 0,
                                                            onClick = {
                                                                @Suppress("UNCHECKED_CAST")
                                                                val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                                @Suppress("UNCHECKED_CAST")
                                                                val list = copy["item"] as MutableList<Any?>
                                                                val moved = list.removeAt(i)
                                                                list.add(i - 1, moved)
                                                                commitRoot(copy)
                                                                selectedIdx = i - 1
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(Icons.Default.ArrowUpward, null, tint = if (i > 0) colors.textPrimary else colors.border, modifier = Modifier.size(16.dp))
                                                        }
                                                        IconButton(
                                                            enabled = i < items.lastIndex,
                                                            onClick = {
                                                                @Suppress("UNCHECKED_CAST")
                                                                val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                                @Suppress("UNCHECKED_CAST")
                                                                val list = copy["item"] as MutableList<Any?>
                                                                val moved = list.removeAt(i)
                                                                list.add(i + 1, moved)
                                                                commitRoot(copy)
                                                                selectedIdx = i + 1
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(Icons.Default.ArrowDownward, null, tint = if (i < items.lastIndex) colors.textPrimary else colors.border, modifier = Modifier.size(16.dp))
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                @Suppress("UNCHECKED_CAST")
                                                                val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                                @Suppress("UNCHECKED_CAST")
                                                                val list = copy["item"] as MutableList<Any?>
                                                                val dup = IwfContainerCodec.parseJson(IwfContainerCodec.stringifyJson(list[i]))
                                                                list.add(i + 1, dup)
                                                                commitRoot(copy)
                                                                selectedIdx = i + 1
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(Icons.Default.ContentCopy, null, tint = colors.secondary, modifier = Modifier.size(15.dp))
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                @Suppress("UNCHECKED_CAST")
                                                                val copy = IwfContainerCodec.parseJson(project.iwfJsonRaw) as LinkedHashMap<String, Any?>
                                                                @Suppress("UNCHECKED_CAST")
                                                                val list = copy["item"] as MutableList<Any?>
                                                                list.removeAt(i)
                                                                commitRoot(copy)
                                                                selectedIdx = (i - 1).coerceAtLeast(0)
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(Icons.Default.Delete, null, tint = colors.red, modifier = Modifier.size(16.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            EditorTab.JSON -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    jsonFeedback?.let { (msg, isErr) ->
                                        Surface(
                                            color = (if (isErr) colors.red else colors.secondary).copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, if (isErr) colors.red else colors.secondary),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(msg, color = if (isErr) colors.red else colors.secondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(8.dp))
                                        }
                                    }
                                    Text("iwf.json", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    OutlinedTextField(
                                        value = iwfJsonDraft,
                                        onValueChange = { iwfJsonDraft = it },
                                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, color = colors.textPrimary),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = colors.primary,
                                            unfocusedBorderColor = colors.border,
                                            focusedContainerColor = colors.card,
                                            unfocusedContainerColor = colors.card
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(260.dp)
                                    )
                                    Text("font.json", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    OutlinedTextField(
                                        value = fontJsonDraft,
                                        onValueChange = { fontJsonDraft = it },
                                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, color = colors.textPrimary),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = colors.primary,
                                            unfocusedBorderColor = colors.border,
                                            focusedContainerColor = colors.card,
                                            unfocusedContainerColor = colors.card
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(110.dp)
                                    )
                                    Button(
                                        onClick = {
                                            val parsedIwf = runCatching { IwfContainerCodec.parseJson(iwfJsonDraft) as? Map<*, *> }
                                            val parsedFont = runCatching { IwfContainerCodec.parseJson(fontJsonDraft) as? Map<*, *> }
                                            if (parsedIwf.isFailure || parsedIwf.getOrNull() == null) {
                                                jsonFeedback = "Invalid iwf.json: ${parsedIwf.exceptionOrNull()?.message}" to true
                                            } else if (parsedFont.isFailure || parsedFont.getOrNull() == null) {
                                                jsonFeedback = "Invalid font.json: ${parsedFont.exceptionOrNull()?.message}" to true
                                            } else {
                                                val root = parsedIwf.getOrThrow()!!
                                                val nextItems = (root["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
                                                val nextBpp = linkedMapOf<String, Int>()
                                                (parsedFont.getOrThrow()!!["item"] as? List<*>)?.forEach { fi ->
                                                    val m = fi as? Map<*, *> ?: return@forEach
                                                    val fn = m["name"]?.toString().orEmpty()
                                                    if (fn.isNotBlank()) nextBpp[fn] = (m["bpp"] as? Number)?.toInt() ?: 16
                                                }
                                                pushProject(
                                                    project.copy(
                                                        iwfJsonRaw = iwfJsonDraft,
                                                        fontJsonRaw = fontJsonDraft,
                                                        fontBppByName = nextBpp,
                                                        widgetSummaries = nextItems.map { "${it["widget"]}/${it["type"]} @ (${it["x"]},${it["y"]})" }
                                                    )
                                                )
                                                jsonFeedback = "Applied JSON (${nextItems.size} widgets)" to false
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.secondary, contentColor = colors.background),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Validate & Apply JSON", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            EditorTab.CHECK -> {
                                val (unusedF, unusedR) = remember(project) { WatchFaceAssetStudio.countUnusedAssets(project) }
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (unusedF > 0 || unusedR > 0) {
                                        item {
                                            Button(
                                                onClick = {
                                                    pushProject(WatchFaceAssetStudio.pruneUnusedAssets(project))
                                                    showToastStatus("Optimized! Removed $unusedF font(s) & $unusedR image(s).")
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = colors.amber, contentColor = colors.background),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text("Auto-Fix: Prune $unusedF Font(s) & $unusedR Image(s)", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                    itemsIndexed(issues) { _, issue ->
                                        val (col, ic) = when (issue.level) {
                                            ProjectIssueLevel.OK -> colors.secondary to Icons.Default.CheckCircle
                                            ProjectIssueLevel.WARN -> colors.amber to Icons.Default.Warning
                                            ProjectIssueLevel.ERROR -> colors.red to Icons.Default.Error
                                        }
                                        Surface(
                                            color = col.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, col.copy(alpha = 0.6f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Icon(ic, contentDescription = null, tint = col, modifier = Modifier.size(18.dp))
                                                Text(issue.message, color = colors.textPrimary, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom action bar with live watch-reported max storage pill
                HorizontalDivider(color = colors.border, thickness = 1.dp)
                val safeMaxKb = watchMaxSizeKb.coerceAtLeast(256)
                val sizeCol = when {
                    estLzKb > safeMaxKb -> colors.red
                    estLzKb > (safeMaxKb * 0.8f).toInt() -> colors.amber
                    else -> colors.secondary
                }
                Column(modifier = Modifier.fillMaxWidth().background(colors.surface)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Est. .iwf.lz: ~${estLzKb} KB / ${safeMaxKb} KB free",
                            color = sizeCol,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Auto-prune ON • ${project.subFolderImages.size} fonts",
                            color = colors.textSecondary,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                    OutlinedButton(
                        onClick = { onSaveZip(project) },
                        border = BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save .zip", color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onSaveIwfLz(project) },
                        border = BorderStroke(1.dp, colors.secondary),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save .iwf.lz", color = colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { onFlashProject(WatchFaceAssetStudio.pruneUnusedAssets(project)) },
                        enabled = isConnected,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Flash", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                }
            }
        }
    }

    pendingCropBitmap?.let { (srcBmp, targetKey, _) ->
        ImageCropAdjustDialog(
            sourceBitmap = srcBmp,
            targetWidth = 240,
            targetHeight = 280,
            title = "CROP & ADJUST $targetKey",
            onDismiss = {
                pendingCropBitmap = null
                srcBmp.recycle()
            },
            onApply = { croppedBmp ->
                pendingCropBitmap = null
                scope.launch {
                    val png = withContext(Dispatchers.IO) {
                        WatchFaceAssetStudio.bitmapToPng(croppedBmp).also {
                            croppedBmp.recycle()
                            srcBmp.recycle()
                        }
                    }
                    val nextRoots = project.rootImages.toMutableMap()
                    nextRoots[targetKey] = png
                    pushProject(project.copy(rootImages = nextRoots))
                    showToastStatus("Cropped & applied $targetKey!")
                }
            }
        )
    }

    if (showRenameDialog) {
        var nameDraft by remember(project.projectName) { mutableStateOf(project.projectName) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = colors.card,
            title = { Text("Rename Watch Face", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it.take(24) },
                    label = { Text("Project Name", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = nameDraft.trim().ifBlank { project.projectName }
                    @Suppress("UNCHECKED_CAST")
                    val copy = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
                    val nextJson = if (copy != null) {
                        copy["name"] = clean
                        IwfContainerCodec.stringifyJson(copy)
                    } else project.iwfJsonRaw
                    pushProject(project.copy(projectName = clean, iwfJsonRaw = nextJson))
                    showToastStatus("Renamed to $clean")
                    showRenameDialog = false
                }) { Text("Save", color = colors.primary, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel", color = colors.textSecondary) }
            }
        )
    }

    if (showAddWidgetDialog) {
        val defaultFont = project.subFolderImages.keys.firstOrNull().orEmpty()
        val defaultFontNum = project.subFolderImages[defaultFont]?.size ?: 10
        val filtered = IwfContainerCodec.CLOUD_DIAL_WIDGETS.filter { tmpl ->
            (widgetCategory == "All" || tmpl.category.equals(widgetCategory, ignoreCase = true)) &&
                (widgetSearch.isBlank() || tmpl.label.contains(widgetSearch, ignoreCase = true) || tmpl.key.contains(widgetSearch, ignoreCase = true))
        }
        AlertDialog(
            onDismissRequest = { showAddWidgetDialog = false },
            containerColor = colors.card,
            title = { Text("Add Cloud-Dial Widget (29)", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = widgetSearch,
                        onValueChange = { widgetSearch = it },
                        placeholder = { Text("Search widget...", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("All", "Watch", "Custom", "Bar").forEach { cat ->
                            FilterChip(selected = widgetCategory == cat, onClick = { widgetCategory = cat }, label = { Text(cat, fontSize = 10.sp) })
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.height(260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(filtered) { _, tmpl ->
                            Surface(
                                color = colors.surface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        @Suppress("UNCHECKED_CAST")
                                        val copy = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
                                        if (copy != null) {
                                            @Suppress("UNCHECKED_CAST")
                                            val list = (copy["item"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { copy["item"] = it }
                                            val f = if (tmpl.needsFont) defaultFont else ""
                                            list.add(tmpl.defaultItem(f, defaultFontNum))
                                            commitRoot(copy)
                                            selectedIdx = list.lastIndex
                                            activeTab = EditorTab.CANVAS
                                            showToastStatus("Added ${tmpl.label}")
                                        }
                                        showAddWidgetDialog = false
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(tmpl.label, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text("${tmpl.category} • ${tmpl.key}", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                    }
                                    Icon(Icons.Default.Add, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddWidgetDialog = false }) { Text("Close", color = colors.textSecondary) }
            }
        )
    }
}

@Composable
private fun PropSlider(
    label: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit
) {
    val colors = AppTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            color = colors.textSecondary,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(50.dp)
        )
        Slider(
            value = value.coerceIn(range.first, range.last).toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = colors.primary,
                activeTrackColor = colors.primary,
                inactiveTrackColor = colors.border
            ),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value.toString(),
            color = colors.textPrimary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(42.dp)
        )
    }
}
