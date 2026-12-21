package com.sraiy.apnlock.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import com.sraiy.apnlock.App
import com.sraiy.apnlock.R
import com.sraiy.apnlock.apn.Controller
import com.sraiy.apnlock.apn.DpmApn
import com.sraiy.apnlock.apn.Mode
import com.sraiy.apnlock.apn.RootShell
import com.sraiy.apnlock.apn.ShizukuShell
import com.sraiy.apnlock.core.AppLock
import com.sraiy.apnlock.core.Profile
import com.sraiy.apnlock.core.Store
import kotlinx.coroutines.launch
import org.json.JSONArray
import rikka.shizuku.Shizuku

class SettingsActivity : BaseActivity() {
    private lateinit var store: Store

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        runOnUiThread {
            if (result == PackageManager.PERMISSION_GRANTED) switchMode(Mode.SHIZUKU) else toast("Shizuku 授权被拒绝")
        }
    }

    private val exporter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { export(it) }
    }
    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { import(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setup(R.layout.activity_settings, true)
        title = "设置"
        Shizuku.addRequestPermissionResultListener(shizukuListener)

        click(R.id.activate) { activate() }
        click(R.id.copyAdb) {
            val cmd = "adb shell dpm set-device-owner ${DpmApn.admin(this).flattenToShortString()}"
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", cmd))
            toast("指令已复制")
        }
        click(R.id.release) {
            confirm("解除设备所有者", "将取消 APN 锁定和网络设置限制，之后可以正常卸载应用。") {
                run("已解除") { Controller.releaseDeviceOwner(this) }
            }
        }
        click(R.id.password) { passwordDialog() }
        click(R.id.export) {
            confirm("导出备份", "备份文件包含明文的 APN 用户名和密码，请妥善保管。") {
                (application as App).expectingResult = true
                exporter.launch("apn_configs.json")
            }
        }
        click(R.id.importBtn) {
            (application as App).expectingResult = true
            importer.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
        }
        click(R.id.readSystem) {
            lifecycleScope.launch {
                Controller.readSystem(this@SettingsActivity)
                    .onSuccess { store.upsert(it); toast("已添加：${it.name}") }
                    .onFailure { alert("读取失败", it.message ?: it.toString()) }
            }
        }
        findViewById<MaterialSwitch>(R.id.blockSettings).setOnClickListener { v ->
            val on = (v as MaterialSwitch).isChecked
            run(if (on) "已禁止修改移动网络设置" else "已解除限制") { Controller.blockNetworkSettings(this, on) }
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun click(id: Int, action: () -> Unit) = findViewById<View>(id).setOnClickListener { action() }

    private fun render() {
        val box = findViewById<LinearLayout>(R.id.modes)
        box.removeAllViews()
        val current = Controller.mode(this)
        for (m in Mode.values()) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_mode, box, false) as MaterialCardView
            v.findViewById<TextView>(R.id.title).text = m.title
            v.findViewById<TextView>(R.id.desc).text = m.desc
            v.findViewById<TextView>(R.id.state).text = when {
                m == current -> "使用中"
                Controller.available(this, m) -> "可用"
                else -> "点击授权"
            }
            v.isChecked = m == current
            v.setOnClickListener { choose(m) }
            box.addView(v)
        }
        val isOwner = DpmApn.isDeviceOwner(this)
        findViewById<View>(R.id.activate).visibility = if (isOwner) View.GONE else View.VISIBLE
        findViewById<View>(R.id.copyAdb).visibility = if (isOwner) View.GONE else View.VISIBLE
        findViewById<View>(R.id.release).visibility = if (isOwner) View.VISIBLE else View.GONE
        findViewById<MaterialSwitch>(R.id.blockSettings).apply {
            isEnabled = current?.canLock == true
            isChecked = Controller.networkSettingsBlocked(this@SettingsActivity)
        }
        findViewById<TextView>(R.id.password).text = if (AppLock.enabled(this)) "修改或关闭应用密码" else "设置应用密码"
    }

    private fun choose(m: Mode) {
        if (Controller.available(this, m)) { switchMode(m); return }
        when (m) {
            Mode.DO -> alert("设备所有者", "可用下方按钮通过 Shizuku 激活，或复制指令用电脑执行。")
            Mode.DHIZUKU -> requestDhizuku()
            Mode.SHIZUKU ->
                if (!ShizukuShell.running()) alert("Shizuku 未运行", "请先安装 Shizuku 并启动服务，再回到这里。")
                else Shizuku.requestPermission(1)
            Mode.ROOT -> lifecycleScope.launch {
                Controller.rootGranted = RootShell.available()
                if (Controller.rootGranted) switchMode(m) else toast("没有获得 Root 权限")
            }
        }
    }

    /** 切换方式前，用原来的方式撤销改动 */
    private fun switchMode(m: Mode) {
        lifecycleScope.launch {
            if (store.activeMode != null && store.activeMode != m.name) {
                val r = Controller.restore(this@SettingsActivity)
                if (r.isFailure) {
                    alert("无法切换", "原授权方式下的配置未能恢复：${r.exceptionOrNull()?.message}")
                    return@launch
                }
                toast("已恢复默认 APN，请重新启用配置")
            }
            store.mode = m.name
            render()
        }
    }

    private fun requestDhizuku() {
        try {
            check(Dhizuku.init(this))
            Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                override fun onRequestPermission(grantResult: Int) {
                    runOnUiThread {
                        if (grantResult == PackageManager.PERMISSION_GRANTED) switchMode(Mode.DHIZUKU)
                        else toast("Dhizuku 授权被拒绝")
                    }
                }
            })
        } catch (e: Exception) {
            alert("Dhizuku 不可用", "请确认已安装并激活 Dhizuku。")
        }
    }

    private fun activate() {
        if (!ShizukuShell.granted()) {
            alert("需要 Shizuku", "请先启动 Shizuku，并在上面的 Shizuku 卡片里授权。")
            return
        }
        confirm("激活设备所有者", "激活前需移除手机上的所有账号（小米账号、Google 账号等），且不能有应用分身或多用户。\n小米手机还需在开发者选项里打开“USB 调试（安全设置）”后重新启动 Shizuku。\n\n激活后应用不能直接卸载，需先在本页解除。") {
            lifecycleScope.launch {
                Controller.activateDeviceOwner(this@SettingsActivity)
                    .onSuccess { toast("激活成功"); switchMode(Mode.DO) }
                    .onFailure { alert("激活失败", it.message ?: it.toString()) }
            }
        }
    }

    private fun run(success: String, op: suspend () -> Result<*>) {
        lifecycleScope.launch {
            op().onSuccess { toast(success) }.onFailure { alert("操作失败", it.message ?: it.toString()) }
            render()
        }
    }

    private fun passwordDialog() {
        val (box, input) = passwordBox(if (AppLock.enabled(this)) "新密码（留空则关闭）" else "新密码（至少 4 位）")
        MaterialAlertDialogBuilder(this).setTitle("应用密码").setView(box)
            .setPositiveButton("确定") { _, _ ->
                val pw = input.text.toString()
                when {
                    pw.isEmpty() && AppLock.enabled(this) -> { AppLock.clear(this); toast("已关闭密码") }
                    pw.length < 4 -> toast("密码至少 4 位")
                    else -> alert("请抄下恢复码", "${AppLock.setPassword(this, pw)}\n\n忘记密码时在解锁框输入它。只显示这一次。")
                }
                render()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun export(uri: Uri) {
        runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { w ->
                w.write(JSONArray(store.list().map { it.json }).toString(2))
            }
        }.onSuccess { toast("导出成功") }.onFailure { alert("导出失败", it.message ?: "") }
    }

    private fun import(uri: Uri) {
        runCatching {
            val text = contentResolver.openInputStream(uri)!!.use { input ->
                val reader = input.bufferedReader()
                val buf = CharArray(1_000_001)
                var n = 0
                while (n < buf.size) {
                    val r = reader.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                require(n < buf.size) { "文件过大" }
                String(buf, 0, n)
            }
            val array = JSONArray(text)
            val list = store.list()
            val seen = list.map { it.signature() }.toMutableSet()
            var added = 0
            var skipped = 0
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                json.remove("id")
                json.remove("is_active")
                val p = Profile(json)
                if (p.error() == null && seen.add(p.signature())) { list.add(p); added++ } else skipped++
            }
            store.save(list)
            "导入 $added 条，跳过 $skipped 条（重复或无效）"
        }.onSuccess { alert("导入完成", it) }.onFailure { alert("导入失败", "请检查文件格式。${it.message ?: ""}") }
    }
}
