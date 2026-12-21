package com.sraiy.apnlock

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import com.google.android.material.color.DynamicColors
import com.rosan.dhizuku.api.Dhizuku
import com.sraiy.apnlock.apn.ShizukuShell
import com.sraiy.apnlock.core.AppLock
import org.lsposed.hiddenapibypass.HiddenApiBypass

class App : Application() {
    /** 打开系统文件选择器时置 true，返回后不重新上锁 */
    var expectingResult = false
    private var started = 0

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.addHiddenApiExemptions("")
        }
    }

    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ShizukuShell.init(this)
        runCatching { Dhizuku.init(this) }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++ }
            override fun onActivityStopped(a: Activity) {
                if (--started == 0 && !a.isChangingConfigurations && !expectingResult) AppLock.unlocked = false
            }
            override fun onActivityCreated(a: Activity, s: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}
