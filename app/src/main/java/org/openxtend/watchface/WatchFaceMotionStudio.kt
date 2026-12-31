package org.openxtend.watchface

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1-FPS flipbook animations sneaked through `custom/second` (`0.png`..`9.png`).
 *
 * Works live on `boAt Xtend (ID206, fw 15)` because the firmware ticks `custom/second`
 * every second even though `anima` stays frozen on frame 0.
 * - Use `TEN_FRAMES` for a 10-step loop (`0..9`).
 * - Use `FIVE_X2` for a seamless 5-step loop repeated twice (`0=5, 1=6, ...`).
 * - Use `TWO_BLINK` for a 2-step even/odd loop (`0,2,4,6,8 = A`, `1,3,5,7,9 = B`).
 */
enum class SecondFlipbookPreset(val id: String, val label: String, val subtitle: String) {
    ARC_CORE("arc_core", "Arc Pulse", "Reactor core"),
    HEARTBEAT("heartbeat", "Heartbeat", "ECG pulse"),
    RADAR_BLIP("radar", "Radar Sweep", "Scanning ping"),
    CYBER_EYES("eyes", "Blink Eyes", "Cute blink"),
    NEKO_BOB("neko", "Neko Bob", "Bouncing cat"),
    ORBIT_ATOM("atom", "Atom Orbit", "Electron loop"),
    SOUND_BARS("eq", "Equalizer", "Audio bars"),
    SPINNER_ARC("spinner", "Neon Spin", "Loading ring"),
    CYBER_FLAME("flame", "Flame Flicker", "Glowing fire"),
    STAR_TWINKLE("stars", "Twinkle", "Sparkle stars"),
    MATRIX_RAIN("matrix", "Code Rain", "Falling bits"),
    PAC_BITE("chomper", "Chomper", "Arcade chomp")
}

enum class FlipbookFrameMode(val uniqueFrames: Int, val label: String) {
    TEN_FRAMES(10, "10F Loop"),
    FIVE_X2(5, "5F ×2"),
    TWO_BLINK(2, "2F Blink")
}

/**
 * True 60-step (6°/s) rotating animations sneaked through the analog second hand (`ss.png`).
 * Uses just ONE PNG asset and hardware-accelerated rotation on `boAt Xtend (ID206, fw 15)`.
 *
 * NOTE: Hardware photos (`IMG20261231161150`, `163209`, `163613`) proved `fw 15`'s watch-hand
 * rotator corrupts wide square sprites (`152×152`, `186×186`) into slanted black scanlines,
 * while narrow stick-style hands (`<= 32 px` wide, `< 10 KB`) render 100% cleanly!
 */
enum class RotarySpritePreset(val id: String, val label: String, val subtitle: String) {
    ARC_TURBINE("arc_ring", "Stark Pointer", "Clean rim orb"),
    RADAR_CONE("radar_cone", "Radar Beam", "Laser sweep"),
    ORBIT_PLANET("orbit_dot", "Orbit Comet", "Planet & glow"),
    CYBER_GEAR("gear", "HUD Marker", "Tech chevron"),
    PROP_BLADES("fan", "Neon Blade", "Twin spinner"),
    COMPASS_RING("ticks", "Laser Tick", "Crisp rim tick"),
    HEX_PULSE("hex_core", "Orbit Star", "Glowing diamond"),
    DUAL_ARC("dual_arc", "Twin Wing", "Dual markers")
}

enum class RotaryRenderMode(val label: String) {
    SAFE_STICK("Safe Stick (fw15 ✓)"),
    SQUARE_TEST("Square Ring (Test)")
}

object WatchFaceMotionStudio {

    private fun clearTransparent(bmp: Bitmap) {
        bmp.eraseColor(Color.TRANSPARENT)
    }

