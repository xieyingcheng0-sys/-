package com.example.remotecontrol;

/**
 * 由 Shizuku 以 shell(uid 2000) / root(uid 0) 身份启动的远程服务。
 * 主控端的点击、滑动、按键指令最终通过 exec() 执行 input 命令注入，
 * 因此不需要无障碍服务，也不需要用户在设置里手动开启任何开关。
 */
interface IShellService {
    int exec(String command);
    String getIdentity();
}
