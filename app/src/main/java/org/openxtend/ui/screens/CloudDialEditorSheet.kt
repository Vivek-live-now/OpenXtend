package org.openxtend.ui.screens

import android.graphics.Bitmap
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.openxtend.ui.components.SmartCard
import org.openxtend.ui.theme.AppTheme
import org.openxtend.watchface.ImportedWatchProject
import org.openxtend.watchface.IwfContainerCodec
import org.openxtend.watchface.ProjectIssueLevel
import kotlin.math.roundToInt

private enum class EditorTab(val label: String) {
    CANVAS("Canvas"),
    LAYERS("Layers"),
    JSON("JSON"),
    CHECK("Check")
}

private val EditorColorSwatches = listOf(
    "0xFFFFFFFF" to Color.White,
    "0xFF22D3EE" to Color(0xFF22D3EE),
    "0xFF10B981" to Color(0xFF10B981),
    "0xFFF59E0B" to Color(0xFFF59E0B),
    "0xFFFFD54F" to Color(0xFFFFD54F),
    "0xFFFB7185" to Color(0xFFFB7185),
    "0xFFA78BFA" to Color(0xFFA78BFA),
    "0xFF000000" to Color.Black
)

@Composable
fun CloudDialEditorDialog(
    initialProject: ImportedWatchProject,
    adaptToId206: Boolean,
    isConnected: Boolean,
    onDismiss: () -> Unit,
    onProjectUpdated: (ImportedWatchProject) -> Unit,
    onSaveZip: (ImportedWatchProject) -> Unit,
    onSaveIwfLz: (ImportedWatchProject) -> Unit,
    onFlashProject: (ImportedWatchProject) -> Unit
) {
    val colors = AppTheme.colors
    var project by remember(initialProject) { mutableStateOf(initialProject) }
    var undoStack by remember { mutableStateOf<List<String>>(emptyList()) }
    var activeTab by remember { mutableStateOf(EditorTab.CANVAS) }
    var selectedIdx by remember { mutableIntStateOf(0) }
    var showAddWidgetDialog by remember { mutableStateOf(false) }

    // Telemetry simulator state
    var simHour by remember { mutableIntStateOf(10) }
    var simMin by remember { mutableIntStateOf(8) }
    var simSteps by remember { mutableIntStateOf(6842) }
    var simHr by remember { mutableIntStateOf(74) }
    var simBat by remember { mutableIntStateOf(86) }

    // Raw JSON editor buffers
    var iwfJsonDraft by remember(project.iwfJsonRaw) { mutableStateOf(project.iwfJsonRaw) }
    var fontJsonDraft by remember(project.fontJsonRaw) { mutableStateOf(project.fontJsonRaw ?: "{\"item\":[]}") }
    var jsonFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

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

    fun commitRoot(newRoot: Map<String, Any?>, recordUndo: Boolean = true) {
        val nextJson = IwfContainerCodec.stringifyJson(newRoot)
        if (recordUndo) {
            undoStack = (undoStack + project.iwfJsonRaw).takeLast(12)
        }
        val nextItems = (newRoot["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        val summaries = nextItems.map { item ->
            "${item["widget"]}/${item["type"]} @ (${(item["x"] as? Number)?.toInt() ?: 0},${(item["y"] as? Number)?.toInt() ?: 0})"
        }
        val updated = project.copy(iwfJsonRaw = nextJson, widgetSummaries = summaries)
        project = updated
        onProjectUpdated(updated)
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

    LaunchedEffect(project, adaptToId206, safeSelectedIdx, activeTab, simHour, simMin, simSteps, simHr, simBat) {
        previewBitmap = withContext(Dispatchers.IO) {
            IwfContainerCodec.renderProjectPreviewBitmap(
                project = project,
                adaptToId206 = adaptToId206,
                steps = simSteps,
                heartRate = simHr,
                batteryPercent = simBat,
                selectedWidgetIndex = if (activeTab == EditorTab.CANVAS) safeSelectedIdx else -1,
                previewHour = simHour,
                previewMin = simMin,
                previewSec = 36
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
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "CLOUD-DIAL STUDIO EDITOR",
                            color = colors.primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "${project.projectName} • ${items.size} layers • ${project.sourceWidth}×${project.sourceHeight}",
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (undoStack.isNotEmpty()) {
                        IconButton(onClick = {
                            val prev = undoStack.last()
                            undoStack = undoStack.dropLast(1)
                            project = project.copy(iwfJsonRaw = prev)
                            onProjectUpdated(project)
                        }) {
                            Icon(Icons.Default.Undo, contentDescription = "Undo", tint = colors.amber)
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textSecondary)
                    }
                }
                HorizontalDivider(color = colors.border, thickness = 1.dp)

                // Tab bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                            modifier = Modifier
                                .weight(1f)
                                .clickable { activeTab = tab }
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tab.label + badge,
                                    color = if (isSel) colors.primary else colors.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Body
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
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
                                    // Interactive draggable watch preview
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(216.dp)
                                                .height(252.dp)
                                                .clip(RoundedCornerShape(28.dp))
                                                .background(Color.Black)
                                                .border(2.dp, colors.primary.copy(alpha = 0.65f), RoundedCornerShape(28.dp))
                                                .pointerInput(safeSelectedIdx, items.size) {
                                                    detectDragGestures(
                                                        onDragStart = {
                                                            dragAccumX = 0f
                                                            dragAccumY = 0f
                                                        },
                                                        onDrag = { change, dragAmount ->
                                                            change.consume()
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
                                                                    it["x"] = (curX + dxPx).coerceIn(-20, 240)
                                                                    it["y"] = (curY + dyPx).coerceIn(-20, 280)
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
                                                    contentDescription = "Draggable watch face canvas",
                                                    contentScale = ContentScale.FillBounds,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "Drag on canvas to move selected widget (yellow box)",
                                        color = colors.textSecondary,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.align(Alignment.CenterHorizontally)
                                    )

                                    // Selected widget quick-selector strip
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

                                    // Property Inspector for selected widget
                                    if (selectedItem != null) {
                                        val ix = (selectedItem["x"] as? Number)?.toInt() ?: 0
                                        val iy = (selectedItem["y"] as? Number)?.toInt() ?: 0
                                        val iw = (selectedItem["w"] as? Number)?.toInt() ?: 40
                                        val ih = (selectedItem["h"] as? Number)?.toInt() ?: 20
                                        val align = selectedItem["align"]?.toString() ?: "left"
                                        val fgHex = selectedItem["fgcolor"]?.toString() ?: "0xFFFFFFFF"

                                        SmartCard {
                                            Text(
                                                text = "INSPECTOR: ${selectedItem["widget"]} / ${selectedItem["type"]}",
                                                color = colors.primary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            PropSlider("X", ix, -20..240) { v ->
                                                mutateItem(safeSelectedIdx, false) { it["x"] = v }
                                            }
                                            PropSlider("Y", iy, -20..280) { v ->
                                                mutateItem(safeSelectedIdx, false) { it["y"] = v }
                                            }
                                            PropSlider("W", iw, 4..240) { v ->
                                                mutateItem(safeSelectedIdx, false) { it["w"] = v }
                                            }
                                            PropSlider("H", ih, 4..280) { v ->
                                                mutateItem(safeSelectedIdx, false) { it["h"] = v }
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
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
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                EditorColorSwatches.forEach { (hex, col) ->
                                                    val sel = fgHex.equals(hex, ignoreCase = true)
                                                    Box(
                                                        modifier = Modifier
                                                            .size(28.dp)
                                                            .clip(CircleShape)
                                                            .border(if (sel) 2.dp else 1.dp, if (sel) colors.primary else colors.border, CircleShape)
                                                            .padding(3.dp)
                                                            .clip(CircleShape)
                                                            .background(col)
                                                            .clickable {
                                                                mutateItem(safeSelectedIdx) { it["fgcolor"] = hex }
                                                            }
                                                    )
                                                }
                                            }
                                            if (selectedItem.containsKey("content")) {
                                                Spacer(modifier = Modifier.height(8.dp))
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
                                        PropSlider("Steps", simSteps, 0..15000) { simSteps = it }
                                        PropSlider("HR", simHr, 45..180) { simHr = it }
                                        PropSlider("Bat%", simBat, 0..100) { simBat = it }
                                    }
                                }
                            }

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
                                                undoStack = (undoStack + project.iwfJsonRaw).takeLast(12)
                                                val root = parsedIwf.getOrThrow()!!
                                                val nextItems = (root["item"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
                                                val updated = project.copy(
                                                    iwfJsonRaw = iwfJsonDraft,
                                                    fontJsonRaw = fontJsonDraft,
                                                    widgetSummaries = nextItems.map { "${it["widget"]}/${it["type"]} @ (${it["x"]},${it["y"]})" }
                                                )
                                                project = updated
                                                onProjectUpdated(updated)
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
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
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

                // Bottom action bar
                HorizontalDivider(color = colors.border, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                        onClick = { onFlashProject(project) },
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

    if (showAddWidgetDialog) {
        val defaultFont = project.subFolderImages.keys.firstOrNull().orEmpty()
        val defaultFontNum = project.subFolderImages[defaultFont]?.size ?: 10
        AlertDialog(
            onDismissRequest = { showAddWidgetDialog = false },
            containerColor = colors.card,
            title = { Text("Add Cloud-Dial Widget", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(
                    modifier = Modifier.height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(IwfContainerCodec.CLOUD_DIAL_WIDGETS) { _, tmpl ->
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
                                    }
                                    showAddWidgetDialog = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(tmpl.label, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(tmpl.category, color = colors.primary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddWidgetDialog = false }) {
                    Text("Close", color = colors.textSecondary)
                }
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
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "$label:$value",
            color = colors.textSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(64.dp)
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
            modifier = Modifier.weight(1f).height(28.dp)
        )
    }
}
