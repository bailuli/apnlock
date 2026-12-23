package com.wap.apnlock.ui

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.wap.apnlock.R
import com.wap.apnlock.apn.Controller
import com.wap.apnlock.core.Profile
import com.wap.apnlock.core.Store
import kotlinx.coroutines.launch
import org.json.JSONObject

class EditActivity : BaseActivity() {
    private lateinit var store: Store
    private lateinit var profile: Profile

    private val texts = mapOf(
        "name" to R.id.name, "apn" to R.id.apn, "mcc" to R.id.mcc, "mnc" to R.id.mnc,
        "user" to R.id.user, "pass" to R.id.pass, "proxy" to R.id.proxy, "port" to R.id.port, "server" to R.id.server,
        "mmsc" to R.id.mmsc, "mmsProxy" to R.id.mmsProxy, "mmsPort" to R.id.mmsPort,
        "profileId" to R.id.profileId, "carrierId" to R.id.carrierId, "mtu4" to R.id.mtu4, "mtu6" to R.id.mtu6,
        "mvnoData" to R.id.mvnoData
    )
    private val selected = mutableMapOf<String, Int>()

    private val authOptions = listOf(
        "无 (None)" to "不进行认证", "PAP" to "明文传输账号密码", "CHAP" to "质询握手，不直接传输密码",
        "PAP or CHAP" to "由网络决定，兼容性最好"
    )
    private val protocolOptions = listOf(
        "IPv4" to "仅使用 IPv4", "IPv6" to "仅使用 IPv6", "IPv4/IPv6" to "双栈，多数运营商推荐"
    )
    private val mvnoOptions = listOf(
        "无 (None)" to "普通运营商卡", "SPN" to "按 SIM 卡上的运营商名称匹配", "IMSI" to "按 IMSI 号段匹配",
        "GID" to "按 SIM 卡的分组标识匹配", "ICCID" to "按 SIM 卡序列号匹配"
    )
    private val apnTypes = listOf(
        "default" to "默认上网，普通手机流量必选",
        "mms" to "收发彩信",
        "supl" to "辅助定位 (A-GPS)，加快 GPS 定位",
        "hipri" to "高优先级流量",
        "fota" to "固件在线升级",
        "cbs" to "运营商品牌服务 / 小区广播类业务",
        "mcx" to "关键通讯（公共安全对讲等）",
        "xcap" to "VoLTE 补充业务设置（呼叫转移等）",
        "dun" to "热点共享 / 网络共享",
        "ham" to "非安卓标准类型，个别厂商定制",
        "ia" to "初始附着：开机注册 4G/5G 网络时使用",
        "pss" to "非安卓标准类型，个别运营商定制",
        "wap" to "WAP 业务（早期手机网页）",
        "wapless" to "非安卓标准类型，个别运营商定制",
        "aol" to "非安卓标准类型，海外旧业务",
        "internet" to "非安卓标准类型，上网请勾选 default",
        "cs" to "非安卓标准类型，个别厂商定制",
        "isp" to "非安卓标准类型，个别运营商定制",
        "ike" to "非安卓标准类型，用于 VPN 密钥协商场景",
        "m2m" to "物联网 / 设备间通信",
        "x-web" to "非安卓标准类型，个别运营商定制",
        "voicemail" to "可视语音信箱",
        "video" to "视频业务",
        "mm" to "非安卓标准类型，个别运营商定制",
        "ims" to "VoLTE / VoNR 高清通话与短信",
        "emergency" to "紧急呼叫"
    )
    private val networkTypes = listOf(
        "NR" to "5G (NR)。只勾它时，没有 5G 信号就连不上",
        "LTE" to "4G。日常最常用",
        "IWLAN" to "经 Wi-Fi 承载（Wi-Fi 通话等），普通上网不用选",
        "UMTS" to "3G：UMTS / HSDPA / HSUPA / HSPA+（联通，多地已退网）",
        "TDSCDMA" to "移动 3G：TD-SCDMA（基本已退网）",
        "CDMA" to "电信 2G/3G：1xRTT / EVDO / eHRPD（逐步退网）",
        "GSM" to "2G：GSM / GPRS / EDGE（移动、联通老网络）"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setup(R.layout.activity_edit)
        val existing = store.find(intent.getStringExtra("id"))
        profile = existing ?: Profile().apply { json.put("protocol", 2); json.put("roamingProtocol", 2) }
        findViewById<TextView>(R.id.pageTitle).text = if (existing == null) "新建 APN" else "编辑 APN"

        val sim = Controller.simNumeric(this)
        if (existing == null && sim.length >= 5) { // 按当前 SIM 卡预填
            profile["mcc"] = sim.take(3)
            profile["mnc"] = sim.drop(3)
        }
        findViewById<TextView>(R.id.advancedNote).text =
            "当前授权：${Controller.mode(this)?.title ?: "未授权"}。设备所有者 / Dhizuku 模式由系统接口写入；Shizuku / Root 模式写入后会核对，不支持的项目会提示。"
        for ((key, id) in texts) {
            val input = findViewById<EditText>(id)
            input.setText(profile[key])
            val label = (input.parent as ViewGroup).getChildAt(0) as TextView
            input.setOnFocusChangeListener { _, focused -> Ios.tint(label, if (focused) R.color.blue else R.color.label) }
        }
        single("authType", R.id.auth, R.id.authRow, "认证类型", authOptions, profile.int("authType"))
        single("protocol", R.id.protocol, R.id.protocolRow, "APN 协议", protocolOptions, profile.int("protocol"))
        single("roamingProtocol", R.id.roaming, R.id.roamingRow, "APN 漫游协议", protocolOptions, profile.int("roamingProtocol"))
        // 界面第 0 项是“无”，对应存储值 -1
        single("mvnoType", R.id.mvno, R.id.mvnoRow, "虚拟运营商类型", mvnoOptions, profile.int("mvnoType", -1) + 1)
        multi(R.id.apnType, R.id.apnTypeRow, "APN 类型", apnTypes, profile["apnType"])
        multi(R.id.networkType, R.id.networkTypeRow, "承载网络类型", networkTypes, profile["networkType"])
        findViewById<SpringSwitch>(R.id.persistent).isChecked = profile.bool("persistent")
        findViewById<SpringSwitch>(R.id.alwaysOn).isChecked = profile.bool("alwaysOn")

        findViewById<View>(R.id.save).setOnClickListener { save() }
        findViewById<View>(R.id.template).setOnClickListener { chooseTemplate() }
        findViewById<View>(R.id.deleteGroup).visibility = if (existing == null) View.GONE else View.VISIBLE
        findViewById<View>(R.id.shareGroup).visibility = if (existing == null) View.GONE else View.VISIBLE
        findViewById<View>(R.id.share).setOnClickListener { existing?.let { Share.show(this, it) } }
        findViewById<View>(R.id.copyProfile).setOnClickListener {
            existing?.let {
                val json = org.json.JSONObject(it.json.toString())
                json.remove("id")
                json.put("name", "${it.name} 副本")
                store.upsert(Profile(json))
                toast("已复制“${it.name}”（按已保存的内容）")
                finish()
            }
        }
        findViewById<View>(R.id.delete).setOnClickListener { delete() }
    }