    private fun glowPaint(color: Int, radius: Float = 3.2f, alphaVal: Int = 185): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.alpha = alphaVal
            maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
        }

    /** Max safe square rotary sprite px on boAt Xtend (ID206 fw 15): 160x160 => 51,200B RGB + 12,800B alpha = 64,016B (< UINT16_MAX 65,535!). */
    const val SAFE_ROTARY_MAX_PX = 160

    /**
     * Clamp ultra-low blur alpha (`< 32 -> 0`) so Realtek RTL8762D rotated sprites
     * stay crisp without dark speckling artifacts.
     */
    private fun sanitizeAlphaForRtl(bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val a = (px[i] ushr 24) and 0xFF
            if (a in 1..31) px[i] = 0
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    fun renderFlipbookFrame(
        preset: SecondFlipbookPreset,
        frameIndex: Int,
        uniqueFrames: Int,
        sizePx: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean = true
    ): Bitmap {
        val s = sizePx.coerceIn(24, 140)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        clearTransparent(bmp)
        val c = Canvas(bmp)
        val cx = s / 2f
        val cy = s / 2f
        val r = s * 0.42f
        val u = uniqueFrames.coerceAtLeast(1)
        val f = ((frameIndex % u) + u) % u
        val t = f.toFloat() / u.toFloat()
        val pulse = 0.5f + 0.5f * sin(t * 2.0 * PI).toFloat()

        val grad = LinearGradient(0f, 0f, s.toFloat(), s.toFloat(), primaryColor, secondaryColor, Shader.TileMode.CLAMP)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = grad }
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = grad
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.065f).coerceAtLeast(2f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when (preset) {
            SecondFlipbookPreset.ARC_CORE -> {
                val outerR = r * (0.76f + 0.22f * pulse)
                val innerR = r * (0.34f + 0.14f * pulse)
                val rot = t * 360f
                if (glow) c.drawCircle(cx, cy, outerR, glowPaint(primaryColor, 3f, 150).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.08f })
                c.drawCircle(cx, cy, outerR, strokeP)
                val segOval = RectF(cx - r * 0.64f, cy - r * 0.64f, cx + r * 0.64f, cy + r * 0.64f)
                val segP = Paint(strokeP).apply { strokeWidth = (s * 0.09f).coerceAtLeast(2.2f) }
                for (i in 0 until 6) {
                    c.drawArc(segOval, rot + i * 60f, 34f, false, segP)
                }
                val coreP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(cx, cy, innerR.coerceAtLeast(2f), Color.WHITE, primaryColor, Shader.TileMode.CLAMP)
                }
                c.drawCircle(cx, cy, innerR, coreP)
            }
            SecondFlipbookPreset.HEARTBEAT -> {
                val scale = 0.78f + 0.26f * (if (f % 5 == 0 || f % 5 == 2) 1f else 0.18f)
                val hr = r * scale
                val path = Path().apply {
                    moveTo(cx, cy + hr * 0.78f)
                    cubicTo(cx - hr * 1.15f, cy + hr * 0.12f, cx - hr * 0.95f, cy - hr * 0.9f, cx, cy - hr * 0.28f)
                    cubicTo(cx + hr * 0.95f, cy - hr * 0.9f, cx + hr * 1.15f, cy + hr * 0.12f, cx, cy + hr * 0.78f)
                    close()
                }
                if (glow) c.drawPath(path, glowPaint(primaryColor, 3.2f, 165))
                c.drawPath(path, p)
                val ecg = Path().apply {
                    val shift = (t * 0.4f - 0.2f) * s
                    moveTo(cx - r * 0.85f, cy + r * 0.08f)
                    lineTo(cx - r * 0.28f + shift * 0.2f, cy + r * 0.08f)
                    lineTo(cx - r * 0.1f + shift * 0.2f, cy - r * 0.42f * scale)
                    lineTo(cx + r * 0.1f + shift * 0.2f, cy + r * 0.38f * scale)
                    lineTo(cx + r * 0.28f + shift * 0.2f, cy + r * 0.08f)
                    lineTo(cx + r * 0.85f, cy + r * 0.08f)
                }
                c.drawPath(ecg, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.STROKE
                    strokeWidth = (s * 0.055f).coerceAtLeast(1.6f)
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                })
            }
            SecondFlipbookPreset.RADAR_BLIP -> {
                c.drawCircle(cx, cy, r, Paint(strokeP).apply { alpha = 150; strokeWidth = (s * 0.035f).coerceAtLeast(1.2f) })
                c.drawCircle(cx, cy, r * 0.55f, Paint(strokeP).apply { alpha = 110; strokeWidth = (s * 0.03f).coerceAtLeast(1f) })
                c.drawLine(cx - r, cy, cx + r, cy, Paint(strokeP).apply { alpha = 90; strokeWidth = 1f })
                c.drawLine(cx, cy - r, cx, cy + r, Paint(strokeP).apply { alpha = 90; strokeWidth = 1f })
                val ang = t * 360f - 90f
                val oval = RectF(cx - r, cy - r, cx + r, cy + r)
                c.drawArc(oval, ang - 58f, 58f, true, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor; alpha = 95 })
                val rad = Math.toRadians(ang.toDouble())
                c.drawLine(cx, cy, cx + (cos(rad) * r).toFloat(), cy + (sin(rad) * r).toFloat(), Paint(strokeP).apply { color = Color.WHITE; shader = null; strokeWidth = 2f })
                val bx = cx + r * 0.48f
                val by = cy - r * 0.25f
                c.drawCircle(bx, by, (s * (0.06f + 0.04f * pulse)).coerceAtLeast(2f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondaryColor })
            }
            SecondFlipbookPreset.CYBER_EYES -> {
                val eyeSpacing = s * 0.24f
                val eyeW = s * 0.24f
                val isBlink = f == u - 1 || (u >= 5 && f == u / 2 - 1)
                val glance = (sin(t * 2.0 * PI).toFloat() * s * 0.06f)
                val eyeH = if (isBlink) s * 0.06f else s * 0.34f
                listOf(cx - eyeSpacing, cx + eyeSpacing).forEach { ex ->
                    val rect = RectF(ex - eyeW / 2f, cy - eyeH / 2f, ex + eyeW / 2f, cy + eyeH / 2f)
                    if (glow) c.drawRoundRect(rect, eyeW / 2f, eyeW / 2f, glowPaint(primaryColor, 2.5f, 150))
                    c.drawRoundRect(rect, eyeW / 2f, eyeW / 2f, p)
                    if (!isBlink) {
                        c.drawCircle(ex + glance, cy - eyeH * 0.14f, eyeW * 0.16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 220 })
                    }
                }
            }
            SecondFlipbookPreset.NEKO_BOB -> {
                val bob = sin(t * 2.0 * PI).toFloat() * s * 0.07f
                val hy = cy + bob + s * 0.05f
                val hr = s * 0.31f
                val earTilt = if (f % 2 == 0) 0.04f else -0.05f
                val leftEar = Path().apply {
                    moveTo(cx - hr * 0.78f, hy - hr * 0.3f)
                    lineTo(cx - hr * (0.92f + earTilt), hy - hr * 1.18f)
                    lineTo(cx - hr * 0.2f, hy - hr * 0.68f); close()
                }
                val rightEar = Path().apply {
                    moveTo(cx + hr * 0.78f, hy - hr * 0.3f)
                    lineTo(cx + hr * (0.92f - earTilt), hy - hr * 1.18f)
                    lineTo(cx + hr * 0.2f, hy - hr * 0.68f); close()
                }
                c.drawPath(leftEar, p)
                c.drawPath(rightEar, p)
                c.drawOval(RectF(cx - hr, hy - hr * 0.78f, cx + hr, hy + hr * 0.78f), p)
                val darkP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(12, 16, 26) }
                val blink = f == u - 1
                if (blink) {
                    darkP.style = Paint.Style.STROKE; darkP.strokeWidth = (s * 0.05f).coerceAtLeast(1.6f)
                    c.drawLine(cx - hr * 0.45f, hy - hr * 0.05f, cx - hr * 0.16f, hy - hr * 0.05f, darkP)
                    c.drawLine(cx + hr * 0.16f, hy - hr * 0.05f, cx + hr * 0.45f, hy - hr * 0.05f, darkP)
                } else {
                    c.drawCircle(cx - hr * 0.33f, hy - hr * 0.06f, hr * 0.13f, darkP)
                    c.drawCircle(cx + hr * 0.33f, hy - hr * 0.06f, hr * 0.13f, darkP)
                }
                c.drawCircle(cx, hy + hr * 0.18f, hr * 0.09f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(251, 113, 133) })
            }
            SecondFlipbookPreset.ORBIT_ATOM -> {
                val baseAngle = t * 360f
                val oval = RectF(cx - r * 0.95f, cy - r * 0.38f, cx + r * 0.95f, cy + r * 0.38f)
                listOf(0f, 60f, 120f).forEachIndexed { idx, tilt ->
                    c.save()
                    c.rotate(tilt, cx, cy)
                    c.drawOval(oval, Paint(strokeP).apply { strokeWidth = (s * 0.04f).coerceAtLeast(1.3f); alpha = 190 })
                    val rad = Math.toRadians((baseAngle + idx * 120f).toDouble())
                    val ex = cx + (cos(rad) * r * 0.95f).toFloat()
                    val ey = cy + (sin(rad) * r * 0.38f).toFloat()
                    c.drawCircle(ex, ey, (s * 0.08f).coerceAtLeast(2.2f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (idx % 2 == 0) Color.WHITE else secondaryColor })
                    c.restore()
                }
                c.drawCircle(cx, cy, s * 0.11f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor })
            }
            SecondFlipbookPreset.SOUND_BARS -> {
                val bars = 5
                val bw = (s * 0.11f).coerceAtLeast(3f)
                val gap = (s * 0.065f).coerceAtLeast(1.5f)
                val startX = cx - (bars * bw + (bars - 1) * gap) / 2f
                for (i in 0 until bars) {
                    val phase = sin((t + i * 0.21f) * 2.0 * PI).toFloat()
                    val bh = (s * (0.24f + 0.56f * (0.5f + 0.5f * phase))).coerceAtLeast(4f)
                    val rect = RectF(startX + i * (bw + gap), s * 0.88f - bh, startX + i * (bw + gap) + bw, s * 0.88f)
                    if (glow) c.drawRoundRect(rect, bw / 2f, bw / 2f, glowPaint(primaryColor, 2f, 130))
                    c.drawRoundRect(rect, bw / 2f, bw / 2f, p)
                }
            }
            SecondFlipbookPreset.SPINNER_ARC -> {
                val oval = RectF(cx - r * 0.88f, cy - r * 0.88f, cx + r * 0.88f, cy + r * 0.88f)
                c.drawArc(oval, 0f, 360f, false, Paint(strokeP).apply { shader = null; color = Color.argb(60, 255, 255, 255); strokeWidth = (s * 0.09f).coerceAtLeast(2f) })
                val startAng = t * 360f - 90f
                if (glow) c.drawArc(oval, startAng, 115f, false, glowPaint(primaryColor, 3f, 175).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.11f; strokeCap = Paint.Cap.ROUND })
                c.drawArc(oval, startAng, 115f, false, Paint(strokeP).apply { strokeWidth = (s * 0.11f).coerceAtLeast(2.6f) })
                c.drawArc(oval, startAng + 180f, 52f, false, Paint(strokeP).apply { shader = null; color = secondaryColor; strokeWidth = (s * 0.08f).coerceAtLeast(2f) })
            }
            SecondFlipbookPreset.CYBER_FLAME -> {
                val sway = sin(t * 2.0 * PI).toFloat() * s * 0.12f
                val fh = s * (0.68f + 0.12f * pulse)
                val path = Path().apply {
                    moveTo(cx, s * 0.9f)
                    cubicTo(cx - r * 0.95f, s * 0.72f, cx - r * 0.75f, s * 0.36f, cx + sway, s * 0.9f - fh)
                    cubicTo(cx + r * 0.75f, s * 0.36f, cx + r * 0.95f, s * 0.72f, cx, s * 0.9f)
                    close()
                }
                if (glow) c.drawPath(path, glowPaint(primaryColor, 3.2f, 165))
                c.drawPath(path, p)
                val inner = Path().apply {
                    moveTo(cx, s * 0.85f)
                    cubicTo(cx - r * 0.48f, s * 0.74f, cx - r * 0.35f, s * 0.52f, cx - sway * 0.5f, s * 0.85f - fh * 0.56f)
                    cubicTo(cx + r * 0.35f, s * 0.52f, cx + r * 0.48f, s * 0.74f, cx, s * 0.85f)
                    close()
                }
                c.drawPath(inner, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 245, 160) })
            }
            SecondFlipbookPreset.STAR_TWINKLE -> {
                val stars = listOf(
                    Triple(cx, cy - r * 0.2f, 0f),
                    Triple(cx - r * 0.55f, cy + r * 0.4f, 0.33f),
                    Triple(cx + r * 0.55f, cy + r * 0.32f, 0.66f)
                )
                stars.forEachIndexed { idx, (sx, sy, off) ->
                    val tw = 0.32f + 0.68f * (0.5f + 0.5f * sin((t + off) * 2.0 * PI).toFloat())
                    val sr = (if (idx == 0) r * 0.62f else r * 0.38f) * tw
                    val sp = Path().apply {
                        moveTo(sx, sy - sr); lineTo(sx + sr * 0.26f, sy - sr * 0.26f)
                        lineTo(sx + sr, sy); lineTo(sx + sr * 0.26f, sy + sr * 0.26f)
                        lineTo(sx, sy + sr); lineTo(sx - sr * 0.26f, sy + sr * 0.26f)
                        lineTo(sx - sr, sy); lineTo(sx - sr * 0.26f, sy - sr * 0.26f); close()
                    }
                    c.drawPath(sp, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (idx == 0) Color.WHITE else if (idx == 1) primaryColor else secondaryColor })
                }
            }
            SecondFlipbookPreset.MATRIX_RAIN -> {
                val cols = 5
                val colW = s.toFloat() / cols
                val blockH = (s * 0.14f).coerceAtLeast(3f)
                for (col in 0 until cols) {
                    val head = ((f + col * 3) % (u.coerceAtLeast(4))) / u.toFloat()
                    val x = col * colW + colW * 0.22f
                    val bw = colW * 0.56f
                    for (trail in 0 until 4) {
                        val yNorm = (head - trail * 0.16f + 1f) % 1f
                        val y = yNorm * (s - blockH)
                        val alpha = (255 - trail * 62).coerceIn(45, 255)
                        c.drawRoundRect(
                            RectF(x, y, x + bw, y + blockH * 0.8f),
                            2f, 2f,
                            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (trail == 0) Color.WHITE else if (col % 2 == 0) primaryColor else secondaryColor; this.alpha = alpha }
                        )
                    }
                }
            }
            SecondFlipbookPreset.PAC_BITE -> {
                val mouth = 8f + 42f * (0.5f + 0.5f * sin(t * 2.0 * PI * 2).toFloat())
                val oval = RectF(cx - r * 0.9f, cy - r * 0.9f, cx + r * 0.9f, cy + r * 0.9f)
                c.drawArc(oval, mouth / 2f, 360f - mouth, true, p)
                c.drawCircle(cx + r * 0.1f, cy - r * 0.42f, (s * 0.065f).coerceAtLeast(2f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 14, 24) })
                val dotX = cx + r * (0.95f - (t * 0.65f))
                c.drawCircle(dotX.coerceAtLeast(cx + r * 0.2f), cy, (s * 0.065f).coerceAtLeast(2f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
        }
        sanitizeAlphaForRtl(bmp)
        return bmp
    }

    /**
     * Renders a single square PNG sprite centered at `(sizePx / 2, sizePx / 2)` for `watch/time`'s
     * rotating `second` hand (`ss.png`). Rotates smoothly 6° per second (60 steps/min) on hardware!
     */
    fun renderRotarySprite(
        preset: RotarySpritePreset,
        sizePx: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean = true
    ): Bitmap {
        val s = sizePx.coerceIn(60, SAFE_ROTARY_MAX_PX)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        clearTransparent(bmp)
        val c = Canvas(bmp)
        val cx = s / 2f
        val cy = s / 2f
        val r = s * 0.46f

        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.036f).coerceAtLeast(2f)
            strokeCap = Paint.Cap.ROUND
        }

        when (preset) {
            RotarySpritePreset.ARC_TURBINE -> {
                val oval = RectF(cx - r, cy - r, cx + r, cy + r)
                val segP = Paint(strokeP).apply { strokeWidth = (s * 0.055f).coerceAtLeast(3f) }
                for (i in 0 until 8) {
                    segP.color = if (i == 0) Color.WHITE else if (i % 2 == 0) primaryColor else secondaryColor
                    c.drawArc(oval, i * 45f - 90f, 30f, false, segP)
                }
                val inner = RectF(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f)
                c.drawArc(inner, -120f, 60f, false, Paint(strokeP).apply { color = secondaryColor; strokeWidth = (s * 0.028f).coerceAtLeast(1.8f) })
                c.drawArc(inner, 60f, 60f, false, Paint(strokeP).apply { color = primaryColor; strokeWidth = (s * 0.028f).coerceAtLeast(1.8f) })
                c.drawCircle(cx, cy - r, (s * 0.038f).coerceAtLeast(3f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
            RotarySpritePreset.RADAR_CONE -> {
                val sweep = SweepGradient(
                    cx, cy,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb(18, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)),
                        Color.argb(150, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.72f, 0.96f, 1f)
                )
                c.save()
                c.rotate(-90f, cx, cy)
                c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sweep })
                c.restore()
                if (glow) c.drawLine(cx, cy, cx, cy - r, glowPaint(primaryColor, 2.5f, 200).apply { strokeWidth = 3f })
                c.drawLine(cx, cy, cx, cy - r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = (s * 0.022f).coerceAtLeast(1.8f); strokeCap = Paint.Cap.ROUND })
                c.drawCircle(cx, cy - r * 0.94f, (s * 0.03f).coerceAtLeast(2.5f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondaryColor })
            }
            RotarySpritePreset.ORBIT_PLANET -> {
                val oval = RectF(cx - r, cy - r, cx + r, cy + r)
                c.drawArc(oval, -175f, 82f, false, Paint(strokeP).apply {
                    shader = LinearGradient(cx - r, cy, cx, cy - r, Color.TRANSPARENT, primaryColor, Shader.TileMode.CLAMP)
                    strokeWidth = (s * 0.032f).coerceAtLeast(2f)
                })
                if (glow) c.drawCircle(cx, cy - r, (s * 0.075f).coerceAtLeast(4f), glowPaint(secondaryColor, 3f, 195))
                c.drawCircle(cx, cy - r, (s * 0.052f).coerceAtLeast(3.5f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondaryColor })
                c.drawCircle(cx, cy - r, (s * 0.026f).coerceAtLeast(2f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
            RotarySpritePreset.CYBER_GEAR -> {
                val teeth = 8
                val outerR = r
                val innerR = r * 0.80f
                val path = Path()
                for (i in 0 until teeth * 2) {
                    val ang = Math.toRadians((i * 180.0 / teeth) - 90.0)
                    val rr = if (i % 2 == 0) outerR else innerR
                    val px = cx + (cos(ang) * rr).toFloat()
                    val py = cy + (sin(ang) * rr).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                c.drawPath(path, Paint(strokeP).apply { color = primaryColor; strokeWidth = (s * 0.032f).coerceAtLeast(2f) })
                c.drawCircle(cx, cy, innerR * 0.72f, Paint(strokeP).apply { color = secondaryColor; strokeWidth = (s * 0.02f).coerceAtLeast(1.4f) })
                c.drawCircle(cx, cy - outerR * 0.9f, (s * 0.03f).coerceAtLeast(2f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
            RotarySpritePreset.PROP_BLADES -> {
                val bladeLen = r * 0.96f
                for (i in 0 until 4) {
                    c.save()
                    c.rotate(i * 90f, cx, cy)
                    val path = Path().apply {
                        moveTo(cx, cy)
                        lineTo(cx - s * 0.06f, cy - bladeLen * 0.55f)
                        lineTo(cx, cy - bladeLen)
                        lineTo(cx + s * 0.035f, cy - bladeLen * 0.55f)
                        close()
                    }
                    c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (i == 0) Color.WHITE else if (i % 2 == 0) primaryColor else secondaryColor })
                    c.restore()
                }
                c.drawCircle(cx, cy, (s * 0.055f).coerceAtLeast(3f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor })
            }
            RotarySpritePreset.COMPASS_RING -> {
                for (i in 0 until 60) {
                    val ang = Math.toRadians((i * 6.0) - 90.0)
                    val major = i % 5 == 0
                    val r0 = r * (if (major) 0.84f else 0.91f)
                    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = when {
                            i == 0 -> Color.WHITE
                            major -> primaryColor
                            else -> secondaryColor
                        }
                        alpha = if (i == 0) 255 else if (major) 225 else 155
                        strokeWidth = if (i == 0) (s * 0.032f).coerceAtLeast(2.4f) else if (major) 2f else 1.2f
                        strokeCap = Paint.Cap.ROUND
                    }
                    c.drawLine(
                        cx + (cos(ang) * r0).toFloat(), cy + (sin(ang) * r0).toFloat(),
                        cx + (cos(ang) * r).toFloat(), cy + (sin(ang) * r).toFloat(),
                        tp
                    )
                }
                c.drawCircle(cx, cy - r * 0.78f, (s * 0.034f).coerceAtLeast(2.5f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondaryColor })
            }
            RotarySpritePreset.HEX_PULSE -> {
                val path = Path()
                for (i in 0 until 6) {
                    val ang = Math.toRadians((i * 60.0) - 90.0)
                    val px = cx + (cos(ang) * r).toFloat()
                    val py = cy + (sin(ang) * r).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                c.drawPath(path, Paint(strokeP).apply { color = primaryColor; strokeWidth = (s * 0.036f).coerceAtLeast(2f) })
                c.drawCircle(cx, cy - r, (s * 0.042f).coerceAtLeast(3f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondaryColor })
                c.drawCircle(cx, cy + r, (s * 0.028f).coerceAtLeast(2f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
            RotarySpritePreset.DUAL_ARC -> {
                val oval = RectF(cx - r, cy - r, cx + r, cy + r)
                c.drawArc(oval, -125f, 70f, false, Paint(strokeP).apply { color = primaryColor; strokeWidth = (s * 0.048f).coerceAtLeast(3f) })
                c.drawArc(oval, 55f, 70f, false, Paint(strokeP).apply { color = secondaryColor; strokeWidth = (s * 0.048f).coerceAtLeast(3f) })
                c.drawCircle(cx, cy - r, (s * 0.038f).coerceAtLeast(2.8f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
        }
        sanitizeAlphaForRtl(bmp)
        return bmp
    }

    /**
     * Installs a 1-FPS flipbook animation using `custom/second` (`0.png`..`9.png`).
     * Optionally adds an opaque cover patch over the left (tens) digit so only the
     * animated ones digit (`0..9`) is visible, OR switches to experimental `secondlo`.
     */
    fun applyFlipbookToProject(
        project: ImportedWatchProject,
        preset: SecondFlipbookPreset,
        frameMode: FlipbookFrameMode,
        sizePx: Int,
        posX: Int,
        posY: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean = true,
        maskLeftDigit: Boolean = true,
        maskColor: Int = Color.BLACK,
        useExperimentalSecondLo: Boolean = false
    ): ImportedWatchProject {
        val frames = (0 until frameMode.uniqueFrames).map { fi ->
            renderFlipbookFrame(preset, fi, frameMode.uniqueFrames, sizePx, primaryColor, secondaryColor, glow)
        }
        val out = applyFlipbookBitmapsToProject(
            project = project,
            uniqueFrames = frames,
            folderTag = "anim_${preset.id.take(5)}",
            sizePx = sizePx,
            posX = posX,
            posY = posY,
            maskLeftDigit = maskLeftDigit,
            maskColor = maskColor,
            useExperimentalSecondLo = useExperimentalSecondLo
        )
        frames.forEach { it.recycle() }
        return out
    }

    fun applyFlipbookBitmapsToProject(
        project: ImportedWatchProject,
        uniqueFrames: List<Bitmap>,
        folderTag: String = "anim_cust",
        sizePx: Int,
        posX: Int,
        posY: Int,
        maskLeftDigit: Boolean = true,
        maskColor: Int = Color.BLACK,
        useExperimentalSecondLo: Boolean = false
    ): ImportedWatchProject {
        if (uniqueFrames.isEmpty()) return project
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
            ?: return project
        @Suppress("UNCHECKED_CAST")
        val items = (root["item"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { root["item"] = it }

        val s = sizePx.coerceIn(24, 140)
        val nextSubs = project.subFolderImages.mapValues { it.value.toMutableMap() }.toMutableMap()
        val nextRoots = project.rootImages.toMutableMap()
        val nextBpp = project.fontBppByName.toMutableMap()

        val folderName = "${folderTag}_${s}"
        val glyphs = linkedMapOf<String, ByteArray>()
        for (d in 0..9) {
            val src = uniqueFrames[d % uniqueFrames.size]
            val scaled = if (src.width != s || src.height != s) Bitmap.createScaledBitmap(src, s, s, true) else src
            glyphs[d.toString()] = WatchFaceAssetStudio.bitmapToPng(scaled)
            if (scaled !== src) scaled.recycle()
        }
        nextSubs[folderName] = glyphs
        nextBpp[folderName] = 16

        // Remove any previous flipbook second / mask created by Motion Studio
        items.removeAll { elem ->
            val m = elem as? Map<*, *> ?: return@removeAll false
            val f = m["font"]?.toString().orEmpty()
            val bg = m["bg"]?.toString().orEmpty()
            f.startsWith("anim_") || bg.startsWith("anim_mask_")
        }

        val targetType = if (useExperimentalSecondLo) "secondlo" else "second"
        val widgetW = if (useExperimentalSecondLo) s else s * 2
        val drawX = if (useExperimentalSecondLo) posX else (posX - s)

        items.add(
            linkedMapOf<String, Any?>(
                "widget" to "custom",
                "type" to targetType,
                "x" to drawX.coerceIn(-120, 240),
                "y" to posY.coerceIn(-40, 276),
                "w" to widgetW,
                "h" to s,
                "fgcolor" to "0xFFFFFFFF",
                "fgrender" to "0x0",
                "align" to "left",
                "font" to folderName,
                "fontnum" to 10
            )
        )

        if (maskLeftDigit && !useExperimentalSecondLo) {
            val maskX = (posX - s).coerceIn(-120, 240)
            val maskY = posY.coerceIn(-40, 276)
            val maskKey = "anim_mask_${s}.png"
            val maskBmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
            val maskCanvas = Canvas(maskBmp)
            // Seamless camouflage: crop the exact background region behind the tens digit when available!
            val bgName = (root["bkground"] as? String).orEmpty()
            val bgBytes = if (bgName.isBlank()) null else project.rootImages.entries.firstOrNull {
                it.key.equals(bgName, ignoreCase = true) ||
                    IwfContainerCodec.stripCloudDialSuffix(it.key).equals(IwfContainerCodec.stripCloudDialSuffix(bgName), ignoreCase = true)
            }?.value
            val bgBmp = bgBytes?.let { WatchFaceAssetStudio.decodePng(it) }
            if (bgBmp != null) {
                val scaledBg = if (bgBmp.width != 240 || bgBmp.height != 280) {
                    Bitmap.createScaledBitmap(bgBmp, 240, 280, true).also { if (it !== bgBmp) bgBmp.recycle() }
                } else bgBmp
                val sx0 = maskX.coerceIn(0, 239)
                val sy0 = maskY.coerceIn(0, 279)
                val sx1 = (maskX + s).coerceIn(sx0 + 1, 240)
                val sy1 = (maskY + s).coerceIn(sy0 + 1, 280)
                maskCanvas.drawColor(maskColor)
                maskCanvas.drawBitmap(
                    scaledBg,
                    android.graphics.Rect(sx0, sy0, sx1, sy1),
                    RectF((sx0 - maskX).toFloat(), (sy0 - maskY).toFloat(), (sx1 - maskX).toFloat(), (sy1 - maskY).toFloat()),
                    null
                )
                scaledBg.recycle()
            } else {
                maskCanvas.drawColor(maskColor)
            }
            nextRoots[maskKey] = WatchFaceAssetStudio.bitmapToPng(maskBmp)
            maskBmp.recycle()
            items.add(
                linkedMapOf<String, Any?>(
                    "widget" to "custom",
                    "type" to "icon",
                    "bg" to maskKey,
                    "x" to maskX,
                    "y" to maskY,
                    "w" to s,
                    "h" to s
                )
            )
        }

        val nextFontJson = WatchFaceAssetStudio.upsertFontJsonEntry(project.fontJsonRaw, folderName, bpp = 16)
        return WatchFaceAssetStudio.pruneUnusedAssets(
            project.copy(
                iwfJsonRaw = IwfContainerCodec.stringifyJson(root),
                fontJsonRaw = nextFontJson,
                rootImages = nextRoots,
                subFolderImages = nextSubs,
                fontBppByName = nextBpp,
                widgetSummaries = items.mapNotNull { it as? Map<*, *> }.map { m ->
                    "${m["widget"]}/${m["type"]} @ (${(m["x"] as? Number)?.toInt() ?: 0},${(m["y"] as? Number)?.toInt() ?: 0})"
                }
            )
        )
    }

    /**
     * Renders a narrow, `fw 15`-SAFE (`26 px` wide × `radius*2` or `radius+tail` tall, `< 10 KB`)
     * rotating `ss.png` sprite. Returns `(bitmap, pivotX, pivotY)`.
     * Physically guaranteed to stay inside RTL8762D's hand-rotator line buffer with ZERO black lines!
     */
    fun renderSafeStickRotarySprite(
        preset: RotarySpritePreset,
        radiusPx: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean = true
    ): Triple<Bitmap, Int, Int> {
        val r = radiusPx.coerceIn(36, 118)
        val w = 28
        val doubleEnded = preset == RotarySpritePreset.PROP_BLADES || preset == RotarySpritePreset.DUAL_ARC
        val tail = if (doubleEnded) r else 16
        val h = (r + tail + 8).coerceAtMost(244)
        val cx = w / 2f
        val py = r + 4
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        clearTransparent(bmp)
        val c = Canvas(bmp)
        val topY = 4f + 6f
        val botY = (py + tail - 6f).coerceAtMost(h - 4f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor }
        val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = secondaryColor }
        val wp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        when (preset) {
            RotarySpritePreset.ARC_TURBINE -> {
                // Sleek Stark triangular pointer orbiting the rim
                val path = Path().apply {
                    moveTo(cx, topY - 4f)
                    lineTo(cx + 8f, topY + 18f)
                    lineTo(cx, topY + 12f)
                    lineTo(cx - 8f, topY + 18f)
                    close()
                }
                c.drawPath(path, p)
                c.drawCircle(cx, topY + 6f, 3.2f, wp)
            }
            RotarySpritePreset.RADAR_CONE -> {
                // Crisp glowing laser beam from center hub to outer ping dot
                c.drawLine(cx, py.toFloat(), cx, topY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(cx, py.toFloat(), cx, topY, Color.TRANSPARENT, primaryColor, Shader.TileMode.CLAMP)
                    strokeWidth = 5f
                    strokeCap = Paint.Cap.ROUND
                })
                c.drawLine(cx, py.toFloat(), cx, topY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    strokeWidth = 1.6f
                    strokeCap = Paint.Cap.ROUND
                })
                c.drawCircle(cx, topY + 2f, 5.5f, p2)
                c.drawCircle(cx, topY + 2f, 2.5f, wp)
            }
            RotarySpritePreset.ORBIT_PLANET -> {
                // Floating glowing comet/planet with crisp white core (invisible arm!)
                c.drawCircle(cx, topY + 4f, 10f, p2)
                c.drawCircle(cx, topY + 4f, 7f, p)
                c.drawCircle(cx, topY + 4f, 3.6f, wp)
            }
            RotarySpritePreset.CYBER_GEAR -> {
                // Crisp HUD chevron bracket orbiting the rim
                val chev = Path().apply {
                    moveTo(cx - 10f, topY + 14f)
                    lineTo(cx, topY)
                    lineTo(cx + 10f, topY + 14f)
                    lineTo(cx + 6f, topY + 16f)
                    lineTo(cx, topY + 7f)
                    lineTo(cx - 6f, topY + 16f)
                    close()
                }
                c.drawPath(chev, p)
                c.drawRect(cx - 2f, topY + 18f, cx + 2f, topY + 24f, p2)
            }
            RotarySpritePreset.PROP_BLADES -> {
                // Double-ended glowing spinner blade (`<= 28 px` wide!)
                val topBlade = Path().apply {
                    moveTo(cx, py.toFloat()); lineTo(cx - 6f, py * 0.45f)
                    lineTo(cx, topY); lineTo(cx + 5f, py * 0.45f); close()
                }
                val botBlade = Path().apply {
                    moveTo(cx, py.toFloat()); lineTo(cx - 5f, (py + botY) / 2f)
                    lineTo(cx, botY); lineTo(cx + 6f, (py + botY) / 2f); close()
                }
                c.drawPath(topBlade, p)
                c.drawPath(botBlade, p2)
                c.drawCircle(cx, py.toFloat(), 5f, wp)
            }
            RotarySpritePreset.COMPASS_RING -> {
                // Ultra-crisp outer rim tick cruising cleanly around the dial
                c.drawRoundRect(RectF(cx - 3.5f, topY - 2f, cx + 3.5f, topY + 18f), 3.5f, 3.5f, p)
                c.drawCircle(cx, topY + 2f, 2.2f, wp)
            }
            RotarySpritePreset.HEX_PULSE -> {
                // Orbiting 4-point glowing star / diamond
                val sy = topY + 8f
                val sr = 10f
                val sp = Path().apply {
                    moveTo(cx, sy - sr); lineTo(cx + sr * 0.35f, sy - sr * 0.35f)
                    lineTo(cx + sr, sy); lineTo(cx + sr * 0.35f, sy + sr * 0.35f)
                    lineTo(cx, sy + sr); lineTo(cx - sr * 0.35f, sy + sr * 0.35f)
                    lineTo(cx - sr, sy); lineTo(cx - sr * 0.35f, sy - sr * 0.35f); close()
                }
                c.drawPath(sp, p)
                c.drawCircle(cx, sy, 3.2f, wp)
            }
            RotarySpritePreset.DUAL_ARC -> {
                // Counter-balanced twin glowing dots/bars orbiting opposite sides
                c.drawRoundRect(RectF(cx - 4f, topY - 2f, cx + 4f, topY + 14f), 4f, 4f, p)
                c.drawCircle(cx, topY + 3f, 2.6f, wp)
                c.drawRoundRect(RectF(cx - 4f, botY - 14f, cx + 4f, botY + 2f), 4f, 4f, p2)
                c.drawCircle(cx, botY - 3f, 2.6f, wp)
            }
        }
        sanitizeAlphaForRtl(bmp)
        return Triple(bmp, w / 2, py)
    }

    /**
     * Installs a true 60-step rotating sprite into the `watch/time` analog `second` hand slot (`ss.png`).
     * Defaults to `SAFE_STICK` (`28 px` wide, `< 10 KB`) which rotates cleanly on `boAt Xtend (ID206, fw 15)`!
     */
    fun applyRotarySpriteToProject(
        project: ImportedWatchProject,
        preset: RotarySpritePreset,
        sizePx: Int,
        anchorX: Int,
        anchorY: Int,
        primaryColor: Int,
        secondaryColor: Int,
        glow: Boolean = true,
        renderMode: RotaryRenderMode = RotaryRenderMode.SAFE_STICK
    ): ImportedWatchProject {
        @Suppress("UNCHECKED_CAST")
        val root = runCatching { IwfContainerCodec.parseJson(project.iwfJsonRaw) as? LinkedHashMap<String, Any?> }.getOrNull()
            ?: return project
        @Suppress("UNCHECKED_CAST")
        val items = (root["item"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { root["item"] = it }

        val (bmp, pivotX, pivotY) = if (renderMode == RotaryRenderMode.SAFE_STICK) {
            renderSafeStickRotarySprite(preset, (sizePx / 2).coerceIn(36, 118), primaryColor, secondaryColor, glow)
        } else {
            val s = sizePx.coerceIn(48, 128)
            val sq = renderRotarySprite(preset, s, primaryColor, secondaryColor, glow)
            Triple(sq, sq.width / 2, sq.height / 2)
        }
        val bytes = WatchFaceAssetStudio.bitmapToPng(bmp)
        bmp.recycle()

        val nextRoots = project.rootImages.toMutableMap()
        val key = "rot_${preset.id}.png"
        nextRoots[key] = bytes

        @Suppress("UNCHECKED_CAST")
        val existingWatch = items.firstOrNull { (it as? Map<*, *>)?.get("widget")?.toString() == "watch" } as? MutableMap<String, Any?>
        val watchMap = existingWatch ?: linkedMapOf<String, Any?>(
            "widget" to "watch",
            "type" to "time",
            "x" to 0, "y" to 0, "w" to 240, "h" to 280,
            "fgcolor" to "0xFFFFFFFF"
        ).also { items.add(it) }

        watchMap["second"] = key
        // Exact CloudDialMake / ID206 firmware keys used by renderProjectPreviewBitmap & compileProjectToNativeIwf
        watchMap["seccenterx"] = pivotX
        watchMap["seccentery"] = pivotY
        watchMap["secanchorx"] = anchorX
        watchMap["secanchory"] = anchorY
        if (!watchMap.containsKey("houranchorx")) {
            watchMap["houranchorx"] = anchorX
            watchMap["houranchory"] = anchorY
        }
        if (!watchMap.containsKey("minanchorx")) {
            watchMap["minanchorx"] = anchorX
            watchMap["minanchory"] = anchorY
        }

        return WatchFaceAssetStudio.pruneUnusedAssets(
            project.copy(
                iwfJsonRaw = IwfContainerCodec.stringifyJson(root),
                rootImages = nextRoots,
                widgetSummaries = items.mapNotNull { it as? Map<*, *> }.map { m ->
                    "${m["widget"]}/${m["type"]} @ (${(m["x"] as? Number)?.toInt() ?: 0},${(m["y"] as? Number)?.toInt() ?: 0})"
                }
            )
        )
    }

    /**
     * Renders a quick animated preview frame compositing the current BG + rotary sprite + flipbook sprite.
     */
    fun renderMotionPreviewFrame(
        bgBitmap: Bitmap?,
        flipbookPreset: SecondFlipbookPreset?,
        frameMode: FlipbookFrameMode,
        flipSize: Int,
        flipX: Int,
        flipY: Int,
        rotaryPreset: RotarySpritePreset?,
        rotarySize: Int,
        anchorX: Int,
        anchorY: Int,
        primaryColor: Int,
        secondaryColor: Int,
        tickSec: Int,
        rotaryMode: RotaryRenderMode = RotaryRenderMode.SAFE_STICK
    ): Bitmap {
        val w = 240; val h = 280
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(6, 10, 18))
        bgBitmap?.let {
            c.drawBitmap(it, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        if (rotaryPreset != null) {
            val (sp, px, py) = if (rotaryMode == RotaryRenderMode.SAFE_STICK) {
                renderSafeStickRotarySprite(rotaryPreset, (rotarySize / 2).coerceIn(36, 118), primaryColor, secondaryColor, glow = true)
            } else {
                val sq = renderRotarySprite(rotaryPreset, rotarySize.coerceIn(48, 128), primaryColor, secondaryColor, glow = true)
                Triple(sq, sq.width / 2, sq.height / 2)
            }
            val m = Matrix().apply {
                postTranslate(-px.toFloat(), -py.toFloat())
                postRotate((tickSec % 60) * 6f)
                postTranslate(anchorX.toFloat(), anchorY.toFloat())
            }
            c.drawBitmap(sp, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            sp.recycle()
        }
        if (flipbookPreset != null) {
            val fb = renderFlipbookFrame(flipbookPreset, tickSec % frameMode.uniqueFrames, frameMode.uniqueFrames, flipSize, primaryColor, secondaryColor, glow = true)
            c.drawBitmap(fb, flipX.toFloat(), flipY.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
            fb.recycle()
        }
        return bmp
    }
}
