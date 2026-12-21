package com.sraiy.apnlock.ui

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.sraiy.apnlock.R
import com.sraiy.apnlock.core.AppLock

/** 处理沉浸式边距和应用密码 */
abstract class BaseActivity : AppCompatActivity() {
    private var lockDialog: AlertDialog? = null

    fun setup(layout: Int, back: Boolean) {
        setContentView(layout)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        val bar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(bar)
        if (back) {
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
            bar.setNavigationOnClickListener { finish() }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as com.sraiy.apnlock.App).expectingResult = false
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
        val (box, input) = passwordBox("密码或恢复码")
        val d = MaterialAlertDialogBuilder(this)
            .setTitle("APN Lock 已锁定")
            .setView(box)
            .setCancelable(false)
            .setPositiveButton("解锁", null)
            .setNegativeButton("退出") { _, _ -> finishAffinity() }
            .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (AppLock.verify(this, input.text.toString())) {
                AppLock.unlocked = true
                d.dismiss()
                findViewById<View>(R.id.root).visibility = View.VISIBLE
            } else {
                input.error = "不正确"
            }
        }
        lockDialog = d
    }

    fun passwordBox(hint: String): Pair<View, TextInputEditText> {
        val input = TextInputEditText(this).apply {
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val pad = (24 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 3, pad, 0)
            addView(input)
        }
        return box to input
    }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    fun alert(title: String, msg: String) {
        if (!isFinishing) MaterialAlertDialogBuilder(this).setTitle(title).setMessage(msg)
            .setPositiveButton("知道了", null).show()
    }

    fun confirm(title: String, msg: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(msg)
            .setPositiveButton("确定") { _, _ -> action() }
            .setNegativeButton("取消", null).show()
    }
}
