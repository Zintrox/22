package com.dialplayer.app.wheel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.Vibrator
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.*

/** Dial giratorio con 4 zonas y botón central. No reserva memoria en onDraw. */
class ClickWheelView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    // El orden de las 4 primeras define su ángulo: arriba, derecha, abajo, izquierda
    enum class Key { MENU, NEXT, PLAY, PREV, SELECT }

    interface Listener {
        /** detents: + horario, - antihorario. accel: 1..8 (listas: detents*accel; volumen: detents). */
        fun onScroll(detents: Int, accel: Int)
        fun onKey(key: Key)
        /** Pulsación larga. NEXT/PREV se repiten cada 250 ms (repeat = 0, 1, 2...). */
        fun onHold(key: Key, repeat: Int)
        fun onHoldEnd(key: Key) {}
    }

    var listener: Listener? = null
    var clicker = true

    private val click = ClickSound(context)
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val notch = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7A6B5A.toInt(); strokeWidth = 3f
    }
    private val amber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFB000.toInt(); textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE; isFakeBoldText = true
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFB000 }
    private val oval = RectF()
    private val ticks = FloatArray(TICKS * 4)

    private var cx = 0f
    private var cy = 0f
    private var outer = 0f
    private var inner = 0f
    private var dial = 0f // giro visual

    private var pressed: Key? = null
    private var held = false
    private var rotating = false
    private var repeats = 0
    private var lastAngle = 0f
    private var pending = 0f // grados netos aún sin convertir en pasos
    private var speed = 0f   // grados/segundo suavizados
    private var lastTime = 0L

    private val holdTask = object : Runnable {
        override fun run() {
            val key = pressed ?: return
            held = true
            feedback()
            listener?.onHold(key, repeats++)
            if (key == Key.NEXT || key == Key.PREV) postDelayed(this, 250)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dx = e.x - cx
        val dy = e.y - cy
        val r = hypot(dx, dy)
        // 0° = derecha, 90° = abajo (sentido horario, como la pantalla)
        val angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (r > outer * 1.08f) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                pressed = if (r <= inner) Key.SELECT else keyAt(angle)
                held = false; rotating = false; repeats = 0
                lastAngle = angle; pending = 0f; speed = 0f; lastTime = e.eventTime
                postDelayed(holdTask, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE ->
                if (pressed != null && pressed != Key.SELECT) rotate(angle, r, e.eventTime)
            MotionEvent.ACTION_UP -> {
                val key = pressed
                if (key != null && !held && !rotating) {
                    feedback()
                    listener?.onKey(key)
                    performClick()
                }
                end()
            }
            MotionEvent.ACTION_CANCEL -> end()
            MotionEvent.ACTION_POINTER_UP -> if (e.actionIndex == 0) end()
        }
        invalidate()
        return true
    }

    private fun keyAt(angle: Float) = when {
        angle >= -135 && angle < -45 -> Key.MENU
        angle >= -45 && angle < 45 -> Key.NEXT
        angle >= 45 && angle < 135 -> Key.PLAY
        else -> Key.PREV
    }

    private fun rotate(angle: Float, r: Float, time: Long) {
        var d = angle - lastAngle
        if (d > 180) d -= 360f else if (d < -180) d += 360f // salto en ±180°
        lastAngle = angle
        val dt = max(1L, time - lastTime)
        lastTime = time
        if (r < inner * 0.6f) return // cerca del centro el ángulo es inestable

        pending += d
        if (!rotating) {
            if (abs(pending) < DEAD_ZONE) return // temblor del dedo
            rotating = true
            stopHold()
        }
        dial = (dial + d) % 360f
        speed = speed * 0.7f + abs(d) / dt * 1000f * 0.3f

        val detents = (pending / STEP).toInt()
        if (detents != 0) {
            pending -= detents * STEP
            val accel = (1 + ((speed - 360f) / 180f).toInt()).coerceIn(1, 8)
            feedback()
            listener?.onScroll(detents, accel)
        }
    }

    private fun stopHold() {
        removeCallbacks(holdTask)
        if (held) {
            held = false
            pressed?.let { listener?.onHoldEnd(it) }
        }
    }

    private fun end() {
        stopHold()
        pressed = null
    }

    private fun feedback() {
        if (clicker) click.play()
        @Suppress("DEPRECATION")
        vibrator.vibrate(HAPTIC_MS)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        cx = w / 2f
        cy = h / 2f
        outer = min(w, h) * 0.45f
        inner = outer * 0.38f
        oval.set(cx - outer, cy - outer, cx + outer, cy + outer)
        ring.shader = LinearGradient(0f, cy - outer, 0f, cy + outer,
            0xFF4A4036.toInt(), 0xFF191613.toInt(), Shader.TileMode.CLAMP)
        knob.shader = RadialGradient(cx, cy - inner / 2, inner * 1.6f,
            0xFFC7A36B.toInt(), 0xFF4E3A22.toInt(), Shader.TileMode.CLAMP)
        amber.textSize = outer * 0.1f
        for (i in 0 until TICKS) {
            val a = i * 2 * PI / TICKS
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            ticks[i * 4] = cx + c * outer * 0.91f
            ticks[i * 4 + 1] = cy + s * outer * 0.91f
            ticks[i * 4 + 2] = cx + c * outer * 0.98f
            ticks[i * 4 + 3] = cy + s * outer * 0.98f
        }
    }

    override fun onDraw(canvas: Canvas) {
        val key = pressed
        canvas.drawCircle(cx, cy, outer, ring)
        if (key != null && key != Key.SELECT && !rotating)
            canvas.drawArc(oval, -135f + key.ordinal * 90f, 90f, true, glow)

        canvas.save()
        canvas.rotate(dial, cx, cy)
        canvas.drawLines(ticks, notch)
        canvas.restore()

        canvas.drawCircle(cx, cy, inner, knob)
        if (key == Key.SELECT) canvas.drawCircle(cx, cy, inner, glow)
        val a = Math.toRadians(dial - 90.0) // testigo del dial
        canvas.drawCircle(cx + cos(a).toFloat() * inner * 0.72f,
            cy + sin(a).toFloat() * inner * 0.72f, inner * 0.07f, amber)

        val mid = outer * 0.66f
        val base = amber.textSize * 0.35f
        canvas.drawText("MENU", cx, cy - mid + base, amber)
        canvas.drawText("FF", cx + mid, cy + base, amber)
        canvas.drawText("PLAY", cx, cy + mid + base, amber)
        canvas.drawText("REW", cx - mid, cy + base, amber)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(holdTask)
        click.release()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val STEP = 18f       // grados por paso (20 por vuelta)
        const val DEAD_ZONE = 12f
        const val TICKS = 60
        const val HAPTIC_MS = 10L  // súbelo a 20 si el motor del Y6 II no lo nota
    }
}
