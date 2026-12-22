package com.wap.apnlock.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.wap.apnlock.MainActivity
import com.wap.apnlock.apn.Controller
import com.wap.apnlock.apn.ShizukuShell
import com.wap.apnlock.core.AppLock
import com.wap.apnlock.core.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 下拉快捷开关：启用上次用的配置 / 恢复默认 */
class ApnTileService : TileService() {
    private val scope = CoroutineScope(Dispatchers.Main)

    override fun onStartListening() = update()

    private fun update(busy: Boolean = false) {
        val tile = qsTile ?: return
        val store = Store(this)
        val active = store.find(store.activeId)
        tile.state = if (busy) Tile.STATE_UNAVAILABLE else if (active != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = active?.name ?: "APN Lock"
        tile.updateTile()
    }

    override fun onClick() {
        val store = Store(this)
        val active = store.find(store.activeId)
        val target = store.find(store.lastId) ?: store.list().firstOrNull()
        // 设了应用密码或还没有配置时，进应用操作
        if (AppLock.enabled(this) || (active == null && target == null)) return open()
        update(true)
        scope.launch {
            if (store.mode == "SHIZUKU") repeat(30) { if (!ShizukuShell.running()) delay(100) }
            Controller.prepare(this@ApnTileService)
            val result = if (active != null) Controller.restore(this@ApnTileService)
            else Controller.apply(this@ApnTileService, target!!)
            val message = result.exceptionOrNull()?.message
                ?: if (active != null) "已恢复默认 APN" else "已启用 ${target!!.name}"
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            update()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun open() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        else startActivityAndCollapse(intent)
    }
}
