package com.ambaclip

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class Step(val title: String, val text: String, val target: View, val done: (() -> Boolean)? = null)

/** Tutorial interaktif: menyorot bagian asli layar, dan bagian itu tetap bisa disentuh. */
class Coach(c: Context, private val scroll: ScrollView, private val steps: List<Step>,
            private val finished: () -> Unit) : FrameLayout(c) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val hole = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var index = 0
    private var wasDone = false
    private var advancing = false
    private val goal = RectF()
    private val path = Path()
    private var lastFrame = 0L
    private val title = text(19f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
    private val body = text(15f, Color.parseColor("#D8D4EC"))
    private val next = text(16f, Color.parseColor("#B79CFF")).apply { typeface = Typeface.DEFAULT_BOLD }
    private val back = text(16f, Color.parseColor("#A6A1BF"))
    private val card = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        setPadding(dp(20), dp(16), dp(20), dp(8))
        background = GradientDrawable().apply { setColor(Color.parseColor("#2A2642")); cornerRadius = dp(12).toFloat() }
    }

    private val watch = object : Runnable {
        override fun run() {
            val done = steps[index].done?.invoke() == true
            if (done && !wasDone && !advancing) {
                advancing = true
                title.text = "✓ Nice!"
                postDelayed({ show(index + 1) }, 900)
            }
            wasDone = done
            postDelayed(this, 100)
        }
    }

    /** Jalan tiap frame: sorotan dan kartu meluncur halus ke posisi baru. */
    private val frame = object : Runnable {
        override fun run() {
            locate()
            postOnAnimation(this)
        }
    }

    init {
        setWillNotDraw(false)
        val skip = text(15f, Color.parseColor("#A6A1BF")).apply { text = "Skip"; setOnClickListener { close() } }
        back.text = "Back"
        back.setPadding(0, dp(8), dp(24), dp(8))
        back.setOnClickListener { if (!advancing) show(index - 1) }
        next.setOnClickListener { if (!advancing) show(index + 1) }
        val row = LinearLayout(c)
        row.addView(skip)
        row.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(back)
        row.addView(next)
        card.addView(title)
        card.addView(body)
        card.addView(row)
        addView(card, LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(16), 0, dp(16), 0) })
        show(0)
        post(watch)
        postOnAnimation(frame)
    }

    private fun text(size: Float, color: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun show(i: Int) {
        if (parent == null && i > 0) return
        if (i >= steps.size) { close(); return }
        index = i
        advancing = false
        val step = steps[i]
        wasDone = step.done?.invoke() == true
        title.text = "${i + 1}/${steps.size}  ${step.title}"
        body.text = step.text
        card.alpha = 0.3f
        card.animate().alpha(1f).setDuration(220)
        next.text = if (i == steps.size - 1) "Finish" else "Next"
        back.visibility = if (i == 0) View.INVISIBLE else View.VISIBLE
        scroll.post {
            val r = Rect(0, 0, step.target.width, step.target.height)
            scroll.offsetDescendantRectToMyCoords(step.target, r)
            // offset memberi koordinat isi ScrollView
            scroll.smoothScrollTo(0, maxOf(0, r.top - dp(40)))
        }
    }

    private fun locate() {
        val target = steps[index].target
        val a = IntArray(2)
        val b = IntArray(2)
        target.getLocationInWindow(a)
        getLocationInWindow(b)
        val x = (a[0] - b[0]).toFloat()
        val y = (a[1] - b[1]).toFloat()
        val pad = dp(6)
        goal.set(x - pad, y - pad, x + target.width + pad, y + target.height + pad)
        val now = android.os.SystemClock.uptimeMillis()
        val t = if (hole.isEmpty) 1f else 1f - kotlin.math.exp(-(now - lastFrame).coerceAtMost(64) / 70f)
        lastFrame = now
        hole.set(hole.left + (goal.left - hole.left) * t, hole.top + (goal.top - hole.top) * t,
            hole.right + (goal.right - hole.right) * t, hole.bottom + (goal.bottom - hole.bottom) * t)
        // Kartu menempel di bawah sorotan; kalau tidak muat, di atasnya
        val gap = dp(12)
        val below = hole.bottom + gap
        val y2 = if (below + card.height <= height - gap) below else hole.top - gap - card.height
        card.translationY = y2.coerceIn(gap.toFloat(), maxOf(gap, height - card.height - gap).toFloat())
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        path.apply {
            reset()
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            addRoundRect(hole, dp(10).toFloat(), dp(10).toFloat(), Path.Direction.CW)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xC8000000.toInt()
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2).toFloat()
        paint.color = Color.parseColor("#8B5CF6")
        canvas.drawRoundRect(hole, dp(10).toFloat(), dp(10).toFloat(), paint)
    }

    // Sentuhan di dalam sorotan diteruskan ke tombol aslinya
    override fun onTouchEvent(e: MotionEvent): Boolean = !hole.contains(e.x, e.y)

    fun close() {
        removeCallbacks(watch)
        removeCallbacks(frame)
        val p = parent as? FrameLayout ?: return
        p.removeView(this)
        finished()
    }
}
