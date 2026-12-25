package com.yvgroup.viewra.ui.common

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.withStyledAttributes
import androidx.core.graphics.withSave
import com.yvgroup.viewra.R

/**
 * Thumbnail with the notched corner and play glyph from the design. Badges and resume progress are drawn here
 * too, so a card is one view instead of five. The notch is painted over the image, which avoids clip layers.
 */
class ArtView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatImageView(context, attrs) {
    private var aspect = 0f
    private var radius = 0f
    private var notch = 0f
    private val dp = resources.displayMetrics.density
    private val notchPath = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.white)
        textSize = resources.getDimension(R.dimen.badge_text)
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val play = AppCompatResources.getDrawable(context, R.drawable.ic_play)!!.mutate().apply { setTint(context.getColor(R.color.accent)) }

    var badge: String? = null
        set(value) { field = value; invalidate() }
    var live = false
        set(value) { field = value; invalidate() }
    /** 0..1 watched; 0 hides the bar. */
    var watched = 0f
        set(value) { field = value; invalidate() }

    init {
        context.withStyledAttributes(attrs, R.styleable.ArtView) {
            aspect = getFloat(R.styleable.ArtView_artAspect, 0f)
            radius = getDimension(R.styleable.ArtView_artRadius, 0f)
            notch = getDimension(R.styleable.ArtView_artNotch, 0f)
        }
        scaleType = ScaleType.CENTER_CROP
        setBackgroundColor(context.getColor(R.color.background_tertiary))
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
        clipToOutline = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (aspect <= 0f) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w / aspect).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        notchPath.reset()
        if (notch <= 0f) return
        val r = notch * 0.28f
        val big = notch * 0.62f
        val x = w.toFloat()
        val y = h.toFloat()
        notchPath.run {
            moveTo(x + 1, y - notch - r)
            lineTo(x, y - notch - r)
            quadTo(x, y - notch, x - r, y - notch)
            lineTo(x - notch + big, y - notch)
            quadTo(x - notch, y - notch, x - notch, y - notch + big)
            lineTo(x - notch, y - r)
            quadTo(x - notch, y, x - notch - r, y)
            lineTo(x - notch - r, y + 1)
            lineTo(x + 1, y + 1)
            close()
        }
        val size = (notch * 0.46f).toInt()
        val cx = (x - notch * 0.44f).toInt()
        val cy = (y - notch * 0.42f).toInt()
        play.setBounds(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
    }

    override fun onDraw(canvas: Canvas) {
        // Keep the image out of the corner under the notch; otherwise its antialiased edge shines through.
        val corner = if (notch > 0f) minOf(radius, notch * 0.7f) else 0f
        if (corner > 0f) canvas.withSave { clipOutRect(width - corner, height - corner, width.toFloat(), height.toFloat()); super.onDraw(this) }
        else super.onDraw(canvas)
        if (watched > 0f) {
            fill.color = context.getColor(R.color.scrim)
            canvas.drawRect(0f, height - 4 * dp, width.toFloat(), height.toFloat(), fill)
            fill.color = context.getColor(R.color.accent)
            canvas.drawRect(0f, height - 4 * dp, width * watched.coerceAtMost(1f), height.toFloat(), fill)
        }
        if (!notchPath.isEmpty) {
            fill.color = context.getColor(R.color.background)
            canvas.drawPath(notchPath, fill)
            play.draw(canvas)
        }
        val small = width < 200 * dp
        val label = if (live) context.getString(R.string.live) else badge ?: return
        val padX = if (live && !small) 18 * dp else 7 * dp
        val padY = if (live && !small) 7 * dp else 4 * dp
        val inset = if (small) 8 * dp else 12 * dp
        val tw = text.measureText(label)
        val th = text.descent() - text.ascent()
        fill.color = context.getColor(if (live) R.color.accent else R.color.scrim)
        val top = if (live) inset else height - inset - th - 2 * padY
        val round = if (live) (th + 2 * padY) / 2 else 8 * dp
        canvas.drawRoundRect(inset, top, inset + tw + 2 * padX, top + th + 2 * padY, round, round, fill)
        canvas.drawText(label, inset + padX, top + padY - text.ascent(), text)
    }
}
