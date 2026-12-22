package com.wap.apnlock.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.util.WeakHashMap

object Spring {
    private val running = WeakHashMap<View, MutableMap<DynamicAnimation.ViewProperty, SpringAnimation>>()

    fun to(view: View, property: DynamicAnimation.ViewProperty, target: Float, damping: Float = 0.5f) {
        // 同一视图同一属性只保留一个动画，避免多个弹簧互相抢
        val all = running.getOrPut(view) { mutableMapOf() }
        val a = all.getOrPut(property) {
            SpringAnimation(view, property).apply { spring = SpringForce() }
        }
        a.spring.dampingRatio = damping
        a.spring.stiffness = SpringForce.STIFFNESS_MEDIUM
        a.animateToFinalPosition(target)
    }

    fun scale(view: View, s: Float, damping: Float = 0.45f) {
        to(view, DynamicAnimation.SCALE_X, s, damping)
        to(view, DynamicAnimation.SCALE_Y, s, damping)
    }

    /** 按下缩小，松手回弹；target 为实际缩放的视图 */
    @SuppressLint("ClickableViewAccessibility")
    fun press(view: View, target: View = view, pressed: Float = 0.94f) {
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> scale(target, pressed, 0.8f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> scale(target, 1f, 0.35f)
            }
            false
        }
    }
}
