package com.miaomiao.assistant.core

import com.miaomiao.assistant.service.QQAccessibilityService

/** No favourite selection, screenshots or sending callbacks in the basic edition. */
@Suppress("UNUSED_PARAMETER")
class QqFavoriteRunner(svc: QQAccessibilityService? = null) {
    val busy: Boolean get() = false
    fun cancel() = Unit
}
