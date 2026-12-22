package com.wap.apnlock.ui

import android.animation.ArgbEvaluator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Checkable
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.wap.apnlock.R

/** iOS 样式开关：滑块带弹簧回弹，按住时拉长 */
class SpringSwitch(context: Context, attrs: AttributeSet?) : View(context, attrs), Checkable {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var checked = false
    private var position = 0f // 0 关，1 开，弹簧过冲时会略超出
    private var stretch = 0f

    private fun animator(set: (Float) -> Unit) = SpringAnimation(FloatValueHolder()).apply {
        spring = SpringForce().setDampingRatio(0.6f).setStiffness(500f)
        minimumVisibleChange = 0.005f
        addUpdateListener { _, value, _ -> set(value); invalidate() }
    }

    private val move = animator { position = it }
    private val grow = animator { stretch = it }

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((53 * d).toInt(), (33 * d).toInt())

    override fun isChecked() = checked

    override fun setChecked(value: Boolean) {
        if (checked == value) return
        checked = value
        val target = if (value) 1f else 0f
        if (isAttachedToWindow && isLaidOut) {
            move.setStartValue(position)
            move.animateToFinalPosition(target)
        } else {
            position = target
            invalidate()
        }
    }

    override fun toggle() {
        isChecked = !checked
    }

    override fun performClick(): Boolean {
        toggle()
        return super.performClick()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (isEnabled) when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> grow.animateToFinalPosition(1f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> grow.animateToFinalPosition(0f)
        }
        return super.onTouchEvent(e)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.4f
    }

    override fun onDraw(c: Canvas) {
        val w = 51 * d
        val h = 31 * d
        c.translate(d, d)
        paint.color = ArgbEvaluator().evaluate(
            position.coerceIn(0f, 1f), context.getColor(R.color.track), 0xFF34C759.toInt()
        ) as Int
        rect.set(0f, 0f, w, h)
        c.drawRoundRect(rect, h / 2, h / 2, paint)
        val size = h - 4 * d
        val width = size + 7 * d * stretch
        val left = (2 * d + position * (w - 4 * d - width)).coerceIn(d, w - d - width)
        rect.set(left, 2 * d, left + width, 2 * d + size)
        paint.color = -1
        paint.setShadowLayer(3 * d, 0f, d, 0x33000000)
        c.drawRoundRect(rect, size / 2, size / 2, paint)
        paint.clearShadowLayer()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"
        info.isCheckable = true
        info.isChecked = checked
    }
}
