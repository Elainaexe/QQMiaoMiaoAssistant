package com.miaomiao.assistant.core

import com.miaomiao.assistant.service.QQAccessibilityService

/** OCR menu execution belongs to the full edition; the basic edition never prepares it. */
@Suppress("UNUSED_PARAMETER")
class QqVisualMenu(svc: QQAccessibilityService? = null) {
    fun reset() = Unit
    fun close() = Unit
    fun prepare(runId: Long) = false
    fun poll(runId: Long) = QQAccessibilityService.ForwardStep.FAIL
}
