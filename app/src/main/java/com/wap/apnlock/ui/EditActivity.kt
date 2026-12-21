package com.wap.apnlock.ui

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.wap.apnlock.R
import com.wap.apnlock.apn.Controller
import com.wap.apnlock.core.Profile
import com.wap.apnlock.core.Store
import kotlinx.coroutines.launch
import org.json.JSONObject

class EditActivity : BaseActivity() {
    private lateinit var store: Store
    private lateinit var profile: Profile
    private var isNew = true

    private val texts = mapOf(
        "name" to R.id.name, "apn" to R.id.apn, "mcc" to R.id.mcc, "mnc" to R.id.mnc,
        "user" to R.id.user, "pass" to R.id.pass, "proxy" to R.id.proxy, "port" to R.id.port,
        "mmsc" to R.id.mmsc, "mmsProxy" to R.id.mmsProxy, "mmsPort" to R.id.mmsPort,
        "profileId" to R.id.profileId, "carrierId" to R.id.carrierId, "mtu4" to R.id.mtu4, "mtu6" to R.id.mtu6
    )
    private val authNames = arrayOf("无", "PAP", "CHAP", "PAP 或 CHAP")
    private val protocolNames = arrayOf("IPv4", "IPv6", "IPv4/IPv6")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setup(R.layout.activity_edit, true)
        val existing = store.find(intent.getStringExtra("id"))
        isNew = existing == null
        profile = existing ?: Profile().apply { json.put("protocol", 2); json.put("roamingProtocol", 2) }
        title = if (isNew) "新建 APN" else "编辑 APN"

        for ((key, id) in texts) field(id).setText(profile[key])
        dropdown(R.id.auth, authNames, profile.int("authType"))
        dropdown(R.id.protocol, protocolNames, profile.int("protocol"))
        dropdown(R.id.roaming, protocolNames, profile.int("roamingProtocol"))
        multi(R.id.apnType, "APN 类型", arrayOf("default", "mms", "supl", "dun", "hipri", "fota", "ims", "cbs", "ia", "mcx", "xcap", "emergency"), profile["apnType"])
        multi(R.id.networkType, "承载网络类型", arrayOf("NR", "LTE", "UMTS", "CDMA", "GSM"), profile["networkType"])
        findViewById<MaterialSwitch>(R.id.persistent).isChecked = profile.bool("persistent")
        findViewById<MaterialSwitch>(R.id.alwaysOn).isChecked = profile.bool("alwaysOn")

        findViewById<View>(R.id.advancedToggle).setOnClickListener {
            val a = findViewById<View>(R.id.advanced)
            a.visibility = if (a.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.save).setOnClickListener { save() }
    }

    private fun field(id: Int) = findViewById<EditText>(id)

    private fun dropdown(id: Int, items: Array<String>, selected: Int) {
        val v = findViewById<MaterialAutoCompleteTextView>(id)
        v.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, items))
        v.setText(items[selected.coerceIn(items.indices)], false)
        v.tag = selected.coerceIn(items.indices)
        v.setOnItemClickListener { _, _, pos, _ -> v.tag = pos }
    }

    private fun multi(id: Int, title: String, items: Array<String>, value: String) {
        val v = findViewById<TextView>(id)
        v.text = value
        v.setOnClickListener {
            val current = v.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val checked = BooleanArray(items.size) { items[it] in current }
            MaterialAlertDialogBuilder(this).setTitle(title)
                .setMultiChoiceItems(items, checked) { _, i, c -> checked[i] = c }
                .setPositiveButton("确定") { _, _ ->
                    // 保留列表之外的自定义类型
                    v.text = (items.filterIndexed { i, _ -> checked[i] } + current.filterNot { it in items }).joinToString(",")
                }
                .setNegativeButton("取消", null).show()
        }
    }

    private fun save() {
        val edited = Profile(JSONObject(profile.json.toString()))
        for ((key, id) in texts) edited[key] = field(id).text.toString()
        edited.json.put("authType", findViewById<View>(R.id.auth).tag as Int)
        edited.json.put("protocol", findViewById<View>(R.id.protocol).tag as Int)
        edited.json.put("roamingProtocol", findViewById<View>(R.id.roaming).tag as Int)
        edited["apnType"] = findViewById<TextView>(R.id.apnType).text.toString()
        edited["networkType"] = findViewById<TextView>(R.id.networkType).text.toString()
        edited.json.put("persistent", findViewById<MaterialSwitch>(R.id.persistent).isChecked)
        edited.json.put("alwaysOn", findViewById<MaterialSwitch>(R.id.alwaysOn).isChecked)
        edited.error()?.let { toast(it); return }
        store.upsert(edited)
        profile = edited
        if (store.activeId != edited.id) { finish(); return }
        // 正在使用的配置：保存后立即重新应用
        findViewById<View>(R.id.save).isEnabled = false
        lifecycleScope.launch {
            Controller.apply(this@EditActivity, edited)
                .onSuccess {
                    if (it.isNotEmpty()) toast("系统不支持，已跳过：${it.joinToString("、")}")
                    finish()
                }
                .onFailure {
                    findViewById<View>(R.id.save).isEnabled = true
                    alert("已保存，但应用失败", it.message ?: it.toString())
                }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (!isNew) menu.add("删除").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.title != "删除") return super.onOptionsItemSelected(item)
        confirm("删除配置", "确定删除“${profile.name}”？") {
            lifecycleScope.launch {
                val r = if (store.activeId == profile.id) Controller.restore(this@EditActivity) else Result.success(Unit)
                r.onSuccess { store.remove(profile.id); finish() }
                    .onFailure { alert("无法删除", "恢复默认 APN 失败：${it.message}") }
            }
        }
        return true
    }
}
