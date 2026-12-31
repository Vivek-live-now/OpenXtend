package org.openxtend.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import org.openxtend.watchface.ImportedWatchProject
import org.openxtend.watchface.IwfContainerCodec
import org.openxtend.watchface.WatchFaceAssetStudio
import java.io.File
import java.util.UUID

data class SavedFaceEntry(
    val id: String,
    val name: String,
    val savedAtMs: Long,
    val widgetCount: Int,
    val fontCount: Int,
    val zipPath: String,
    val thumbPath: String
)

/**
 * Local Watch Face Library stored under `filesDir/face_library/` so users can save,
 * reopen, duplicate, delete, and share unlimited custom watch faces + bezel mockups.
 */
class WatchFaceLibraryRepository(private val context: Context) {

    private val dir: File = File(context.applicationContext.filesDir, "face_library").apply { mkdirs() }
    private val indexFile: File = File(dir, "index.json")

    fun listFaces(): List<SavedFaceEntry> = runCatching {
        if (!indexFile.exists()) return emptyList()
        val arr = JSONArray(indexFile.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val zp = o.optString("zipPath")
            if (zp.isBlank() || !File(zp).exists()) return@mapNotNull null
            SavedFaceEntry(
                id = o.optString("id"),
                name = o.optString("name"),
                savedAtMs = o.optLong("savedAtMs"),
                widgetCount = o.optInt("widgetCount"),
                fontCount = o.optInt("fontCount"),
                zipPath = zp,
                thumbPath = o.optString("thumbPath")
            )
        }.sortedByDescending { it.savedAtMs }
    }.getOrDefault(emptyList())

    fun saveFace(project: ImportedWatchProject, previewBitmap: Bitmap?): SavedFaceEntry {
        val optimized = WatchFaceAssetStudio.pruneUnusedAssets(project)
        val id = UUID.randomUUID().toString().take(8)
        val safeName = optimized.projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24).ifBlank { "face" }
        val zipFile = File(dir, "${safeName}_$id.zip")
        val thumbFile = File(dir, "${safeName}_$id.png")
        zipFile.writeBytes(IwfContainerCodec.exportProjectToZip(optimized))
        val bmp = previewBitmap ?: IwfContainerCodec.renderProjectPreviewBitmap(optimized, adaptToId206 = true)
        thumbFile.writeBytes(WatchFaceAssetStudio.bitmapToPng(bmp))
        if (previewBitmap == null) bmp.recycle()

        val entry = SavedFaceEntry(
            id = id,
            name = optimized.projectName,
            savedAtMs = System.currentTimeMillis(),
            widgetCount = optimized.widgetSummaries.size,
            fontCount = optimized.subFolderImages.size,
            zipPath = zipFile.absolutePath,
            thumbPath = thumbFile.absolutePath
        )
        writeIndex(listOf(entry) + listFaces())
        return entry
    }

    fun loadProject(entry: SavedFaceEntry): ImportedWatchProject? = runCatching {
        val bytes = File(entry.zipPath).readBytes()
        IwfContainerCodec.parseProjectZip(bytes)
    }.getOrNull()

    fun deleteFace(id: String) {
        val current = listFaces()
        val target = current.firstOrNull { it.id == id }
        if (target != null) {
            runCatching { File(target.zipPath).delete() }
            runCatching { File(target.thumbPath).delete() }
        }
        writeIndex(current.filterNot { it.id == id })
    }

    private fun writeIndex(list: List<SavedFaceEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("savedAtMs", e.savedAtMs)
                    .put("widgetCount", e.widgetCount)
                    .put("fontCount", e.fontCount)
                    .put("zipPath", e.zipPath)
                    .put("thumbPath", e.thumbPath)
            )
        }
        indexFile.writeText(arr.toString())
    }

    companion object {
        fun shareFile(context: Context, fileName: String, bytes: ByteArray, mimeType: String) {
            val sharedDir = File(context.cacheDir, "shared_faces").apply { mkdirs() }
            val out = File(sharedDir, fileName)
            out.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share $fileName"))
        }

        /**
         * Renders a crisp shareable PNG mockup with the watch face framed inside a dark metallic bezel.
         */
        fun renderBezelMockupPng(faceBitmap: Bitmap, title: String = "OpenXtend"): ByteArray {
            val outW = 360
            val outH = 440
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val bg = Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, outH.toFloat(), Color.rgb(12, 16, 28), Color.rgb(4, 6, 12), Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), bg)

            // Subtle watch straps
            val strap = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(22, 26, 36) }
            c.drawRoundRect(RectF(108f, 10f, 252f, 92f), 14f, 14f, strap)
            c.drawRoundRect(RectF(108f, 338f, 252f, 412f), 14f, 14f, strap)

            // Metallic crown button
            c.drawRoundRect(RectF(302f, 188f, 318f, 240f), 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(92, 104, 126) })

            // Outer bezel
            c.drawRoundRect(RectF(52f, 66f, 308f, 362f), 46f, 46f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(34, 40, 54) })
            c.drawRoundRect(RectF(52f, 66f, 308f, 362f), 46f, 46f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.rgb(88, 104, 132)
            })

            // Clipped watch screen
            val screenRect = RectF(66f, 80f, 294f, 348f)
            c.save()
            val clipPath = android.graphics.Path().apply { addRoundRect(screenRect, 34f, 34f, android.graphics.Path.Direction.CW) }
            c.clipPath(clipPath)
            c.drawBitmap(faceBitmap, null, screenRect, Paint(Paint.FILTER_BITMAP_FLAG))
            c.restore()

            // Caption
            c.drawText(title, outW / 2f, 430f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(148, 163, 184)
                textSize = 14f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            })
            return WatchFaceAssetStudio.bitmapToPng(out)
        }
    }
}
