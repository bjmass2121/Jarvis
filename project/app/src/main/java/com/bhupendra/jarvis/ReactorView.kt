package com.bhupendra.jarvis

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Hero scene: holographic globe with neon orbit rings above a glowing platform, between sci-fi towers. Canvas only, about 30 fps. */
class ReactorView(c: Context) : View(c) {
    var state = JState.OFF
    private val t0 = System.currentTimeMillis()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val bolt = Path()
    private val rect = RectF()

    private val SEG = 48
    private val ringF = Array(3) { FloatArray(SEG * 4) }
    private val ringB = Array(3) { FloatArray(SEG * 4) }
    private val ringFc = IntArray(3)
    private val ringBc = IntArray(3)
    private val wireF = FloatArray(10 * SEG * 4)
    private val wireB = FloatArray(10 * SEG * 4)

    private val NN = 70
    private val nx = FloatArray(NN); private val ny = FloatArray(NN); private val nz = FloatArray(NN)
    private val nsx = FloatArray(NN); private val nsy = FloatArray(NN); private val nsz = FloatArray(NN)
    private val pairs: IntArray
    private val pairBuf: FloatArray

    private val towers = arrayOf(
        floatArrayOf(0.00f, 0.075f, 0.50f, 1f), floatArrayOf(0.065f, 0.055f, 0.66f, 1f), floatArrayOf(0.115f, 0.07f, 0.40f, 0f),
        floatArrayOf(0.175f, 0.055f, 0.54f, 1f), floatArrayOf(0.225f, 0.075f, 0.30f, 0f)
    )

    private var sx = 0f; private var sy = 0f; private var sz = 0f; private var sf = 1f
    private var cyw = 1f; private var syw = 0f; private var cpt = 1f; private var spt = 0f
    private var cx = 0f; private var cy = 0f; private var rad = 1f
    private var cv_: Canvas? = null

    private var cacheKey = 0L
    private var glowShader: RadialGradient? = null
    private var globeShader: RadialGradient? = null
    private var coreShader: RadialGradient? = null
    private var steel: SweepGradient? = null
    private var platGlow: RadialGradient? = null
    private var beamShader: LinearGradient? = null
    private var towerShader: LinearGradient? = null
    private var haze: LinearGradient? = null

    init {
        val rnd = Random(21)
        for (i in 0 until NN) {
            var x: Float; var y: Float; var z: Float; var l: Float
            do { x = rnd.nextFloat() * 2 - 1; y = rnd.nextFloat() * 2 - 1; z = rnd.nextFloat() * 2 - 1; l = sqrt(x * x + y * y + z * z) } while (l < 0.3f || l > 1f)
            nx[i] = x / l; ny[i] = y / l; nz[i] = z / l
        }
        val p = ArrayList<Int>()
        for (i in 0 until NN) for (j in i + 1 until NN) {
            val dx = nx[i] - nx[j]; val dy = ny[i] - ny[j]; val dz = nz[i] - nz[j]
            if (sqrt(dx * dx + dy * dy + dz * dz) < 0.42f) { p.add(i); p.add(j) }
        }
        pairs = p.toIntArray()
        pairBuf = FloatArray(pairs.size / 2 * 4)
    }

    private fun mix(a: Int, b: Int, f: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt().coerceIn(0, 255),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt().coerceIn(0, 255),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt().coerceIn(0, 255))

    private fun color(): Int = when (state) {
        JState.OFF -> Color.rgb(90, 110, 150)
        JState.WAITING -> Color.rgb(40, 180, 255)
        JState.LISTENING -> Color.rgb(70, 255, 190)
        JState.THINKING -> Color.rgb(255, 176, 64)
        JState.SPEAKING -> Color.rgb(180, 120, 255)
    }

    private fun proj(x: Float, y: Float, z: Float, ax: Float, az: Float) {
        val ca = cos(ax); val sa = sin(ax)
        val y1 = y * ca - z * sa; val z1 = y * sa + z * ca
        val cz = cos(az); val sz0 = sin(az)
        val x2 = x * cz - y1 * sz0; val y2 = x * sz0 + y1 * cz
        val x3 = x2 * cyw + z1 * syw; val z3 = -x2 * syw + z1 * cyw
        val y4 = y2 * cpt - z3 * spt; val z4 = y2 * spt + z3 * cpt
        sf = 1f / (1f - z4 * 0.18f)
        sx = cx + x3 * rad * sf; sy = cy + y4 * rad * sf; sz = z4
    }

