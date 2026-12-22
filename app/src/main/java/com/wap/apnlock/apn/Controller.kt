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
    SHIZUKU("Shizuku", "仅切换 APN，用户仍可在系统设置里改回"),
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
        ShellApn(c, if (m == Mode.ROOT) RootShell else ShizukuShell, m == Mode.ROOT)

    private suspend fun <T> locked(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        mutex.withLock { runCatching { block() }.onFailure { DiagLog.error("操作", it) } }
    }

    /** 当前 SIM 卡的 MCC+MNC */
    fun simNumeric(c: Context): String = runCatching {
        c.getSystemService(TelephonyManager::class.java)
            .createForSubscriptionId(SubscriptionManager.getDefaultDataSubscriptionId()).simOperator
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
                part("SIM") { "numeric=$sim subId=${SubscriptionManager.getDefaultDataSubscriptionId()}" }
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
                    val id = SubscriptionManager.getDefaultDataSubscriptionId()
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
            if (p.int("mvnoType", -1) >= 0) listOf("虚拟运营商设置在此模式下不写入") else emptyList()
        } else shell(c, m).apply(p)
        store.activeId = p.id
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

    suspend fun readSystem(c: Context) = locked {
        val m = mode(c)?.takeIf { !it.canLock }
            ?: Mode.values().lastOrNull { !it.canLock && available(c, it) }
            ?: error("读取系统 APN 需要 Shizuku 或 Root 授权")
        shell(c, m).readCurrent() ?: error("没有读到当前 APN")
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
