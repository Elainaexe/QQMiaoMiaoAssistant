package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ContentRefreshScheduleTest {
    @Test fun eventStormQueuesOneRefreshWithoutPostponingIt() {
        val schedule = ContentRefreshSchedule()
        assertEquals(0L, schedule.request(1000))
        repeat(10000) { assertNull(schedule.request(1000L + it)) }
        schedule.started(1000)
        assertEquals(599L, schedule.request(1001))
        repeat(10000) { assertNull(schedule.request(1001L + it)) }
        schedule.started(1600)
        assertEquals(600L, schedule.request(1600))
    }

    @Test fun anEventDuringWorkSchedulesATrailingRefresh() {
        val schedule = ContentRefreshSchedule()
        schedule.request(0)
        schedule.started(0)
        assertEquals(100L, schedule.request(500))
        assertNull(schedule.request(550))
        schedule.started(600)
        assertEquals(0L, schedule.request(1500))
    }

    @Test fun navigationOrServiceResetDropsTheOldWindowSchedule() {
        val schedule = ContentRefreshSchedule()
        schedule.request(0)
        schedule.started(0)
        assertEquals(599L, schedule.request(1))
        schedule.reset()
        assertEquals(0L, schedule.request(2))
        schedule.started(10000)
        assertEquals(0L, schedule.request(9000))
    }
}
