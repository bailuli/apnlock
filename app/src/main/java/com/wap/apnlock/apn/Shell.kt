package com.wap.apnlock.apn

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.wap.apnlock.IShellService
import com.wap.apnlock.core.DiagLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

data class ShellResult(val code: Int, val out: String) {
    // content 命令即使出错也可能返回 0，所以同时检查输出
    val ok get() = code == 0 && !out.contains("Exception") && !out.contains("[ERROR]") && !out.contains("Error while accessing")
}

interface Shell {
    suspend fun exec(vararg argv: String): ShellResult
}

object RootShell : Shell {
    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    override suspend fun exec(vararg argv: String): ShellResult = withContext(Dispatchers.IO) {
        try {
            val cmd = argv.joinToString(" ") { quote(it) }
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            if (!p.waitFor(20, TimeUnit.SECONDS)) {
                p.destroy()
                ShellResult(-1, "Root 命令超时")
            } else {
                ShellResult(p.exitValue(), p.inputStream.bufferedReader().readText())
                    .also { DiagLog.command("root", argv, it.code, it.out) }
            }
        } catch (e: Exception) {
            ShellResult(-1, e.message ?: "无法执行 su")
        }
    }

    suspend fun available() = exec("id").out.contains("uid=0")
}

object ShizukuShell : Shell {
    private var service: IShellService? = null
    private var pending: CompletableDeferred<IShellService>? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = IShellService.Stub.asInterface(binder)
            service = s
            pending?.complete(s)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    private lateinit var args: Shizuku.UserServiceArgs

    fun init(context: Context) {
        args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .version(1)
    }

    fun running() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun granted() = running() &&
        runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    private suspend fun connect(): IShellService {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        val d = CompletableDeferred<IShellService>()
        pending = d
        withContext(Dispatchers.Main) { Shizuku.bindUserService(args, connection) }
        return withTimeout(10_000) { d.await() }
    }

    override suspend fun exec(vararg argv: String): ShellResult = withContext(Dispatchers.IO) {
        try {
            check(granted()) { "Shizuku 未运行或未授权" }
            val r = connect().exec(arrayOf(*argv))
            ShellResult(r[0].toInt(), r[1]).also { DiagLog.command("shizuku", argv, it.code, it.out) }
        } catch (e: Exception) {
            DiagLog.error("Shizuku 调用", e)
            ShellResult(-1, e.message ?: "Shizuku 服务连接失败")
        }
    }
}
