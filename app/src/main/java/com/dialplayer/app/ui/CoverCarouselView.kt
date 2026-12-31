package com.dialplayer.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

internal fun Rect.centerSquare(art: Bitmap) {
    val side = minOf(art.width, art.height)
    val x = (art.width - side) / 2
    val y = (art.height - side) / 2
    set(x, y, x + side, y + side)
}

/** Carrusel: la carátula nueva entra deslizándose y la anterior sale atenuándose. */
class CoverCarouselView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    View(context, attrs) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = RectF()
    private var current: Bitmap? = null
    private var previous: Bitmap? = null
    private var step = 1f

    // Solo redibuja durante la transición; en reposo no consume CPU
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 450
        addUpdateListener { step = it.animatedValue as Float; invalidate() }
    }

    fun show(next: Bitmap?) {
        if (next === current) return
        previous = current
        current = next
        animator.cancel()
        step = 0f
        animator.start()
    }

    override fun onDraw(canvas: Canvas) {
        if (step < 1f) previous?.let { draw(canvas, it, -step, 1f - step) }
        current?.let { draw(canvas, it, 1f - step, step) }
    }

    private fun draw(canvas: Canvas, art: Bitmap, shift: Float, alpha: Float) {
        val side = minOf(width, height) * 0.88f
        val left = (width - side) / 2 + shift * width
        val top = (height - side) / 2
        dst.set(left, top, left + side, top + side)
        src.centerSquare(art)
        paint.alpha = (alpha * 255).toInt()
        canvas.drawBitmap(art, src, dst, paint)
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}
