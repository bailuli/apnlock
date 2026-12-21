package com.sraiy.apnlock.core

import org.json.JSONObject
import java.util.UUID

/** 沿用原版 JSON 字段名，旧备份可以直接导入。 */
class Profile(val json: JSONObject = JSONObject()) {
    init {
        if (json.optString("id").isEmpty()) json.put("id", UUID.randomUUID().toString())
    }

    val id: String get() = json.getString("id")
    operator fun get(key: String): String = json.optString(key, "").trim()
    operator fun set(key: String, value: String) { json.put(key, value.trim()) }
    fun int(key: String, def: Int = 0) = json.optInt(key, def)
    fun bool(key: String) = json.optBoolean(key, false)

    val name get() = get("name").ifEmpty { get("apn") }
    val numeric get() = get("mcc") + get("mnc")
    val types get() = get("apnType").lowercase().split(",").map { it.trim() }.filter { it.isNotEmpty() }
        .ifEmpty { listOf("default", "supl") }

    fun error(): String? {
        if (get("apn").isEmpty()) return "请填写接入点 (APN)"
        if (!get("mcc").matches(Regex("\\d{3}"))) return "MCC 应为 3 位数字"
        if (!get("mnc").matches(Regex("\\d{2,3}"))) return "MNC 应为 2 或 3 位数字"
        for (k in listOf("port", "mmsPort")) {
            val v = get(k)
            if (v.isNotEmpty() && v.toIntOrNull() !in 1..65535) return "端口号应在 1-65535 之间"
        }
        if (values().any { it.contains('\n') }) return "内容不能包含换行"
        return null
    }

    private fun values() = json.keys().asSequence().map { json.optString(it) }.toList()

    /** 用于导入去重：忽略 id 和启用状态 */
    fun signature() = listOf("name", "apn", "mcc", "mnc", "apnType", "user", "pass", "proxy", "port")
        .joinToString("\u0001") { get(it) }
}
