package com.miaomiao.assistant.core

import com.miaomiao.assistant.service.QQAccessibilityService

/** Compatibility boundary for the basic edition: no timers, navigation, draft or publish actions. */
@Suppress("UNUSED_PARAMETER")
class QqMomentDraftRunner(svc: QQAccessibilityService? = null) {
    data class Step(val kind: Kind, val reason: String = "")
    enum class Kind { NAVIGATED, OPENED, WROTE, READY, BLOCKED }
    data class PublishStep(val kind: PublishKind, val reason: String = "")
    enum class PublishKind { WAIT, CLICKED, FAILED }
    val busy: Boolean get() = false
    fun start(id: String, auto: Boolean = false) = QqActionStartResult.DISABLED_IN_EDITION
    fun publish(id: String, auto: Boolean = false) = QqActionStartResult.DISABLED_IN_EDITION
    fun cancel(reason: String = "助手已停止") = Unit
    fun onWindowChanged() = Unit
    fun blocksAutomation() = false
}
