package com.wap.apnlock.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.qmdeve.liquidglass.widget.LiquidGlassView
import com.wap.apnlock.R

/** 苹果风格的弹窗、底部选择器和液态玻璃按钮 */
object Ios {
    private fun dp(a: Activity, v: Int) = (v * a.resources.displayMetrics.density).toInt()

    fun glass(a: Activity, view: LiquidGlassView, source: ViewGroup, radius: Int = 27, press: Boolean = true) {
        view.setCornerRadius(dp(a, radius).toFloat())
        view.foreground = GradientDrawable().apply {
            setStroke(dp(a, 1), a.getColor(R.color.glassEdge))
            cornerRadius = dp(a, radius).toFloat()
        }
        view.elevation = 0f // 阴影会被父布局裁出方形边界
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) =
                o.setRoundRect(0, 0, v.width, v.height, dp(a, radius).toFloat())
        }
        if (press) view.getChildAt(0)?.let { Spring.press(it, view, 0.93f) }
        if (Build.VERSION.SDK_INT < 33) { // 库在低版本上不渲染，用半透明底色代替
            view.background = GradientDrawable().apply {
                setColor(a.getColor(R.color.glass))
                cornerRadius = dp(a, radius).toFloat()
            }
            return
        }
        view.setBlurRadius(dp(a, 9).toFloat())
        view.setRefractionHeight(dp(a, 16).toFloat())
        view.setRefractionOffset(dp(a, 48).toFloat())
        view.setDispersion(0.4f)
        val tint = a.getColor(R.color.glassTint)
        view.setTintColorRed(Color.red(tint) / 255f)
        view.setTintColorGreen(Color.green(tint) / 255f)
        view.setTintColorBlue(Color.blue(tint) / 255f)
        view.setTintAlpha(0.45f)
        view.bind(source)
    }

    fun tint(label: TextView, color: Int) {
        ValueAnimator.ofArgb(label.currentTextColor, label.context.getColor(color)).apply {
            duration = 180
            addUpdateListener { label.setTextColor(it.animatedValue as Int) }
            start()
        }
    }

    fun fadeIn(view: View) {
        view.alpha = 0.2f
        view.animate().alpha(1f).setDuration(260).start()
    }

    private fun pop(view: View) {
        view.scaleX = 0.4f
        view.scaleY = 0.4f
        view.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(OvershootInterpolator(2.5f)).start()
    }

    private fun card(a: Activity) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(a.getColor(R.color.card))
            cornerRadius = dp(a, 18).toFloat()
        }
        clipToOutline = true
    }

    private fun text(a: Activity, s: CharSequence, size: Float, color: Int = R.color.label) = TextView(a).apply {
        text = s
        textSize = size
        setTextColor(a.getColor(color))
    }

    private fun button(a: Activity, s: String, color: Int, bold: Boolean, click: () -> Unit) =
        text(a, s, 17f, color).apply {
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(a, 13), 0, dp(a, 13))
            setOnClickListener { click() }
        }

    private fun dialog(a: Activity, content: View, bottom: Boolean, cancelable: Boolean): Dialog {
        val d = Dialog(a)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setContentView(content)
        d.setCancelable(cancelable)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setWindowAnimations(if (bottom) R.style.SheetAnim else R.style.PopAnim)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val screen = a.resources.displayMetrics.widthPixels
            setLayout(if (bottom) screen - dp(a, 16) else minOf(screen - dp(a, 64), dp(a, 340)),
                ViewGroup.LayoutParams.WRAP_CONTENT)
            if (bottom) {
                setGravity(Gravity.BOTTOM)
                attributes = attributes.apply { y = dp(a, 8) }
            }
        }
        d.show()
        return d
    }

    /** ok 返回 false 时弹窗保持打开 */
    fun alert(
        a: Activity, title: String, message: String = "", okText: String = "好", cancelText: String? = null,
        input: EditText? = null, cancelable: Boolean = true, onCancel: () -> Unit = {}, custom: View? = null, ok: () -> Boolean = { true }
    ): Dialog {
        val box = card(a)
        lateinit var d: Dialog
        box.addView(text(a, title, 17f).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(a, 16), dp(a, 20), dp(a, 16), dp(a, 6))
        })
        if (message.isNotEmpty()) {
            val msg = text(a, message, 14f).apply {
                setPadding(dp(a, 20), 0, dp(a, 20), dp(a, 8))
                setTextIsSelectable(true)
            }
            box.addView(ScrollView(a).apply { addView(msg) }, LinearLayout.LayoutParams(-1, 0, 1f).apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            })
        }
        custom?.let {
            box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(a, 20), 0, dp(a, 20), dp(a, 8)) })
        }
        input?.let {
            it.setTextColor(a.getColor(R.color.label))
            it.setHintTextColor(a.getColor(R.color.secondary))
            box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(a, 20), 0, dp(a, 20), dp(a, 8)) })
        }
        box.addView(View(a).apply { setBackgroundColor(a.getColor(R.color.separator)) }, -1, 1)
        val row = LinearLayout(a)
        if (cancelText != null) row.addView(button(a, cancelText, R.color.blue, false) { d.dismiss(); onCancel() },
            LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button(a, okText, R.color.blue, true) { if (ok()) d.dismiss() }, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(row)
        d = dialog(a, box, false, cancelable)
        return d
    }

    /** 底部选择器，每项可带说明。multi=false 时点选即确定 */
    fun picker(
        a: Activity, title: String, options: List<Pair<String, String>>, selected: Set<Int>, multi: Boolean,
        done: (Set<Int>) -> Unit
    ) {
        val box = card(a)
        lateinit var d: Dialog
        val chosen = selected.toMutableSet()
        box.addView(text(a, title, 17f).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(a, 16), 0, dp(a, 12))
        })
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { i, (name, desc) ->
            val row = LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(a, 20), dp(a, 10), dp(a, 20), dp(a, 10))
            }
            val labels = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(text(a, name, 17f))
            if (desc.isNotEmpty()) labels.addView(text(a, desc, 12f, R.color.secondary))
            val check = text(a, "✓", 20f, R.color.blue).apply {
                visibility = if (i in chosen) View.VISIBLE else View.INVISIBLE
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(check)
            row.setOnClickListener {
                if (!multi) {
                    d.dismiss()
                    done(setOf(i))
                } else {
                    if (!chosen.add(i)) chosen.remove(i)
                    check.visibility = if (i in chosen) View.VISIBLE else View.INVISIBLE
                    if (i in chosen) pop(check)
                }
            }
            list.addView(row)
        }
        // 列表过长时固定高度，保证底部按钮可见
        val max = (a.resources.displayMetrics.heightPixels * 0.62f).toInt()
        val scroll = ScrollView(a).apply { addView(list) }
        box.addView(scroll, -1, if (options.size > 7) max else -2)
        box.addView(button(a, if (multi) "完成" else "取消", R.color.blue, true) {
            d.dismiss()
            if (multi) done(chosen)
        })
        d = dialog(a, box, true, true)
    }
}
