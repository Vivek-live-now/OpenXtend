package org.openxtend.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openxtend.ui.components.SmartCard
import org.openxtend.ui.theme.AppTheme
import kotlin.math.roundToInt

enum class CropFitMode(val label: String) {
    COVER("Cover"),
    FIT("Fit"),
    BLUR_FILL("Blur Fill")
}

@Composable
fun ImageCropAdjustDialog(
    sourceBitmap: Bitmap,
    targetWidth: Int = 240,
    targetHeight: Int = 280,
    title: String = "ADJUST & CROP IMAGE",
    onDismiss: () -> Unit,
    onApply: (Bitmap) -> Unit
) {
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()

    var fitMode by remember { mutableStateOf(CropFitMode.COVER) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var rotationDeg by remember { mutableIntStateOf(0) }
    var flipH by remember { mutableStateOf(false) }
    var flipV by remember { mutableStateOf(false) }

    var brightness by remember { mutableFloatStateOf(0f) } // -0.5..0.5
    var contrast by remember { mutableFloatStateOf(1f) }   // 0.5..1.8
    var saturation by remember { mutableFloatStateOf(1f) } // 0..2
    var vignette by remember { mutableFloatStateOf(0f) }   // 0..0.85
    var dimScrim by remember { mutableFloatStateOf(0f) }   // 0..0.8
    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }

    fun resetAll() {
        fitMode = CropFitMode.COVER
        zoom = 1f
        panX = 0f
        panY = 0f
        rotationDeg = 0
        flipH = false
        flipV = false
        brightness = 0f
        contrast = 1f
        saturation = 1f
        vignette = 0f
        dimScrim = 0f
    }

    LaunchedEffect(sourceBitmap, fitMode, zoom, panX, panY, rotationDeg, flipH, flipV, brightness, contrast, saturation, vignette, dimScrim) {
        previewBmp = withContext(Dispatchers.IO) {
            renderAdjustedCropBitmap(
                src = sourceBitmap,
                outW = targetWidth,
                outH = targetHeight,
                fitMode = fitMode,
                zoom = zoom,
                panX = panX,
                panY = panY,
                rotationDeg = rotationDeg,
                flipH = flipH,
                flipV = flipV,
                brightness = brightness,
                contrast = contrast,
                saturation = saturation,
                vignette = vignette,
                dimScrim = dimScrim
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(title, color = colors.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text("${targetWidth}×${targetHeight} • Pinch/Drag to crop", color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    }
                    Row {
                        IconButton(onClick = { resetAll() }) {
                            Icon(Icons.Default.RestartAlt, "Reset", tint = colors.amber)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, "Close", tint = colors.textSecondary)
                        }
                    }
                }
                HorizontalDivider(color = colors.border)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Interactive pinch/pan watch crop viewport
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .width(228.dp)
                                .height((228f * targetHeight / targetWidth).coerceIn(140f, 270f).dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(Color.Black)
                                .border(2.dp, colors.primary.copy(alpha = 0.75f), RoundedCornerShape(28.dp))
                                .pointerInput(Unit) {
                                    detectTransformGestures { _, pan, gestureZoom, _ ->
                                        zoom = (zoom * gestureZoom).coerceIn(1f, 3.5f)
                                        panX = (panX + pan.x).coerceIn(-220f, 220f)
                                        panY = (panY + pan.y).coerceIn(-260f, 260f)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            previewBmp?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Crop preview",
                                    contentScale = ContentScale.FillBounds,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }

                    // Fit mode + Rotate / Flip actions
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CropFitMode.entries.forEach { m ->
                            FilterChip(
                                selected = fitMode == m,
                                onClick = { fitMode = m; panX = 0f; panY = 0f; zoom = 1f },
                                label = { Text(m.label, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
                            )
                        }
                        OutlinedButton(
                            onClick = { rotationDeg = (rotationDeg + 90) % 360 },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.RotateRight, null, tint = colors.primary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("90°", fontSize = 10.sp)
                        }
                        FilterChip(
                            selected = flipH,
                            onClick = { flipH = !flipH },
                            label = { Text("Flip H", fontSize = 10.sp) },
                            leadingIcon = { Icon(Icons.Default.Flip, null, Modifier.size(13.dp)) }
                        )
                        FilterChip(
                            selected = flipV,
                            onClick = { flipV = !flipV },
                            label = { Text("Flip V", fontSize = 10.sp) },
                            leadingIcon = { Icon(Icons.Default.SwapVert, null, Modifier.size(13.dp)) }
                        )
                    }

                    // Adjustments card
                    SmartCard {
                        Text("COLOR & EXPOSURE", color = colors.primary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(6.dp))
                        AdjustSlider("Zoom", "${"%.1f".format(zoom)}×", zoom, 1f..3.5f) { zoom = it }
                        AdjustSlider("Bright", "${(brightness * 100).roundToInt()}%", brightness, -0.45f..0.45f) { brightness = it }
                        AdjustSlider("Contrast", "${(contrast * 100).roundToInt()}%", contrast, 0.5f..1.8f) { contrast = it }
                        AdjustSlider("Saturate", "${(saturation * 100).roundToInt()}%", saturation, 0f..2f) { saturation = it }
                        AdjustSlider("Vignette", "${(vignette * 100).roundToInt()}%", vignette, 0f..0.85f) { vignette = it }
                        AdjustSlider("Dim", "${(dimScrim * 100).roundToInt()}%", dimScrim, 0f..0.8f) { dimScrim = it }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { saturation = 0f }, shape = RoundedCornerShape(8.dp)) {
                                Text("B&W", fontSize = 10.sp, color = colors.textPrimary)
                            }
                            OutlinedButton(onClick = { contrast = 1.25f; saturation = 1.3f; vignette = 0.35f }, shape = RoundedCornerShape(8.dp)) {
                                Text("OLED Pop", fontSize = 10.sp, color = colors.secondary)
                            }
                            OutlinedButton(onClick = { dimScrim = 0.42f; vignette = 0.4f }, shape = RoundedCornerShape(8.dp)) {
                                Text("Soft Dark", fontSize = 10.sp, color = colors.primary)
                            }
                        }
                    }
                }

                HorizontalDivider(color = colors.border)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                        Text("Cancel", color = colors.textSecondary, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                val finalBmp = withContext(Dispatchers.IO) {
                                    renderAdjustedCropBitmap(
                                        src = sourceBitmap,
                                        outW = targetWidth,
                                        outH = targetHeight,
                                        fitMode = fitMode,
                                        zoom = zoom,
                                        panX = panX,
                                        panY = panY,
                                        rotationDeg = rotationDeg,
                                        flipH = flipH,
                                        flipV = flipV,
                                        brightness = brightness,
                                        contrast = contrast,
                                        saturation = saturation,
                                        vignette = vignette,
                                        dimScrim = dimScrim
                                    )
                                }
                                onApply(finalBmp)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.background),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Apply Crop", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun AdjustSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    val colors = AppTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = colors.textSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(56.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = colors.primary, activeTrackColor = colors.primary, inactiveTrackColor = colors.border),
            modifier = Modifier.weight(1f)
        )
        Text(valueText, color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.width(42.dp))
    }
}

