package com.wap.apnlock.apn

import android.content.Context
import android.telephony.SubscriptionManager
import com.wap.apnlock.core.Profile
import com.wap.apnlock.core.Store
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shizuku / Root：通过 content 命令操作系统 APN 库。
 * 原则：只删除本应用插入的记录，只恢复本应用停用的记录（记录在 journal 里）。
 * lock=true（Root）时额外停用同运营商的其他 APN。
 */
class ShellApn(context: Context, private val shell: Shell, private val lock: Boolean) {
    private val store = Store(context)
    private val base = "content://telephony/carriers"

    private val subId = SubscriptionManager.getDefaultDataSubscriptionId()
    private fun preferUri(sub: Int) =
        if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) "$base/preferapn/subId/$sub" else "$base/preferapn"

    private fun sql(s: String) = "'" + s.replace("'", "''") + "'"

    private suspend fun run(vararg argv: String): String {
        val r = shell.exec(*argv)
        check(r.ok) { "系统命令失败：" + r.out.trim().lineSequence().firstOrNull().orEmpty().take(160) }
        return r.out
    }

    private suspend fun ids(where: String): List<String> {
        val out = run("content", "query", "--uri", base, "--projection", "_id", "--where", where)
        return Regex("_id=(\\d+)").findAll(out).map { it.groupValues[1] }.toList()
    }

    private suspend fun preferredId(sub: Int): String? =
        Regex("_id=(\\d+)").find(run("content", "query", "--uri", preferUri(sub), "--projection", "_id"))?.groupValues?.get(1)

    private suspend fun prefer(id: String, sub: Int) {
        run("content", "insert", "--uri", preferUri(sub), "--bind", "apn_id:i:$id")
    }

    /** 返回系统不支持、被跳过的高级选项 */
    suspend fun apply(p: Profile): List<String> {
        restore() // 先撤销上一次的改动
        val where = "name=${sql(p.name)} AND apn=${sql(p["apn"])} AND numeric=${sql(p.numeric)}"
        val before = ids(where).toSet()
        val journal = JSONObject().put("sub", subId).put("where", where)
        preferredId(subId)?.let { journal.put("previous", it) }
        store.shellJournal = journal

        val args = mutableListOf("content", "insert", "--uri", base)
        fun bind(col: String, value: String, type: String = "s") {
            args += "--bind"
            args += "$col:$type:$value"
        }
        bind("name", p.name)
        bind("apn", p["apn"])
        bind("mcc", p["mcc"])
        bind("mnc", p["mnc"])
        bind("numeric", p.numeric)
        bind("type", p.types.joinToString(","))
        bind("authtype", p.int("authType").toString(), "i")
        bind("protocol", protocol(p.int("protocol")))
        bind("roaming_protocol", protocol(p.int("roamingProtocol")))
        for ((key, col) in listOf("user" to "user", "pass" to "password", "proxy" to "proxy", "port" to "port",
            "mmsc" to "mmsc", "mmsProxy" to "mmsproxy", "mmsPort" to "mmsport")) {
            if (p[key].isNotEmpty()) bind(col, p[key])
        }
        val mvno = listOf("spn", "imsi", "gid", "iccid").getOrNull(p.int("mvnoType", -1))
        if (mvno != null && p["mvnoData"].isNotEmpty()) {
            bind("mvno_type", mvno)
            bind("mvno_match_data", p["mvnoData"])
        }
        val mask = DpmApn.networkMask(p["networkType"])
        if (mask != 0) bind("network_type_bitmask", mask.toString(), "i")
        if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) bind("sub_id", subId.toString(), "i")
        bind("carrier_enabled", "1", "i")
        run(*args.toTypedArray())

        val id = ids(where).filterNot { it in before }.maxByOrNull { it.toLong() }
            ?: error("APN 未写入，当前系统可能禁止此操作")
        store.shellJournal = journal.put("inserted", id)
        val skipped = writeOptional(id, p)

        if (lock) {
            val others = ids("numeric=${sql(p.numeric)} AND carrier_enabled=1 AND _id!=$id")
            store.shellJournal = journal.put("disabled", JSONArray(others))
            if (others.isNotEmpty()) setEnabled(others, false)
        }
        prefer(id, subId)
        check(preferredId(subId) == id) { "APN 已添加，但系统没有切换过去（请检查 MCC/MNC 是否与 SIM 卡一致）" }
        return skipped
    }

    /** 这些列随系统版本而异，逐项写入，失败不影响启用 */
    private suspend fun writeOptional(id: String, p: Profile): List<String> {
        suspend fun set(col: String, value: Int) =
            shell.exec("content", "update", "--uri", base, "--bind", "$col:i:$value", "--where", "_id=$id").ok

        val skipped = mutableListOf<String>()
        for ((key, col, label) in listOf(
            Triple("profileId", "profile_id", "Profile ID"), Triple("carrierId", "carrier_id", "Carrier ID"),
            Triple("mtu4", "mtu_v4", "IPv4 MTU"), Triple("mtu6", "mtu_v6", "IPv6 MTU")
        )) {
            val value = p[key].toIntOrNull() ?: continue
            // 旧系统没有 mtu_v4，退回 mtu
            if (!set(col, value) && !(col == "mtu_v4" && set("mtu", value))) skipped += label
        }
        if (p.bool("persistent") && !set("modem_cognitive", 1)) skipped += "永久驻留"
        if (p.bool("alwaysOn") && !set("always_on", 1)) skipped += "始终保持连接"
        return skipped
    }

    suspend fun restore() {
        val j = store.shellJournal
        if (j.length() == 0) return
        j.optJSONArray("disabled")?.let { a ->
            if (a.length() > 0) setEnabled((0 until a.length()).map { a.getString(it) }, true)
        }
        val previous = j.optString("previous")
        if (previous.isNotEmpty()) prefer(previous, j.optInt("sub", subId))
        val inserted = j.optString("inserted")
        if (inserted.matches(Regex("\\d+"))) {
            // 同时比对内容，避免系统重置后 id 被别的 APN 占用
            run("content", "delete", "--uri", base, "--where", "_id=$inserted AND ${j.getString("where")}")
        }
        store.shellJournal = JSONObject()
    }

    private suspend fun setEnabled(ids: List<String>, enabled: Boolean) {
        run("content", "update", "--uri", base, "--bind", "carrier_enabled:i:${if (enabled) 1 else 0}",
            "--where", "_id IN (${ids.joinToString(",")})")
    }

    suspend fun effective(): String? = readCurrent()?.let { "${it["name"]} (${it["apn"]})" }

    /** 读取系统当前首选 APN */
    suspend fun readCurrent(): Profile? {
        val cols = listOf("name", "apn", "mcc", "mnc", "type", "user", "password", "proxy", "port",
            "mmsc", "mmsproxy", "mmsport", "authtype")
        val out = run("content", "query", "--uri", preferUri(subId), "--projection", cols.joinToString(":"))
        val line = out.lineSequence().firstOrNull { it.startsWith("Row:") } ?: return null
        val values = parseRow(line, cols)
        fun v(k: String) = values[k].orEmpty().let { if (it == "NULL") "" else it }
        return Profile().apply {
            for (k in listOf("name", "apn", "mcc", "mnc", "user", "proxy", "port", "mmsc")) set(k, v(k))
            set("apnType", v("type"))
            set("pass", v("password"))
            set("mmsProxy", v("mmsproxy"))
            set("mmsPort", v("mmsport"))
            json.put("authType", v("authtype").toIntOrNull()?.coerceIn(0, 3) ?: 0)
        }
    }

    private fun parseRow(line: String, cols: List<String>): Map<String, String> {
        val result = mutableMapOf<String, String>()
        var pos = 0
        cols.forEachIndexed { i, col ->
            val start = line.indexOf("$col=", pos)
            if (start >= 0) {
                val from = start + col.length + 1
                val next = cols.getOrNull(i + 1)?.let { line.indexOf(", $it=", from) } ?: -1
                val to = if (next >= 0) next else line.length
                result[col] = line.substring(from, to)
                pos = to
            }
        }
        return result
    }

    private fun protocol(v: Int) = when (v) {
        1 -> "IPV6"
        2 -> "IPV4V6"
        else -> "IP"
    }
}
