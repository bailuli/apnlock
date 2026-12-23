package com.wap.apnlock.ui

import android.Manifest
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.wap.apnlock.service.ApnTileService
import com.wap.apnlock.service.GuardService
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import com.wap.apnlock.App
import com.wap.apnlock.R
import com.wap.apnlock.apn.Controller
import com.wap.apnlock.apn.DpmApn
import com.wap.apnlock.apn.Mode
import com.wap.apnlock.apn.RootShell
import com.wap.apnlock.apn.ShizukuShell
import com.wap.apnlock.core.AppLock
import com.wap.apnlock.core.NetTest
import com.wap.apnlock.core.Profile
import com.wap.apnlock.core.Store
import kotlinx.coroutines.launch
import org.json.JSONArray
import rikka.shizuku.Shizuku

class SettingsFragment : Fragment() {
    private val host get() = requireActivity() as BaseActivity
    private val contentResolver get() = host.contentResolver
    private fun <T : View> findViewById(id: Int): T = requireView().findViewById(id)
    private fun toast(msg: String) = host.toast(msg)
    private fun alert(title: String, msg: String) = host.alert(title, msg)
    private fun confirm(title: String, msg: String, action: () -> Unit) = host.confirm(title, msg, action)
    private lateinit var store: Store

    private val notifyPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast("没有通知权限，守护状态不会显示")
        GuardService.sync(host)
    }
    private val scanner = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let { importText(it) }
    }
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching { Share.decode(host, uri) }
            .onSuccess { importText(it) }.onFailure { alert("识别失败", "图片里没有找到二维码") }
    }

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        host.runOnUiThread {
            if (result == PackageManager.PERMISSION_GRANTED) switchMode(Mode.SHIZUKU) else toast("Shizuku 授权被拒绝")
        }
    }

    private val exporter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { export(it) }
    }
    private val logExporter = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) lifecycleScope.launch {
            runCatching {
                val report = Controller.report(host)
                contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(report) }
            }.onSuccess { toast("日志已导出") }.onFailure { alert("导出失败", it.message ?: "") }
        }
    }
    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { import(it) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        store = Store(host)
        host.padBottom(findViewById(R.id.content))
        Shizuku.addRequestPermissionResultListener(shizukuListener)

        click(R.id.activate) { activate() }
        click(R.id.copyAdb) {
            val cmd = "adb shell dpm set-device-owner ${DpmApn.admin(host).flattenToShortString()}"
            host.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", cmd))
            toast("指令已复制")
        }
        click(R.id.release) {
            confirm("解除设备所有者", "将取消 APN 锁定和网络设置限制，之后可以正常卸载应用。") {
                run("已解除") { Controller.releaseDeviceOwner(host) }
            }
        }
        click(R.id.password) { passwordDialog() }
        findViewById<SpringSwitch>(R.id.guard).setOnClickListener { v ->
            store.guard = (v as SpringSwitch).isChecked
            if (store.guard && Build.VERSION.SDK_INT >= 33) {
                (host.application as App).expectingResult = true
                notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else GuardService.sync(host)
        }
        click(R.id.sim) { chooseSim() }
        findViewById<SpringSwitch>(R.id.exclusive).setOnClickListener { v -> setExclusive((v as SpringSwitch).isChecked) }
        click(R.id.status) { diagnose() }
        click(R.id.listSystem) { pickSystem() }
        click(R.id.tile) { addTile() }
        click(R.id.scan) {
            (host.application as App).expectingResult = true
            scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("对准配置二维码").setBeepEnabled(false).setOrientationLocked(false))
        }
        click(R.id.scanImage) {
            (host.application as App).expectingResult = true
            picker.launch("image/*")
        }
        click(R.id.paste) {
            val clip = host.getSystemService(ClipboardManager::class.java).primaryClip
            val text = clip?.getItemAt(0)?.coerceToText(host)?.toString().orEmpty()
            if (text.isBlank()) toast("剪贴板是空的") else importText(text)
        }
        click(R.id.export) {
            confirm("导出备份", "备份文件包含明文的 APN 用户名和密码，请妥善保管。") {
                (host.application as App).expectingResult = true
                exporter.launch("apn_configs.json")
            }
        }
        click(R.id.importBtn) {
            (host.application as App).expectingResult = true
            importer.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
        }
        click(R.id.exportLog) {
            confirm("导出诊断日志", "包含机型、系统版本、APN 名称和地址、操作记录，不含账号密码。发送前可以先打开看一下。") {
                (host.application as App).expectingResult = true
                logExporter.launch("apnlock_log.txt")
            }
        }
        click(R.id.readSystem) {
            lifecycleScope.launch {
                Controller.readSystem(host)
                    .onSuccess { store.upsert(it); toast("已添加：${it.name}") }
                    .onFailure { alert("读取失败", it.message ?: it.toString()) }
            }
        }
        findViewById<SpringSwitch>(R.id.blockSettings).setOnClickListener { v ->
            val on = (v as SpringSwitch).isChecked
            run(if (on) "已禁止修改移动网络设置" else "已解除限制") { Controller.blockNetworkSettings(host, on) }
        }
    }

    override fun onDestroyView() {
        Shizuku.removeRequestPermissionResultListener(shizukuListener)
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun click(id: Int, action: () -> Unit) = findViewById<View>(id).setOnClickListener { action() }

    fun render() {
        val box = findViewById<LinearLayout>(R.id.modes)
        box.removeAllViews()
        val current = Controller.mode(host)
        for (m in Mode.values()) {
            val v = LayoutInflater.from(host).inflate(R.layout.item_mode, box, false)
            v.findViewById<TextView>(R.id.title).text = m.title
            v.findViewById<TextView>(R.id.desc).text = m.desc
            v.findViewById<TextView>(R.id.state).text = when {
                m == current -> "使用中"
                Controller.available(host, m) -> "可用"
                else -> "授权 ›"
            }
            v.setOnClickListener { choose(m) }
            box.addView(v)
        }
        val isOwner = DpmApn.isDeviceOwner(host)
        findViewById<View>(R.id.activate).visibility = if (isOwner) View.GONE else View.VISIBLE
        findViewById<View>(R.id.copyAdb).visibility = if (isOwner) View.GONE else View.VISIBLE
        findViewById<View>(R.id.release).visibility = if (isOwner) View.VISIBLE else View.GONE
        findViewById<SpringSwitch>(R.id.blockSettings).apply {
            isEnabled = current?.canLock == true
            isChecked = Controller.networkSettingsBlocked(host)
        }
        findViewById<SpringSwitch>(R.id.guard).isChecked = store.guard
        findViewById<SpringSwitch>(R.id.exclusive).isChecked = store.exclusive
        findViewById<TextView>(R.id.sim).text = "使用哪张卡：${simNames[store.simSlot]}"
        findViewById<TextView>(R.id.password).text = if (AppLock.enabled(host)) "修改或关闭应用密码" else "设置应用密码"
    }

    private val simNames = listOf("默认数据卡", "卡 1", "卡 2")

    private fun chooseSim() {
        val options = listOf(
            "默认数据卡" to "跟随系统的移动数据设置", "卡 1" to "只影响 Shizuku / Root 模式的写入目标",
            "卡 2" to "设备所有者 / Dhizuku 按运营商代码生效"
        )
        Ios.picker(host, "使用哪张卡", options, setOf(store.simSlot), false) { chosen ->
            lifecycleScope.launch {
                if (chosen.first() != store.simSlot && store.activeMode != null) {
                    val r = Controller.restore(host)
                    if (r.isFailure) { alert("无法切换", r.exceptionOrNull()?.message ?: ""); return@launch }
                    toast("已恢复默认 APN，请重新启用配置")
                }
                store.simSlot = chosen.first()
                render()
            }
        }
    }

    private fun setExclusive(on: Boolean) {
        lifecycleScope.launch {
            if (store.activeMode == Mode.SHIZUKU.name) {
                val r = Controller.restore(host)
                if (r.isFailure) { alert("无法切换", r.exceptionOrNull()?.message ?: ""); render(); return@launch }
                toast("已恢复默认 APN，请重新启用配置")
            }
            store.exclusive = on
            render()
        }
    }

    private fun pickSystem() {
        toast("正在读取")
        lifecycleScope.launch {
            Controller.listSystem(host)
                .onSuccess { all ->
                    Ios.picker(host, "选择要导入的 APN", all.map { it.name to "${it["apn"]} · ${it["apnType"]}" },
                        emptySet(), true) { chosen ->
                        chosen.forEach { store.upsert(all[it]) }
                        if (chosen.isNotEmpty()) toast("已导入 ${chosen.size} 条")
                    }
                }
                .onFailure { alert("读取失败", it.message ?: it.toString()) }
        }
    }

    private fun diagnose() {
        toast("正在检查，请稍候")
        lifecycleScope.launch {
            val info = Controller.status(host).getOrElse { "读取失败：${it.message}" }
            alert("状态诊断", "$info\n网络：${NetTest.run(host)}")
        }
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) {
            alert("添加快捷开关", "下拉控制中心，点编辑，把“APN Lock”拖进去。")
            return
        }
        host.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(host, ApnTileService::class.java), "APN Lock",
            Icon.createWithResource(host, R.drawable.ic_apn), host.mainExecutor
        ) { result -> if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) toast("已经添加过了") }
    }

    private fun choose(m: Mode) {
        if (Controller.available(host, m)) { switchMode(m); return }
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
                val r = Controller.restore(host)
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
            check(Dhizuku.init(host))
            Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                override fun onRequestPermission(grantResult: Int) {
                    host.runOnUiThread {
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
                Controller.activateDeviceOwner(host)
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
        val input = host.passwordInput(if (AppLock.enabled(host)) "新密码（留空则关闭）" else "新密码（至少 4 位）")
        Ios.alert(host, "应用密码", okText = "确定", cancelText = "取消", input = input) {
            val pw = input.text.toString()
            when {
                pw.isEmpty() && AppLock.enabled(host) -> { AppLock.clear(host); toast("已关闭密码") }
                pw.length < 4 -> { toast("密码至少 4 位"); return@alert false }
                else -> alert("请抄下恢复码", "${AppLock.setPassword(host, pw)}\n\n忘记密码时在解锁框输入它。只显示这一次。")
            }
            render()
            true
        }
    }

    private fun export(uri: Uri) {
        runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { w ->
                w.write(JSONArray(store.list().map { it.json }).toString(2))
            }
        }.onSuccess { toast("导出成功") }.onFailure { alert("导出失败", it.message ?: "") }
    }

    private fun importText(text: String) {
        runCatching { require(text.length <= 1_000_000) { "内容过大" }; merge(text) }
            .onSuccess { alert("导入完成", it) }.onFailure { alert("导入失败", "不是有效的 APN 配置。") }
    }

    private fun merge(text: String): String {
        val body = text.trim()
        val array = JSONArray(if (body.startsWith("{")) "[$body]" else body)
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
        return "导入 $added 条，跳过 $skipped 条（重复或无效）"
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
            merge(text)
        }.onSuccess { alert("导入完成", it) }.onFailure { alert("导入失败", "请检查文件格式。${it.message ?: ""}") }
    }
}
