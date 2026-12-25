package com.ambaclip

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Layar tunggu: cincin progres berputar, persentase, tahap, dan tips bergantian. */
class LoadingView(c: Context, onHide: () -> Unit, onCancel: () -> Unit) : LinearLayout(c) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val image = ImageView(c)
    private val ring = Ring(c)
    private val stage = text(18f, Color.WHITE)
    private val time = text(14f, Color.parseColor("#A6A1BF"))
    private val tip = text(14f, Color.parseColor("#B79CFF"))
    private val tips = listOf(
        "✂️ Snipping out the good part...",
        "🎬 Lining up every frame...",
        "📱 Tip: you can leave the app, we keep working.",
        "⚡ Tip: 480p finishes faster than 1080p.",
        "🍿 Almost movie time..."
    )

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        setBackgroundColor(Color.parseColor("#0E0D16"))
        setPadding(dp(24), dp(24), dp(24), dp(24))
        stage.typeface = Typeface.DEFAULT_BOLD
        addView(image, LayoutParams(dp(220), dp(124)))
        addView(ring, LayoutParams(dp(180), dp(180)).apply { topMargin = dp(24) })
        addView(stage)
        addView(time)
        addView(tip)
        fun pill(name: String, color: Int, onClick: () -> Unit) = text(16f, color).apply {
            text = name
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D1B2B"))
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener { onClick() }
        }
        val row = LinearLayout(c)
        row.addView(pill("Hide", Color.WHITE, onHide), LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
        row.addView(pill("Cancel", Color.parseColor("#FF8FA3"), onCancel), LayoutParams(0, -2, 1f))
        addView(row, LayoutParams(-1, -2).apply { topMargin = dp(24) })
    }

    private fun text(size: Float, color: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        setPadding(0, dp(6), 0, dp(6))
    }

    fun picture(d: Drawable?) {
        image.setImageDrawable(d)
        image.visibility = if (d == null) GONE else VISIBLE
    }

    fun update(name: String, progress: Float, seconds: Long) {
        ring.progress = progress
        stage.text = name
        time.text = "${clock(seconds.toInt())} elapsed"
        tip.text = tips[(seconds / 4 % tips.size).toInt()]
    }

    private inner class Ring(c: Context) : View(c) {
        var progress = 0f
        private var shown = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val box = RectF()

        override fun onDraw(canvas: Canvas) {
            val pad = dp(12).toFloat()
            box.set(pad, pad, width - pad, height - pad)
            // Angka dan cincin bergerak mulus, tidak meloncat
            shown = if (progress < shown) progress else shown + (progress - shown) * 0.12f
            val spin = SystemClock.uptimeMillis() % 1500 * 360f / 1500
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = dp(10).toFloat()
            paint.color = Color.parseColor("#2A2642")
            canvas.drawOval(box, paint)
            paint.color = Color.parseColor("#8B5CF6")
            if (progress > 0) canvas.drawArc(box, -90f, 360 * shown, false, paint)
            paint.strokeWidth = dp(4).toFloat()
            paint.color = Color.WHITE
            canvas.drawArc(box, spin, 40f, false, paint)
            paint.style = Paint.Style.FILL
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = dp(36).toFloat()
            val label = if (progress > 0) "${Math.round(shown * 100)}%" else "✂️"
            canvas.drawText(label, width / 2f, height / 2f + dp(12), paint)
            postInvalidateOnAnimation()
        }
    }
}
