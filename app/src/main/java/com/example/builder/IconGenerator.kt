package com.example.builder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.Base64
import com.example.model.IconPreset
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Generates adaptive foreground/background PNG layers and legacy mipmap PNG icons
 * (square and circular) so exported APKs display the project's custom icon on all Android launchers
 * without modifying resources.arsc IDs.
 */
object IconGenerator {

    private val DENSITIES = listOf(
        "mdpi" to 48,
        "hdpi" to 72,
        "xhdpi" to 96,
        "xxhdpi" to 144,
        "xxxhdpi" to 192
    )

    data class GeneratedIconSet(
        val adaptiveBgPng: ByteArray,
        val adaptiveFgPng: ByteArray,
        val legacySquarePngs: Map<String, ByteArray>,
        val legacyRoundPngs: Map<String, ByteArray>
    )

    fun generateIconSet(
        preset: IconPreset,
        accentHex: String,
        customPngBase64: String?
    ): GeneratedIconSet {
        val baseColor = parseColorSafe(accentHex, 0xFF0F766E.toInt())
        val darkerColor = darkenColor(baseColor, 0.72f)

        val bgBitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        Canvas(bgBitmap).apply {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 432f, 432f,
                    baseColor, darkerColor, Shader.TileMode.CLAMP
                )
            }
            drawRect(0f, 0f, 432f, 432f, paint)
        }

        val fgBitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        val fgCanvas = Canvas(fgBitmap)
        val customBitmap = if (preset == IconPreset.CUSTOM_PNG && !customPngBase64.isNullOrBlank()) {
            runCatching {
                val raw = Base64.decode(customPngBase64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(raw, 0, raw.size)
            }.getOrNull()
        } else {
            null
        }

        if (customBitmap != null) {
            val pad = 54f
            val dst = RectF(pad, pad, 432f - pad, 432f - pad)
            fgCanvas.drawBitmap(customBitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            customBitmap.recycle()
        } else {
            drawPresetForeground(fgCanvas, preset)
        }

        val composite = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        Canvas(composite).apply {
            drawBitmap(bgBitmap, 0f, 0f, null)
            drawBitmap(fgBitmap, 0f, 0f, null)
        }

        val legacySquare = mutableMapOf<String, ByteArray>()
        val legacyRound = mutableMapOf<String, ByteArray>()

        for ((density, sizePx) in DENSITIES) {
            val sq = Bitmap.createScaledBitmap(composite, sizePx, sizePx, true)
            legacySquare[density] = toPngBytes(sq)

            val round = maskToCircle(sq)
            legacyRound[density] = toPngBytes(round)
            round.recycle()
            sq.recycle()
        }

        val bgBytes = toPngBytes(bgBitmap)
        val fgBytes = toPngBytes(fgBitmap)
        bgBitmap.recycle()
        fgBitmap.recycle()
        composite.recycle()

        return GeneratedIconSet(
            adaptiveBgPng = bgBytes,
            adaptiveFgPng = fgBytes,
            legacySquarePngs = legacySquare,
            legacyRoundPngs = legacyRound
        )
    }

    private fun drawPresetForeground(canvas: Canvas, preset: IconPreset) {
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 26f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val softFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(56, 255, 255, 255)
            style = Paint.Style.FILL
        }

        when (preset) {
            IconPreset.STUDIO_CODE, IconPreset.CUSTOM_PNG -> {
                canvas.drawRoundRect(RectF(72f, 84f, 360f, 348f), 44f, 44f, softFillPaint)
                val left = Path().apply {
                    moveTo(164f, 156f)
                    lineTo(108f, 216f)
                    lineTo(164f, 276f)
                }
                val right = Path().apply {
                    moveTo(268f, 156f)
                    lineTo(324f, 216f)
                    lineTo(268f, 276f)
                }
                canvas.drawPath(left, strokePaint)
                canvas.drawPath(right, strokePaint)
                canvas.drawLine(234f, 138f, 198f, 294f, strokePaint)
            }
            IconPreset.FILE_MANAGER -> {
                val folder = Path().apply {
                    moveTo(86f, 132f)
                    lineTo(176f, 132f)
                    lineTo(206f, 166f)
                    lineTo(346f, 166f)
                    lineTo(346f, 316f)
                    lineTo(86f, 316f)
                    close()
                }
                canvas.drawPath(folder, softFillPaint)
                canvas.drawPath(folder, strokePaint)
                canvas.drawLine(134f, 232f, 298f, 232f, strokePaint)
                canvas.drawLine(134f, 274f, 244f, 274f, strokePaint)
            }
            IconPreset.TERMINAL -> {
                canvas.drawRoundRect(RectF(80f, 100f, 352f, 332f), 36f, 36f, softFillPaint)
                canvas.drawRoundRect(RectF(80f, 100f, 352f, 332f), 36f, 36f, strokePaint)
                val prompt = Path().apply {
                    moveTo(132f, 174f)
                    lineTo(186f, 216f)
                    lineTo(132f, 258f)
                }
                canvas.drawPath(prompt, strokePaint)
                canvas.drawLine(212f, 260f, 294f, 260f, strokePaint)
            }
            IconPreset.GLOBE -> {
                canvas.drawCircle(216f, 216f, 120f, softFillPaint)
                canvas.drawCircle(216f, 216f, 120f, strokePaint)
                canvas.drawOval(RectF(156f, 96f, 276f, 336f), strokePaint)
                canvas.drawLine(96f, 216f, 336f, 216f, strokePaint)
                canvas.drawLine(116f, 158f, 316f, 158f, strokePaint)
                canvas.drawLine(116f, 274f, 316f, 274f, strokePaint)
            }
            IconPreset.BOLT -> {
                val bolt = Path().apply {
                    moveTo(240f, 84f)
                    lineTo(130f, 234f)
                    lineTo(212f, 234f)
                    lineTo(190f, 348f)
                    lineTo(306f, 194f)
                    lineTo(222f, 194f)
                    close()
                }
                canvas.drawPath(bolt, fillPaint)
            }
        }
    }

    private fun maskToCircle(source: Bitmap): Bitmap {
        val size = min(source.width, source.height)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = size / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(source, Rect(0, 0, size, size), Rect(0, 0, size, size), paint)
        return out
    }

    private fun toPngBytes(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int = runCatching {
        Color.parseColor(hex.trim())
    }.getOrDefault(fallback)

    private fun darkenColor(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(255, r, g, b)
    }
}
