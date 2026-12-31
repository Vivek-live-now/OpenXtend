package org.openxtend.ui.screens

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InvertColors
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.openxtend.ui.components.SmartCard
import org.openxtend.ui.theme.AppTheme
import org.openxtend.watchface.AnalogDialStyle
import org.openxtend.watchface.AnalogHandStyle
import org.openxtend.watchface.BgPatternStyle
import org.openxtend.watchface.FlipbookFrameMode
import org.openxtend.watchface.FontBadgeStyle
import org.openxtend.watchface.FontGradientDir
import org.openxtend.watchface.ImportedWatchProject
import org.openxtend.watchface.IwfContainerCodec
import org.openxtend.watchface.RotaryRenderMode
import org.openxtend.watchface.RotarySpritePreset
import org.openxtend.watchface.SecondFlipbookPreset
import org.openxtend.watchface.StickerShape
import org.openxtend.watchface.StudioFontStyle
import org.openxtend.watchface.WatchFaceAssetStudio
import org.openxtend.watchface.WatchFaceMotionStudio
import org.openxtend.watchface.WordCaseStyle
import java.util.Locale
import kotlin.math.roundToInt

private val StudioPaletteSwatches = listOf(
    0xFFFFFFFF.toInt() to Color(0xFFFFFFFF), // Pure White
    0xFFE2E8F0.toInt() to Color(0xFFE2E8F0), // Ice White
    0xFFCBD5E1.toInt() to Color(0xFFCBD5E1), // Silver
    0xFF94A3B8.toInt() to Color(0xFF94A3B8), // Titanium
    0xFF22D3EE.toInt() to Color(0xFF22D3EE), // Arc Cyan
    0xFF06B6D4.toInt() to Color(0xFF06B6D4), // Stark Cyan
    0xFF00F0FF.toInt() to Color(0xFF00F0FF), // Neon Aqua
    0xFF38BDF8.toInt() to Color(0xFF38BDF8), // Sky Blue
    0xFF60A5FA.toInt() to Color(0xFF60A5FA), // Electric Blue
    0xFF3B82F6.toInt() to Color(0xFF3B82F6), // Cobalt
    0xFF6366F1.toInt() to Color(0xFF6366F1), // Indigo
    0xFFA78BFA.toInt() to Color(0xFFA78BFA), // Lavender
    0xFF8B5CF6.toInt() to Color(0xFF8B5CF6), // Violet
    0xFFD946EF.toInt() to Color(0xFFD946EF), // Electric Magenta
    0xFFEC4899.toInt() to Color(0xFFEC4899), // Hot Pink
    0xFFFB7185.toInt() to Color(0xFFFB7185), // Neon Rose
    0xFFFDA4AF.toInt() to Color(0xFFFDA4AF), // Kawaii Blush
    0xFFEF4444.toInt() to Color(0xFFEF4444), // Crimson Red
    0xFFFF3B30.toInt() to Color(0xFFFF3B30), // Stark Red
    0xFFFB923C.toInt() to Color(0xFFFB923C), // Solar Orange
    0xFFF59E0B.toInt() to Color(0xFFF59E0B), // Amber
    0xFFFFD54F.toInt() to Color(0xFFFFD54F), // Iron Gold
    0xFFFDE047.toInt() to Color(0xFFFDE047), // Neon Yellow
    0xFFA3E635.toInt() to Color(0xFFA3E635), // Electric Lime
    0xFF4ADE80.toInt() to Color(0xFF4ADE80), // Matrix Green
    0xFF10B981.toInt() to Color(0xFF10B981), // Emerald
    0xFF2DD4BF.toInt() to Color(0xFF2DD4BF), // Mint Teal
    0xFFCD7F32.toInt() to Color(0xFFCD7F32), // Bronze
    0xFFB76E79.toInt() to Color(0xFFB76E79), // Rose Gold
    0xFF0A0E17.toInt() to Color(0xFF0A0E17)  // Obsidian
)

internal data class FontEditorDraft(
    val style: StudioFontStyle = StudioFontStyle.BOLD_SANS,
    val useCustomTtf: Boolean = false,
    val primaryColor: Int = 0xFFFFFFFF.toInt(),
    val secondaryColor: Int = 0xFF22D3EE.toInt(),
    val useGradient: Boolean = true,
    val gradientDir: FontGradientDir = FontGradientDir.VERTICAL,
    val glow: Boolean = false,
    val strokeWidth: Float = 0f,
    val strokeColor: Int = 0xFF080A10.toInt(),
    val italicSkew: Float = 0f,
    val dropShadow: Boolean = false,
    val shadowOffsetPx: Float = 2f,
    val badgeStyle: FontBadgeStyle = FontBadgeStyle.NONE,
    val wordCase: WordCaseStyle = WordCaseStyle.UPPER,
    val dateSeparator: String = "/",
    val glyphHeight: Int = 46,
    val digitSpacingPx: Int = 1
)

internal data class MotionEditorDraft(
    val flipPreset: SecondFlipbookPreset = SecondFlipbookPreset.ARC_CORE,
    val frameMode: FlipbookFrameMode = FlipbookFrameMode.TEN_FRAMES,
    val flipSizePx: Int = 44,
    val flipX: Int = 112,
    val flipY: Int = 128,
    val maskLeftDigit: Boolean = true,
    val maskColor: Int = 0xFF000000.toInt(),
    val useExperimentalSecondLo: Boolean = false,
    val rotaryPreset: RotarySpritePreset = RotarySpritePreset.ORBIT_PLANET,
    val rotaryMode: RotaryRenderMode = RotaryRenderMode.SAFE_STICK,
    val rotarySizePx: Int = 188,
    val anchorX: Int = 120,
    val anchorY: Int = 140,
    val primaryColor: Int = 0xFF22D3EE.toInt(),
    val secondaryColor: Int = 0xFF60A5FA.toInt(),
    val fastPreview: Boolean = true,
    val includeFlipInPreview: Boolean = true,
    val includeRotaryInPreview: Boolean = true
)

internal data class AnalogEditorDraft(
    val dialStyle: AnalogDialStyle = AnalogDialStyle.ARABIC_12,
    val hourStyle: AnalogHandStyle = AnalogHandStyle.DAUPHINE,
    val minStyle: AnalogHandStyle = AnalogHandStyle.DAUPHINE,
    val secStyle: AnalogHandStyle = AnalogHandStyle.LOLLIPOP,
    val includeSecond: Boolean = true,
    val stampOnExistingBg: Boolean = true,
    val bgDimAlpha: Float = 0.25f,
    val anchorX: Int = 120,
    val anchorY: Int = 140,
    val handLengthScale: Float = 1f,
    val handThicknessScale: Float = 1f,
    val clearDigitalLayers: Boolean = false,
    val dialColor: Int = 0xFF22D3EE.toInt(),
    val hourColor: Int = 0xFFFFFFFF.toInt(),
    val minColor: Int = 0xFFFFFFFF.toInt(),
    val secColor: Int = 0xFFFB7185.toInt(),
    val capColor: Int = 0xFFFFD54F.toInt(),
    val bgTop: Int = 0xFF141B2D.toInt(),
    val bgBottom: Int = 0xFF05080F.toInt()
)

