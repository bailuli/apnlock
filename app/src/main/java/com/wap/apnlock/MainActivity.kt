package com.wap.apnlock

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wap.apnlock.apn.Controller
import com.wap.apnlock.apn.Mode
import com.wap.apnlock.core.Profile
import com.wap.apnlock.core.Store
import com.wap.apnlock.ui.BaseActivity
import com.wap.apnlock.ui.EditActivity
import com.wap.apnlock.ui.SettingsActivity
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : BaseActivity() {
    private lateinit var store: Store
    private var busy = false
    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setup(R.layout.activity_main, false)
        findViewById<View>(R.id.add).setOnClickListener { startActivity(Intent(this, EditActivity::class.java)) }
        findViewById<View>(R.id.statusCard).setOnClickListener { openSettings() }
        findViewById<View>(R.id.restore).setOnClickListener {
            operate("已恢复系统默认 APN") { Controller.restore(this) }
        }
        Shizuku.addBinderReceivedListenerSticky(binderListener)
        if (!store.agreed) showDisclaimer()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add("设置").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        openSettings()
        return true
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun showDisclaimer() {
        MaterialAlertDialogBuilder(this)
            .setTitle("免责声明与使用须知")
            .setMessage("• 仅供企业设备管理、网络安全测试或家长控制使用。\n• 严禁用于绕过运营商计费或从事非法网络活动。\n• 修改 APN 可能会短暂断开数据连接。\n• 使用本软件产生的后果由使用者自行承担。")
            .setCancelable(false)
            .setPositiveButton("同意并继续") { _, _ -> store.agreed = true }
            .setNegativeButton("退出") { _, _ -> finish() }
            .show()
    }

    private fun refresh() {
        renderList()
        lifecycleScope.launch {
            Controller.prepare(this@MainActivity)
            val mode = Controller.mode(this@MainActivity)
            val effective = Controller.effective(this@MainActivity).getOrNull()
            val active = store.find(store.activeId)
            findViewById<TextView>(R.id.statusTitle).text = when {
                mode == null -> "未授权"
                active == null -> "未启用"
                mode.canLock && effective != null -> "已锁定"
                mode.canLock -> "锁定未生效"
                effective == "${active.name} (${active["apn"]})" -> "已切换"
                else -> "系统 APN 已被改动"
            }
            findViewById<TextView>(R.id.statusDetail).text =
                if (mode == null) "点这里选择授权方式"
                else "授权：${mode.title}\n系统当前：${effective ?: if (mode == Mode.DO || mode == Mode.DHIZUKU) "系统默认" else "读取不到"}"
            findViewById<View>(R.id.restore).visibility =
                if (store.activeMode != null) View.VISIBLE else View.GONE
        }
    }

    private fun renderList() {
        val box = findViewById<LinearLayout>(R.id.list)
        box.removeAllViews()
        val list = store.list()
        findViewById<View>(R.id.empty).visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        for (p in list) box.addView(card(box, p))
    }

    private fun card(parent: LinearLayout, p: Profile): View {
        val v = LayoutInflater.from(this).inflate(R.layout.item_apn, parent, false) as MaterialCardView
        val active = p.id == store.activeId
        v.findViewById<TextView>(R.id.name).text = p.name
        v.findViewById<TextView>(R.id.detail).text = "${p["apn"]} · ${p.numeric}"
        v.strokeWidth = ((if (active) 2 else 1) * resources.displayMetrics.density).toInt()
        if (active) v.strokeColor = MaterialColors.getColor(v, androidx.appcompat.R.attr.colorPrimary)
        v.findViewById<MaterialButton>(R.id.use).apply {
            text = if (active) "重新应用" else "启用"
            isEnabled = !busy
            setOnClickListener {
                operate("已启用 ${p.name}") { Controller.apply(this@MainActivity, p) }
            }
        }
        v.setOnClickListener {
            startActivity(Intent(this, EditActivity::class.java).putExtra("id", p.id))
        }
        return v
    }

    private fun operate(success: String, op: suspend () -> Result<*>) {
        if (busy) return
        busy = true
        findViewById<View>(R.id.progress).visibility = View.VISIBLE
        renderList()
        lifecycleScope.launch {
            val result = op()
            busy = false
            findViewById<View>(R.id.progress).visibility = View.GONE
            result.onSuccess {
                val skipped = (it as? List<*>).orEmpty()
                if (skipped.isEmpty()) toast(success)
                else alert(success, "当前系统不支持以下选项，已跳过：${skipped.joinToString("、")}")
            }
                .onFailure { alert("操作失败", it.message ?: it.toString()) }
            refresh()
        }
    }
}
