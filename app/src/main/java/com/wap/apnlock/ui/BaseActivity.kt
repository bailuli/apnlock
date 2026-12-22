package com.wap.apnlock.ui

import android.app.Dialog
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.updatePadding
import androidx.core.view.WindowInsetsCompat
import com.qmdeve.liquidglass.widget.LiquidGlassView
import com.wap.apnlock.App
import com.wap.apnlock.R
import com.wap.apnlock.core.AppLock
import com.wap.apnlock.core.DiagLog

/** 处理沉浸式边距、返回、玻璃按钮和应用密码 */
abstract class BaseActivity : AppCompatActivity() {
    private var lockDialog: Dialog? = null
    private var navInset = 0
    private val padded = mutableListOf<Pair<View, Int>>()

    /** 让滚动内容底部多留出手势条高度 */
    fun padBottom(view: View) {
        padded += view to view.paddingBottom
        view.updatePadding(bottom = view.paddingBottom + navInset)
    }

    fun setup(layout: Int) {
        setContentView(layout)
        val root = findViewById<View>(R.id.root)
        root.setBackgroundColor(getColor(R.color.bg))
        // 内容延伸到手势条下面
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, root).isAppearanceLightNavigationBars = resources.getBoolean(R.bool.light_bars)
        val source = findViewById<View>(R.id.source)
        findViewById<View>(R.id.content)?.let { padBottom(it) }
        val bar = findViewById<View>(R.id.bar) ?: findViewById<View>(R.id.glass)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            v.setPadding(bars.left, 0, bars.right, ime)
            source.setPadding(0, bars.top, 0, 0)
            navInset = if (ime > 0) 0 else bars.bottom
            bar?.let {
                val lp = it.layoutParams as ViewGroup.MarginLayoutParams
                lp.bottomMargin = navInset + (10 * resources.displayMetrics.density).toInt()
                it.layoutParams = lp
            }
            padded.forEach { (view, base) -> view.updatePadding(bottom = base + navInset) }
            insets
        }
        findViewById<View>(R.id.back)?.setOnClickListener { finish() }
        findViewById<LiquidGlassView>(R.id.glass)?.let { Ios.glass(this, it, findViewById<ViewGroup>(R.id.source)) }
        findViewById<View>(R.id.delete)?.let { Spring.press(it) }
    }

    override fun onResume() {
        super.onResume()
        (application as App).expectingResult = false
        val content = findViewById<View>(R.id.root)
        if (AppLock.enabled(this) && !AppLock.unlocked) {
            content.visibility = View.INVISIBLE
            showLock()
        } else {
            content.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        lockDialog?.dismiss()
        super.onDestroy()
    }

    private fun showLock() {
        if (lockDialog?.isShowing == true) return
        val input = passwordInput("密码或恢复码")
        lockDialog = Ios.alert(this, "APN Lock 已锁定", okText = "解锁", cancelText = "退出", input = input,
            cancelable = false, onCancel = { finishAffinity() }) {
            val ok = AppLock.verify(this, input.text.toString())
            if (ok) {
                AppLock.unlocked = true
                findViewById<View>(R.id.root).visibility = View.VISIBLE
            } else {
                input.error = "不正确"
            }
            ok
        }
    }

    fun passwordInput(hint: String) = EditText(this).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    fun alert(title: String, msg: String) {
        DiagLog.add("提示：$title $msg")
        if (!isFinishing) Ios.alert(this, title, msg)
    }

    fun confirm(title: String, msg: String, action: () -> Unit) {
        Ios.alert(this, title, msg, okText = "确定", cancelText = "取消") {
            action()
            true
        }
    }
}
