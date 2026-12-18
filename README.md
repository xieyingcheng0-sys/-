# 远控 APK（自建方案）

基于开源组件的双端远程控制 APK：两端装同一个包，可切换角色（被控/主控）和网络层（局域网 / Tailcat / Tailscale）。

## 架构

```
应用层   前台服务+通知 · MediaProjection 录屏 · 无障碍 dispatchGesture 注入
传输层   Google WebRTC (PeerConnection + DataChannel)
网络层   Tunnel 接口 → LanTunnel / TailcatTunnel / TailscaleTunnel（可切换）
```

代码全部自己实现，仅依赖开源库（WebRTC BSD、OkHttp Apache-2.0、Tailscale/Tailcat BSD-3）。**没有复制任何魅影 APK 的代码**，只参考了架构思路（如被控端发起 offer、DataChannel 传控制指令）。

## 当前进度

| 模块 | 状态 |
|---|---|
| 工程骨架 + 角色切换 UI | 完成 |
| 前台服务 + 通知 + 录屏 | 完成 |
| 无障碍控制注入 + 指令模型 | 完成 |
| WebRTC 被控端/主控端引擎 | 完成（SDP/ICE/DataChannel 骨架） |
| WebSocket 信令 | 完成 |
| 局域网直连 | 完成（Tunnel 实现，信令服务待接） |
| Tailcat / Tailscale 隧道 | 接口骨架，待 AAR 集成（阶段5） |
| 屏幕帧真正喂给 WebRTC | 待阶段3（当前是占位轨） |
| 端到端编译验证 | 待工具链安装 |

## 构建步骤

### 1. 安装工具链

- JDK 17（推荐 Android Studio 自带，或 `winget install Microsoft.OpenJDK.17`）
- Android SDK Platform 35 + Build Tools（Android Studio SDK Manager 勾选）
- Go 1.23+（仅 Tailcat/Tailscale 需要）

### 2. 编译（不含 Tailscale/Tailcat）

```bash
./gradlew assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

### 3. 编译含 Tailscale 隧道

需要先把 Go 代码编译成 AAR：

```bash
# 参考 ssh-with-tailscale / DSHgo 项目的 generate_aar.sh
# 产物放入 app/libs/libtailscale.aar
```

然后取消 `app/build.gradle.kts` 中这行的注释：
```kotlin
implementation(files("libs/libtailscale.aar"))
```

`TailscaleTunnel.kt` 里 `aarAvailable` 检测会自动识别。

## 安装后使用

1. 手机 A 选"被控端"→ 授权屏幕录制 → 系统设置里开启本 App 的无障碍服务
2. 记下手机 A 的局域网 IP（WiFi 设置里看）
3. 手机 B 选"主控端"→ 输入 `手机A的IP:端口` → 连接
4. 两端需在同一 WiFi

## 已知限制

- 当前屏幕视频轨是占位（黑屏），阶段3需把 MediaProjection 的帧接入 WebRTC VideoCapturer
- 局域网信令服务器（被控端内置 HTTP/WS）尚未实现，`WebSocketSignaling` 已写好但需要被控端起一个 WS 服务
- Tailcat/Tailscale 需要 gomobile 编译 AAR，这一步较重（Go+NDK）
- 控制注入依赖无障碍服务，需用户手动在系统设置开启（Android 安全限制，无法绕过）

## 编译状态

CI: GitHub Actions (build-apk.yml) — push 后自动编译。
