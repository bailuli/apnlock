package com.wap.apnlock

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.wap.apnlock.apn.Controller
import com.wap.apnlock.apn.Mode
import com.wap.apnlock.core.NetTest
import com.wap.apnlock.core.Profile
import com.wap.apnlock.service.GuardService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.wap.apnlock.core.Store
import com.wap.apnlock.ui.BaseActivity
import com.wap.apnlock.ui.EditActivity
import com.wap.apnlock.ui.Ios
import com.wap.apnlock.ui.SettingsFragment
import com.wap.apnlock.ui.Spring
import com.wap.apnlock.ui.TabStrip
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : BaseActivity() {
    private lateinit var store: Store
    private var busy = false
    private var tab = 0
    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setup(R.layout.activity_main)
        setupTabs(savedInstanceState)
        findViewById<View>(R.id.add).setOnClickListener { startActivity(Intent(this, EditActivity::class.java)) }
        val status = findViewById<View>(R.id.statusCard)
        status.setOnClickListener { findViewById<TabStrip>(R.id.tabs).select(1) }
        Spring.press(status, pressed = 0.97f)
        findViewById<View>(R.id.restore).setOnClickListener {
            operate("已恢复系统默认 APN") { Controller.restore(this) }
        }
        findViewById<View>(R.id.netTest).setOnClickListener { testNetwork(0) }
        GuardService.sync(this)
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

    private fun setupTabs(state: Bundle?) {
        val source = findViewById<ViewGroup>(R.id.source)
        Ios.glass(this, findViewById(R.id.tabsGlass), source, 31, false)
        Ios.glass(this, findViewById(R.id.addGlass), source, 31)
        if (state == null) supportFragmentManager.beginTransaction()
            .add(R.id.settingsHost, SettingsFragment()).commit()
        val tabs = findViewById<TabStrip>(R.id.tabs)
        tabs.setTabs(listOf(R.drawable.ic_apn to "配置", R.drawable.ic_settings to "设置"))
        tabs.onSelect = { showTab(it) }
        state?.getInt("tab")?.let { if (it == 1) tabs.post { tabs.select(1) } }
    }

    private fun showTab(index: Int) {
        tab = index
        val home = findViewById<View>(R.id.home)
        val settings = findViewById<View>(R.id.settingsHost)
        val show = if (index == 0) home else settings
        home.visibility = if (index == 0) View.VISIBLE else View.GONE
        settings.visibility = if (index == 1) View.VISIBLE else View.GONE
        home.animate().cancel()
        settings.animate().cancel()
        home.translationX = 0f
        settings.translationX = 0f
        show.translationX = (if (index == 0) -1 else 1) * 40 * resources.displayMetrics.density
        show.alpha = 0.35f
        show.animate().translationX(0f).alpha(1f).setDuration(240).start()
        findViewById<View>(R.id.addGlass).visibility = if (index == 0) View.VISIBLE else View.INVISIBLE
        if (index == 0) refresh()
        else (supportFragmentManager.findFragmentById(R.id.settingsHost) as? SettingsFragment)?.render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    private var testing: Job? = null

    private fun testNetwork(wait: Long) {
        val result = findViewById<TextView>(R.id.netResult)
        result.visibility = View.VISIBLE
        result.text = "正在测试网络…"
        testing?.cancel()
        testing = lifecycleScope.launch {
            delay(wait) // 切换后等数据重新连接
            result.text = NetTest.run(this@MainActivity)
        }
    }

    private fun showDisclaimer() {
        Ios.alert(this, "免责声明与使用须知",
            "• 仅供企业设备管理、网络安全测试或家长控制使用。\n• 严禁用于绕过运营商计费或从事非法网络活动。\n• 修改 APN 可能会短暂断开数据连接。\n• 使用本软件产生的后果由使用者自行承担。",
            okText = "同意", cancelText = "退出", cancelable = false, onCancel = { finish() }) {
            store.agreed = true
            true
        }
    }

    private fun refresh() {
        renderList()
        lifecycleScope.launch {
            Controller.prepare(this@MainActivity)
            val mode = Controller.mode(this@MainActivity)
            val effective = Controller.effective(this@MainActivity).getOrNull()
            val active = store.find(store.activeId)
            val title = findViewById<TextView>(R.id.statusTitle)
            title.text = when {
                mode == null -> "未授权"
                active == null -> "未启用"
                mode.canLock && effective != null -> "已锁定"
                mode.canLock -> "锁定未生效"
                effective == "${active.name} (${active["apn"]})" -> "已切换"
                else -> "系统 APN 已被改动"
            }
            title.setTextColor(getColor(when (title.text.toString()) {
                "已锁定" -> R.color.green
                "已切换" -> R.color.blue
                "未启用" -> R.color.label
                else -> R.color.orange
            }))
            findViewById<TextView>(R.id.statusDetail).text =
                if (mode == null) "点这里选择授权方式"
                else "授权：${mode.title}${if (mode == Mode.SHIZUKU) "（可能被系统切回，可开排他锁定或用 Dhizuku）" else ""}\n系统当前：${effective ?: if (mode == Mode.DO || mode == Mode.DHIZUKU) "系统默认" else "读取不到"}"
            findViewById<View>(R.id.restore).visibility =
                if (store.activeMode != null) View.VISIBLE else View.GONE
        }
    }

    private fun renderList() {
        val box = findViewById<LinearLayout>(R.id.list)
        box.removeAllViews()
        val list = store.list()
        findViewById<View>(R.id.empty).visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.listHint).visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        box.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        for (p in list) box.addView(card(box, p))
    }

    private fun card(parent: LinearLayout, p: Profile): View {
        val v = LayoutInflater.from(this).inflate(R.layout.item_apn, parent, false)
        val active = p.id == store.activeId
        v.findViewById<TextView>(R.id.name).text = if (active) "✓ ${p.name}" else p.name
        v.findViewById<TextView>(R.id.detail).text = "${p["apn"]} · ${p.numeric}"
        v.findViewById<TextView>(R.id.use).apply {
            text = if (active) "重新应用" else "启用"
            isEnabled = !busy
            setOnClickListener {
                operate("已启用 ${p.name}", true) { Controller.apply(this@MainActivity, p) }
            }
        }
        Spring.press(v.findViewById(R.id.use), pressed = 0.88f)
        v.setOnClickListener {
            startActivity(Intent(this, EditActivity::class.java).putExtra("id", p.id))
        }
        return v
    }

    private fun operate(success: String, test: Boolean = false, op: suspend () -> Result<*>) {
        if (busy) return
        busy = true
        findViewById<View>(R.id.progress).visibility = View.VISIBLE
        renderList()
        lifecycleScope.launch {
            val result = op()
            busy = false
            findViewById<View>(R.id.progress).visibility = View.GONE
            result.onSuccess {
                val notes = (it as? List<*>).orEmpty()
                if (test) testNetwork(4000)
                if (notes.isEmpty()) toast(success)
                else alert(success, notes.joinToString("\n"))
            }
                .onFailure { alert("操作失败", "${it.message ?: it}\n\n可在设置里导出诊断日志。") }
            refresh()
        }
    }
}
