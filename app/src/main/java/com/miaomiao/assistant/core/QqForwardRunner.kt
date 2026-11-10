package com.miaomiao.assistant.core

import com.miaomiao.assistant.service.QQAccessibilityService

/** No native forwarding executor is shipped in the basic edition. */
@Suppress("UNUSED_PARAMETER")
class QqForwardRunner(svc: QQAccessibilityService? = null) {
    val busy: Boolean get() = false
    fun start(id: String, auto: Boolean = false) = QqActionStartResult.DISABLED_IN_EDITION
    fun cancel(reason: String = "助手已停止") = Unit
    fun blocksAutomation() = false
}
