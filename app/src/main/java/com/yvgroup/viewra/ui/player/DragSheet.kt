package com.yvgroup.viewra.ui.player

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.abs

/** The player panel. Dragging the video down minimises it; the panel tracks the finger and settles on a spring. */
class DragSheet @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    var handle: View? = null
    var dragEnabled = true
    var onCollapsed: () -> Unit = {}

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startOffset = 0f
    private var dragging = false
    private var tracker: VelocityTracker? = null
    private val spring = SpringAnimation(this, DynamicAnimation.TRANSLATION_Y).setSpring(
        SpringForce().setStiffness(SpringForce.STIFFNESS_LOW * 2).setDampingRatio(0.9f),
    )
    private var target = 0f

    init {
        spring.addEndListener { _, canceled, _, _ -> if (!canceled && target > 0f) onCollapsed() }
    }

    fun settle(open: Boolean, velocity: Float = 0f, animate: Boolean = true) {
        target = if (open) 0f else (height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
        // Reduce Motion: the system animation switch turns this into a cut.
        if (!animate || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            spring.cancel()
            translationY = target
            if (!open) onCollapsed()
        } else {
            spring.setStartVelocity(velocity).animateToFinalPosition(target)
        }
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        val h = handle
        if (!dragEnabled || h == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                startOffset = translationY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.rawY - downY
                val centred = e.x > width * 0.2f && e.x < width * 0.8f // edges belong to volume and brightness
                if (!dragging && dy > slop && dy > 1.5f * abs(e.rawX - downX) && e.y - dy < h.bottom && centred) {
                    dragging = true
                    spring.cancel()
                    tracker = VelocityTracker.obtain()
                    return true
                }
            }
        }
        return dragging
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // the collapse button is the accessible equivalent
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!dragging) return true
        val raw = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
        tracker?.addMovement(raw)
        raw.recycle()
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> translationY = (startOffset + e.rawY - downY).coerceAtLeast(0f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.computeCurrentVelocity(1000)
                val v = tracker?.yVelocity ?: 0f
                tracker?.recycle()
                tracker = null
                dragging = false
                settle(open = v < 800 && (translationY < height * 0.3f || v < -800), velocity = v)
            }
        }
        return true
    }
}
