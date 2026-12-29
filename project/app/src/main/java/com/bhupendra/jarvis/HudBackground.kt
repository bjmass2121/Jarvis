package com.bhupendra.jarvis

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/** Deep-space backdrop: nebula glow, twinkling stars, a faint scan beam. Pauses when hidden. */
class HudBackground(c: Context) : View(c) {
    private val t0 = System.currentTimeMillis()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val N = 90
    private val px = FloatArray(N); private val py = FloatArray(N); private val ps = FloatArray(N); private val pz = FloatArray(N)
    private var nebulaA: RadialGradient? = null
    private var nebulaB: RadialGradient? = null
    private var nebulaC: RadialGradient? = null
    private var vignette: RadialGradient? = null
    private var base: LinearGradient? = null
    private var running = false

    init {
        val r = Random(9)
        for (i in 0 until N) { px[i] = r.nextFloat(); py[i] = r.nextFloat(); ps[i] = 0.004f + r.nextFloat() * 0.012f; pz[i] = 0.5f + r.nextFloat() * 1.5f }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        base = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(Color.rgb(3, 6, 28), Color.rgb(8, 10, 46), Color.rgb(4, 7, 30)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        nebulaA = RadialGradient(w * 0.15f, h * 0.30f, w * 0.75f, intArrayOf(Color.argb(95, 120, 50, 220), Color.argb(30, 70, 40, 170), Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        nebulaB = RadialGradient(w * 0.88f, h * 0.20f, w * 0.7f, intArrayOf(Color.argb(95, 30, 120, 255), Color.argb(30, 30, 70, 200), Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        nebulaC = RadialGradient(w * 0.5f, h * 0.85f, w * 0.9f, intArrayOf(Color.argb(80, 70, 40, 200), Color.argb(26, 40, 40, 150), Color.TRANSPARENT), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        vignette = RadialGradient(w / 2f, h * 0.5f, h * 0.78f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(170, 1, 3, 14)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    override fun onVisibilityChanged(v: View, vis: Int) { super.onVisibilityChanged(v, vis); running = vis == VISIBLE && isAttachedToWindow; if (running) invalidate() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val d = resources.displayMetrics.density
        val t = (System.currentTimeMillis() - t0) / 1000f
        p.shader = base; c.drawRect(0f, 0f, w, h, p)
        p.shader = nebulaA; c.drawRect(0f, 0f, w, h, p)
        p.shader = nebulaB; c.drawRect(0f, 0f, w, h, p)
        p.shader = nebulaC; c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        for (i in 0 until N) {
            val y = ((py[i] - t * ps[i]) % 1f + 1f) % 1f
            val a = (50 + 170 * (0.5f + 0.5f * sin(t * 1.4f * pz[i] + i * 1.7f))).toInt()
            p.color = Color.argb(a, 170, 220, 255)
            c.drawCircle(px[i] * w, y * h, pz[i] * d * 0.9f, p)
        }
        p.shader = vignette; c.drawRect(0f, 0f, w, h, p); p.shader = null
        if (running) postInvalidateDelayed(66L)
    }
}
