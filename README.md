# 远控 APK（自建方案）

基于开源组件的双端远程控制 APK：两端装同一个包，可切换角色（被控/主控）和网络层（局域网 / Tailcat / Tailscale）。

## 架构

```
应用层   前台服务+通知 · MediaProjection 录屏 · 无线调试/Shizuku shell 注入
传输层   Google WebRTC (PeerConnection + DataChannel)
信令层   LAN TCP 信令（被控端 Server / 主控端 Client）
网络层   Tunnel 接口 → LanTunnel / TailcatTunnel / TailscaleTunnel（可切换）
```

代码全部自己实现，仅依赖开源库（WebRTC BSD、OkHttp Apache-2.0、Shizuku-API MIT、Tailscale/Tailcat BSD-3）。**没有复制任何魅影或 DD-Remote APK 的代码**，只参考了架构思路。

### 控制注入：无线调试，不用无障碍

早期版本用无障碍 `dispatchGesture` 注入，既被 Google Play 保护机制的「侧载敏感权限扫描」硬屏蔽，又受 Android 13+「受限设置」限制，用户必须手动进设置开启。

现在改为与 DD-Remote 相同的权限通道：

```
开发者选项 → 无线调试 → 配对(Shizuku) → shell(uid 2000) 进程 → input tap/swipe/keyevent
```

- Manifest 中**不再声明** `BIND_ACCESSIBILITY_SERVICE`，也没有无障碍服务组件，因此不会触发 Play Protect 的敏感权限拦截。
- `IShellService.aidl` + `ShellService` 由 Shizuku 以 shell 权限拉起；`ShellInputInjector` 把归一化坐标换算成屏幕像素后执行 `input` 命令。
- 用户不需要在设置里开启无障碍，也不需要处理「允许受限设置」。
- 依赖 `dev.rikka.shizuku:api` 与 `dev.rikka.shizuku:provider`，Manifest 里声明 `rikka.shizuku.ShizukuProvider`。

## 当前进度

| 模块 | 状态 |
|---|---|
| 工程骨架 + 角色切换 UI | 完成 |
| 前台服务 + 通知 + 录屏 | 完成（ScreenCapturerAndroid 接入 MediaProjection） |
| 无线调试 shell 控制注入 | 完成（Shizuku UserService + input 命令） |
| WebRTC 被控端/主控端引擎 | 完成（SDP/ICE/DataChannel） |
| LAN TCP 信令 | 完成 |
| Tailcat / Tailscale 隧道 | 接口骨架，待 AAR 集成（阶段5） |
| 云端构建（GitHub Actions） | 完成，产出正式签名 release APK |

## 构建步骤

已在 `.github/workflows/build-apk.yml` 配置云端编译，push 到 main 即自动产出：
- `remote-control-release-apk`（正式签名，可安装）
- `remote-control-debug-apk`（调试用）

本地编译需要 JDK 17 + Android SDK Platform 35 + Gradle 8.7：

```bash
./gradlew assembleRelease
```

## 安装后使用

1. 被控端装 **Shizuku**，打开「通过无线调试启动」并按提示输入配对码（只需一次）
2. 被控端打开本应用 → 点「检查/授权无线调试」→ 在弹窗中允许
3. 被控端选「被控端（共享本机屏幕）」→ 启动 → 同意录屏
4. 记下状态栏显示的 `IP:端口`
5. 主控端选「主控端」→ 输入该地址 → 连接，即可看到画面并点击/滑动

两端需在同一 WiFi（当前 LAN 隧道）。

## 已知限制

- Tailcat/Tailscale 需要 gomobile 编译 AAR（Go+NDK），当前仅有接口骨架
- 高频拖拽通过 `input swipe` 执行，已做「只保留最新指令」节流，延迟略高于无障碍 dispatchGesture；后续可换成 shell 进程内 `InputManager.injectInputEvent`
- 无线调试在部分 ROM 重启后会关闭，需重新在 Shizuku 里启动一次
