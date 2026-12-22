package com.wap.apnlock.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.wap.apnlock.MainActivity
import com.wap.apnlock.R
import com.wap.apnlock.apn.Controller
import com.wap.apnlock.core.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 每 30 秒核对一次；10 分钟内最多切回 3 次，避免接入点连不上时反复断网 */
class GuardService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val fixes = ArrayDeque<Long>()
    private var started = false
    private var text = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "APN 守护", NotificationManager.IMPORTANCE_LOW))
        val first = notification("正在守护 APN")
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, first)
        if (!Store(this).guard) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            scope.launch {
                delay(5_000) // 开机后给授权服务一点时间
                while (true) {
                    check()
                    delay(30_000)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun check() {
        Controller.prepare(this)
        val now = SystemClock.elapsedRealtime()
        while (fixes.isNotEmpty() && now - fixes.first() > 600_000) fixes.removeFirst()
        val canFix = fixes.size < 3
        Controller.guardCheck(this, canFix)
            .onSuccess { ok ->
                if (ok) show("正在守护 APN")
                else if (canFix) {
                    fixes.addLast(now)
                    show("APN 曾被改动，已切回")
                } else show("系统反复切回默认，已暂停。建议改用 Dhizuku")
            }
            .onFailure { show("无法守护：${it.message}") }
    }

    private fun show(message: String) {
        if (message == text) return
        text = message
        getSystemService(NotificationManager::class.java).notify(1, notification(message))
    }

    private fun notification(message: String): Notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_apn)
        .setContentTitle("APN Lock")
        .setContentText(message)
        .setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "guard"

        fun sync(c: Context) {
            val intent = Intent(c, GuardService::class.java)
            runCatching { if (Store(c).guard) c.startForegroundService(intent) else c.stopService(intent) }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = GuardService.sync(context)
}
