package com.shimejifree.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/**
 * Hardware-accelerated View rendering a single Shimeji mascot sprite frame.
 */
class MascotView(context: Context) : View(context) {

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val destRect = RectF()

    var currentBitmap: Bitmap? = null
    var facingRight: Boolean = true
    var dangleAngle: Float = 0f
    var squashX: Float = 1f
    var squashY: Float = 1f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = currentBitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return

        canvas.save()
        val cx = width * 0.5f
        val bottomY = height.toFloat()

        if (dangleAngle != 0f) {
            canvas.rotate(dangleAngle, cx, height * 0.25f)
        }
        if (squashX != 1f || squashY != 1f) {
            canvas.scale(squashX, squashY, cx, bottomY)
        }
        if (facingRight) {
            canvas.scale(-1f, 1f, cx, height * 0.5f)
        }

        val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val drawW = bmp.width * scale
        val drawH = bmp.height * scale
        val left = (width - drawW) * 0.5f
        val top = height - drawH

        destRect.set(left, top, left + drawW, top + drawH)
        canvas.drawBitmap(bmp, null, destRect, drawPaint)
        canvas.restore()
    }
}
