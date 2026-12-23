package com.wap.apnlock.apn

import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.UserManager
import android.telephony.TelephonyManager
import android.telephony.data.ApnSetting
import com.rosan.dhizuku.api.Dhizuku
import com.wap.apnlock.core.Profile
import com.wap.apnlock.receiver.ApnAdminReceiver
import java.net.InetAddress

/** 设备所有者接口：原生 DO 与 Dhizuku 共用 */
class DpmApn(private val dpm: DevicePolicyManager, private val admin: ComponentName) {

    fun apply(p: Profile) {
        val setting = build(p) // 先构建，参数有问题时不动现有配置
        removeAll()
        check(dpm.addOverrideApn(admin, setting) != -1) { "系统拒绝写入 APN" }
        dpm.setOverrideApnsEnabled(admin, true)
    }

    fun restore() {
        dpm.setOverrideApnsEnabled(admin, false)
        removeAll()
    }

    /** 诊断用：系统实际保存的覆盖 APN（不含账号密码） */
    fun describe(): String = "覆盖开关=${dpm.isOverrideApnEnabled(admin)}\n" + dpm.getOverrideApns(admin).joinToString("\n") {
        "name=${it.entryName} apn=${it.apnName} numeric=${it.operatorNumeric} type=${it.apnTypeBitmask} " +
            "proxy=${if (Build.VERSION.SDK_INT >= 29) it.proxyAddressAsString else it.proxyAddress} port=${it.proxyPort} " +
            "mmsc=${it.mmsc} mmsProxy=${if (Build.VERSION.SDK_INT >= 29) it.mmsProxyAddressAsString else it.mmsProxyAddress} " +
            "mmsPort=${it.mmsProxyPort} network=${it.networkTypeBitmask}"
    }

    private fun removeAll() = dpm.getOverrideApns(admin).forEach { dpm.removeOverrideApn(admin, it.id) }

    fun effective(): String? =
        if (!dpm.isOverrideApnEnabled(admin)) null
        else dpm.getOverrideApns(admin).firstOrNull()?.let { "${it.entryName} (${it.apnName})" }

    fun networkSettingsBlocked(): Boolean =
        dpm.getUserRestrictions(admin).getBoolean(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)

