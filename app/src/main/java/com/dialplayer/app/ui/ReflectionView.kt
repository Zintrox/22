package com.dialplayer.app.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

/** Carátula con reflejo: se dibuja invertida y se funde con el fondo, sin bitmaps extra. */
class ReflectionView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    View(context, attrs) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fade = Paint()
    private val src = Rect()
    private val cover = RectF()
    private val mirror = RectF()

    var bitmap: Bitmap? = null
        set(value) { field = value; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        val side = minOf(w.toFloat(), h / (1f + DEPTH))
        val left = (w - side) / 2
        val top = (h - side * (1f + DEPTH)) / 2
        cover.set(left, top, left + side, top + side)
        mirror.set(left, cover.bottom, cover.right, cover.bottom + side * DEPTH)
        // Termina en el mismo color que el fondo de la pantalla
        fade.shader = LinearGradient(0f, mirror.top, 0f, mirror.bottom,
            0x90120D05.toInt(), 0xFF120D05.toInt(), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val art = bitmap ?: return
        src.centerSquare(art)
        canvas.drawBitmap(art, src, cover, paint)
        canvas.save()
        canvas.clipRect(mirror)
        canvas.scale(1f, -1f, 0f, cover.bottom)
        canvas.drawBitmap(art, src, cover, paint)
        canvas.restore()
        canvas.drawRect(mirror, fade)
    }

    private companion object { const val DEPTH = 0.3f }
}
