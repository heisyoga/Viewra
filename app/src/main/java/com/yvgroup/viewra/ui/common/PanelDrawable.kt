package com.yvgroup.viewra.ui.common

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable

/** Bottom panel: large rounded top corners and, when the add button is showing, a smooth cradle for it. */
class PanelDrawable(color: Int, behind: Int, private val radius: Float, private val cradle: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val path = Path()
    private val gap = Paint().apply { this.color = behind }
    private val gapRect = android.graphics.RectF()

    var notched = true
        set(value) {
            if (field == value) return
            field = value
            build(bounds)
            invalidateSelf()
        }

    override fun onBoundsChange(bounds: Rect) = build(bounds)

    private fun build(b: Rect) {
        val l = b.left.toFloat(); val t = b.top.toFloat(); val r = b.right.toFloat(); val bottom = b.bottom.toFloat()
        val c = b.exactCenterX()
        path.reset()
        path.moveTo(l, bottom)
        path.lineTo(l, t + radius)
        path.quadTo(l, t, l + radius, t)
        if (notched) {
            val shoulder = cradle * 0.4f
            gapRect.set(c - cradle * 1.2f, t, c + cradle * 1.2f, t + cradle)
            path.lineTo(c - cradle - shoulder, t)
            path.quadTo(c - cradle, t, c - cradle * 0.92f, t + shoulder)
            path.cubicTo(c - cradle * 0.72f, t + cradle * 1.18f, c + cradle * 0.72f, t + cradle * 1.18f, c + cradle * 0.92f, t + shoulder)
            path.quadTo(c + cradle, t, c + cradle + shoulder, t)
        }
        path.lineTo(r - radius, t)
        path.quadTo(r, t, r, t + radius)
        path.lineTo(r, bottom)
        path.close()
    }

    override fun draw(canvas: Canvas) {
        // The gap shows the page colour, not whatever happens to scroll underneath.
        if (notched) canvas.drawRect(gapRect, gap)
        canvas.drawPath(path, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
