package com.sraiy.apnlock.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Store(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("sraiy_apn_prefs", Context.MODE_PRIVATE)

    fun list(): MutableList<Profile> {
        val a = runCatching { JSONArray(p.getString("apn_list", "[]")) }.getOrDefault(JSONArray())
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Profile(it) }.toMutableList()
        // 旧版数据没有 id，首次读取时补齐并写回
        if ((0 until a.length()).any { a.optJSONObject(it)?.has("id") == true }.not() && list.isNotEmpty()) save(list)
        return list
    }

    fun save(list: List<Profile>) {
        p.edit().putString("apn_list", JSONArray(list.map { it.json }).toString()).apply()
    }

    fun find(id: String?) = list().firstOrNull { it.id == id }

    fun upsert(profile: Profile) {
        val l = list()
        val i = l.indexOfFirst { it.id == profile.id }
        if (i < 0) l.add(profile) else l[i] = profile
        save(l)
    }

    fun remove(id: String) = save(list().filterNot { it.id == id })

    var mode: String?
        get() = p.getString("mode_override", null)
        set(v) { p.edit().putString("mode_override", v).apply() }

    var activeId: String?
        get() = p.getString("active_id", null)
        set(v) { p.edit().putString("active_id", v).apply() }

    var activeMode: String?
        get() = p.getString("active_mode", null)
        set(v) { p.edit().putString("active_mode", v).apply() }

    /** Shizuku/Root 模式下本应用改过什么，恢复时只撤销这些 */
    var shellJournal: JSONObject
        get() = runCatching { JSONObject(p.getString("shell_journal", "{}")!!) }.getOrDefault(JSONObject())
        set(v) { p.edit().putString("shell_journal", v.toString()).commit() }

    var agreed: Boolean
        get() = p.getBoolean("agreed", false)
        set(v) { p.edit().putBoolean("agreed", v).apply() }
}
