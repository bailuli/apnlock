package com.sraiy.apnlock;

interface IShellService {
    void destroy() = 16777114;
    // 返回 [退出码, 合并后的输出]
    String[] exec(in String[] argv) = 1;
}
