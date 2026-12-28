package com.bhupendra.jarvis

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

object Ui {
    const val BG = 0xFF040818.toInt()
    const val PANEL = 0xB3071030.toInt()
    const val CYAN = 0xFF3D9BFF.toInt()
    const val NEON = 0xFF5FE3FF.toInt()
    const val PURPLE = 0xFF8A4DFF.toInt()
    const val GOLD = 0xFFFFB347.toInt()
    const val TEXT = 0xFFEAF2FF.toInt()
    const val DIM = 0xFF9DB0D6.toInt()
    const val GOOD = 0xFF50FFB4.toInt()
    const val BAD = 0xFFFF6B6B.toInt()

    fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Glass panel with neon gradient border, outer glow, metallic top shine and corner brackets. */
    class Hud(private val d: Float, private val fill: Int, private val stroke: Int, private val radiusDp: Int, private val brackets: Boolean, private val chamfer: Boolean = false, private val gradient: IntArray? = null) : Drawable() {
        private val poly = Path()
        private val poly2 = Path()
        private val innerP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        private fun polygon(p: Path, r: RectF, cut: Float) {
            p.reset()
            p.moveTo(r.left + cut, r.top); p.lineTo(r.right - cut, r.top); p.lineTo(r.right, r.top + cut); p.lineTo(r.right, r.bottom - cut)
            p.lineTo(r.right - cut, r.bottom); p.lineTo(r.left + cut, r.bottom); p.lineTo(r.left, r.bottom - cut); p.lineTo(r.left, r.top + cut); p.close()
        }

        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val shineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val brP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val rect = RectF()
        private val path = Path()

        private fun lift(c: Int, n: Int) = Color.argb(Color.alpha(c), (Color.red(c) + n).coerceAtMost(255), (Color.green(c) + n).coerceAtMost(255), (Color.blue(c) + n * 2).coerceAtMost(255))

