package com.dialplayer.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View

/** Lista en un solo View: sin inflar filas al hacer scroll. */
class MenuView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    View(context, attrs) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint().apply { color = AMBER }
    private var items: List<String> = emptyList()
    private var selected = 0
    private var first = 0

    fun show(items: List<String>, selected: Int) {
        if (items.size != this.items.size) first = 0
        this.items = items
        this.selected = selected
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val row = height / ROWS.toFloat()
        if (selected < first) first = selected
        if (selected >= first + ROWS) first = selected - ROWS + 1
        text.textSize = row * 0.5f
        for (i in first until minOf(items.size, first + ROWS)) {
            val top = (i - first) * row
            if (i == selected) canvas.drawRect(0f, top, width.toFloat(), top + row, bar)
            text.color = if (i == selected) DARK else AMBER
            val label = TextUtils.ellipsize(items[i], text, width - row * 0.5f,
                TextUtils.TruncateAt.END)
            canvas.drawText(label, 0, label.length, row * 0.25f, top + row * 0.68f, text)
        }
        if (items.size > ROWS) {
            val y = height * first / items.size.toFloat()
            val h = height * ROWS / items.size.toFloat()
            canvas.drawRect(width - 5f, y, width.toFloat(), y + maxOf(h, 8f), bar)
        }
    }

    private companion object {
        const val ROWS = 8
        const val AMBER = 0xFFFFB000.toInt()
        const val DARK = 0xFF120D05.toInt()
    }
}
