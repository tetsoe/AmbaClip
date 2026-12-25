package com.ambaclip

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** Bingkai 9:16 di atas thumbnail; bagian yang terbuang digelapkan. */
class CropView(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var position = 50
        set(v) { field = v; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val crop = minOf(w, h * 9 / 16)
        val left = (w - crop) * position / 100f
        paint.style = Paint.Style.FILL
        paint.color = 0xB3000000.toInt()
        canvas.drawRect(0f, 0f, left, h, paint)
        canvas.drawRect(left + crop, 0f, w, h, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3 * resources.displayMetrics.density
        paint.color = 0xFF8B5CF6.toInt()
        val edge = paint.strokeWidth / 2
        canvas.drawRect(left + edge, edge, left + crop - edge, h - edge, paint)
    }
}
