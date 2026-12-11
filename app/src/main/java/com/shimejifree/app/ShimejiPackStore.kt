package com.shimejifree.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.min

/**
 * Manages built-in original 2D mascot sets and safely imports .shimeji / .zip sprite archives.
 */
object ShimejiPackStore {

    const val ID_AOI = "builtin:aoi"
    const val ID_KUMO = "builtin:kumo"
    const val ID_MAME = "builtin:mame"
    const val ID_HOSHI = "builtin:hoshi"

    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 25 * 1024 * 1024
    private const val MAX_ENTRIES = 160
    private const val MAX_SPRITE_DIM = 192

    enum class BuiltInMascot(val id: String, val nameRes: Int) {
        AOI(ID_AOI, R.string.mascot_aoi),
        KUMO(ID_KUMO, R.string.mascot_kumo),
        MAME(ID_MAME, R.string.mascot_mame),
        HOSHI(ID_HOSHI, R.string.mascot_hoshi)
    }

    data class PackSummary(
        val id: String,
        val displayName: String,
        val isBuiltIn: Boolean,
        val frameCount: Int,
        val preview: Bitmap
    )

    class SpritePack(
        val id: String,
        val displayName: String,
        val frames: Map<Int, Bitmap>
    ) {
        private val fallback: Bitmap = frames[1]
            ?: frames.values.firstOrNull()
            ?: createBitmap(64, 64)

        fun getFrame(index: Int): Bitmap {
            frames[index]?.let { return it }
            val mapped = when (index) {
                2, 3 -> frames[2] ?: frames[3] ?: frames[1]
                4 -> frames[4] ?: frames[5] ?: frames[1]
                5, 6, 7, 8, 9, 10 -> frames[5] ?: frames[6] ?: frames[4] ?: frames[1]
                11, 15, 16, 17 -> frames[11] ?: frames[15] ?: frames[1]
                12, 13, 14 -> frames[12] ?: frames[13] ?: frames[14] ?: frames[1]
                18, 19 -> frames[18] ?: frames[19] ?: frames[11] ?: frames[1]
                20, 21, 22 -> frames[20] ?: frames[21] ?: frames[2] ?: frames[1]
                23, 24, 25 -> frames[23] ?: frames[24] ?: frames[25] ?: frames[12] ?: frames[1]
                26, 27, 28, 29, 30, 31, 32, 33 -> frames[30] ?: frames[26] ?: frames[11] ?: frames[1]
                34, 35, 36, 37 -> frames[34] ?: frames[18] ?: frames[11] ?: frames[1]
                else -> frames[1]
            }
            return mapped ?: fallback
        }
    }

    private val loadedPacks = mutableMapOf<String, SpritePack>()
    private val shimeNamedRegex = Regex("""(?i)(?:^|/)shime0*(\d{1,2})\.png$""")
    private val numericFallbackRegex = Regex("""(?i)(?:^|/)0*(\d{1,2})\.png$""")

    /**
     * Parses a ZIP entry path into a Shimeji frame index (1..60), ignoring macOS metadata & hidden files.
     */
    fun parseFrameNumber(rawEntryPath: String): Int? {
        val normalized = rawEntryPath.replace('\\', '/')
        if (normalized.contains("__MACOSX/") || normalized.contains("..")) return null
        val fileName = normalized.substringAfterLast('/')
        if (fileName.startsWith(".")) return null

        val match = shimeNamedRegex.find(normalized) ?: numericFallbackRegex.find(normalized) ?: return null
        val idx = match.groupValues[1].toIntOrNull() ?: return null
        return idx.takeIf { it in 1..60 }
    }

    fun getBuiltInPreviews(context: Context): List<PackSummary> {
        return BuiltInMascot.entries.map { mascot ->
            val pack = getOrLoadPack(context, mascot.id)
            PackSummary(
                id = mascot.id,
                displayName = context.getString(mascot.nameRes),
                isBuiltIn = true,
                frameCount = pack.frames.size,
                preview = pack.getFrame(1)
            )
        }
    }

