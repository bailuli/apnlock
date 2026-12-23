package com.wap.apnlock.apn

import android.content.Context
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.wap.apnlock.core.DiagLog
import com.wap.apnlock.core.Profile
import com.wap.apnlock.core.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Mode(val title: String, val desc: String) {
    DO("设备所有者", "可强制锁定，重启后有效。推荐"),
    DHIZUKU("Dhizuku", "通过 Dhizuku 代理，可强制锁定"),
    SHIZUKU("Shizuku", "仅切换 APN，可能被系统切回默认。锁定请用 Dhizuku"),
    ROOT("Root", "修改系统 APN 库，并停用同运营商其他 APN");

    val canLock get() = this == DO || this == DHIZUKU
}

/** 所有 APN 操作的唯一入口，串行执行 */
object Controller {
    private val mutex = Mutex()
    var rootGranted = false

    fun available(c: Context, m: Mode) = when (m) {
        Mode.DO -> DpmApn.isDeviceOwner(c)
        Mode.DHIZUKU -> DpmApn.dhizukuGranted(c)
        Mode.SHIZUKU -> ShizukuShell.granted()
        Mode.ROOT -> rootGranted
    }

    /** 用户选过的模式优先；未选过时按能力从强到弱挑。不可用时不静默降级。 */
    fun mode(c: Context): Mode? {
        val chosen = Mode.values().firstOrNull { it.name == Store(c).mode }
        if (chosen != null) return chosen.takeIf { available(c, it) }
        return Mode.values().firstOrNull { available(c, it) }
    }

    suspend fun prepare(c: Context) {
        if (Store(c).mode == Mode.ROOT.name) rootGranted = RootShell.available()
    }

    private fun dpm(c: Context, m: Mode) = if (m == Mode.DO) DpmApn.native(c) else DpmApn.dhizuku(c)
    private fun shell(c: Context, m: Mode) =
        ShellApn(c, if (m == Mode.ROOT) RootShell else ShizukuShell,
            m == Mode.ROOT || Store(c).exclusive)

    private suspend fun <T> locked(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        mutex.withLock { runCatching { block() }.onFailure { DiagLog.error("操作", it) } }
    }

    /** 设置里选定的卡；没插卡时回落到默认数据卡 */
    fun subId(c: Context): Int {
        val slot = Store(c).simSlot - 1
        val chosen = if (slot < 0) null else runCatching {
            if (Build.VERSION.SDK_INT >= 34) SubscriptionManager.getSubscriptionId(slot)
            else (SubscriptionManager::class.java.getMethod("getSubId", Int::class.javaPrimitiveType)
                .invoke(null, slot) as IntArray?)?.firstOrNull()
        }.getOrNull()
        return chosen?.takeIf { it >= 0 } ?: SubscriptionManager.getDefaultDataSubscriptionId()
    }

    /** 当前 SIM 卡的 MCC+MNC */
    fun simNumeric(c: Context): String = runCatching {
        c.getSystemService(TelephonyManager::class.java)
            .createForSubscriptionId(subId(c)).simOperator
    }.getOrDefault("")