    private fun computeRing(k: Int, r: Float, ax: Float, az: Float) {
        var fi = 0; var bi = 0
        var px = 0f; var py = 0f; var pz = 0f
        val f = ringF[k]; val b = ringB[k]
        for (i in 0..SEG) {
            val a = (i % SEG) * (2f * PI.toFloat() / SEG)
            proj(r * cos(a), r * sin(a), 0f, ax, az)
            if (i > 0) {
                if ((sz + pz) >= 0f) { f[fi++] = px; f[fi++] = py; f[fi++] = sx; f[fi++] = sy }
                else { b[bi++] = px; b[bi++] = py; b[bi++] = sx; b[bi++] = sy }
            }
            px = sx; py = sy; pz = sz
        }
        ringFc[k] = fi; ringBc[k] = bi
    }

    private fun drawRingHalf(k: Int, front: Boolean, w: Float, col: Int, a: Int) {
        val arr = if (front) ringF[k] else ringB[k]
        val n = if (front) ringFc[k] else ringBc[k]
        if (n <= 0) return
        line.shader = null
        if (front) {
            line.strokeWidth = w * 4.2f; line.color = col; line.alpha = a / 6
            cv_!!.drawLines(arr, 0, n, line)
            line.strokeWidth = w * 1.9f; line.color = col; line.alpha = a / 2
            cv_!!.drawLines(arr, 0, n, line)
            line.strokeWidth = w; line.color = mix(col, Color.WHITE, 0.7f); line.alpha = a
            cv_!!.drawLines(arr, 0, n, line)
        } else {
            line.strokeWidth = w * 1.1f; line.color = col; line.alpha = a / 3
            cv_!!.drawLines(arr, 0, n, line)
        }
    }

    private fun tower(cv: Canvas, x0: Float, wd: Float, ht: Float, spire: Boolean, baseY: Float, col: Int, d: Float, dim: Float) {
        rect.set(x0, baseY - ht, x0 + wd, baseY)
        fill.shader = towerShader; fill.alpha = (235 * dim).toInt().coerceIn(0, 255)
        cv.drawRect(rect, fill)
        fill.shader = null
        path.reset()
        if (spire) {
            path.moveTo(x0 + wd * 0.18f, baseY - ht); path.lineTo(x0 + wd * 0.5f, baseY - ht - wd * 2.4f); path.lineTo(x0 + wd * 0.82f, baseY - ht); path.close()
            fill.shader = towerShader; fill.alpha = (235 * dim).toInt().coerceIn(0, 255)
            cv.drawPath(path, fill)
            fill.shader = null
        }
        line.shader = null; line.strokeWidth = 1.4f * d
        line.color = mix(col, Color.rgb(160, 90, 255), 0.4f); line.alpha = (190 * dim).toInt()
        cv.drawLine(x0, baseY - ht, x0, baseY, line); cv.drawLine(x0 + wd, baseY - ht, x0 + wd, baseY, line)
        cv.drawLine(x0, baseY - ht, x0 + wd, baseY - ht, line)
        if (spire) { cv.drawLine(x0 + wd * 0.18f, baseY - ht, x0 + wd * 0.5f, baseY - ht - wd * 2.4f, line); cv.drawLine(x0 + wd * 0.82f, baseY - ht, x0 + wd * 0.5f, baseY - ht - wd * 2.4f, line) }
        line.strokeWidth = 0.9f * d; line.alpha = (110 * dim).toInt()
        var yy = baseY - ht + wd * 0.9f
        while (yy < baseY - wd * 0.5f) { cv.drawLine(x0 + wd * 0.18f, yy, x0 + wd * 0.82f, yy, line); yy += wd * 1.1f }
    }