    private fun single(key: String, id: Int, row: Int, title: String, options: List<Pair<String, String>>, value: Int) {
        val view = findViewById<TextView>(id)
        fun show(i: Int) {
            selected[key] = i
            view.text = options[i].first
            Ios.fadeIn(view)
        }
        show(value.coerceIn(options.indices))
        val open = View.OnClickListener {
            Ios.picker(this, title, options, setOf(selected.getValue(key)), false) { show(it.first()) }
        }
        view.setOnClickListener(open)
        findViewById<View>(row).setOnClickListener(open)
    }

    private fun multi(id: Int, row: Int, title: String, options: List<Pair<String, String>>, value: String) {
        val view = findViewById<TextView>(id)
        view.text = value
        val open = View.OnClickListener {
            val current = view.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val known = options.map { it.first }
            val checked = known.indices.filter { known[it] in current }.toSet()
            Ios.picker(this, title, options, checked, true) { chosen ->
                // 保留列表之外的自定义类型
                view.text = (chosen.sorted().map { known[it] } + current.filterNot { it in known }).joinToString(",")
                Ios.fadeIn(view)
            }
        }
        view.setOnClickListener(open)
        findViewById<View>(row).setOnClickListener(open)
    }

    private class Template(
        val title: String, val apn: String, val mncs: List<String>, val types: String,
        val mmsc: String = "", val mmsProxy: String = "",
        val user: String = "", val pass: String = ""
    )

