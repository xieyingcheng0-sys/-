package com.example.remotecontrol.host

import android.inputmethodservice.InputMethodService

/**
 * 被控端输入法：主控端发送文本时，通过此输入法把文字注入到当前输入框。
 * 阶段 3 完善：接收 InputCommand.Text 并 commitText。
 */
class RemoteInputMethod : InputMethodService() {
    // 占位实现，保证 Manifest 中的组件存在
}