fun renderAdjustedCropBitmap(
    src: Bitmap,
    outW: Int,
    outH: Int,
    fitMode: CropFitMode,
    zoom: Float,
    panX: Float,
    panY: Float,
    rotationDeg: Int,
    flipH: Boolean,
    flipV: Boolean,
    brightness: Float,
    contrast: Float,
    saturation: Float,
    vignette: Float,
    dimScrim: Float
): Bitmap {
    // 1. Apply rotation + flip to source
    val orientM = Matrix().apply {
        postRotate(rotationDeg.toFloat())
        if (flipH || flipV) postScale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
    }
    val oriented = Bitmap.createBitmap(src, 0, 0, src.width, src.height, orientM, true)

    // 2. Compose output bitmap
    val out = Bitmap.createBitmap(outW.coerceAtLeast(16), outH.coerceAtLeast(16), Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(out)
    canvas.drawColor(AndroidColor.BLACK)

    // ColorMatrix for Saturation + Contrast + Brightness
    val satMatrix = ColorMatrix().apply { setSaturation(saturation) }
    val bShift = brightness * 255f
    val cOff = (1f - contrast) * 128f + bShift
    val toneMatrix = ColorMatrix(
        floatArrayOf(
            contrast, 0f, 0f, 0f, cOff,
            0f, contrast, 0f, 0f, cOff,
            0f, 0f, contrast, 0f, cOff,
            0f, 0f, 0f, 1f, 0f
        )
    )
    satMatrix.postConcat(toneMatrix)
    val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(satMatrix)
    }

    // Optional blurred fill background
    if (fitMode == CropFitMode.BLUR_FILL) {
        val tiny = Bitmap.createScaledBitmap(oriented, 18, 22, true)
        val blurred = Bitmap.createScaledBitmap(tiny, outW, outH, true)
        tiny.recycle()
        canvas.drawBitmap(blurred, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(satMatrix)
            alpha = 200
        })
        canvas.drawColor(AndroidColor.argb(95, 0, 0, 0))
        blurred.recycle()
    }

    val baseScale = if (fitMode == CropFitMode.COVER) {
        maxOf(outW.toFloat() / oriented.width, outH.toFloat() / oriented.height)
    } else {
        minOf(outW.toFloat() / oriented.width, outH.toFloat() / oriented.height)
    }
    val drawScale = baseScale * zoom.coerceIn(1f, 3.5f)
    val drawW = oriented.width * drawScale
    val drawH = oriented.height * drawScale
    val left = (outW - drawW) / 2f + panX * (outW / 228f)
    val top = (outH - drawH) / 2f + panY * (outH / 266f)
    canvas.drawBitmap(oriented, null, RectF(left, top, left + drawW, top + drawH), imgPaint)
    if (oriented !== src) oriented.recycle()

    if (vignette > 0f) {
        val vPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                outW / 2f, outH / 2f, maxOf(outW, outH) * 0.65f,
                AndroidColor.TRANSPARENT,
                AndroidColor.argb((vignette.coerceIn(0f, 0.85f) * 235).roundToInt(), 0, 0, 0),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), vPaint)
    }
    if (dimScrim > 0f) {
        canvas.drawColor(AndroidColor.argb((dimScrim.coerceIn(0f, 0.85f) * 255).roundToInt(), 0, 0, 0))
    }
    return out
}
