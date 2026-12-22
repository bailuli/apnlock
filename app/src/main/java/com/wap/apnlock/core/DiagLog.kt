package com.wap.apnlock.core

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 本地诊断日志。不记录 APN 用户名和密码。 */
object DiagLog {
    private const val LIMIT = 300_000L
    private var file: File? = null
    /** 守护轮询时不记录成功的查询 */
    @Volatile var quiet = false

    fun init(context: Context) {
        file = File(context.filesDir, "diag.log")
    }

    @Synchronized
    fun add(message: String) {
        Log.i("ApnLock", message)
        val f = file ?: return
        runCatching {
            if (f.length() > LIMIT) f.writeText(f.readText().takeLast((LIMIT / 2).toInt()))
            val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            f.appendText("$time $message\n")
        }
    }

    fun error(where: String, t: Throwable) = add("$where 失败\n${Log.getStackTraceString(t).take(3000)}")

    /** 记录一条系统命令及其结果 */
    fun command(who: String, argv: Array<out String>, code: Int, out: String) {
        if (quiet && argv.getOrNull(1) == "query" && code == 0) return
        val secrets = argv.filter { it.startsWith("user:s:") || it.startsWith("password:s:") }
            .map { it.substringAfter(":s:") }.filter { it.isNotEmpty() }
        val line = argv.joinToString(" ") {
            if (it.startsWith("user:s:") || it.startsWith("password:s:")) it.substringBefore(":s:") + ":s:***" else it
        }
        var result = if (argv.any { it.contains(":password:") }) "(含密码字段，输出省略)" else out.trim().let { if (it.length > 1500) it.take(700) + "\n…\n" + it.takeLast(700) else it }
        for (s in secrets) result = result.replace(s, "***")
        add("[$who] $line\n  退出码=$code $result")
    }

    @Synchronized
    fun read(): String = runCatching { file?.readText() }.getOrNull().orEmpty()
}
