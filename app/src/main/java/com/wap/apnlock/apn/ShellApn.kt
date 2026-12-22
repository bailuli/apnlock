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

    private val subId = Controller.subId(context)
    private fun preferUri(sub: Int) =
        if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) "$base/preferapn/subId/$sub" else "$base/preferapn"

    /** content 命令用冒号分隔“列:类型:值”，值里的冒号和反斜杠必须转义 */
    private fun escape(v: String) = v.replace("\\", "\\\\").replace(":", "\\:")

    private fun sql(s: String) = "'" + s.replace("'", "''") + "'"

    private suspend fun run(vararg argv: String): String {
        val r = shell.exec(*argv)
        check(r.ok) { "系统命令失败：" + (r.out.lineSequence().firstOrNull { "[ERROR]" in it } ?: r.out.trim().lineSequence().firstOrNull().orEmpty()).take(160) }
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

    /** 返回需要告诉用户的提示 */
    suspend fun apply(p: Profile): List<String> {
        restore() // 先撤销上一次的改动
        val where = "name=${sql(p.name)} AND apn=${sql(p["apn"])} AND numeric=${sql(p.numeric)}"
        // 系统判重不看名称，相同内容会合并进旧条目，所以要记下该运营商下的全部旧 id
        val before = ids("numeric=${sql(p.numeric)}").toSet()
        val journal = JSONObject().put("sub", subId).put("where", where)
        preferredId(subId)?.let { journal.put("previous", it) }
        store.shellJournal = journal

        val args = mutableListOf("content", "insert", "--uri", base)
        fun bind(col: String, value: String, type: String = "s") {
            args += "--bind"
            args += "$col:$type:${escape(value)}"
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
        for ((key, col) in listOf("user" to "user", "pass" to "password") + textColumns.map { it.first to it.second }) {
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
        // user_editable 参与系统判重：设为 0 可避免合并进系统预置条目
        bind("user_editable", "0", "i")
        run(*args.toTypedArray())

        val matches = ids(where)
        val inserted = matches.filterNot { it in before }.maxByOrNull { it.toLong() }
        val id = inserted ?: matches.maxByOrNull { it.toLong() }
            ?: error("APN 未写入，当前系统可能禁止此操作。请导出诊断日志")
        val notes = mutableListOf<String>()
        if (inserted != null) store.shellJournal = journal.put("inserted", inserted)
        else notes += "系统里已有相同的 APN，已直接切换到它，没有新增"

        val failed = verifyFields(id, p, inserted != null)
        if (failed.isNotEmpty()) notes += "以下项目没有写入成功：${failed.joinToString("、")}"

        if (lock) {
            val others = ids("numeric=${sql(p.numeric)} AND carrier_enabled=1 AND _id!=$id")
            store.shellJournal = journal.put("disabled", JSONArray(others))
            if (others.isNotEmpty()) setEnabled(others, false)
        }
        prefer(id, subId)
        check(preferredId(subId) == id) { "APN 已添加，但系统没有切换过去（请检查 MCC/MNC 是否与 SIM 卡一致）" }
        return notes
    }

    private val textColumns = listOf(
        Triple("proxy", "proxy", "代理"), Triple("port", "port", "代理端口"), Triple("mmsc", "mmsc", "MMSC"),
        Triple("mmsProxy", "mmsproxy", "彩信代理"), Triple("mmsPort", "mmsport", "彩信端口")
    )

    private suspend fun column(id: String, col: String): String? {
        val r = shell.exec("content", "query", "--uri", base, "--projection", col, "--where", "_id=$id")
        return if (r.ok && r.out.contains("$col=")) r.out.substringAfter("$col=").trim() else null
    }

    /** 写完逐项读回核对，不一致时补写一次（只改本应用新增的条目）。返回仍不一致的项目 */
    private suspend fun verifyFields(id: String, p: Profile, own: Boolean): List<String> {
        val wanted = mutableListOf<Triple<String, String, String>>() // 列名、值、显示名
        for ((key, col, label) in textColumns) if (p[key].isNotEmpty()) wanted += Triple(col, p[key], label)
        val mask = DpmApn.networkMask(p["networkType"])
        if (mask != 0) wanted += Triple("network_type_bitmask", mask.toString(), "承载网络类型")
        for ((key, col, label) in listOf(
            Triple("profileId", "profile_id", "Profile ID"), Triple("carrierId", "carrier_id", "Carrier ID"),
            Triple("mtu4", "mtu_v4", "IPv4 MTU"), Triple("mtu6", "mtu_v6", "IPv6 MTU")
        )) p[key].toIntOrNull()?.let { wanted += Triple(col, it.toString(), label) }
        if (p.bool("persistent")) wanted += Triple("modem_cognitive", "1", "永久驻留")
        if (p.bool("alwaysOn")) wanted += Triple("always_on", "1", "始终保持连接")

        val failed = mutableListOf<String>()
        for ((col, value, label) in wanted) {
            var actual = column(id, col)
            if (actual != value && own) {
                val type = if (value.toIntOrNull() != null && col !in setOf("port", "mmsport")) "i" else "s"
                shell.exec("content", "update", "--uri", base, "--bind", "$col:$type:${escape(value)}", "--where", "_id=$id")
                actual = column(id, col)
            }
            if (actual != value) failed += label
        }
        return failed
    }

    /** 只把首选项指回本应用写入的条目，不重新插入 */
    suspend fun reprefer(): Boolean {
        val j = store.shellJournal
        val id = j.optString("inserted")
        if (!id.matches(Regex("\\d+")) || id !in ids("_id=$id AND ${j.optString("where")}")) return false
        prefer(id, j.optInt("sub", subId))
        return preferredId(subId) == id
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
