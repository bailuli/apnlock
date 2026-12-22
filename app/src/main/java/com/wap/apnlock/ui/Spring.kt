package com.wap.apnlock.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

object Spring {
    fun to(view: View, property: DynamicAnimation.ViewProperty, target: Float, damping: Float = 0.5f) {
        SpringAnimation(view, property, target).apply {
            spring.dampingRatio = damping
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            start()
        }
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