    fun blockNetworkSettings(block: Boolean) {
        if (block) dpm.addUserRestriction(admin, UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)
        else dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)
    }

    @Suppress("DEPRECATION")
    private fun build(p: Profile): ApnSetting {
        val b = ApnSetting.Builder()
            .setEntryName(p.name)
            .setApnName(p["apn"])
            .setOperatorNumeric(p.numeric)
            .setAuthType(p.int("authType"))
            .setProtocol(p.int("protocol"))
            .setRoamingProtocol(p.int("roamingProtocol"))
            .setApnTypeBitmask(typeMask(p.types))
            .setNetworkTypeBitmask(networkMask(p["networkType"]))
            .setCarrierEnabled(true)
        if (p["user"].isNotEmpty()) b.setUser(p["user"])
        if (p["pass"].isNotEmpty()) b.setPassword(p["pass"])
        if (p["proxy"].isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= 29) b.setProxyAddress(p["proxy"])
            else b.setProxyAddress(InetAddress.getByName(p["proxy"]))
        }
        p["port"].toIntOrNull()?.let { b.setProxyPort(it) }
        if (p["mmsc"].isNotEmpty()) b.setMmsc(Uri.parse(p["mmsc"]))
        if (p["mmsProxy"].isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= 29) b.setMmsProxyAddress(p["mmsProxy"])
            else b.setMmsProxyAddress(InetAddress.getByName(p["mmsProxy"]))
        }
        p["mmsPort"].toIntOrNull()?.let { b.setMmsProxyPort(it) }
        if (Build.VERSION.SDK_INT >= 29) p["carrierId"].toIntOrNull()?.let { b.setCarrierId(it) }
        if (Build.VERSION.SDK_INT >= 33) {
            p["profileId"].toIntOrNull()?.let { b.setProfileId(it) }
            p["mtu4"].toIntOrNull()?.let { b.setMtuV4(it) }
            p["mtu6"].toIntOrNull()?.let { b.setMtuV6(it) }
            b.setPersistent(p.bool("persistent"))
        }
        if (Build.VERSION.SDK_INT >= 34) b.setAlwaysOn(p.bool("alwaysOn"))
        return requireNotNull(b.build()) { "APN 参数不完整" }
    }

    private fun typeMask(types: List<String>): Int {
        var m = 0
        for (t in types) m = m or when (t) {
            "default" -> ApnSetting.TYPE_DEFAULT
            "mms" -> ApnSetting.TYPE_MMS
            "supl" -> ApnSetting.TYPE_SUPL
            "dun" -> ApnSetting.TYPE_DUN
            "hipri" -> ApnSetting.TYPE_HIPRI
            "fota" -> ApnSetting.TYPE_FOTA
            "ims" -> ApnSetting.TYPE_IMS
            "cbs" -> ApnSetting.TYPE_CBS
            "ia" -> ApnSetting.TYPE_IA
            "emergency" -> ApnSetting.TYPE_EMERGENCY
            "mcx" -> if (Build.VERSION.SDK_INT >= 29) ApnSetting.TYPE_MCX else 0
            "xcap" -> if (Build.VERSION.SDK_INT >= 30) ApnSetting.TYPE_XCAP else 0
            else -> 0
        }
        return if (m == 0) ApnSetting.TYPE_DEFAULT or ApnSetting.TYPE_SUPL else m
    }

    companion object {
        fun networkMask(s: String): Int {
            val names = s.split(",").map { it.trim() }
            var m = 0L
            fun on(key: String, vararg bits: Long) { if (key in names) bits.forEach { m = m or it } }
            on("LTE", TelephonyManager.NETWORK_TYPE_BITMASK_LTE)
            on("IWLAN", TelephonyManager.NETWORK_TYPE_BITMASK_IWLAN)
            on("UMTS", TelephonyManager.NETWORK_TYPE_BITMASK_UMTS, TelephonyManager.NETWORK_TYPE_BITMASK_HSDPA,
                TelephonyManager.NETWORK_TYPE_BITMASK_HSUPA, TelephonyManager.NETWORK_TYPE_BITMASK_HSPA,
                TelephonyManager.NETWORK_TYPE_BITMASK_HSPAP)
            on("TDSCDMA", TelephonyManager.NETWORK_TYPE_BITMASK_TD_SCDMA)
            on("CDMA", TelephonyManager.NETWORK_TYPE_BITMASK_CDMA, TelephonyManager.NETWORK_TYPE_BITMASK_1xRTT,
                TelephonyManager.NETWORK_TYPE_BITMASK_EVDO_0, TelephonyManager.NETWORK_TYPE_BITMASK_EVDO_A,
                TelephonyManager.NETWORK_TYPE_BITMASK_EVDO_B, TelephonyManager.NETWORK_TYPE_BITMASK_EHRPD)
            on("GSM", TelephonyManager.NETWORK_TYPE_BITMASK_GSM, TelephonyManager.NETWORK_TYPE_BITMASK_GPRS,
                TelephonyManager.NETWORK_TYPE_BITMASK_EDGE)
            if (Build.VERSION.SDK_INT >= 29) on("NR", TelephonyManager.NETWORK_TYPE_BITMASK_NR)
            return m.toInt()
        }

        fun admin(context: Context) = ComponentName(context, ApnAdminReceiver::class.java)

        fun isDeviceOwner(context: Context) =
            context.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(context.packageName)

        fun native(context: Context) =
            DpmApn(context.getSystemService(DevicePolicyManager::class.java), admin(context))

        fun dhizukuGranted(context: Context) =
            runCatching { Dhizuku.init(context) && Dhizuku.isPermissionGranted() }.getOrDefault(false)

        /** 每次新建实例并替换 Binder，避免缓存实例漏包装 */
        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        fun dhizuku(context: Context): DpmApn {
            check(dhizukuGranted(context)) { "Dhizuku 未运行或未授权" }
            val owner = Dhizuku.getOwnerComponent()
            val ownerContext = context.createPackageContext(owner.packageName, Context.CONTEXT_IGNORE_SECURITY)
            val dpm = ownerContext.getSystemService(DevicePolicyManager::class.java)
            val field = DevicePolicyManager::class.java.getDeclaredField("mService")
            field.isAccessible = true
            val service = requireNotNull(field.get(dpm))
            val binder = service.javaClass.getMethod("asBinder").invoke(service) as IBinder
            val stub = Class.forName("android.app.admin.IDevicePolicyManager\$Stub")
            field.set(dpm, stub.getMethod("asInterface", IBinder::class.java).invoke(null, Dhizuku.binderWrapper(binder)))
            return DpmApn(dpm, owner)
        }
    }
}
