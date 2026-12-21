package com.sraiy.apnlock.apn

import com.sraiy.apnlock.IShellService
import kotlin.system.exitProcess

/** 运行在 Shizuku 进程里（shell 身份）。参数以数组传递，不经过 sh 解析。 */
class ShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(argv: Array<String>): Array<String> = try {
        val p = ProcessBuilder(*argv).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        arrayOf(p.waitFor().toString(), out)
    } catch (e: Exception) {
        arrayOf("-1", e.toString())
    }
}
