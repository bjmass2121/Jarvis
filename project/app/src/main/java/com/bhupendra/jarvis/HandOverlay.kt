package com.bhupendra.jarvis

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A pointing-hand icon over every app (accessibility overlay, no extra permission). It travels to the exact spot
 * on a slightly curved, human-like path with a smooth fast-slow-fast speed, leans into the move, presses down and
 * lifts. Callers on a background thread wait until the fingertip arrives, so the tap lands exactly when the hand does.
 */
class HandOverlay(private val svc: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private var view: HandView? = null
    private val hideTask = Runnable { fade() }

    /** Queues a hand path without delaying the real gesture. The hand snaps to the
     * gesture start, then follows the same straight path and duration as Android's stroke. */
    fun follow(sx: Float, sy: Float, ex: Float, ey: Float, duration: Long) {
        if (!Prefs.showHand) return
        val latch = CountDownLatch(1)
        val job = Runnable {
            try {
                val v = view ?: create() ?: return@Runnable
                main.removeCallbacks(hideTask)
                v.snapTo(sx, sy)
                v.dragTo(ex, ey, duration)
                main.postDelayed(hideTask, duration + 900L)
            } catch (_: Exception) { }
            finally { latch.countDown() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) job.run() else {
            main.post(job)
            // Ensure the fingertip is positioned and animation has started before
            // AccessibilityService dispatches the matching system gesture.
            try { latch.await(250, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { }
        }
    }

    /** Moves the hand to (tx,ty). On a worker thread this returns once the hand has arrived (max ~0.45 s). */
    fun approach(tx: Float, ty: Float, wait: Boolean = true) {
        if (!Prefs.showHand) return
        val onMain = Looper.myLooper() == Looper.getMainLooper()
        val latch = CountDownLatch(1)
        val job = Runnable {
            try {
                val v = view ?: create()
                if (v == null) latch.countDown()
                else { main.removeCallbacks(hideTask); v.glide(tx, ty) { latch.countDown() }; main.postDelayed(hideTask, 1000) }
            } catch (_: Exception) { latch.countDown() }
        }
        if (onMain) job.run() else { main.post(job); if (wait) { try { latch.await(420, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { } } }
    }

    /** The hand drags to (ex,ey) over dur ms, in step with a swipe gesture. Call after approach(). */
    /** Start the overlay animation before the matching system gesture is dispatched. */
    fun drag(ex: Float, ey: Float, dur: Long) {
        if (!Prefs.showHand) return
        val latch = CountDownLatch(1)
        main.post {
            try {
                val v = view
                if (v != null) {
                    main.removeCallbacks(hideTask)
                    v.dragTo(ex, ey, dur)
                    main.postDelayed(hideTask, dur + 900)
                }
            } catch (_: Exception) { }
            finally { latch.countDown() }
        }
        try { latch.await(250, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { }
    }

    /** Shows a short caption next to the hand (TAP, SCROLL DOWN, SWIPE LEFT, TYPING, BACK ...). */
    fun label(text: String) {
        if (!Prefs.showHand) return
        main.post {
            try { val v = view ?: create() ?: return@post; main.removeCallbacks(hideTask); v.alpha = 1f; v.setLabel(text); main.postDelayed(hideTask, 1300) } catch (_: Exception) { }
        }
    }

    private fun create(): HandView? {
        val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        val v = HandView(svc)
        return try { wm.addView(v, lp); view = v; v } catch (_: Exception) { null }
    }

    private fun fade() {
        val v = view ?: return
        v.animate().alpha(0f).translationY(22f * v.resources.displayMetrics.density).setDuration(240).withEndAction { remove() }.start()
    }

    fun remove() {
        main.removeCallbacks(hideTask)
        val v = view ?: return
        view = null
        try { (svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } catch (_: Exception) { }
    }

    private class HandView(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private var px = -1f; private var py = -1f
        private var ripple = -1f
        private var scale = 1f
        private var tilt = -12f
        private var pressDy = 0f
        private val loc = IntArray(2)
        private var move: ValueAnimator? = null
        private var pendingArrive: (() -> Unit)? = null
        private val rnd = java.util.Random()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B1B3A.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f * d; strokeJoin = Paint.Join.ROUND }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = 0xFF5FE3FF.toInt() }
        private val hand = buildHand()
        private var labelText = ""
        private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE60B1B3A.toInt(); style = Paint.Style.FILL }
        private val labelTx = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 12f * d; typeface = android.graphics.Typeface.DEFAULT_BOLD }

        fun setLabel(t: String) { labelText = t; invalidate(); postDelayed({ if (labelText == t) { labelText = ""; invalidate() } }, 1100) }

        private fun drawLabel(c: Canvas, x: Float, y: Float) {
            if (labelText.isEmpty()) return
            val pad = 8f * d; val tw = labelTx.measureText(labelText); val th = 18f * d
            var lx = if (x >= 0f) x + 20f * d else (width - tw) / 2f - pad
            var ly = if (y >= 0f) y - 48f * d else 110f * d
            lx = lx.coerceIn(6f * d, (width - tw - 2 * pad - 6f * d).coerceAtLeast(6f * d))
            ly = ly.coerceAtLeast(36f * d)
            c.drawRoundRect(RectF(lx, ly - th, lx + tw + 2 * pad, ly + 6f * d), 9f * d, 9f * d, labelBg)
            c.drawText(labelText, lx + pad, ly, labelTx)
        }

        private fun buildHand(): Path {
            fun r(l: Float, t: Float, rr: Float, b: Float, rad: Float) = Path().apply { addRoundRect(RectF(l * d, t * d, rr * d, b * d), rad * d, rad * d, Path.Direction.CW) }
            val p = r(-5f, 0f, 5f, 28f, 5f)
            for (part in listOf(r(5f, 10f, 13f, 30f, 4f), r(12f, 14f, 20f, 32f, 4f), r(19f, 19f, 26f, 34f, 3.5f), r(-6f, 24f, 26f, 52f, 9f), r(-17f, 28f, -5f, 42f, 5f)))
                p.op(part, Path.Op.UNION)
            return p
        }

        private fun smooth(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * x * (x * (x * 6f - 15f) + 10f) }

        fun glide(tx: Float, ty: Float, arrive: () -> Unit) {
            val old = pendingArrive; pendingArrive = null
            move?.cancel(); old?.invoke()
            translationY = 0f
            val first = px < 0f || alpha < 0.5f
            val sx = if (first) tx + 90f * d else px
            val sy = if (first) ty + 150f * d else py
            if (first) { alpha = 0f; animate().alpha(1f).setDuration(70).start() } else alpha = 1f
            val dx = tx - sx; val dy = ty - sy
            val dist = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
            val dur = (70 + dist / d * 0.20f).toLong().coerceIn(90, 230)
            val off = if (dist < 6f * d) 0f else dist * 0.16f * (if (rnd.nextBoolean()) 1f else -1f)
            val cx = (sx + tx) / 2f + (-dy / dist) * off
            val cy = (sy + ty) / 2f + (dx / dist) * off
            val lean = if (dx >= 0) 1f else -1f
            pendingArrive = arrive
            move = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = dur
                addUpdateListener { a ->
                    val f = smooth(a.animatedValue as Float); val g = 1f - f
                    px = g * g * sx + 2f * g * f * cx + f * f * tx
                    py = g * g * sy + 2f * g * f * cy + f * f * ty
                    tilt = -12f + 12f * Math.sin(Math.PI * f).toFloat() * lean
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(a: Animator) { cancelled = true }
                    override fun onAnimationEnd(a: Animator) {
                        if (cancelled) return
                        val cb = pendingArrive; pendingArrive = null
                        cb?.invoke(); press()
                    }
                })
                start()
            }
        }

        private fun press() {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    ripple = f
                    val k = if (f < 0.3f) f / 0.3f else 1f - (f - 0.3f) / 0.7f
                    scale = 1f - 0.15f * k; pressDy = 3f * d * k
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { ripple = -1f; scale = 1f; pressDy = 0f; invalidate() } })
                start()
            }
        }

        fun snapTo(x: Float, y: Float) {
            move?.cancel()
            pendingArrive = null
            px = x; py = y; scale = 1f; pressDy = 0f; translationY = 0f; alpha = 1f
            invalidate()
        }

        fun dragTo(ex: Float, ey: Float, dur: Long) {
            move?.cancel()
            val sx = px; val sy = py
            scale = 0.9f
            move = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = dur.coerceAtLeast(80)
                // Android's dispatched gesture follows a linear path; use the same
                // interpolation so the visual fingertip does not drift ahead/behind.
                addUpdateListener { a -> val f = a.animatedValue as Float; px = sx + (ex - sx) * f; py = sy + (ey - sy) * f; invalidate() }
                addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { scale = 1f; invalidate() } })
                start()
            }
        }

        override fun onDraw(c: Canvas) {
            getLocationOnScreen(loc)
            if (px < 0f) { drawLabel(c, -1f, -1f); return }
            val x = px - loc[0]; val y = py - loc[1]
            if (ripple >= 0f) {
                glow.color = (((1f - ripple) * 110).toInt() shl 24) or 0x005FE3FF
                ring.alpha = ((1f - ripple) * 255).toInt()
                val rad = (8f + 30f * ripple) * d
                c.drawCircle(x, y, rad, glow); c.drawCircle(x, y, rad, ring)
            }
            glow.color = 0x555FE3FF; c.drawCircle(x, y, 8f * d, glow)
            c.save(); c.translate(x, y + pressDy); c.rotate(tilt); c.scale(scale, scale)
            c.drawPath(hand, fill); c.drawPath(hand, edge)
            c.restore()
            drawLabel(c, x, y)
        }
    }
}
