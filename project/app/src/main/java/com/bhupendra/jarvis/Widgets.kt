package com.bhupendra.jarvis

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Hex badge with a gold crown and the BJ monogram. */
class BadgeView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hex = Path()
    private val crown = Path()

    private fun hexPath(cx: Float, cy: Float, r: Float) {
        hex.reset()
        for (i in 0 until 6) {
            val a = (PI / 3.0 * i - PI / 2.0).toFloat()
            val x = cx + r * cos(a); val y = cy + r * sin(a)
            if (i == 0) hex.moveTo(x, y) else hex.lineTo(x, y)
        }
        hex.close()
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) / 2f * 0.93f
        val d = resources.displayMetrics.density
        val edge = LinearGradient(0f, 0f, w, h, intArrayOf(Color.rgb(90, 220, 255), Color.rgb(170, 90, 255), Color.rgb(90, 220, 255)), null, Shader.TileMode.CLAMP)
        hexPath(cx, cy, r)
        p.style = Paint.Style.FILL; p.shader = RadialGradient(cx, cy, r, intArrayOf(Color.rgb(30, 22, 80), Color.rgb(8, 8, 36)), null, Shader.TileMode.CLAMP)
        cv.drawPath(hex, p)
        p.style = Paint.Style.STROKE; p.shader = edge
        p.strokeWidth = 7f * d; p.alpha = 50; cv.drawPath(hex, p)
        p.strokeWidth = 2.4f * d; p.alpha = 255; cv.drawPath(hex, p)
        hexPath(cx, cy, r * 0.82f)
        p.strokeWidth = 1f * d; p.alpha = 150; cv.drawPath(hex, p)
        p.shader = null

        val gold = LinearGradient(0f, cy - r * 0.6f, 0f, cy + r * 0.5f, intArrayOf(Color.rgb(255, 232, 140), Color.rgb(255, 176, 40), Color.rgb(190, 110, 20)), null, Shader.TileMode.CLAMP)
        val top = cy - r * 0.62f
        crown.reset()
        crown.moveTo(cx - r * 0.30f, top + r * 0.26f); crown.lineTo(cx - r * 0.34f, top)
        crown.lineTo(cx - r * 0.13f, top + r * 0.14f); crown.lineTo(cx, top - r * 0.08f)
        crown.lineTo(cx + r * 0.13f, top + r * 0.14f); crown.lineTo(cx + r * 0.34f, top)
        crown.lineTo(cx + r * 0.30f, top + r * 0.26f); crown.close()
        p.style = Paint.Style.FILL; p.shader = gold; cv.drawPath(crown, p)

        p.shader = gold
        p.textSize = r * 0.98f; p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
        p.textAlign = Paint.Align.CENTER
        cv.drawText("BJ", cx, cy + r * 0.52f, p)
        p.shader = null

        p.style = Paint.Style.STROKE; p.strokeWidth = 2f * d; p.shader = gold
        val rr = RectF(cx - r * 0.78f, cy - r * 0.2f, cx + r * 0.78f, cy + r * 0.92f)
        cv.drawArc(rr, 120f, 40f, false, p)
        cv.drawArc(rr, 20f, 40f, false, p)
        p.shader = null
    }
}

/** Animated sound bars that follow the microphone level and the Jarvis state. */
class EqualizerView(c: Context, private val mirror: Boolean) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = System.currentTimeMillis()
    private var running = false
    private val rect = RectF()

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val t = (System.currentTimeMillis() - t0) / 1000f
        val n = 9
        val w = width.toFloat(); val h = height.toFloat()
        val slot = w / n
        val level = if (Bus.state == JState.LISTENING) CommandEar.level.coerceIn(0f, 10f) / 10f else 0f
        val energy = when (Bus.state) {
            JState.LISTENING -> 0.3f + 0.7f * level
            JState.SPEAKING -> 0.7f
            JState.THINKING -> 0.5f
            JState.WAITING -> 0.28f
            else -> 0.12f
        }
        val col = when (Bus.state) {
            JState.LISTENING -> Color.rgb(70, 255, 190)
            JState.THINKING -> Color.rgb(255, 176, 64)
            JState.SPEAKING -> Color.rgb(180, 120, 255)
            else -> Color.rgb(60, 200, 255)
        }
        for (i in 0 until n) {
            val k = if (mirror) n - 1 - i else i
            val base = 0.25f + 0.75f * (k + 1) / n
            val wave = 0.5f + 0.5f * sin(t * (3f + energy * 5f) + k * 0.9f)
            val bh = h * (0.12f + base * energy * (0.35f + 0.65f * wave)).coerceAtMost(1f)
            val x = i * slot + slot * 0.18f
            rect.set(x, (h - bh) / 2f, x + slot * 0.55f, (h + bh) / 2f)
            p.color = col; p.alpha = (110 + 145 * wave).toInt().coerceIn(0, 255)
            cv.drawRoundRect(rect, slot * 0.25f, slot * 0.25f, p)
        }
        if (running) postInvalidateDelayed(60L)
    }
}

/** Glowing round avatar with a small robot face. */
class AvatarView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) / 2f * 0.94f
        val d = resources.displayMetrics.density
        val edge = LinearGradient(0f, 0f, w, h, intArrayOf(Color.rgb(90, 220, 255), Color.rgb(190, 90, 255), Color.rgb(90, 220, 255)), null, Shader.TileMode.CLAMP)
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(cx, cy, r, intArrayOf(Color.rgb(26, 40, 110), Color.rgb(6, 8, 30)), null, Shader.TileMode.CLAMP)
        cv.drawCircle(cx, cy, r, p)
        p.shader = LinearGradient(0f, cy - r * 0.5f, 0f, cy + r * 0.6f, intArrayOf(Color.rgb(90, 150, 255), Color.rgb(30, 50, 130)), null, Shader.TileMode.CLAMP)
        rect.set(cx - r * 0.50f, cy - r * 0.42f, cx + r * 0.50f, cy + r * 0.46f)
        cv.drawRoundRect(rect, r * 0.34f, r * 0.34f, p)
        p.shader = null
        p.color = Color.rgb(10, 14, 40)
        rect.set(cx - r * 0.38f, cy - r * 0.26f, cx + r * 0.38f, cy + r * 0.26f)
        cv.drawRoundRect(rect, r * 0.2f, r * 0.2f, p)
        p.color = Color.argb(70, 80, 230, 255)
        cv.drawCircle(cx - r * 0.17f, cy - r * 0.02f, r * 0.17f, p); cv.drawCircle(cx + r * 0.17f, cy - r * 0.02f, r * 0.17f, p)
        p.color = Color.rgb(110, 245, 255)
        cv.drawCircle(cx - r * 0.17f, cy - r * 0.02f, r * 0.09f, p); cv.drawCircle(cx + r * 0.17f, cy - r * 0.02f, r * 0.09f, p)
        p.style = Paint.Style.STROKE; p.shader = edge
        p.strokeWidth = 6f * d; p.alpha = 55; cv.drawCircle(cx, cy, r, p)
        p.strokeWidth = 2.2f * d; p.alpha = 255; cv.drawCircle(cx, cy, r, p)
        p.shader = null
    }
}
