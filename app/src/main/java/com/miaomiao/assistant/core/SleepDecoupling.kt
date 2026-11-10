package com.miaomiao.assistant.core

data class SleepDecision(val keepScreenOff: Boolean, val scanAndReply: Boolean)

object SleepDecoupling {
    fun decide(sleepStandby: Boolean, standbyScanEnabled: Boolean): SleepDecision =
        // Screen masking and list scanning are separate choices. A scan may run
        // with the screen on, and a black screen may be used without replying.
        SleepDecision(sleepStandby, standbyScanEnabled)
}