        override fun onBoundsChange(b: Rect) {
            val inset = 3f * d
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            fillP.shader = if (gradient != null) LinearGradient(rect.left, 0f, rect.right, 0f, gradient, null, Shader.TileMode.CLAMP)
                else LinearGradient(0f, rect.top, 0f, rect.bottom, intArrayOf(lift(fill, 26), fill, lift(fill, -4)), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
            if (chamfer) {
                val cut = minOf(radiusDp * d * 0.9f, rect.height() / 2.3f)
                polygon(poly, rect, cut)
                val inner = RectF(rect); inner.inset(4.5f * d, 4.5f * d)
                polygon(poly2, inner, cut * 0.72f)
            }
            val sa = Color.alpha(stroke)
            val mid = Color.argb(sa, 138, 77, 255)
            val edge = Color.argb(sa, Color.red(stroke), Color.green(stroke), Color.blue(stroke))
            val sh = LinearGradient(rect.left, 0f, rect.right, 0f, intArrayOf(edge, mid, edge), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            borderP.shader = sh; glowP.shader = sh
            borderP.strokeWidth = 1.6f * d
            glowP.strokeWidth = 6f * d
            shineP.shader = LinearGradient(rect.left, 0f, rect.right, 0f, intArrayOf(Color.TRANSPARENT, Color.argb(150, 220, 240, 255), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            shineP.strokeWidth = 1.2f * d
            brP.strokeWidth = 2.6f * d
            innerP.shader = sh; innerP.strokeWidth = 0.9f * d
            brP.color = Color.argb(Color.alpha(stroke).coerceAtLeast(150), 168, 232, 255)
        }

        override fun draw(c: Canvas) {
            if (chamfer) {
                c.drawPath(poly, fillP)
                glowP.alpha = 46
                c.drawPath(poly, glowP)
                borderP.alpha = 255
                c.drawPath(poly, borderP)
                innerP.alpha = 110
                c.drawPath(poly2, innerP)
                val cutPx = minOf(radiusDp * d * 0.9f, rect.height() / 2.3f)
                c.drawLine(rect.left + cutPx, rect.top + 1.5f * d, rect.right - cutPx, rect.top + 1.5f * d, shineP)
                return
            }
            val r = radiusDp * d
            c.drawRoundRect(rect, r, r, fillP)
            glowP.alpha = 38
            c.drawRoundRect(rect, r, r, glowP)
            borderP.alpha = 255
            c.drawRoundRect(rect, r, r, borderP)
            c.drawLine(rect.left + r, rect.top + 1.5f * d, rect.right - r, rect.top + 1.5f * d, shineP)
            if (brackets && rect.height() > 44 * d) {
                val L = 15f * d
                val o = 0.8f * d
                path.reset()
                path.moveTo(rect.left - o, rect.top + L); path.lineTo(rect.left - o, rect.top + r * 0.4f); path.quadTo(rect.left - o, rect.top - o, rect.left + r * 0.4f, rect.top - o); path.lineTo(rect.left + L, rect.top - o)
                path.moveTo(rect.right + o, rect.top + L); path.lineTo(rect.right + o, rect.top + r * 0.4f); path.quadTo(rect.right + o, rect.top - o, rect.right - r * 0.4f, rect.top - o); path.lineTo(rect.right - L, rect.top - o)
                path.moveTo(rect.left - o, rect.bottom - L); path.lineTo(rect.left - o, rect.bottom - r * 0.4f); path.quadTo(rect.left - o, rect.bottom + o, rect.left + r * 0.4f, rect.bottom + o); path.lineTo(rect.left + L, rect.bottom + o)
                path.moveTo(rect.right + o, rect.bottom - L); path.lineTo(rect.right + o, rect.bottom - r * 0.4f); path.quadTo(rect.right + o, rect.bottom + o, rect.right - r * 0.4f, rect.bottom + o); path.lineTo(rect.right - L, rect.bottom + o)
                c.drawPath(path, brP)
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    fun bg(c: Context, fill: Int, stroke: Int = 0x883D9BFF.toInt(), radius: Int = 16, brackets: Boolean = false, chamfer: Boolean = true): Drawable =
        Hud(c.resources.displayMetrics.density, fill, stroke, radius, brackets, chamfer)

    class Icon(private val kind: Int, private val col: Int, private val sizePx: Int) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val path = Path()
        private val r = RectF()
        override fun getIntrinsicWidth() = sizePx
        override fun getIntrinsicHeight() = sizePx
        override fun draw(c: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            val x0 = b.left + (b.width() - s) / 2f; val y0 = b.top + (b.height() - s) / 2f
            p.color = col; p.strokeWidth = s * 0.09f
            when (kind) {
                MIC -> {
                    r.set(x0 + s * 0.36f, y0 + s * 0.08f, x0 + s * 0.64f, y0 + s * 0.55f)
                    c.drawRoundRect(r, s * 0.14f, s * 0.14f, p)
                    r.set(x0 + s * 0.24f, y0 + s * 0.28f, x0 + s * 0.76f, y0 + s * 0.72f)
                    c.drawArc(r, 0f, 180f, false, p)
                    c.drawLine(x0 + s * 0.5f, y0 + s * 0.72f, x0 + s * 0.5f, y0 + s * 0.9f, p)
                    c.drawLine(x0 + s * 0.34f, y0 + s * 0.9f, x0 + s * 0.66f, y0 + s * 0.9f, p)
                }
                PLANE -> {
                    path.reset()
                    path.moveTo(x0 + s * 0.08f, y0 + s * 0.52f); path.lineTo(x0 + s * 0.92f, y0 + s * 0.1f)
                    path.lineTo(x0 + s * 0.62f, y0 + s * 0.9f); path.lineTo(x0 + s * 0.46f, y0 + s * 0.58f); path.close()
                    c.drawPath(path, p)
                    c.drawLine(x0 + s * 0.46f, y0 + s * 0.58f, x0 + s * 0.92f, y0 + s * 0.1f, p)
                }
                POWER -> {
                    r.set(x0 + s * 0.2f, y0 + s * 0.22f, x0 + s * 0.8f, y0 + s * 0.82f)
                    c.drawArc(r, -60f, 300f, false, p)
                    c.drawLine(x0 + s * 0.5f, y0 + s * 0.08f, x0 + s * 0.5f, y0 + s * 0.5f, p)
                }
                else -> {
                    val cx = x0 + s / 2f; val cy = y0 + s / 2f
                    c.drawCircle(cx, cy, s * 0.22f, p)
                    c.drawCircle(cx, cy, s * 0.08f, p)
                    for (i in 0 until 8) {
                        val a = i * Math.PI / 4.0
                        c.drawLine(cx + (s * 0.30f * Math.cos(a)).toFloat(), cy + (s * 0.30f * Math.sin(a)).toFloat(), cx + (s * 0.43f * Math.cos(a)).toFloat(), cy + (s * 0.43f * Math.sin(a)).toFloat(), p)
                    }
                }
            }
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        companion object { const val MIC = 0; const val PLANE = 1; const val POWER = 2; const val GEAR = 3 }
    }

    fun icon(c: Context, kind: Int, color: Int = NEON, sizeDp: Int = 22): Drawable = Icon(kind, color, c.dp(sizeDp))

    fun glow(v: TextView, color: Int, radiusDp: Float = 10f): TextView {
        v.setShadowLayer(radiusDp * v.resources.displayMetrics.density, 0f, 0f, color); return v
    }

    private fun press(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(70).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
            }
            false
        }
    }

    fun text(c: Context, s: String, size: Float = 15f, color: Int = TEXT, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(0f, 1.2f)
    }

    fun button(c: Context, s: String, primary: Boolean = false, onClick: () -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 15f; letterSpacing = 0.02f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) Color.WHITE else NEON)
        val d = c.resources.displayMetrics.density
        background = if (primary) {
            Hud(d, 0xFF2F8CFF.toInt(), 0xDDBFE6FF.toInt(), 14, false, true, intArrayOf(0xFF2F8CFF.toInt(), 0xFF6A5CFF.toInt(), 0xFFB04DFF.toInt()))
        } else bg(c, 0x40081840, 0xCC3D9BFF.toInt(), 14, false)
        setShadowLayer(3f * d, 0f, 0f, if (primary) 0x66FFFFFF.toInt() else 0x663D9BFF.toInt())
        setPadding(c.dp(16), c.dp(10), c.dp(16), c.dp(10))
        minHeight = c.dp(48); stateListAnimator = null
        gravity = Gravity.CENTER
        press(this)
        setOnClickListener { onClick() }
    }

    fun input(c: Context, hint: String, value: String = "") = EditText(c).apply {
        this.hint = hint; setText(value); setTextColor(TEXT); setHintTextColor(DIM); textSize = 15f
        background = bg(c, 0x99050C26.toInt(), 0x993D9BFF.toInt(), 14, false)
        setPadding(c.dp(16), c.dp(13), c.dp(16), c.dp(13))
        isSingleLine = true
    }
}
