package com.yvgroup.viewra.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import com.yvgroup.viewra.R

/** Fallback avatar: the creator's initial. */
class InitialDrawable(private val letter: String, color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    override fun draw(canvas: Canvas) {
        paint.textSize = bounds.height() * 0.42f
        canvas.drawText(letter, bounds.exactCenterX(), bounds.exactCenterY() - (paint.ascent() + paint.descent()) / 2, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

object GroupBackground {
    fun create(context: Context, first: Boolean, last: Boolean): Drawable {
        val r = 18 * context.resources.displayMetrics.density
        val t = if (first) r else 0f
        val b = if (last) r else 0f
        fun shape() = GradientDrawable().apply {
            cornerRadii = floatArrayOf(t, t, t, t, b, b, b, b)
            setColor(context.getColor(R.color.background_secondary))
        }
        return RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.ripple)), shape(), shape())
    }
}