    suspend fun report(c: Context): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val store = Store(c)
            val sim = simNumeric(c)
            buildString {
                suspend fun part(title: String, block: suspend () -> String) {
                    appendLine("== $title ==")
                    appendLine(runCatching { block() }.getOrElse { "读取失败：$it" })
                }
                part("设备") {
                    val version = c.packageManager.getPackageInfo(c.packageName, 0).versionName
                    "应用 $version\n${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n${Build.DISPLAY}"
                }
                part("授权") {
                    "选择=${store.mode} 当前=${mode(c)} 启用时=${store.activeMode}\n" +
                        Mode.values().joinToString(" ") { "$it=${available(c, it)}" }
                }
                part("SIM") { "numeric=$sim subId=${subId(c)} 卡槽设置=${store.simSlot}" }
                part("启用的配置") {
                    val p = store.find(store.activeId) ?: return@part "无"
                    val json = org.json.JSONObject(p.json.toString())
                    for (k in listOf("user", "pass")) if (json.optString(k).isNotEmpty()) json.put(k, "***")
                    json.toString(2)
                }
                part("改动记录") { store.shellJournal.toString() }
                mode(c)?.takeIf { it.canLock }?.let { m -> part("设备所有者接口") { dpm(c, m).describe() } }
                val shellMode = listOf(Mode.SHIZUKU, Mode.ROOT).firstOrNull { available(c, it) }
                if (shellMode != null) {
                    val sh: Shell = if (shellMode == Mode.ROOT) RootShell else ShizukuShell
                    val cols = "_id:name:apn:numeric:type:protocol:proxy:port:mmsc:mmsproxy:mmsport:carrier_enabled:sub_id"
                    val id = subId(c)
                    part("首选 APN") {
                        sh.exec("content", "query", "--uri", "content://telephony/carriers/preferapn/subId/$id", "--projection", cols).out
                    }
                    if (sim.matches(Regex("\\d{5,6}"))) part("本运营商 APN 列表") {
                        sh.exec("content", "query", "--uri", "content://telephony/carriers", "--projection", cols,
                            "--where", "numeric='$sim'").out
                    }
                }
                part("运行日志") { DiagLog.read() }
            }
        }
    }

    suspend fun apply(c: Context, p: Profile) = locked {
        p.error()?.let { error(it) }
        val m = mode(c) ?: error("当前授权方式不可用，请到设置里检查")
        DiagLog.add("启用 ${p.name} 方式=$m")
        val store = Store(c)
        if (store.activeMode != null && store.activeMode != m.name) restoreInner(c)
        // 先记录，中途失败也能通过“恢复默认”清理
        store.activeMode = m.name
        store.activeId = null
        val skipped = if (m.canLock) {
            val d = dpm(c, m)
            d.apply(p)
            DiagLog.add(d.describe())
            listOfNotNull(
                "虚拟运营商设置在此模式下不写入".takeIf { p.int("mvnoType", -1) >= 0 },
                "“服务器”在此模式下不写入".takeIf { p["server"].isNotEmpty() })
        } else shell(c, m).apply(p)
        store.activeId = p.id
        store.lastId = p.id
        skipped
    }

    suspend fun restore(c: Context) = locked { restoreInner(c) }

    private suspend fun restoreInner(c: Context) {
        val store = Store(c)
        val m = Mode.values().firstOrNull { it.name == store.activeMode } ?: return
        DiagLog.add("恢复默认 方式=$m")
        if (m.canLock) dpm(c, m).restore() else shell(c, m).restore()
        store.activeId = null
        store.activeMode = null
    }

    /** 系统里实际生效的 APN，null 表示未锁定或读不到 */
    suspend fun effective(c: Context) = locked {
        val m = mode(c) ?: return@locked null
        if (m.canLock) dpm(c, m).effective() else shell(c, m).effective()
    }

    /** 后台守护用：返回 null 表示正常，否则返回做了什么 */
    suspend fun guardCheck(c: Context, fix: Boolean): Result<Boolean> = locked {
        val store = Store(c)
        val p = store.find(store.activeId) ?: return@locked true
        val m = mode(c) ?: error("授权不可用（重启后请先启动 Shizuku）")
        DiagLog.quiet = true
        try {
            val now = if (m.canLock) dpm(c, m).effective() else shell(c, m).effective()
            val ok = if (m.canLock) now != null else now == "${p.name} (${p["apn"]})"
            if (!ok) DiagLog.add("守护：发现 APN 变为 $now")
            if (!ok && fix) {
                if (m.canLock) dpm(c, m).apply(p)
                else if (!shell(c, m).reprefer()) shell(c, m).apply(p)
                DiagLog.add("守护：已切回 ${p.name}")
            }
            ok
        } finally {
            DiagLog.quiet = false
        }
    }

    suspend fun status(c: Context) = locked {
        val store = Store(c)
        val m = mode(c)
        val name = runCatching {
            c.getSystemService(TelephonyManager::class.java).createForSubscriptionId(subId(c)).simOperatorName
        }.getOrDefault("")
        val now = m?.let { if (it.canLock) dpm(c, it).effective() else shell(c, it).effective() }
        val disabled = store.shellJournal.optJSONArray("disabled")?.length() ?: 0
        "授权：${m?.title ?: "不可用"}\nSIM：$name ${simNumeric(c)}（subId ${subId(c)}）\n" +
            "当前 APN：${now ?: "系统默认或读取不到"}\n本应用停用的 APN：$disabled 个\n" +
            "守护：${if (store.guard) "开" else "关"}"
    }

    suspend fun readSystem(c: Context) = locked {
        val m = mode(c)?.takeIf { !it.canLock }
            ?: Mode.values().lastOrNull { !it.canLock && available(c, it) }
            ?: error("读取系统 APN 需要 Shizuku 或 Root 授权")
        shell(c, m).readCurrent() ?: error("没有读到当前 APN")
    }

    /** 当前 SIM 运营商在系统里的全部 APN */
    suspend fun listSystem(c: Context) = locked {
        val m = mode(c)?.takeIf { !it.canLock }
            ?: Mode.values().lastOrNull { !it.canLock && available(c, it) }
            ?: error("读取系统 APN 需要 Shizuku 或 Root 授权")
        val sim = simNumeric(c)
        check(sim.matches(Regex("\\d{5,6}"))) { "读不到 SIM 卡信息" }
        shell(c, m).list(sim).ifEmpty { error("没有读到 APN") }
    }

    suspend fun blockNetworkSettings(c: Context, block: Boolean) = locked {
        val m = mode(c)?.takeIf { it.canLock } ?: error("需要设备所有者或 Dhizuku 模式")
        dpm(c, m).blockNetworkSettings(block)
    }

    fun networkSettingsBlocked(c: Context) =
        runCatching { mode(c)?.takeIf { it.canLock }?.let { dpm(c, it).networkSettingsBlocked() } }.getOrNull() ?: false

    suspend fun activateDeviceOwner(c: Context) = locked {
        val component = DpmApn.admin(c).flattenToShortString()
        val r = ShizukuShell.exec("dpm", "set-device-owner", component)
        check(DpmApn.isDeviceOwner(c)) { r.out.trim().take(400) }
    }

    /** 解除前先撤销锁定和限制，否则会残留 */
    @Suppress("DEPRECATION")
    suspend fun releaseDeviceOwner(c: Context) = locked {
        val d = DpmApn.native(c)
        d.restore()
        d.blockNetworkSettings(false)
        c.getSystemService(android.app.admin.DevicePolicyManager::class.java).clearDeviceOwnerApp(c.packageName)
        Store(c).apply {
            if (activeMode == Mode.DO.name) { activeMode = null; activeId = null }
            if (mode == Mode.DO.name) mode = null
        }
    }
}
