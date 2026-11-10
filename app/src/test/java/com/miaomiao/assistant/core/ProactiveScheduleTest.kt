package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ProactiveScheduleTest {
    @Test fun explicitRequestCanEvaluateAfterFifteenIdleSecondsWithoutWaitingFiveMinutes() {
        val request = 1_000_000L
        assertNull(ProactiveSchedule.due(request + 14_999, request, 0, request, 0, false, false, request, 0))
        assertEquals("动作请求", ProactiveSchedule.due(request + 15_000, request, 0, request, 0, false, false, request, 0))
        assertNull(ProactiveSchedule.due(request + 15_000, request, 0, request + 1000, 0, false, false, request, 0))
        assertNull(ProactiveSchedule.due(request + 120_001, request, 0, request, 0, false, false, request, 0))
        assertNull(ProactiveSchedule.due(request + 30_000, request, 0, request, 0, false, false, request, request + 15_000))
    }

    @Test fun fastRequestsShareOneMinuteEvaluationLimitAndPreserveNormalIdleCooldown() {
        val last = 1_000_000L
        val request = last + 30_000
        assertNull(ProactiveSchedule.due(last + 59_999, last, last, request, last, true, true, request, last))
        assertEquals("动作请求", ProactiveSchedule.due(last + 60_000, last, last, request, last, true, true, request, last))
        assertNull(ProactiveSchedule.due(last + 19 * 60_000, last, last, request, last, true, true))
    }
    private val start = 1_000_000L
    private val minute = 60_000L
    @Test fun fiveMinuteIdleRequiresNewActivityAndDoesNotRepeatForTheSameTurn() {
        val activity = start + minute
        assertNull(ProactiveSchedule.due(activity + 5 * minute - 1, start, 0, activity, 0, true, false))
        assertEquals("对话结束", ProactiveSchedule.due(activity + 5 * minute, start, 0, activity, 0, true, false))
        assertNull(ProactiveSchedule.due(activity + 30 * minute, start, activity + 5 * minute, activity, activity, true, false))
    }
    @Test fun timerAndIdleShareTwentyMinuteCooldown() {
        val last = start + 30 * minute
        val incoming = last + minute
        assertNull(ProactiveSchedule.due(last + 19 * minute, start, last, incoming, 0, true, true))
        assertEquals("对话结束", ProactiveSchedule.due(last + 20 * minute, start, last, incoming, 0, true, true))
        assertNull(ProactiveSchedule.due(last + 44 * minute, start, last, 0, 0, false, true))
        assertEquals("45 分钟兜底", ProactiveSchedule.due(last + 45 * minute, start, last, 0, 0, false, true))
    }
    @Test fun bothDisabledNeverRequestAndTimerDoesNotNeedConversationHistory() {
        assertNull(ProactiveSchedule.due(start + 100 * minute, start, 0, start, 0, false, false))
        assertEquals("45 分钟兜底", ProactiveSchedule.due(start + 45 * minute, start, 0, 0, 0, false, true))
    }
}

