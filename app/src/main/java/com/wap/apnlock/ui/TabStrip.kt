package com.wap.apnlock.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import com.wap.apnlock.R

/** 玻璃导航栏里的标签条：选中块可拖动，松手弹到最近的标签 */
class TabStrip(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    private val d = resources.displayMetrics.density
    private val pill = View(context)
    private val row = LinearLayout(context)
    private var selected = 0
    var onSelect: (Int) -> Unit = {}

    init {
        pill.background = GradientDrawable().apply {
            setColor(context.getColor(R.color.pill))
            setStroke(d.toInt(), context.getColor(R.color.pillEdge))
            cornerRadius = 40 * d
        }
        addView(pill, LayoutParams(0, LayoutParams.MATCH_PARENT))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val p = (5 * d).toInt()
        setPadding(p, p, p, p)
    }

    fun setTabs(tabs: List<Pair<Int, String>>) {
        for ((icon, label) in tabs) {
            val t = TextView(context).apply {
                text = label
                textSize = 11f
                gravity = Gravity.CENTER
                setPadding(0, (5 * d).toInt(), 0, 0)
                setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0)
                contentDescription = label
                isFocusable = true
                val index = row.childCount
                setOnClickListener { select(index) } // 供无障碍和键盘使用
            }
            row.addView(t, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        paint(selected)
    }

    private fun tabWidth() = (width - paddingLeft - paddingRight) / row.childCount.coerceAtLeast(1)

    private fun paint(index: Int) {
        for (i in 0 until row.childCount) {
            val t = row.getChildAt(i) as TextView
            val color = context.getColor(if (i == index) R.color.blue else R.color.label)
            t.setTextColor(color)
            t.compoundDrawables[1]?.mutate()?.setTint(color)
            Spring.scale(t, if (i == index && pill.scaleX > 1.02f) 1.12f else 1f)
        }
    }

    fun select(index: Int) {
        val changed = index != selected
        selected = index
        Spring.to(pill, DynamicAnimation.TRANSLATION_X, (index * tabWidth()).toFloat(), 0.6f)
        paint(index)
        if (changed) onSelect(index)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val w = tabWidth()
        pill.layout(paddingLeft, paddingTop, paddingLeft + w, height - paddingBottom)
        pill.translationX = (selected * w).toFloat()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val w = tabWidth()
        if (w <= 0) return false
        val index = ((e.x - paddingLeft) / w).toInt().coerceIn(0, row.childCount - 1)
        val x = (e.x - paddingLeft - w / 2f).coerceIn(0f, (w * (row.childCount - 1)).toFloat())
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent.requestDisallowInterceptTouchEvent(true)
                Spring.scale(pill, 1.12f, 0.6f)
                Spring.to(pill, DynamicAnimation.TRANSLATION_X, x, 0.75f)
                paint(index)
            }
            MotionEvent.ACTION_UP -> {
                pill.scaleX = 1f
                pill.scaleY = 1f
                Spring.scale(pill, 1f, 0.35f)
                select(index)
            }
            MotionEvent.ACTION_CANCEL -> {
                Spring.scale(pill, 1f)
                select(selected)
            }
        }
        return true
    }
}