    private fun chooseTemplate() {
        val cm = listOf("00", "02", "07", "08")
        val cu = listOf("01", "06", "09")
        val ct = listOf("11", "03", "05")
        val templates = listOf(
            Template("中国移动 上网", "cmnet", cm, "default,supl"),
            Template("中国移动 彩信", "cmwap", cm, "mms", "http://mmsc.monternet.com", "10.0.0.172"),
            Template("中国联通 上网", "3gnet", cu, "default,supl"),
            Template("中国联通 彩信", "3gwap", cu, "mms", "http://mmsc.myuni.com.cn", "10.0.0.172"),
            Template("中国电信 上网", "ctnet", ct, "default,supl", user = "ctnet@mycdma.cn", pass = "vnet.mobi"),
            Template("中国电信 彩信", "ctwap", ct, "mms", "http://mmsc.vnet.mobi", "10.0.0.200", "ctwap@mycdma.cn", "vnet.mobi")
        )
        Ios.picker(this, "运营商模板", templates.map { it.title to it.apn }, emptySet(), false) { chosen ->
            val t = templates[chosen.first()]
            fun put(id: Int, value: String) = findViewById<EditText>(id).setText(value)
            val sim = Controller.simNumeric(this)
            put(R.id.name, t.title)
            put(R.id.apn, t.apn)
            put(R.id.mcc, "460")
            put(R.id.mnc, sim.drop(3).takeIf { sim.startsWith("460") && it in t.mncs } ?: t.mncs.first())
            put(R.id.mmsc, t.mmsc)
            put(R.id.mmsProxy, t.mmsProxy)
            put(R.id.mmsPort, if (t.mmsc.isEmpty()) "" else "80")
            findViewById<TextView>(R.id.apnType).text = t.types
            put(R.id.user, t.user)
            put(R.id.pass, t.pass)
            val auth = if (t.user.isEmpty()) 0 else 3
            selected["authType"] = auth
            findViewById<TextView>(R.id.auth).text = authOptions[auth].first
        }
    }

    private fun save() {
        val edited = Profile(JSONObject(profile.json.toString()))
        for ((key, id) in texts) edited[key] = findViewById<EditText>(id).text.toString()
        for (key in listOf("authType", "protocol", "roamingProtocol")) edited.json.put(key, selected.getValue(key))
        edited.json.put("mvnoType", selected.getValue("mvnoType") - 1)
        edited["apnType"] = findViewById<TextView>(R.id.apnType).text.toString()
        edited["networkType"] = findViewById<TextView>(R.id.networkType).text.toString()
        edited.json.put("persistent", findViewById<SpringSwitch>(R.id.persistent).isChecked)
        edited.json.put("alwaysOn", findViewById<SpringSwitch>(R.id.alwaysOn).isChecked)
        edited.error()?.let { toast(it); return }
        store.upsert(edited)
        profile = edited
        if (store.activeId != edited.id) { finish(); return }
        // 正在使用的配置：保存后立即重新应用
        findViewById<View>(R.id.save).isEnabled = false
        lifecycleScope.launch {
            Controller.apply(this@EditActivity, edited)
                .onSuccess {
                    if (it.isNotEmpty()) toast(it.joinToString("\n"))
                    finish()
                }
                .onFailure {
                    findViewById<View>(R.id.save).isEnabled = true
                    alert("已保存，但应用失败", it.message ?: it.toString())
                }
        }
    }

    private fun delete() {
        confirm("删除配置", "确定删除“${profile.name}”？") {
            lifecycleScope.launch {
                val r = if (store.activeId == profile.id) Controller.restore(this@EditActivity) else Result.success(Unit)
                r.onSuccess { store.remove(profile.id); finish() }
                    .onFailure { alert("无法删除", "恢复默认 APN 失败：${it.message}") }
            }
        }
    }
}
