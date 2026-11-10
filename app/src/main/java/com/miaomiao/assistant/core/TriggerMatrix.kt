package com.miaomiao.assistant.core

enum class TriggerSource { CURRENT_PAGE, HEARTBEAT, NOTIFICATION, STANDBY_SCAN }
enum class ReplyChannel { INPLACE, JUMP }

object TriggerMatrix {
    fun allowed(source: TriggerSource, channel: ReplyChannel): Boolean =
        !(source == TriggerSource.CURRENT_PAGE && channel == ReplyChannel.JUMP)
}