    fun getCustomPackSummaries(context: Context): List<PackSummary> {
        val baseDir = File(context.filesDir, "packs")
        if (!baseDir.exists()) return emptyList()
        val dirs = baseDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.lastModified() }
            ?: return emptyList()

        return dirs.mapNotNull { dir ->
            val metaFile = File(dir, "meta.json")
            if (!metaFile.exists()) return@mapNotNull null
            val meta = runCatching { JSONObject(metaFile.readText()) }.getOrNull() ?: return@mapNotNull null
            val packId = "custom:${dir.name}"
            val pack = getOrLoadPack(context, packId)
            if (pack.frames.isEmpty()) return@mapNotNull null
            PackSummary(
                id = packId,
                displayName = meta.optString("name", dir.name),
                isBuiltIn = false,
                frameCount = pack.frames.size,
                preview = pack.getFrame(1)
            )
        }
    }

    @Synchronized
    fun getOrLoadPack(context: Context, packId: String): SpritePack {
        loadedPacks[packId]?.let { return it }

        val pack = if (packId.startsWith("custom:")) {
            val folder = packId.removePrefix("custom:")
            val dir = File(File(context.filesDir, "packs"), folder)
            val metaFile = File(dir, "meta.json")
            val name = runCatching {
                JSONObject(metaFile.readText()).optString("name", folder)
            }.getOrDefault(folder)

            val map = mutableMapOf<Int, Bitmap>()
            dir.listFiles()?.forEach { file ->
                val m = Regex("""shime(\d+)\.png""").matchEntire(file.name)
                if (m != null) {
                    val idx = m.groupValues[1].toIntOrNull()
                    if (idx != null) {
                        BitmapFactory.decodeFile(file.absolutePath)?.let { map[idx] = it }
                    }
                }
            }
            SpritePack(packId, name, map)
        } else {
            val mascot = BuiltInMascot.entries.find { it.id == packId } ?: BuiltInMascot.AOI
            SpritePack(mascot.id, context.getString(mascot.nameRes), renderBuiltInMascot(mascot))
        }

        loadedPacks[packId] = pack
        return pack
    }

    @Synchronized
    fun deleteCustomPack(context: Context, packId: String) {
        if (!packId.startsWith("custom:")) return
        loadedPacks.remove(packId)
        val folder = packId.removePrefix("custom:")
        val dir = File(File(context.filesDir, "packs"), folder)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    fun importArchivePack(context: Context, uri: Uri): PackSummary? {
        val rawName = resolveDisplayName(context, uri)
            .substringBeforeLast('.')
            .trim()
            .ifEmpty { "Custom Shimeji" }

        val folder = UUID.randomUUID().toString().take(8)
        val baseDir = File(context.filesDir, "packs").apply { mkdirs() }
        val packDir = File(baseDir, folder).apply { mkdirs() }

        var importedCount = 0
        var totalBytesRead = 0
        var entriesVisited = 0

        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null && entriesVisited < MAX_ENTRIES && totalBytesRead < MAX_TOTAL_BYTES) {
                        entriesVisited++
                        if (!entry.isDirectory) {
                            val frameIdx = parseFrameNumber(entry.name)
                            if (frameIdx != null) {
                                val remainingBudget = (MAX_TOTAL_BYTES - totalBytesRead).coerceAtMost(MAX_ENTRY_BYTES)
                                val bytes = readBounded(zis, remainingBudget)
                                if (bytes != null) {
                                    totalBytesRead += bytes.size
                                    val decoded = decodeScaledSprite(bytes, MAX_SPRITE_DIM)
                                    if (decoded != null) {
                                        val outFile = File(packDir, "shime$frameIdx.png")
                                        FileOutputStream(outFile).use { fos ->
                                            decoded.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                        }
                                        decoded.recycle()
                                        importedCount++
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        }

        if (importedCount == 0) {
            packDir.deleteRecursively()
            return null
        }

        val meta = JSONObject().apply {
            put("name", rawName)
            put("count", importedCount)
        }
        File(packDir, "meta.json").writeText(meta.toString())

        val packId = "custom:$folder"
        val pack = getOrLoadPack(context, packId)
        return PackSummary(
            id = packId,
            displayName = rawName,
            isBuiltIn = false,
            frameCount = pack.frames.size,
            preview = pack.getFrame(1)
        )
    }

    private fun readBounded(zis: ZipInputStream, maxBytes: Int): ByteArray? {
        if (maxBytes <= 0) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Custom Shimeji"
    }

    private fun decodeScaledSprite(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val scale = min(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height).coerceAtMost(1f)
        if (scale < 1f) {
            val scaled = bmp.scale(
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1)
            )
            bmp.recycle()
            return scaled
        }
        return bmp
    }

    // -------------------------------------------------------------------------
    // Original 128x128 Procedural 2D Mascots (Zero External Copyright Assets)
    // -------------------------------------------------------------------------

    private enum class Pose {
        IDLE, WALK_A, WALK_B, FALL, DRAG, SIT, CLIMB_A, CLIMB_B, SQUAT, RUN, CEILING_A, CEILING_B, HAPPY, SLEEP
    }

    private fun renderBuiltInMascot(mascot: BuiltInMascot): Map<Int, Bitmap> {
        val map = listOf(
            Pose.IDLE to 1,
            Pose.WALK_A to 2,
            Pose.WALK_B to 3,
            Pose.FALL to 4,
            Pose.DRAG to 5,
            Pose.SIT to 11,
            Pose.CLIMB_A to 12,
            Pose.CLIMB_B to 13,
            Pose.SQUAT to 18,
            Pose.RUN to 20,
            Pose.CEILING_A to 23,
            Pose.CEILING_B to 24,
            Pose.HAPPY to 30,
            Pose.SLEEP to 34
        )
        val result = mutableMapOf<Int, Bitmap>()
        for ((pose, frameIdx) in map) {
            val bmp = createBitmap(128, 128)
            val canvas = Canvas(bmp)
            when (mascot) {
                BuiltInMascot.AOI -> drawAoiCat(canvas, pose)
                BuiltInMascot.KUMO -> drawKumoFox(canvas, pose)
                BuiltInMascot.MAME -> drawMameFrog(canvas, pose)
                BuiltInMascot.HOSHI -> drawHoshiGhost(canvas, pose)
            }
            result[frameIdx] = bmp
        }
        return result
    }

    private fun drawAoiCat(c: Canvas, pose: Pose) {
        val bodyCol = "#A7F3D0".toColorInt()
        val earCol = "#34D399".toColorInt()
        val blushCol = "#F472B6".toColorInt()
        val ink = "#0F172A".toColorInt()

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bodyCol }
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = earCol }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        c.save()
        applyPoseTransform(c, pose)

        val tailShift = if (pose == Pose.WALK_A || pose == Pose.HAPPY) -10f else 8f
        val tail = Path().apply {
            moveTo(86f, 90f)
            quadTo(116f, 82f + tailShift, 108f, 54f + tailShift)
        }
        c.drawPath(tail, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = earCol
            style = Paint.Style.STROKE
            strokeWidth = 9f
            strokeCap = Paint.Cap.ROUND
        })

        val leftEar = Path().apply { moveTo(36f, 48f); lineTo(32f, 20f); lineTo(55f, 36f); close() }
        val rightEar = Path().apply { moveTo(92f, 48f); lineTo(96f, 20f); lineTo(73f, 36f); close() }
        c.drawPath(leftEar, accent); c.drawPath(leftEar, stroke)
        c.drawPath(rightEar, accent); c.drawPath(rightEar, stroke)

        val body = RectF(32f, 34f, 96f, 102f)
        c.drawRoundRect(body, 30f, 30f, fill)
        c.drawRoundRect(body, 30f, 30f, stroke)

        val step = if (pose == Pose.WALK_A) 5f else if (pose == Pose.WALK_B) -5f else 0f
        c.drawOval(RectF(40f, 94f + step, 56f, 106f + step), fill)
        c.drawOval(RectF(72f, 94f - step, 88f, 106f - step), fill)

        drawStandardFace(c, pose, ink, blushCol, 48f, 80f, 60f)
        if (pose == Pose.HAPPY) drawMiniSparkle(c, 98f, 24f, "#F472B6".toColorInt())
        c.restore()
    }

    private fun drawKumoFox(c: Canvas, pose: Pose) {
        val fur = "#FDBA74".toColorInt()
        val cream = "#FFF7ED".toColorInt()
        val ink = "#29180D".toColorInt()
        val blush = "#FB7185".toColorInt()

        val furPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fur }
        val creamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cream }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        c.save()
        applyPoseTransform(c, pose)

        // Fluffy tail
        val wag = if (pose == Pose.WALK_A || pose == Pose.RUN) -8f else 6f
        c.drawOval(RectF(80f, 66f + wag, 114f, 96f + wag), furPaint)
        c.drawOval(RectF(96f, 68f + wag, 114f, 86f + wag), creamPaint)

        // Fox ears
        val lEar = Path().apply { moveTo(36f, 46f); lineTo(28f, 18f); lineTo(56f, 34f); close() }
        val rEar = Path().apply { moveTo(92f, 46f); lineTo(100f, 18f); lineTo(72f, 34f); close() }
        c.drawPath(lEar, furPaint); c.drawPath(lEar, stroke)
        c.drawPath(rEar, furPaint); c.drawPath(rEar, stroke)

        val body = RectF(32f, 34f, 96f, 102f)
        c.drawRoundRect(body, 28f, 28f, furPaint)
        c.drawOval(RectF(42f, 68f, 86f, 100f), creamPaint)
        c.drawRoundRect(body, 28f, 28f, stroke)

        drawStandardFace(c, pose, ink, blush, 49f, 79f, 58f)
        if (pose == Pose.HAPPY) drawMiniSparkle(c, 98f, 24f, "#F59E0B".toColorInt())
        c.restore()
    }

    private fun drawMameFrog(c: Canvas, pose: Pose) {
        val green = "#86EFAC".toColorInt()
        val belly = "#ECFCCB".toColorInt()
        val ink = "#14532D".toColorInt()
        val blush = "#FDA4AF".toColorInt()

        val greenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = green }
        val bellyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = belly }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        c.save()
        applyPoseTransform(c, pose)

        // Top eye bumps
        c.drawCircle(46f, 38f, 13f, greenPaint); c.drawCircle(46f, 38f, 13f, stroke)
        c.drawCircle(82f, 38f, 13f, greenPaint); c.drawCircle(82f, 38f, 13f, stroke)

        val body = RectF(28f, 38f, 100f, 102f)
        c.drawRoundRect(body, 32f, 30f, greenPaint)
        c.drawOval(RectF(42f, 68f, 86f, 98f), bellyPaint)
        c.drawRoundRect(body, 32f, 30f, stroke)

        drawStandardFace(c, pose, ink, blush, 46f, 82f, 40f)
        if (pose == Pose.HAPPY) drawMiniSparkle(c, 100f, 24f, "#22C55E".toColorInt())
        c.restore()
    }

    private fun drawHoshiGhost(c: Canvas, pose: Pose) {
        val bodyCol = "#E0E7FF".toColorInt()
        val shadeCol = "#C7D2FE".toColorInt()
        val ink = "#1E1B4B".toColorInt()
        val blush = "#F9A8D4".toColorInt()

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bodyCol }
        val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shadeCol }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        c.save()
        applyPoseTransform(c, pose)

        val flick = when (pose) {
            Pose.WALK_A, Pose.RUN -> 7f
            Pose.WALK_B -> -5f
            else -> 3f
        }
        val path = Path().apply {
            moveTo(30f, 58f)
            cubicTo(30f, 24f, 98f, 24f, 98f, 58f)
            lineTo(98f + flick, 94f)
            cubicTo(94f + flick, 104f, 82f, 104f, 76f, 96f)
            cubicTo(70f, 88f, 64f, 104f, 58f, 98f)
            cubicTo(50f, 90f, 42f, 104f, 34f, 96f)
            cubicTo(30f, 90f, 30f, 80f, 30f, 58f)
            close()
        }
        c.drawPath(path, fill)
        c.save()
        c.clipPath(path)
        c.drawCircle(92f, 82f, 34f, shade)
        c.restore()
        c.drawPath(path, stroke)

        drawStandardFace(c, pose, ink, blush, 49f, 79f, 56f)
        if (pose == Pose.HAPPY) drawMiniSparkle(c, 96f, 22f, "#FACC15".toColorInt())
        c.restore()
    }

    private fun drawStandardFace(
        c: Canvas,
        pose: Pose,
        ink: Int,
        blush: Int,
        leftEyeX: Float,
        rightEyeX: Float,
        eyeY: Float
    ) {
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            style = Paint.Style.STROKE
            strokeWidth = 3.8f
            strokeCap = Paint.Cap.ROUND
        }
        val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = blush
            alpha = 155
        }

        c.drawOval(RectF(leftEyeX - 10f, eyeY + 8f, leftEyeX + 3f, eyeY + 15f), blushPaint)
        c.drawOval(RectF(rightEyeX - 3f, eyeY + 8f, rightEyeX + 10f, eyeY + 15f), blushPaint)

        when (pose) {
            Pose.SLEEP -> {
                c.drawArc(RectF(leftEyeX - 6f, eyeY - 3f, leftEyeX + 6f, eyeY + 5f), 0f, 180f, false, linePaint)
                c.drawArc(RectF(rightEyeX - 6f, eyeY - 3f, rightEyeX + 6f, eyeY + 5f), 0f, 180f, false, linePaint)
            }
            Pose.HAPPY -> {
                c.drawArc(RectF(leftEyeX - 6f, eyeY - 5f, leftEyeX + 6f, eyeY + 5f), 180f, 180f, false, linePaint)
                c.drawArc(RectF(rightEyeX - 6f, eyeY - 5f, rightEyeX + 6f, eyeY + 5f), 180f, 180f, false, linePaint)
            }
            else -> {
                c.drawCircle(leftEyeX, eyeY, 5.2f, eyePaint)
                c.drawCircle(rightEyeX, eyeY, 5.2f, eyePaint)
                val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                c.drawCircle(leftEyeX - 1.8f, eyeY - 1.8f, 1.8f, highlight)
                c.drawCircle(rightEyeX - 1.8f, eyeY - 1.8f, 1.8f, highlight)
            }
        }

        val midX = (leftEyeX + rightEyeX) / 2f
        c.drawArc(RectF(midX - 6f, eyeY + 6f, midX + 6f, eyeY + 16f), 15f, 150f, false, linePaint)
    }

    private fun applyPoseTransform(c: Canvas, pose: Pose) {
        when (pose) {
            Pose.CLIMB_A -> {
                c.rotate(90f, 64f, 64f)
                c.translate(0f, -5f)
            }
            Pose.CLIMB_B -> {
                c.rotate(90f, 64f, 64f)
                c.translate(0f, 5f)
            }
            Pose.CEILING_A -> {
                c.rotate(180f, 64f, 64f)
                c.translate(-4f, 0f)
            }
            Pose.CEILING_B -> {
                c.rotate(180f, 64f, 64f)
                c.translate(4f, 0f)
            }
            Pose.RUN -> c.rotate(-8f, 64f, 64f)
            Pose.SQUAT -> c.scale(1.12f, 0.88f, 64f, 102f)
            else -> Unit
        }
    }

    private fun drawMiniSparkle(c: Canvas, cx: Float, cy: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val star = Path().apply {
            moveTo(cx, cy - 9f)
            lineTo(cx + 3f, cy - 3f)
            lineTo(cx + 9f, cy)
            lineTo(cx + 3f, cy + 3f)
            lineTo(cx, cy + 9f)
            lineTo(cx - 3f, cy + 3f)
            lineTo(cx - 9f, cy)
            lineTo(cx - 3f, cy - 3f)
            close()
        }
        c.drawPath(star, p)
    }
}