@Composable
internal fun StudioColorRow(
    label: String,
    selectedArgb: Int,
    onSelect: (Int) -> Unit
) {
    val colors = AppTheme.colors
    var showCustomPicker by remember { mutableStateOf(false) }
    val hexText = remember(selectedArgb) { String.format(Locale.US, "#%06X", selectedArgb and 0xFFFFFF) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = colors.textSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = hexText,
                color = colors.primary,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.clickable { showCustomPicker = true }
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Custom Hex / RGB Picker chip
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(selectedArgb or 0xFF000000.toInt()))
                    .border(1.5.dp, colors.primary, CircleShape)
                    .clickable { showCustomPicker = true },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "+",
                    color = if (AndroidColor.luminance(selectedArgb) > 0.5f) Color.Black else Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            StudioPaletteSwatches.forEach { (argb, col) ->
                val sel = (selectedArgb and 0xFFFFFF) == (argb and 0xFFFFFF)
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .border(if (sel) 2.5.dp else 1.dp, if (sel) colors.primary else colors.border, CircleShape)
                        .padding(3.dp)
                        .clip(CircleShape)
                        .background(col)
                        .clickable { onSelect(argb) },
                    contentAlignment = Alignment.Center
                ) {
                    if (sel) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = if (AndroidColor.luminance(argb) > 0.5f) Color.Black else Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }

    if (showCustomPicker) {
        var rVal by remember(selectedArgb) { mutableIntStateOf(AndroidColor.red(selectedArgb)) }
        var gVal by remember(selectedArgb) { mutableIntStateOf(AndroidColor.green(selectedArgb)) }
        var bVal by remember(selectedArgb) { mutableIntStateOf(AndroidColor.blue(selectedArgb)) }
        var hexDraft by remember(selectedArgb) { mutableStateOf(String.format(Locale.US, "%06X", selectedArgb and 0xFFFFFF)) }
        val liveArgb = AndroidColor.rgb(rVal, gVal, bVal)
        AlertDialog(
            onDismissRequest = { showCustomPicker = false },
            containerColor = colors.card,
            title = { Text("Custom Color ($label)", color = colors.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(liveArgb))
                            .border(1.dp, colors.border, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            String.format(Locale.US, "#%06X", liveArgb and 0xFFFFFF),
                            color = if (AndroidColor.luminance(liveArgb) > 0.5f) Color.Black else Color.White,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    OutlinedTextField(
                        value = hexDraft,
                        onValueChange = { raw ->
                            val clean = raw.removePrefix("#").filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6).uppercase(Locale.US)
                            hexDraft = clean
                            if (clean.length == 6) {
                                runCatching { clean.toInt(16) }.getOrNull()?.let { rgb ->
                                    rVal = (rgb shr 16) and 0xFF
                                    gVal = (rgb shr 8) and 0xFF
                                    bVal = rgb and 0xFF
                                }
                            }
                        },
                        label = { Text("Hex (RRGGBB)", fontSize = 10.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("R: $rVal", color = Color(0xFFFB7185), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Slider(value = rVal.toFloat(), onValueChange = { rVal = it.roundToInt(); hexDraft = String.format(Locale.US, "%02X%02X%02X", rVal, gVal, bVal) }, valueRange = 0f..255f)
                    Text("G: $gVal", color = Color(0xFF4ADE80), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Slider(value = gVal.toFloat(), onValueChange = { gVal = it.roundToInt(); hexDraft = String.format(Locale.US, "%02X%02X%02X", rVal, gVal, bVal) }, valueRange = 0f..255f)
                    Text("B: $bVal", color = Color(0xFF60A5FA), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Slider(value = bVal.toFloat(), onValueChange = { bVal = it.roundToInt(); hexDraft = String.format(Locale.US, "%02X%02X%02X", rVal, gVal, bVal) }, valueRange = 0f..255f)
                }
            },
            confirmButton = {
                TextButton(onClick = { onSelect(liveArgb); showCustomPicker = false }) {
                    Text("Apply", color = colors.primary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomPicker = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }
}

// -----------------------------------------------------------------------------
// ASSETS TAB: Root Images Manager + Background Generator + Font Folders
// -----------------------------------------------------------------------------

@Composable
internal fun EditorAssetsTab(
    project: ImportedWatchProject,
    onUpdateProject: (ImportedWatchProject) -> Unit,
    onPickImageForKey: (targetKey: String, isBg: Boolean) -> Unit,
    onOpenFullCropperForKey: (targetKey: String) -> Unit,
    onExportRawPng: () -> Unit,
    onAddNewRootImage: () -> Unit,
    onStatus: (String) -> Unit
) {
    val colors = AppTheme.colors
    val parsedRoot = remember(project.iwfJsonRaw) {
        runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? Map<*, *> }.getOrNull()
    }
    val bgName = (parsedRoot?.get("bkground") as? String).orEmpty()

    var bgPattern by remember { mutableStateOf(BgPatternStyle.RADIAL_GLOW) }
    var bgTop by remember { mutableIntStateOf(0xFF1A2340.toInt()) }
    var bgBot by remember { mutableIntStateOf(0xFF06090F.toInt()) }
    var bgAccent by remember { mutableIntStateOf(0xFF22D3EE.toInt()) }
    var bgPreview by remember { mutableStateOf<Bitmap?>(null) }
    var editingRootKey by remember { mutableStateOf<String?>(null) }
    var recoloringFolder by remember { mutableStateOf<String?>(null) }
    var showAddStickerDialog by remember { mutableStateOf(false) }
    val (unusedFolderCount, unusedRootCount) = remember(project) {
        WatchFaceAssetStudio.countUnusedAssets(project)
    }

    LaunchedEffect(bgPattern, bgTop, bgBot, bgAccent) {
        bgPreview = withContext(Dispatchers.IO) {
            val png = WatchFaceAssetStudio.generateBackgroundPng(120, 140, bgPattern, bgTop, bgBot, bgAccent)
            WatchFaceAssetStudio.decodePng(png)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Smart Optimizer Banner (fixes orphaned font bloat!)
        if (unusedFolderCount > 0 || unusedRootCount > 0) {
            SmartCard(accentBorder = colors.amber) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "OPTIMIZE FACE SIZE",
                            color = colors.amber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "$unusedFolderCount unused font(s) & $unusedRootCount unused image(s) found",
                            color = colors.textPrimary,
                            fontSize = 10.5.sp
                        )
                    }
                    Button(
                        onClick = {
                            val pruned = WatchFaceAssetStudio.pruneUnusedAssets(project)
                            onUpdateProject(pruned)
                            onStatus("Cleaned $unusedFolderCount font(s) & $unusedRootCount image(s)!")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.amber, contentColor = colors.background),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Clean Now", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 1. Root Images Card
        SmartCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ROOT IMAGES (${project.rootImages.size})",
                        color = colors.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Replace, tint, flip, rename or add bg/hands/stickers",
                        color = colors.textSecondary,
                        fontSize = 10.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = { showAddStickerDialog = true },
                        border = BorderStroke(1.dp, colors.secondary),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Text("+ Shape", color = colors.secondary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onAddNewRootImage,
                        border = BorderStroke(1.dp, colors.primary),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.AddPhotoAlternate, null, tint = colors.primary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Photo", color = colors.primary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            if (project.rootImages.isEmpty()) {
                Text("No root images yet. Add a background or sticker above.", color = colors.textSecondary, fontSize = 11.sp)
            } else {
                project.rootImages.entries.toList().forEachIndexed { idx, (key, bytes) ->
                    val isBg = bgName.isNotBlank() && IwfContainerCodec.stripCloudDialSuffix(key).equals(IwfContainerCodec.stripCloudDialSuffix(bgName), ignoreCase = true)
                    val thumb = remember(key, bytes.size, bytes.hashCode()) {
                        WatchFaceAssetStudio.decodePng(bytes)
                    }
                    Surface(
                        color = colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (isBg) colors.primary.copy(alpha = 0.6f) else colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF10131A))
                                    .border(1.dp, colors.border, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                thumb?.let {
                                    Image(
                                        bitmap = it.asImageBitmap(),
                                        contentDescription = key,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(44.dp)
                                    )
                                } ?: Icon(Icons.Default.Image, null, tint = colors.textSecondary)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = key + if (isBg) "  ★ BG" else "",
                                    color = if (isBg) colors.primary else colors.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${thumb?.width ?: "?"}×${thumb?.height ?: "?"} • ${bytes.size / 1024} KB",
                                    color = colors.textSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            IconButton(
                                onClick = { onPickImageForKey(key, isBg) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = "Replace", tint = colors.primary, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = { editingRootKey = key },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = "Edit", tint = colors.secondary, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = {
                                    val next = project.rootImages.toMutableMap()
                                    next.remove(key)
                                    onUpdateProject(project.copy(rootImages = next))
                                    onStatus("Removed root image $key")
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = colors.red, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    if (idx < project.rootImages.size - 1) Spacer(Modifier.height(6.dp))
                }
            }
        }

        // 2. Background Generator Card
        SmartCard {
            Text(
                text = "BACKGROUND GENERATOR (240×280)",
                color = colors.primary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(84.dp)
                        .height(98.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.5.dp, colors.primary.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    bgPreview?.let {
                        Image(bitmap = it.asImageBitmap(), contentDescription = "BG preview", contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BgPatternStyle.entries.forEach { st ->
                            FilterChip(
                                selected = bgPattern == st,
                                onClick = { bgPattern = st },
                                label = { Text(st.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                            )
                        }
                    }
                    StudioColorRow("Top / Center Color", bgTop) { bgTop = it }
                    StudioColorRow("Bottom / Outer Color", bgBot) { bgBot = it }
                    StudioColorRow("Pattern Accent", bgAccent) { bgAccent = it }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val png = WatchFaceAssetStudio.generateBackgroundPng(240, 280, bgPattern, bgTop, bgBot, bgAccent)
                        @Suppress("UNCHECKED_CAST")
                        val copy = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
                        val targetBg = bgName.ifBlank { "bg.png" }
                        val nextRoots = project.rootImages.toMutableMap()
                        nextRoots[IwfContainerCodec.stripCloudDialSuffix(targetBg)] = png
                        val nextJson = if (copy != null) {
                            copy["bkground"] = IwfContainerCodec.stripCloudDialSuffix(targetBg)
                            IwfContainerCodec.stringifyJson(copy)
                        } else project.iwfJsonRaw
                        onUpdateProject(project.copy(iwfJsonRaw = nextJson, rootImages = nextRoots))
                        onStatus("Generated ${bgPattern.label} background ($targetBg)")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Apply as BG", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { onPickImageForKey(bgName.ifBlank { "bg.png" }, true) },
                    border = BorderStroke(1.dp, colors.secondary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.PhotoLibrary, null, tint = colors.secondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Gallery BG", color = colors.secondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = onExportRawPng,
                border = BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Share Raw 240×280 Watch PNG", color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        // 3. Subfolder Font / Animation Packs
        SmartCard {
            Text(
                text = "FONT & ANIMATION FOLDERS (${project.subFolderImages.size})",
                color = colors.primary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(8.dp))
            project.subFolderImages.entries.toList().forEachIndexed { idx, (folder, glyphs) ->
                val sampleBmp = remember(folder, glyphs.size, glyphs.values.firstOrNull()?.hashCode()) {
                    glyphs["0"]?.let { WatchFaceAssetStudio.decodePng(it) }
                        ?: glyphs.values.firstOrNull()?.let { WatchFaceAssetStudio.decodePng(it) }
                }
                Surface(
                    color = colors.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF10131A)),
                            contentAlignment = Alignment.Center
                        ) {
                            sampleBmp?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = folder, modifier = Modifier.size(34.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(folder, color = colors.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            Text("${glyphs.size} assets • ${project.fontBppByName[folder] ?: 16}bpp", color = colors.textSecondary, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                        }
                        IconButton(onClick = { recoloringFolder = folder }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Palette, contentDescription = "Recolor folder", tint = colors.primary, modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = {
                                val nextSubs = project.subFolderImages.toMutableMap()
                                nextSubs.remove(folder)
                                val nextBpp = project.fontBppByName.toMutableMap().apply { remove(folder) }
                                onUpdateProject(project.copy(subFolderImages = nextSubs, fontBppByName = nextBpp))
                                onStatus("Deleted folder $folder")
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete folder", tint = colors.red, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                if (idx < project.subFolderImages.size - 1) Spacer(Modifier.height(6.dp))
            }
        }
    }

    // Root image quick edit dialog (Tint, Brightness, Flip, Invert, Rename)
    editingRootKey?.let { key ->
        val bytes = project.rootImages[key]
        if (bytes != null) {
            var newName by remember(key) { mutableStateOf(key) }
            var tintOn by remember(key) { mutableStateOf(false) }
            var tintColor by remember(key) { mutableIntStateOf(0xFF22D3EE.toInt()) }
            var bright by remember(key) { mutableFloatStateOf(0f) }
            var flipH by remember(key) { mutableStateOf(false) }
            var flipV by remember(key) { mutableStateOf(false) }
            var invert by remember(key) { mutableStateOf(false) }
            var opacity by remember(key) { mutableFloatStateOf(1f) }
            var rotDeg by remember(key) { mutableIntStateOf(0) }
            var preview by remember(key) { mutableStateOf(WatchFaceAssetStudio.decodePng(bytes)) }

            LaunchedEffect(tintOn, tintColor, bright, flipH, flipV, invert, opacity, rotDeg) {
                preview = withContext(Dispatchers.IO) {
                    runCatching {
                        val out = WatchFaceAssetStudio.transformPngBytes(
                            bytes,
                            tintColor = if (tintOn) tintColor else null,
                            brightnessDelta = bright,
                            flipH = flipH,
                            flipV = flipV,
                            invert = invert,
                            opacity = opacity,
                            rotationDeg = rotDeg
                        )
                        WatchFaceAssetStudio.decodePng(out)
                    }.getOrNull()
                }
            }

            AlertDialog(
                onDismissRequest = { editingRootKey = null },
                containerColor = colors.card,
                title = { Text("Edit Root Image", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(130.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0E121A)),
                            contentAlignment = Alignment.Center
                        ) {
                            preview?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.height(120.dp))
                            }
                        }
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text("Filename (keep .png)", fontSize = 10.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Apply Color Tint", color = colors.textPrimary, fontSize = 12.sp)
                            Switch(checked = tintOn, onCheckedChange = { tintOn = it })
                        }
                        if (tintOn) {
                            StudioColorRow("Tint Color", tintColor) { tintColor = it }
                        }
                        Text("Brightness: ${(bright * 100).roundToInt()}%", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        Slider(value = bright, onValueChange = { bright = it }, valueRange = -0.6f..0.6f)
                        Text("Opacity: ${(opacity * 100).roundToInt()}% • Rotate: ${rotDeg}°", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0.1f..1f)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = flipH, onClick = { flipH = !flipH }, label = { Text("Flip H", fontSize = 10.sp) }, leadingIcon = { Icon(Icons.Default.Flip, null, Modifier.size(14.dp)) })
                            FilterChip(selected = flipV, onClick = { flipV = !flipV }, label = { Text("Flip V", fontSize = 10.sp) }, leadingIcon = { Icon(Icons.Default.SwapHoriz, null, Modifier.size(14.dp)) })
                            FilterChip(selected = invert, onClick = { invert = !invert }, label = { Text("Invert", fontSize = 10.sp) }, leadingIcon = { Icon(Icons.Default.InvertColors, null, Modifier.size(14.dp)) })
                            FilterChip(selected = rotDeg != 0, onClick = { rotDeg = (rotDeg + 90) % 360 }, label = { Text("Rot ${rotDeg}°", fontSize = 10.sp) })
                        }
                        OutlinedButton(
                            onClick = {
                                editingRootKey = null
                                onOpenFullCropperForKey(key)
                            },
                            border = BorderStroke(1.dp, colors.secondary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open Full Pinch/Zoom Cropper", color = colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val updatedBytes = runCatching {
                            WatchFaceAssetStudio.transformPngBytes(
                                bytes,
                                tintColor = if (tintOn) tintColor else null,
                                brightnessDelta = bright,
                                flipH = flipH,
                                flipV = flipV,
                                invert = invert,
                                opacity = opacity,
                                rotationDeg = rotDeg
                            )
                        }.getOrDefault(bytes)
                        val cleanName = newName.trim().ifBlank { key }.let { if (it.contains('.')) it else "$it.png" }
                        val nextRoots = project.rootImages.toMutableMap()
                        if (cleanName != key) nextRoots.remove(key)
                        nextRoots[cleanName] = updatedBytes

                        // Update references in iwf.json if renamed
                        var nextJson = project.iwfJsonRaw
                        if (cleanName != key) {
                            @Suppress("UNCHECKED_CAST")
                            val copy = runCatching { IwfContainerCodec.parseJson(nextJson) as? LinkedHashMap<String, Any?> }.getOrNull()
                            if (copy != null) {
                                if ((copy["bkground"] as? String).equals(key, ignoreCase = true)) copy["bkground"] = cleanName
                                (copy["item"] as? List<*>)?.forEach {
                                    val m = it as? MutableMap<String, Any?> ?: return@forEach
                                    listOf("bg", "hour", "minute", "second").forEach { f ->
                                        if ((m[f] as? String).equals(key, ignoreCase = true)) m[f] = cleanName
                                    }
                                }
                                nextJson = IwfContainerCodec.stringifyJson(copy)
                            }
                        }
                        onUpdateProject(project.copy(iwfJsonRaw = nextJson, rootImages = nextRoots))
                        onStatus("Updated $cleanName")
                        editingRootKey = null
                    }) {
                        Text("Apply", color = colors.primary, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { editingRootKey = null }) { Text("Cancel", color = colors.textSecondary) }
                }
            )
        }
    }

    if (showAddStickerDialog) {
        var shape by remember { mutableStateOf(StickerShape.ROUNDED_CARD) }
        var sColor by remember { mutableIntStateOf(0xFF22D3EE.toInt()) }
        var sW by remember { mutableIntStateOf(160) }
        var sH by remember { mutableIntStateOf(52) }
        var sAlpha by remember { mutableFloatStateOf(0.55f) }
        AlertDialog(
            onDismissRequest = { showAddStickerDialog = false },
            containerColor = colors.card,
            title = { Text("Add Shape / Sticker Layer", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StickerShape.entries.forEach { st ->
                            FilterChip(selected = shape == st, onClick = { shape = st }, label = { Text(st.label, fontSize = 10.sp) })
                        }
                    }
                    StudioColorRow("Shape Color", sColor) { sColor = it }
                    Text("Width: ${sW}px • Height: ${sH}px • Opacity: ${(sAlpha * 100).roundToInt()}%", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Slider(value = sW.toFloat(), onValueChange = { sW = it.roundToInt() }, valueRange = 20f..236f)
                    Slider(value = sH.toFloat(), onValueChange = { sH = it.roundToInt() }, valueRange = 16f..260f)
                    Slider(value = sAlpha, onValueChange = { sAlpha = it }, valueRange = 0.15f..1f)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val png = WatchFaceAssetStudio.generateStickerPng(shape, sW, sH, sColor, (sAlpha * 255).roundToInt())
                    val nextRoots = project.rootImages.toMutableMap()
                    var n = 1
                    var fn = "shape_${shape.id}_$n.png"
                    while (nextRoots.containsKey(fn)) { n++; fn = "shape_${shape.id}_$n.png" }
                    nextRoots[fn] = png
                    @Suppress("UNCHECKED_CAST")
                    val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
                    val nextJson = if (root != null) {
                        @Suppress("UNCHECKED_CAST")
                        val list = (root["item"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { root["item"] = it }
                        list.add(
                            linkedMapOf<String, Any?>(
                                "widget" to "custom", "type" to "icon", "bg" to fn,
                                "x" to (240 - sW) / 2, "y" to (280 - sH) / 2, "w" to sW, "h" to sH
                            )
                        )
                        IwfContainerCodec.stringifyJson(root)
                    } else project.iwfJsonRaw
                    onUpdateProject(project.copy(iwfJsonRaw = nextJson, rootImages = nextRoots))
                    onStatus("Added ${shape.label} sticker ($fn)!")
                    showAddStickerDialog = false
                }) { Text("Add Layer", color = colors.primary, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showAddStickerDialog = false }) { Text("Cancel", color = colors.textSecondary) }
            }
        )
    }

    // Folder recolor dialog (re-bakes actual PNG glyphs so fw 15 shows the new color!)
    recoloringFolder?.let { folder ->
        var pri by remember(folder) { mutableIntStateOf(0xFF22D3EE.toInt()) }
        var sec by remember(folder) { mutableIntStateOf(0xFF10B981.toInt()) }
        var useGrad by remember(folder) { mutableStateOf(false) }
        var glow by remember(folder) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { recoloringFolder = null },
            containerColor = colors.card,
            title = { Text("Recolor '$folder'", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioColorRow("Primary Color", pri) { pri = it }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Vertical Gradient", color = colors.textPrimary, fontSize = 12.sp)
                        Switch(checked = useGrad, onCheckedChange = { useGrad = it })
                    }
                    if (useGrad) StudioColorRow("Bottom Color", sec) { sec = it }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Neon Glow", color = colors.textPrimary, fontSize = 12.sp)
                        Switch(checked = glow, onCheckedChange = { glow = it })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val glyphs = project.subFolderImages[folder]
                    if (glyphs != null) {
                        val nextSubs = project.subFolderImages.mapValues { it.value.toMutableMap() }.toMutableMap()
                        val updated = linkedMapOf<String, ByteArray>()
                        glyphs.forEach { (stem, png) ->
                            updated[stem] = WatchFaceAssetStudio.recolorPngBytes(png, pri, if (useGrad) sec else pri, preserveLuminance = true, glow = glow)
                        }
                        nextSubs[folder] = updated
                        onUpdateProject(project.copy(subFolderImages = nextSubs))
                        onStatus("Re-baked color for '$folder'")
                    }
                    recoloringFolder = null
                }) {
                    Text("Bake Color", color = colors.primary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { recoloringFolder = null }) { Text("Cancel", color = colors.textSecondary) }
            }
        )
    }
}

// -----------------------------------------------------------------------------
// FONTS TAB: Built-in Fonts + Custom TTF/OTF + Gradient + Glow + Kerning
// -----------------------------------------------------------------------------

@Composable
internal fun EditorFontsTab(
    project: ImportedWatchProject,
    selectedWidgetIndex: Int,
    draft: FontEditorDraft,
    onDraftChange: (FontEditorDraft) -> Unit,
    copiedStyle: FontEditorDraft?,
    onCopyStyle: (FontEditorDraft) -> Unit,
    onPasteStyle: () -> Unit,
    liveFacePreview: Bitmap?,
    customTypeface: Typeface?,
    customFontName: String?,
    onImportTtf: () -> Unit,
    onUpdateProject: (ImportedWatchProject) -> Unit,
    onStatus: (String) -> Unit
) {
    val colors = AppTheme.colors
    val chosenStyle = draft.style
    val useCustomTtf = draft.useCustomTtf
    val priColor = draft.primaryColor
    val secColor = draft.secondaryColor
    val useGradient = draft.useGradient
    val glow = draft.glow
    val strokeW = draft.strokeWidth
    val glyphHeight = draft.glyphHeight
    val digitSpacingPx = draft.digitSpacingPx

    val parsedRoot = remember(project.iwfJsonRaw) {
        runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? Map<*, *> }.getOrNull()
    }
    val items = remember(project.iwfJsonRaw) {
        (parsedRoot?.get("item") as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
    }
    val selItem = items.getOrNull(selectedWidgetIndex)
    val selHasFont = selItem?.get("font")?.toString()?.isNotBlank() == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Compact Live Mini Watch Preview so tweaks are visible without switching tabs
        if (liveFacePreview != null) {
            SmartCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .height(112.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black)
                            .border(1.5.dp, colors.primary.copy(alpha = 0.65f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = liveFacePreview.asImageBitmap(),
                            contentDescription = "Live face preview",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "LIVE PREVIEW",
                            color = colors.primary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = selItem?.let { "#$selectedWidgetIndex ${it["type"]} • ${it["w"]}×${it["h"]}" } ?: "No widget selected",
                            color = colors.textPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Settings auto-save per widget & persist across tabs.",
                            color = colors.textSecondary,
                            fontSize = 9.5.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { onCopyStyle(draft) },
                                border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.8f)),
                                shape = RoundedCornerShape(7.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text("Copy Style", color = colors.secondary, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onPasteStyle,
                                enabled = copiedStyle != null,
                                border = BorderStroke(1.dp, if (copiedStyle != null) colors.primary else colors.border),
                                shape = RoundedCornerShape(7.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text("Paste", color = if (copiedStyle != null) colors.primary else colors.textSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        SmartCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "FONT STUDIO (${StudioFontStyle.entries.size} BUILT-IN + TTF)",
                        color = colors.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text("Bakes crisp RGB565 glyphs for boAt Xtend fw 15", color = colors.textSecondary, fontSize = 10.sp)
                }
                OutlinedButton(
                    onClick = onImportTtf,
                    border = BorderStroke(1.dp, colors.secondary),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.FontDownload, null, tint = colors.secondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("TTF/OTF", color = colors.secondary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (customTypeface != null) {
                Spacer(Modifier.height(6.dp))
                FilterChip(
                    selected = useCustomTtf,
                    onClick = { onDraftChange(draft.copy(useCustomTtf = !useCustomTtf)) },
                    label = { Text("Use custom font: ${customFontName ?: "imported.ttf"}", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace) }
                )
            }
            Spacer(Modifier.height(10.dp))

            // 2-column visual font cards
            StudioFontStyle.entries.chunked(2).forEach { rowStyles ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowStyles.forEach { st ->
                        val active = !useCustomTtf && chosenStyle == st
                        val previewBmp = remember(st, priColor, secColor, useGradient, glow, draft.gradientDir, draft.italicSkew, draft.dropShadow, draft.badgeStyle) {
                            WatchFaceAssetStudio.renderFontPreviewBitmap(
                                style = st,
                                primaryColor = priColor,
                                secondaryColor = if (useGradient) secColor else priColor,
                                glow = glow,
                                sampleText = "23:45",
                                gradientDir = if (useGradient) draft.gradientDir else FontGradientDir.SOLID,
                                italicSkew = draft.italicSkew,
                                strokeColor = draft.strokeColor,
                                dropShadow = draft.dropShadow,
                                badgeStyle = draft.badgeStyle
                            )
                        }
                        Surface(
                            color = if (active) colors.primary.copy(alpha = 0.14f) else colors.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(if (active) 1.5.dp else 1.dp, if (active) colors.primary else colors.border),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    onDraftChange(draft.copy(useCustomTtf = false, style = st))
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Image(
                                    bitmap = previewBmp.asImageBitmap(),
                                    contentDescription = st.label,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                )
                                Text(st.label, color = if (active) colors.primary else colors.textPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                Text(st.subtitle, color = colors.textSecondary, fontSize = 9.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }

        SmartCard {
            Text("STYLE, GRADIENT, FORMATTING & SPACING", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(8.dp))
            StudioColorRow("Top / Primary Color", priColor) { onDraftChange(draft.copy(primaryColor = it)) }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Gradient Fill", color = colors.textPrimary, fontSize = 12.sp)
                Switch(checked = useGradient, onCheckedChange = { onDraftChange(draft.copy(useGradient = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = colors.primary))
            }
            if (useGradient) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FontGradientDir.entries.filter { it != FontGradientDir.SOLID }.forEach { gd ->
                        FilterChip(
                            selected = draft.gradientDir == gd,
                            onClick = { onDraftChange(draft.copy(gradientDir = gd)) },
                            label = { Text(gd.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                        )
                    }
                }
                StudioColorRow("Secondary / End Color", secColor) { onDraftChange(draft.copy(secondaryColor = it)) }
                Spacer(Modifier.height(6.dp))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Neon Outer Glow", color = colors.textPrimary, fontSize = 12.sp)
                Switch(checked = glow, onCheckedChange = { onDraftChange(draft.copy(glow = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = colors.secondary))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Drop Shadow", color = colors.textPrimary, fontSize = 12.sp)
                Switch(checked = draft.dropShadow, onCheckedChange = { onDraftChange(draft.copy(dropShadow = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = colors.primary))
            }
            if (draft.dropShadow) {
                Text("Shadow Offset: ${draft.shadowOffsetPx.roundToInt()}px", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Slider(value = draft.shadowOffsetPx, onValueChange = { onDraftChange(draft.copy(shadowOffsetPx = it)) }, valueRange = 1f..6f)
            }
            Spacer(Modifier.height(4.dp))
            Text("BADGE / FRAME STYLE", color = colors.textSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FontBadgeStyle.entries.forEach { bs ->
                    FilterChip(
                        selected = draft.badgeStyle == bs,
                        onClick = { onDraftChange(draft.copy(badgeStyle = bs)) },
                        label = { Text(bs.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("WORD CASE", color = colors.textSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        WordCaseStyle.entries.forEach { wc ->
                            FilterChip(
                                selected = draft.wordCase == wc,
                                onClick = { onDraftChange(draft.copy(wordCase = wc)) },
                                label = { Text(wc.label, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                            )
                        }
                    }
                }
            }
            Text("DATE SEPARATOR", color = colors.textSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("/", "-", ".", ":").forEach { sep ->
                    FilterChip(
                        selected = draft.dateSeparator == sep,
                        onClick = { onDraftChange(draft.copy(dateSeparator = sep)) },
                        label = { Text(sep, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace) }
                    )
                }
            }
            Text("Digit Height (Exact for Selected): ${glyphHeight}px", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Slider(
                value = glyphHeight.toFloat(),
                onValueChange = { onDraftChange(draft.copy(glyphHeight = it.roundToInt())) },
                valueRange = 10f..110f,
                colors = SliderDefaults.colors(thumbColor = colors.primary, activeTrackColor = colors.primary)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Digit Spacing (Kerning): ${digitSpacingPx}px", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text(
                    if (digitSpacingPx <= 1) "TIGHT" else if (digitSpacingPx <= 3) "NORMAL" else "WIDE",
                    color = colors.secondary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            Slider(
                value = digitSpacingPx.toFloat(),
                onValueChange = { onDraftChange(draft.copy(digitSpacingPx = it.roundToInt())) },
                valueRange = 0f..10f,
                steps = 9,
                colors = SliderDefaults.colors(thumbColor = colors.secondary, activeTrackColor = colors.secondary)
            )
            Text("Italic Slant: ${(draft.italicSkew * 100).roundToInt()}%", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Slider(
                value = draft.italicSkew,
                onValueChange = { onDraftChange(draft.copy(italicSkew = it)) },
                valueRange = -0.30f..0.35f,
                colors = SliderDefaults.colors(thumbColor = colors.primary, activeTrackColor = colors.primary)
            )
            Text("Outline Stroke: ${strokeW.roundToInt()}px", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Slider(
                value = strokeW,
                onValueChange = { onDraftChange(draft.copy(strokeWidth = it)) },
                valueRange = 0f..6f,
                colors = SliderDefaults.colors(thumbColor = colors.secondary, activeTrackColor = colors.secondary)
            )
            if (strokeW > 0f || chosenStyle == StudioFontStyle.CUTE_ROUND) {
                StudioColorRow("Outline Stroke Color", draft.strokeColor) { onDraftChange(draft.copy(strokeColor = it)) }
            }

            Spacer(Modifier.height(6.dp))
            val tf = if (useCustomTtf) customTypeface else null
            val sec = if (useGradient) secColor else priColor
            val gDir = if (useGradient) draft.gradientDir else FontGradientDir.SOLID

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val updated = WatchFaceAssetStudio.applyFontToWidgets(
                            project = project,
                            widgetIndices = listOf(selectedWidgetIndex),
                            style = chosenStyle,
                            primaryColor = priColor,
                            secondaryColor = sec,
                            glyphHeight = glyphHeight,
                            strokeWidth = strokeW,
                            glow = glow,
                            customTypeface = tf,
                            digitSpacingPx = digitSpacingPx,
                            useExactHeight = true,
                            keepCenter = true,
                            gradientDir = gDir,
                            italicSkew = draft.italicSkew,
                            strokeColor = draft.strokeColor,
                            dropShadow = draft.dropShadow,
                            shadowOffsetPx = draft.shadowOffsetPx,
                            badgeStyle = draft.badgeStyle,
                            wordCase = draft.wordCase,
                            dateSeparator = draft.dateSeparator
                        )
                        onUpdateProject(updated)
                        onStatus("Applied ${if (useCustomTtf) "Custom TTF" else chosenStyle.label} (${glyphHeight}px, gap ${digitSpacingPx}px) to #$selectedWidgetIndex")
                    },
                    enabled = selectedWidgetIndex in items.indices,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1.6f)
                ) {
                    Text("Apply to #$selectedWidgetIndex", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        val fontName = selItem?.get("font")?.toString().orEmpty()
                        val updated = WatchFaceAssetStudio.tightenWidgetFontSpacing(
                            project = project,
                            widgetIndex = selectedWidgetIndex,
                            gapPx = digitSpacingPx
                        )
                        onUpdateProject(updated)
                        onStatus("Tightened spacing on '${fontName.ifBlank { "#$selectedWidgetIndex" }}' (gap=${digitSpacingPx}px)")
                    },
                    enabled = selHasFont,
                    border = BorderStroke(1.dp, if (selHasFont) colors.secondary else colors.border),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Tighten", color = if (selHasFont) colors.secondary else colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val timeIdxs = items.mapIndexedNotNull { i, m ->
                            if (m["type"]?.toString() in setOf("time", "hour", "hourhi", "hourlo", "min", "minhi", "minlo", "second")) i else null
                        }
                        val updated = WatchFaceAssetStudio.applyFontToWidgets(
                            project = project,
                            widgetIndices = timeIdxs,
                            style = chosenStyle,
                            primaryColor = priColor,
                            secondaryColor = sec,
                            glyphHeight = glyphHeight,
                            strokeWidth = strokeW,
                            glow = glow,
                            customTypeface = tf,
                            digitSpacingPx = digitSpacingPx,
                            useExactHeight = false,
                            keepCenter = true,
                            gradientDir = gDir,
                            italicSkew = draft.italicSkew,
                            strokeColor = draft.strokeColor,
                            dropShadow = draft.dropShadow,
                            shadowOffsetPx = draft.shadowOffsetPx,
                            badgeStyle = draft.badgeStyle,
                            wordCase = draft.wordCase,
                            dateSeparator = draft.dateSeparator
                        )
                        onUpdateProject(updated)
                        onStatus("Applied ${if (useCustomTtf) "Custom TTF" else chosenStyle.label} to ${timeIdxs.size} time widget(s)")
                    },
                    border = BorderStroke(1.dp, colors.secondary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("All Time Digits", color = colors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        val dataIdxs = items.mapIndexedNotNull { i, m ->
                            if (m["type"]?.toString() in setOf("date", "day", "week", "month", "year", "step", "heartrate", "calorie", "distance", "battery", "weather", "apm")) i else null
                        }
                        val updated = WatchFaceAssetStudio.applyFontToWidgets(
                            project = project,
                            widgetIndices = dataIdxs,
                            style = chosenStyle,
                            primaryColor = priColor,
                            secondaryColor = sec,
                            glyphHeight = glyphHeight,
                            strokeWidth = strokeW,
                            glow = glow,
                            customTypeface = tf,
                            digitSpacingPx = digitSpacingPx,
                            useExactHeight = false,
                            keepCenter = true,
                            gradientDir = gDir,
                            italicSkew = draft.italicSkew,
                            strokeColor = draft.strokeColor,
                            dropShadow = draft.dropShadow,
                            shadowOffsetPx = draft.shadowOffsetPx,
                            badgeStyle = draft.badgeStyle,
                            wordCase = draft.wordCase,
                            dateSeparator = draft.dateSeparator
                        )
                        onUpdateProject(updated)
                        onStatus("Applied ${if (useCustomTtf) "Custom TTF" else chosenStyle.label} to ${dataIdxs.size} data widget(s)")
                    },
                    border = BorderStroke(1.dp, colors.primary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("All Data Widgets", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// ANALOG TAB: Persistent Analog Dial Overlays & Hour/Min/Sec Needle Styles
// -----------------------------------------------------------------------------

@Composable
internal fun EditorAnalogTab(
    project: ImportedWatchProject,
    draft: AnalogEditorDraft,
    onDraftChange: (AnalogEditorDraft) -> Unit,
    onUpdateProject: (ImportedWatchProject) -> Unit,
    onPickBgPhoto: () -> Unit,
    onStatus: (String) -> Unit
) {
    val colors = AppTheme.colors
    val dialStyle = draft.dialStyle
    val hourStyle = draft.hourStyle
    val minStyle = draft.minStyle
    val secStyle = draft.secStyle
    val includeSecond = draft.includeSecond
    val stampOnExistingBg = draft.stampOnExistingBg
    val bgDimAlpha = draft.bgDimAlpha
    val anchorX = draft.anchorX
    val anchorY = draft.anchorY
    val handLengthScale = draft.handLengthScale
    val handThicknessScale = draft.handThicknessScale
    val clearDigitalLayers = draft.clearDigitalLayers

    val dialColor = draft.dialColor
    val hourColor = draft.hourColor
    val minColor = draft.minColor
    val secColor = draft.secColor
    val capColor = draft.capColor
    val bgTop = draft.bgTop
    val bgBottom = draft.bgBottom

    val parsedRoot = remember(project.iwfJsonRaw) {
        runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? Map<*, *> }.getOrNull()
    }
    val bgName = (parsedRoot?.get("bkground") as? String).orEmpty()
    val existingBgBytes = remember(project.rootImages, bgName) {
        if (bgName.isBlank()) null
        else project.rootImages.entries.firstOrNull {
            it.key.equals(bgName, ignoreCase = true) ||
                IwfContainerCodec.stripCloudDialSuffix(it.key).equals(IwfContainerCodec.stripCloudDialSuffix(bgName), ignoreCase = true)
        }?.value
    }

    var analogPreview by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(dialStyle, hourStyle, minStyle, secStyle, includeSecond, dialColor, hourColor, minColor, secColor, capColor, bgTop, bgBottom, stampOnExistingBg, existingBgBytes, bgDimAlpha, anchorX, anchorY, handLengthScale, handThicknessScale) {
        analogPreview = withContext(Dispatchers.IO) {
            val w = 240; val h = 280
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            val baseBg = if (stampOnExistingBg && existingBgBytes != null) {
                WatchFaceAssetStudio.decodePng(existingBgBytes)?.let { raw ->
                    Bitmap.createScaledBitmap(raw, w, h, true).also { if (it !== raw) raw.recycle() }
                }
            } else null
            if (baseBg != null) {
                c.drawBitmap(baseBg, 0f, 0f, null)
                baseBg.recycle()
                if (bgDimAlpha > 0f) c.drawColor(android.graphics.Color.argb((bgDimAlpha * 255).roundToInt(), 0, 0, 0))
            } else {
                val bgBytes = WatchFaceAssetStudio.generateBackgroundPng(w, h, BgPatternStyle.RADIAL_GLOW, bgTop, bgBottom, dialColor)
                WatchFaceAssetStudio.decodePng(bgBytes)?.let { c.drawBitmap(it, 0f, 0f, null); it.recycle() }
            }
            WatchFaceAssetStudio.renderAnalogDialOverlay(c, w, h, dialStyle, dialColor, android.graphics.Color.WHITE)
            val hHand = WatchFaceAssetStudio.renderAnalogHand(false, hourStyle, (58 * handLengthScale).roundToInt(), (12 * handLengthScale).roundToInt(), 7.5f * handThicknessScale, hourColor, android.graphics.Color.WHITE, capColor)
            val mHand = WatchFaceAssetStudio.renderAnalogHand(false, minStyle, (84 * handLengthScale).roundToInt(), (14 * handLengthScale).roundToInt(), 5.5f * handThicknessScale, minColor, android.graphics.Color.WHITE, capColor)
            listOf(hHand to 304f, mHand to 48f).forEach { (hand, ang) ->
                WatchFaceAssetStudio.decodePng(hand.pngBytes)?.let { hb ->
                    val m = android.graphics.Matrix().apply {
                        postTranslate(-hand.pivotX.toFloat(), -hand.pivotY.toFloat())
                        postRotate(ang)
                        postTranslate(anchorX.toFloat(), anchorY.toFloat())
                    }
                    c.drawBitmap(hb, m, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
                    hb.recycle()
                }
            }
            if (includeSecond) {
                val sHand = WatchFaceAssetStudio.renderAnalogHand(true, secStyle, (94 * handLengthScale).roundToInt(), (22 * handLengthScale).roundToInt(), 2.5f * handThicknessScale, secColor, android.graphics.Color.WHITE, capColor)
                WatchFaceAssetStudio.decodePng(sHand.pngBytes)?.let { sb ->
                    val m = android.graphics.Matrix().apply {
                        postTranslate(-sHand.pivotX.toFloat(), -sHand.pivotY.toFloat())
                        postRotate(210f)
                        postTranslate(anchorX.toFloat(), anchorY.toFloat())
                    }
                    c.drawBitmap(sb, m, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
                    sb.recycle()
                }
            }
            bmp
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SmartCard {
            Text("ANALOG DIAL & NEEDLE STUDIO", color = colors.primary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(10.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .width(174.dp)
                        .height(203.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black)
                        .border(2.dp, colors.primary.copy(alpha = 0.65f), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    analogPreview?.let {
                        Image(bitmap = it.asImageBitmap(), contentDescription = "Analog preview", contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("DIAL FACE STYLE (${AnalogDialStyle.entries.size} STYLES)", color = colors.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnalogDialStyle.entries.forEach { d ->
                    FilterChip(selected = dialStyle == d, onClick = { onDraftChange(draft.copy(dialStyle = d)) }, label = { Text(d.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) })
                }
            }
            Spacer(Modifier.height(6.dp))
            StudioColorRow("Dial Accent Color", dialColor) { onDraftChange(draft.copy(dialColor = it)) }
        }

        SmartCard {
            Text("HAND / NEEDLE STYLES (${AnalogHandStyle.entries.size} STYLES)", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(6.dp))
            Text("One-tap matching set:", color = colors.textSecondary, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnalogHandStyle.entries.forEach { hs ->
                    FilterChip(
                        selected = hourStyle == hs && minStyle == hs,
                        onClick = {
                            onDraftChange(
                                draft.copy(
                                    hourStyle = hs,
                                    minStyle = hs,
                                    secStyle = if (hs == AnalogHandStyle.BATON) AnalogHandStyle.LOLLIPOP else hs
                                )
                            )
                        },
                        label = { Text(hs.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                    )
                }
            }
            HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 8.dp))

            Text("Hour Hand:", color = colors.textPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnalogHandStyle.entries.forEach { hs ->
                    FilterChip(selected = hourStyle == hs, onClick = { onDraftChange(draft.copy(hourStyle = hs)) }, label = { Text(hs.label, fontSize = 9.5.sp) })
                }
            }
            StudioColorRow("Hour Color", hourColor) { onDraftChange(draft.copy(hourColor = it)) }

            Spacer(Modifier.height(8.dp))
            Text("Minute Hand:", color = colors.textPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnalogHandStyle.entries.forEach { hs ->
                    FilterChip(selected = minStyle == hs, onClick = { onDraftChange(draft.copy(minStyle = hs)) }, label = { Text(hs.label, fontSize = 9.5.sp) })
                }
            }
            StudioColorRow("Minute Color", minColor) { onDraftChange(draft.copy(minColor = it)) }

            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Include Second Hand", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Switch(checked = includeSecond, onCheckedChange = { onDraftChange(draft.copy(includeSecond = it)) })
            }
            if (includeSecond) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnalogHandStyle.entries.forEach { hs ->
                        FilterChip(selected = secStyle == hs, onClick = { onDraftChange(draft.copy(secStyle = hs)) }, label = { Text(hs.label, fontSize = 9.5.sp) })
                    }
                }
                StudioColorRow("Second Color", secColor) { onDraftChange(draft.copy(secColor = it)) }
            }
            Spacer(Modifier.height(6.dp))
            StudioColorRow("Center Hub Cap", capColor) { onDraftChange(draft.copy(capColor = it)) }

            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Stamp dial onto existing/photo BG", color = colors.textPrimary, fontSize = 11.5.sp)
                    Text("Keep Neko or your gallery photo behind analog hands", color = colors.textSecondary, fontSize = 9.5.sp)
                }
                Switch(checked = stampOnExistingBg, onCheckedChange = { onDraftChange(draft.copy(stampOnExistingBg = it)) })
            }
            if (stampOnExistingBg) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onPickBgPhoto,
                    border = BorderStroke(1.dp, colors.secondary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PhotoLibrary, null, tint = colors.secondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pick Photo BG for Analog", color = colors.secondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                Text("BG Dim Scrim: ${(bgDimAlpha * 100).roundToInt()}%", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Slider(value = bgDimAlpha, onValueChange = { onDraftChange(draft.copy(bgDimAlpha = it)) }, valueRange = 0f..1f)
            } else {
                Spacer(Modifier.height(6.dp))
                StudioColorRow("Dial BG Center", bgTop) { onDraftChange(draft.copy(bgTop = it)) }
                StudioColorRow("Dial BG Edge", bgBottom) { onDraftChange(draft.copy(bgBottom = it)) }
            }

            Spacer(Modifier.height(6.dp))
            Text("Hand Length: ${(handLengthScale * 100).roundToInt()}% • Thickness: ${(handThicknessScale * 100).roundToInt()}%", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Slider(value = handLengthScale, onValueChange = { onDraftChange(draft.copy(handLengthScale = it)) }, valueRange = 0.4f..1.4f)
            Slider(value = handThicknessScale, onValueChange = { onDraftChange(draft.copy(handThicknessScale = it)) }, valueRange = 0.45f..1.8f)
            Text("Center Anchor: ($anchorX, $anchorY)", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Slider(value = anchorX.toFloat(), onValueChange = { onDraftChange(draft.copy(anchorX = it.roundToInt())) }, valueRange = 40f..200f)
            Slider(value = anchorY.toFloat(), onValueChange = { onDraftChange(draft.copy(anchorY = it.roundToInt())) }, valueRange = 40f..240f)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Pure Analog (remove digital layers)", color = colors.textPrimary, fontSize = 11.5.sp)
                Switch(checked = clearDigitalLayers, onCheckedChange = { onDraftChange(draft.copy(clearDigitalLayers = it)) })
            }

            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    val updated = WatchFaceAssetStudio.applyAnalogKitToProject(
                        project = project,
                        dialStyle = dialStyle,
                        hourStyle = hourStyle,
                        minStyle = minStyle,
                        secStyle = secStyle,
                        dialColor = dialColor,
                        hourColor = hourColor,
                        minColor = minColor,
                        secColor = secColor,
                        capColor = capColor,
                        includeSecond = includeSecond,
                        stampOnExistingBg = stampOnExistingBg,
                        bgTop = bgTop,
                        bgBottom = bgBottom,
                        bgDimAlpha = bgDimAlpha,
                        anchorX = anchorX,
                        anchorY = anchorY,
                        handLengthScale = handLengthScale,
                        handThicknessScale = handThicknessScale,
                        clearDigitalLayers = clearDigitalLayers
                    )
                    onUpdateProject(updated)
                    onStatus("Applied ${dialStyle.label} dial + ${hourStyle.label}/${minStyle.label} hands!")
                },
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Apply Analog Dial & Needles to Face", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}


// -----------------------------------------------------------------------------
// MOTION TAB: Second-Hand Animation Studio ("Fake Anima" for boAt Xtend fw 15)
//   - 12 Flipbook Presets (custom/second 10-frame / 5x2 / 2-frame loops + custom images)
//   - 8 Rotary 60-Step Sprites (watch/time ss.png — 1 PNG, 6°/sec live hardware spin!)
// -----------------------------------------------------------------------------

@Composable
internal fun EditorMotionTab(
    project: ImportedWatchProject,
    draft: MotionEditorDraft,
    onDraftChange: (MotionEditorDraft) -> Unit,
    onPickCustomFrames: () -> Unit,
    onUpdateProject: (ImportedWatchProject) -> Unit,
    onStatus: (String) -> Unit
) {
    val colors = AppTheme.colors
    var tickSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(draft.fastPreview) {
        while (true) {
            kotlinx.coroutines.delay(if (draft.fastPreview) 320L else 1000L)
            tickSec = (tickSec + 1) % 60
        }
    }

    val parsedRoot = remember(project.iwfJsonRaw) {
        runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? Map<*, *> }.getOrNull()
    }
    val bgName = (parsedRoot?.get("bkground") as? String).orEmpty()
    val existingBgBmp = remember(project.rootImages, bgName) {
        val raw = if (bgName.isBlank()) null else project.rootImages.entries.firstOrNull {
            it.key.equals(bgName, ignoreCase = true) ||
                IwfContainerCodec.stripCloudDialSuffix(it.key).equals(IwfContainerCodec.stripCloudDialSuffix(bgName), ignoreCase = true)
        }?.value
        raw?.let { WatchFaceAssetStudio.decodePng(it) }
    }

    var motionPreview by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(
        tickSec,
        existingBgBmp,
        draft.flipPreset,
        draft.frameMode,
        draft.flipSizePx,
        draft.flipX,
        draft.flipY,
        draft.rotaryPreset,
        draft.rotaryMode,
        draft.rotarySizePx,
        draft.anchorX,
        draft.anchorY,
        draft.primaryColor,
        draft.secondaryColor,
        draft.includeFlipInPreview,
        draft.includeRotaryInPreview
    ) {
        motionPreview = withContext(Dispatchers.IO) {
            WatchFaceMotionStudio.renderMotionPreviewFrame(
                bgBitmap = existingBgBmp,
                flipbookPreset = if (draft.includeFlipInPreview) draft.flipPreset else null,
                frameMode = draft.frameMode,
                flipSize = draft.flipSizePx,
                flipX = draft.flipX,
                flipY = draft.flipY,
                rotaryPreset = if (draft.includeRotaryInPreview) draft.rotaryPreset else null,
                rotarySize = draft.rotarySizePx,
                anchorX = draft.anchorX,
                anchorY = draft.anchorY,
                primaryColor = draft.primaryColor,
                secondaryColor = draft.secondaryColor,
                tickSec = tickSec,
                rotaryMode = draft.rotaryMode
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SmartCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "MOTION STUDIO (LIVE ON FW 15)",
                        color = colors.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text("Sneaks real animation through second digit & ss.png!", color = colors.textSecondary, fontSize = 9.5.sp)
                }
                FilterChip(
                    selected = draft.fastPreview,
                    onClick = { onDraftChange(draft.copy(fastPreview = !draft.fastPreview)) },
                    label = { Text(if (draft.fastPreview) "3× Sim" else "1 FPS", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .width(174.dp)
                        .height(203.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black)
                        .border(2.dp, colors.primary.copy(alpha = 0.7f), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    motionPreview?.let {
                        Image(bitmap = it.asImageBitmap(), contentDescription = "Live motion preview", contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = draft.includeRotaryInPreview,
                    onClick = { onDraftChange(draft.copy(includeRotaryInPreview = !draft.includeRotaryInPreview)) },
                    label = { Text("Preview 60° Spin", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                )
                FilterChip(
                    selected = draft.includeFlipInPreview,
                    onClick = { onDraftChange(draft.copy(includeFlipInPreview = !draft.includeFlipInPreview)) },
                    label = { Text("Preview Flipbook", fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                )
            }
            Spacer(Modifier.height(6.dp))
            StudioColorRow("Motion Primary Color", draft.primaryColor) { onDraftChange(draft.copy(primaryColor = it)) }
            Spacer(Modifier.height(6.dp))
            StudioColorRow("Motion Secondary Color", draft.secondaryColor) { onDraftChange(draft.copy(secondaryColor = it)) }
        }

        // ENGINE A: 60-Step Rotating Sprite via ss.png
        SmartCard {
            Text(
                "1. 60-STEP ROTARY SPRITE (ss.png • 1 IMAGE!)",
                color = colors.secondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text("Use 'Safe Stick' (28 px wide, <10 KB) for ZERO black lines on boAt Xtend fw 15!", color = colors.textSecondary, fontSize = 9.5.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RotaryRenderMode.entries.forEach { rm ->
                    FilterChip(
                        selected = draft.rotaryMode == rm,
                        onClick = {
                            val clampedSize = if (rm == RotaryRenderMode.SQUARE_TEST) draft.rotarySizePx.coerceIn(48, 128) else draft.rotarySizePx.coerceIn(80, 232)
                            onDraftChange(draft.copy(rotaryMode = rm, rotarySizePx = clampedSize))
                        },
                        label = { Text(rm.label, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            RotarySpritePreset.entries.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { preset ->
                        val active = draft.rotaryPreset == preset
                        val thumb = remember(preset, draft.rotaryMode, draft.primaryColor, draft.secondaryColor) {
                            if (draft.rotaryMode == RotaryRenderMode.SAFE_STICK) {
                                WatchFaceMotionStudio.renderSafeStickRotarySprite(preset, 42, draft.primaryColor, draft.secondaryColor, glow = false).first
                            } else {
                                WatchFaceMotionStudio.renderRotarySprite(preset, 64, draft.primaryColor, draft.secondaryColor, glow = false)
                            }
                        }
                        Surface(
                            color = if (active) colors.secondary.copy(alpha = 0.14f) else colors.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(if (active) 1.5.dp else 1.dp, if (active) colors.secondary else colors.border),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onDraftChange(draft.copy(rotaryPreset = preset)) }
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Image(bitmap = thumb.asImageBitmap(), contentDescription = preset.label, modifier = Modifier.size(34.dp))
                                Column {
                                    Text(preset.label, color = if (active) colors.secondary else colors.textPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    Text(preset.subtitle, color = colors.textSecondary, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (draft.rotaryMode == RotaryRenderMode.SAFE_STICK) {
                Text("Orbit Diameter: ${draft.rotarySizePx}px (✓ 28px wide, ZERO black lines!)", color = colors.secondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Slider(value = draft.rotarySizePx.toFloat().coerceIn(72f, 236f), onValueChange = { onDraftChange(draft.copy(rotarySizePx = it.roundToInt())) }, valueRange = 72f..236f)
            } else {
                Text("Square Ring Size: ${draft.rotarySizePx}px (⚠ test 48/64/80/96/120px)", color = colors.amber, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Slider(value = draft.rotarySizePx.toFloat().coerceIn(48f, 128f), onValueChange = { onDraftChange(draft.copy(rotarySizePx = it.roundToInt())) }, valueRange = 48f..128f)
            }
            Text("Spin Center Anchor: (${draft.anchorX}, ${draft.anchorY})", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Slider(value = draft.anchorX.toFloat(), onValueChange = { onDraftChange(draft.copy(anchorX = it.roundToInt())) }, valueRange = 40f..200f)
            Slider(value = draft.anchorY.toFloat(), onValueChange = { onDraftChange(draft.copy(anchorY = it.roundToInt())) }, valueRange = 40f..240f)
            Button(
                onClick = {
                    val updated = WatchFaceMotionStudio.applyRotarySpriteToProject(
                        project = project,
                        preset = draft.rotaryPreset,
                        sizePx = draft.rotarySizePx,
                        anchorX = draft.anchorX,
                        anchorY = draft.anchorY,
                        primaryColor = draft.primaryColor,
                        secondaryColor = draft.secondaryColor,
                        renderMode = draft.rotaryMode
                    )
                    onUpdateProject(updated)
                    onStatus("Installed 60-step '${draft.rotaryPreset.label}' (${draft.rotaryMode.label})!")
                },
                colors = ButtonDefaults.buttonColors(containerColor = colors.secondary, contentColor = colors.background),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Apply 60-Step Rotary Sprite (${draft.rotaryPreset.label})", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }

        // ENGINE B: 10-Frame Flipbook via custom/second
        SmartCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "2. FLIPBOOK SPRITE (custom/second • 12 PRESETS)",
                        color = colors.primary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text("Loops 0..9 every second! Pick 10F, 5F×2, or 2F blink.", color = colors.textSecondary, fontSize = 9.5.sp)
                }
                OutlinedButton(
                    onClick = onPickCustomFrames,
                    border = BorderStroke(1.dp, colors.amber),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text("My Frames", color = colors.amber, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FlipbookFrameMode.entries.forEach { fm ->
                    FilterChip(
                        selected = draft.frameMode == fm,
                        onClick = { onDraftChange(draft.copy(frameMode = fm)) },
                        label = { Text(fm.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            SecondFlipbookPreset.entries.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { preset ->
                        val active = draft.flipPreset == preset
                        val thumb = remember(preset, draft.primaryColor, draft.secondaryColor) {
                            WatchFaceMotionStudio.renderFlipbookFrame(preset, 1, 10, 48, draft.primaryColor, draft.secondaryColor, glow = false)
                        }
                        Surface(
                            color = if (active) colors.primary.copy(alpha = 0.14f) else colors.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(if (active) 1.5.dp else 1.dp, if (active) colors.primary else colors.border),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onDraftChange(draft.copy(flipPreset = preset)) }
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Image(bitmap = thumb.asImageBitmap(), contentDescription = preset.label, modifier = Modifier.size(30.dp))
                                Column {
                                    Text(preset.label, color = if (active) colors.primary else colors.textPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    Text(preset.subtitle, color = colors.textSecondary, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Text("Sprite Size: ${draft.flipSizePx}px • Pos: (${draft.flipX}, ${draft.flipY})", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Slider(value = draft.flipSizePx.toFloat(), onValueChange = { onDraftChange(draft.copy(flipSizePx = it.roundToInt())) }, valueRange = 24f..110f)
            Slider(value = draft.flipX.toFloat(), onValueChange = { onDraftChange(draft.copy(flipX = it.roundToInt())) }, valueRange = 0f..210f)
            Slider(value = draft.flipY.toFloat(), onValueChange = { onDraftChange(draft.copy(flipY = it.roundToInt())) }, valueRange = 0f..250f)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-mask left (tens) digit", color = colors.textPrimary, fontSize = 11.5.sp)
                    Text("Crops matching BG patch to hide duplicate 0..5 sprite", color = colors.textSecondary, fontSize = 9.5.sp)
                }
                Switch(checked = draft.maskLeftDigit, onCheckedChange = { onDraftChange(draft.copy(maskLeftDigit = it)) })
            }
            if (draft.maskLeftDigit && !draft.useExperimentalSecondLo) {
                StudioColorRow("Fallback Mask Color", draft.maskColor) { onDraftChange(draft.copy(maskColor = it)) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Experimental: secondlo", color = colors.textPrimary, fontSize = 11.5.sp)
                    Text("Skipped on boAt Xtend fw 15 (keep OFF for Xtend)", color = colors.textSecondary, fontSize = 9.5.sp)
                }
                Switch(checked = draft.useExperimentalSecondLo, onCheckedChange = { onDraftChange(draft.copy(useExperimentalSecondLo = it)) })
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val updated = WatchFaceMotionStudio.applyFlipbookToProject(
                        project = project,
                        preset = draft.flipPreset,
                        frameMode = draft.frameMode,
                        sizePx = draft.flipSizePx,
                        posX = draft.flipX,
                        posY = draft.flipY,
                        primaryColor = draft.primaryColor,
                        secondaryColor = draft.secondaryColor,
                        glow = true,
                        maskLeftDigit = draft.maskLeftDigit,
                        maskColor = draft.maskColor,
                        useExperimentalSecondLo = draft.useExperimentalSecondLo
                    )
                    onUpdateProject(updated)
                    onStatus("Installed '${draft.flipPreset.label}' (${draft.frameMode.label}) flipbook!")
                },
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Apply Flipbook (${draft.flipPreset.label})", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    var updated = WatchFaceMotionStudio.applyRotarySpriteToProject(
                        project = project,
                        preset = draft.rotaryPreset,
                        sizePx = draft.rotarySizePx,
                        anchorX = draft.anchorX,
                        anchorY = draft.anchorY,
                        primaryColor = draft.primaryColor,
                        secondaryColor = draft.secondaryColor,
                        renderMode = draft.rotaryMode
                    )
                    updated = WatchFaceMotionStudio.applyFlipbookToProject(
                        project = updated,
                        preset = draft.flipPreset,
                        frameMode = draft.frameMode,
                        sizePx = draft.flipSizePx,
                        posX = draft.flipX,
                        posY = draft.flipY,
                        primaryColor = draft.primaryColor,
                        secondaryColor = draft.secondaryColor,
                        glow = true,
                        maskLeftDigit = draft.maskLeftDigit,
                        maskColor = draft.maskColor,
                        useExperimentalSecondLo = draft.useExperimentalSecondLo
                    )
                    onUpdateProject(updated)
                    onStatus("COMBO Applied! 60-step spin + ${draft.frameMode.label} flipbook!")
                },
                border = BorderStroke(1.dp, colors.amber),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Apply BOTH (Combo: 60° Spin + Flipbook!)", color = colors.amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