    override fun onDraw(cv: Canvas) {
        cv_ = cv
        val w = width.toFloat(); val h = height.toFloat()
        val d = resources.displayMetrics.density
        val t = (System.currentTimeMillis() - t0) / 1000f
        cx = w / 2f; cy = h * 0.43f
        val gr = min(w * 0.215f, h * 0.255f)
        rad = gr
        val col = color()
        val live = state != JState.OFF
        val speed = when (state) { JState.THINKING -> 3.2f; JState.LISTENING -> 1.8f; JState.OFF -> 0.15f; else -> 0.8f }
        val level = if (state == JState.LISTENING) (CommandEar.level.coerceIn(0f, 10f) / 10f) else 0f
        val pulse = 1f + 0.04f * sin(t * 3f) + 0.12f * level
        val dim = if (live) 1f else 0.5f
        val flick = if (live) 0.86f + 0.14f * sin(t * 23f) else 0.85f
        val purple = Color.rgb(176, 84, 255)

        val yaw = t * 0.26f * (0.4f + speed * 0.6f)
        val pitch = 0.32f + 0.08f * sin(t * 0.35f)
        cyw = cos(yaw); syw = sin(yaw); cpt = cos(pitch); spt = sin(pitch)

        val key = (col.toLong() shl 20) xor (gr * 10).toLong() xor (h.toLong() shl 8)
        if (key != cacheKey || glowShader == null) {
            cacheKey = key
            val rr = Color.red(col); val gg = Color.green(col); val bb = Color.blue(col)
            glowShader = RadialGradient(cx, cy, gr * 1.95f, intArrayOf(Color.argb(120, rr, gg, bb), Color.argb(36, rr, gg, bb), Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 0.98f), Shader.TileMode.CLAMP)
            globeShader = RadialGradient(cx - gr * 0.25f, cy - gr * 0.25f, gr * 1.25f, intArrayOf(Color.argb(95, rr, gg, bb), Color.argb(40, rr / 2, gg / 2, bb), Color.argb(170, rr, gg, bb)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            coreShader = RadialGradient(cx, cy, gr * 0.42f, intArrayOf(Color.WHITE, Color.argb(220, rr.coerceAtLeast(140), gg.coerceAtLeast(200), bb), Color.argb(0, rr, gg, bb)), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
            steel = SweepGradient(cx, h * 0.89f, intArrayOf(Color.rgb(50, 58, 84), Color.rgb(210, 220, 245), Color.rgb(90, 100, 130), Color.rgb(240, 246, 255), Color.rgb(46, 54, 80), Color.rgb(190, 204, 235), Color.rgb(50, 58, 84)), null)
            platGlow = RadialGradient(cx, h * 0.89f, w * 0.30f, intArrayOf(Color.argb(210, rr, gg, bb), Color.argb(70, rr, gg, bb), Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            beamShader = LinearGradient(0f, cy + gr, 0f, h * 0.89f, intArrayOf(Color.argb(40, rr, gg, bb), Color.argb(70, rr, gg, bb), Color.argb(170, rr, gg, bb)), null, Shader.TileMode.CLAMP)
            towerShader = LinearGradient(0f, h * 0.25f, 0f, h * 0.9f, intArrayOf(Color.rgb(28, 30, 110), Color.rgb(14, 12, 60), Color.rgb(6, 6, 30)), null, Shader.TileMode.CLAMP)
            haze = LinearGradient(0f, h * 0.62f, 0f, h, intArrayOf(Color.TRANSPARENT, Color.argb(110, 90, 50, 220), Color.argb(70, 30, 20, 120), Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 0.8f, 1f), Shader.TileMode.CLAMP)
        }
        val baseY = h * 0.89f

        fill.shader = RadialGradient(w * 0.04f, h * 0.30f, w * 0.12f, intArrayOf(Color.rgb(120, 190, 255), Color.rgb(30, 60, 150), Color.rgb(8, 12, 50)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = (255 * dim).toInt(); cv.drawCircle(w * 0.04f, h * 0.30f, w * 0.12f, fill)
        fill.shader = RadialGradient(w * 0.95f, h * 0.36f, w * 0.085f, intArrayOf(Color.rgb(210, 150, 255), Color.rgb(100, 50, 190), Color.rgb(20, 10, 60)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        cv.drawCircle(w * 0.95f, h * 0.36f, w * 0.085f, fill)
        fill.shader = null
        line.shader = null; line.strokeWidth = 2f * d; line.color = Color.rgb(200, 150, 255); line.alpha = (170 * dim).toInt()
        rect.set(w * 0.95f - w * 0.14f, h * 0.36f - w * 0.03f, w * 0.95f + w * 0.14f, h * 0.36f + w * 0.03f)
        cv.drawOval(rect, line)

        val shipX = w * 0.84f + 6f * d * sin(t * 0.8f); val shipY = h * 0.13f + 3f * d * sin(t * 1.1f)
        path.reset()
        path.moveTo(shipX - w * 0.07f, shipY + w * 0.018f); path.lineTo(shipX + w * 0.06f, shipY - w * 0.012f)
        path.lineTo(shipX + w * 0.02f, shipY + w * 0.02f); path.lineTo(shipX - w * 0.03f, shipY + w * 0.03f); path.close()
        fill.color = Color.rgb(30, 40, 90); fill.alpha = 255; cv.drawPath(path, fill)
        line.strokeWidth = 1.4f * d; line.color = Color.rgb(120, 220, 255); line.alpha = 220; cv.drawPath(path, line)
        line.strokeWidth = 3f * d; line.color = Color.rgb(90, 200, 255); line.alpha = 80
        cv.drawLine(shipX - w * 0.07f, shipY + w * 0.02f, shipX - w * 0.2f, shipY + w * 0.05f, line)

        for (tw in towers) {
            tower(cv, tw[0] * w, tw[1] * w, tw[2] * h * 0.62f, tw[3] > 0.5f, baseY, col, d, dim)
            tower(cv, w - (tw[0] + tw[1]) * w, tw[1] * w, tw[2] * h * 0.62f * 0.9f, tw[3] > 0.5f, baseY, col, d, dim)
        }
        fill.shader = haze; fill.alpha = 255; cv.drawRect(0f, h * 0.62f, w, h, fill); fill.shader = null

        fill.shader = glowShader; fill.alpha = (255 * dim).toInt()
        cv.drawCircle(cx, cy, gr * 1.95f, fill); fill.shader = null

        val bw = gr * 0.55f
        path.reset(); path.moveTo(cx - bw, cy + gr * 0.92f); path.lineTo(cx + bw, cy + gr * 0.92f); path.lineTo(cx + w * 0.22f, baseY); path.lineTo(cx - w * 0.22f, baseY); path.close()
        fill.shader = beamShader; fill.alpha = (255 * dim).toInt(); cv.drawPath(path, fill); fill.shader = null

        cv.save(); cv.translate(0f, baseY); cv.scale(1f, 0.17f); cv.translate(0f, -baseY)
        fill.shader = platGlow; fill.alpha = (255 * dim).toInt(); cv.drawCircle(cx, baseY, w * 0.30f, fill); fill.shader = null
        line.shader = steel; line.strokeWidth = w * 0.045f; line.alpha = (255 * dim).toInt()
        cv.save(); cv.rotate((t * 12f * (0.3f + speed * 0.4f)) % 360f, cx, baseY)
        cv.drawCircle(cx, baseY, w * 0.325f, line)
        cv.restore()
        line.shader = null
        line.color = mix(col, Color.WHITE, 0.55f); line.strokeWidth = w * 0.010f; line.alpha = (240 * dim).toInt()
        cv.drawCircle(cx, baseY, w * 0.295f, line)
        line.color = col; line.strokeWidth = w * 0.014f; line.alpha = (190 * dim).toInt()
        cv.drawCircle(cx, baseY, w * 0.235f, line)
        rect.set(cx - w * 0.17f, baseY - w * 0.17f, cx + w * 0.17f, baseY + w * 0.17f)
        line.color = purple; line.strokeWidth = w * 0.012f; line.alpha = (210 * dim).toInt()
        val spin = (-t * 40f * (0.3f + speed * 0.5f)) % 360f
        for (i in 0 until 4) cv.drawArc(rect, spin + i * 90f, 52f, false, line)
        cv.restore()

        computeRing(0, 1.55f, 1.18f + 0.06f * sin(t * 0.5f), -0.30f)
        computeRing(1, 1.42f, 0.95f, 0.55f + 0.06f * sin(t * 0.4f))
        computeRing(2, 1.30f, 1.45f, 0.15f)
        val ringCol0 = mix(col, Color.rgb(90, 220, 255), 0.4f)
        drawRingHalf(0, false, 2.2f * d, ringCol0, (200 * dim).toInt())
        drawRingHalf(1, false, 2.2f * d, purple, (200 * dim).toInt())
        drawRingHalf(2, false, 1.2f * d, Color.WHITE, (150 * dim).toInt())

        fill.shader = globeShader; fill.alpha = (255 * dim).toInt()
        cv.drawCircle(cx, cy, gr, fill); fill.shader = null

        var fi = 0; var bi = 0
        for (m in 0 until 5) {
            val phi = m * PI.toFloat() / 5f
            var px = 0f; var py = 0f; var pz = 0f
            for (i in 0..SEG) {
                val th = (i % SEG) * (2f * PI.toFloat() / SEG)
                proj(cos(th) * cos(phi), sin(th), cos(th) * sin(phi), 0f, 0f)
                if (i > 0) {
                    if ((sz + pz) >= 0f) { wireF[fi++] = px; wireF[fi++] = py; wireF[fi++] = sx; wireF[fi++] = sy }
                    else { wireB[bi++] = px; wireB[bi++] = py; wireB[bi++] = sx; wireB[bi++] = sy }
                }
                px = sx; py = sy; pz = sz
            }
        }
        for (l in 0 until 5) {
            val lat = (-60f + l * 30f) * PI.toFloat() / 180f
            var px = 0f; var py = 0f; var pz = 0f
            for (i in 0..SEG) {
                val al = (i % SEG) * (2f * PI.toFloat() / SEG)
                proj(cos(lat) * cos(al), sin(lat), cos(lat) * sin(al), 0f, 0f)
                if (i > 0) {
                    if ((sz + pz) >= 0f) { wireF[fi++] = px; wireF[fi++] = py; wireF[fi++] = sx; wireF[fi++] = sy }
                    else { wireB[bi++] = px; wireB[bi++] = py; wireB[bi++] = sx; wireB[bi++] = sy }
                }
                px = sx; py = sy; pz = sz
            }
        }
        line.shader = null; line.strokeWidth = 0.9f * d; line.color = mix(col, Color.WHITE, 0.2f)
        line.alpha = (45 * dim).toInt(); if (bi > 0) cv.drawLines(wireB, 0, bi, line)
        line.alpha = (130 * dim).toInt(); if (fi > 0) cv.drawLines(wireF, 0, fi, line)

        for (i in 0 until NN) {
            proj(nx[i], ny[i], nz[i], 0f, 0f)
            nsx[i] = sx; nsy[i] = sy; nsz[i] = sz
        }
        var pi = 0; var k = 0
        while (k < pairs.size) {
            val a = pairs[k]; val b = pairs[k + 1]
            if (nsz[a] > 0f && nsz[b] > 0f) {
                pairBuf[pi++] = nsx[a]; pairBuf[pi++] = nsy[a]; pairBuf[pi++] = nsx[b]; pairBuf[pi++] = nsy[b]
            }
            k += 2
        }
        line.strokeWidth = 0.8f * d; line.color = Color.WHITE; line.alpha = ((60 + 30 * sin(t * 3f)) * dim).toInt().coerceIn(0, 255)
        if (pi > 0) cv.drawLines(pairBuf, 0, pi, line)
        for (i in 0 until NN) {
            if (nsz[i] <= 0f) continue
            val tw = 0.5f + 0.5f * sin(t * 2f + i)
            fill.color = Color.argb(((120 + 120 * tw) * dim).toInt().coerceIn(0, 255), 210, 245, 255)
            cv.drawCircle(nsx[i], nsy[i], d * (1.2f + 1.4f * nsz[i]), fill)
        }

        line.strokeWidth = 2.2f * d; line.color = mix(col, Color.WHITE, 0.5f); line.alpha = (220 * dim).toInt()
        cv.drawCircle(cx, cy, gr, line)
        line.strokeWidth = 6f * d; line.color = col; line.alpha = (60 * dim).toInt()
        cv.drawCircle(cx, cy, gr, line)

        if (live) {
            val count = if (state == JState.LISTENING) 6 else if (state == JState.THINKING) 5 else 3
            val bucket = (t * (6f + speed * 3f)).toInt()
            for (b in 0 until count) {
                val rr = Random(bucket * 131 + b * 7919)
                val target = rr.nextInt(NN)
                if (nsz[target] > 0f) lightning(cx, cy, nsx[target], nsy[target], rr, gr, col, flick)
            }
        }

        fill.shader = coreShader; fill.alpha = (255 * dim * flick).toInt().coerceIn(0, 255)
        cv.drawCircle(cx, cy, gr * 0.40f * pulse, fill); fill.shader = null
        line.strokeWidth = 1.4f * d; line.color = Color.WHITE; line.alpha = (200 * dim * flick).toInt().coerceIn(0, 255)
        val fl = gr * 0.55f * pulse
        for (i in 0 until 4) {
            val ang = t * 0.4f + i * (PI.toFloat() / 4f)
            cv.drawLine(cx - fl * cos(ang), cy - fl * sin(ang), cx + fl * cos(ang), cy + fl * sin(ang), line)
        }
        fill.color = Color.argb((255 * dim).toInt().coerceIn(0, 255), 255, 255, 255)
        cv.drawCircle(cx, cy, gr * 0.05f * pulse, fill)

        drawRingHalf(0, true, 2.4f * d, ringCol0, (235 * dim).toInt())
        drawRingHalf(1, true, 2.4f * d, purple, (235 * dim).toInt())
        drawRingHalf(2, true, 1.3f * d, Color.WHITE, (180 * dim).toInt())

        for (i in 0 until 14) {
            val ang = t * (0.5f + 0.1f * (i % 4)) * (if (i % 2 == 0) 1f else -1f) * (0.4f + speed * 0.5f) + i * 0.9f
            val ring = i % 2
            proj((if (ring == 0) 1.55f else 1.42f) * cos(ang), (if (ring == 0) 1.55f else 1.42f) * sin(ang), 0f, if (ring == 0) 1.18f + 0.06f * sin(t * 0.5f) else 0.95f, if (ring == 0) -0.30f else 0.55f + 0.06f * sin(t * 0.4f))
            val depth = (sz + 1.6f) / 3.2f
            val size = d * (1.6f + 2.4f * depth)
            fill.color = Color.argb(((90 + 165 * depth) * dim).toInt().coerceIn(0, 255), 255, 255, 255)
            cv.drawCircle(sx, sy, size, fill)
            fill.color = Color.argb(((50 + 80 * depth) * dim).toInt().coerceIn(0, 255), Color.red(if (ring == 0) col else purple), Color.green(if (ring == 0) col else purple), Color.blue(if (ring == 0) col else purple))
            cv.drawCircle(sx, sy, size * 2.4f, fill)
        }

        postInvalidateDelayed(if (state == JState.OFF) 100L else 33L)
    }

    private fun lightning(x0: Float, y0: Float, x1: Float, y1: Float, rr: Random, R: Float, col: Int, flick: Float) {
        val dx = x1 - x0; val dy = y1 - y0
        val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        val nxv = -dy / len; val nyv = dx / len
        bolt.reset(); bolt.moveTo(x0, y0)
        val steps = 8
        for (i in 1 until steps) {
            val p = i / steps.toFloat()
            val off = (rr.nextFloat() - 0.5f) * R * 0.16f * (1f - abs(p - 0.5f) * 0.6f)
            bolt.lineTo(x0 + dx * p + nxv * off, y0 + dy * p + nyv * off)
        }
        bolt.lineTo(x1, y1)
        line.shader = null
        line.strokeWidth = R * 0.03f; line.color = col; line.alpha = ((80 + 90 * rr.nextFloat()) * flick).toInt().coerceIn(0, 255)
        cv_?.drawPath(bolt, line)
        line.strokeWidth = R * 0.009f; line.color = Color.WHITE; line.alpha = ((190 + 65 * rr.nextFloat()) * flick).toInt().coerceIn(0, 255)
        cv_?.drawPath(bolt, line)
    }
}
