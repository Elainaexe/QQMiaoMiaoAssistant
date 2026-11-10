package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ProactiveQueueTest {
    private fun post(text: String = "本鱼今天先冒一个泡") = ProactivePolicy.Action.PostMoment(text, "想分享一句", 0.9)
    private fun one() = ProactiveQueue.add(emptyList(), post(), 1000)

    @Test fun readyDraftAndUnconfirmedExpiryKeepTheUnknownResultExplicit() {
        val draft = one().map { it.copy(state = ProactiveQueue.State.DRAFT_READY, updatedAt = 5000) }
        assertEquals(ProactiveQueue.State.DRAFT_READY, ProactiveQueue.age(draft, 5000 + ProactiveQueue.DRAFT_TTL_MS).single().state)
        assertEquals(ProactiveQueue.State.EXPIRED, ProactiveQueue.age(draft, 5001 + ProactiveQueue.DRAFT_TTL_MS).single().state)
        for (state in listOf(ProactiveQueue.State.POSTED_UNCONFIRMED, ProactiveQueue.State.FORWARDED_UNCONFIRMED)) {
            val pending = one().map { it.copy(state = state, updatedAt = 5000) }
            assertEquals(state, ProactiveQueue.age(pending, 5000 + ProactiveQueue.UNCONFIRMED_TTL_MS).single().state)
            val expired = ProactiveQueue.age(pending, 5001 + ProactiveQueue.UNCONFIRMED_TTL_MS).single()
            assertEquals(ProactiveQueue.State.EXPIRED, expired.state)
            assertTrue(expired.note.contains("仍未核验"))
            assertEquals(state, ProactiveQueue.age(pending, 4000).single().state)
        }
    }

    @Test fun expiryUsesLastStateChangeAndOldQueueJsonStillLoads() {
        val ready = ProactiveQueue.transition(one().map { it.copy(state = ProactiveQueue.State.PREPARING) },
            one().single().id, ProactiveQueue.State.PREPARING, ProactiveQueue.State.DRAFT_READY, "已准备", now = 10000)
        assertEquals(10000L, ready.single().updatedAt)
        assertEquals(ProactiveQueue.State.DRAFT_READY, ProactiveQueue.age(ready, ProactiveQueue.DRAFT_TTL_MS + 2000).single().state)
        val legacyJson = ProactiveQueue.encode(one()).replace(",\"updatedAt\":1000", "")
        assertEquals(one(), ProactiveQueue.decode(legacyJson))
    }

    @Test fun noNewFlowCanPromoteAnObservationToAVerifiedDispatch() {
        for (state in listOf(ProactiveQueue.State.PREPARING, ProactiveQueue.State.DRAFT_READY,
                ProactiveQueue.State.POSTED_UNCONFIRMED, ProactiveQueue.State.FORWARDED_UNCONFIRMED)) {
            val items = one().map { it.copy(state = state) }
            for (verified in listOf(ProactiveQueue.State.POSTED_VERIFIED, ProactiveQueue.State.FORWARDED_VERIFIED))
                assertEquals(items, ProactiveQueue.transition(items, items.single().id, state, verified, "旧同文不能证明新发送"))
        }
    }

    @Test fun stopTrackingDoesNotCancelOrRetryAnAlreadyDispatchedAction() {
        val unknown = one().map { it.copy(state = ProactiveQueue.State.FORWARDED_UNCONFIRMED) }
        val stopped = ProactiveQueue.transition(unknown, unknown.single().id, unknown.single().state,
            ProactiveQueue.State.CANCELED, "结果仍未核验", now = 2000)
        assertEquals(ProactiveQueue.State.CANCELED, stopped.single().state)
        assertEquals(stopped, ProactiveQueue.transition(stopped, stopped.single().id, stopped.single().state,
            ProactiveQueue.State.PENDING, "不能重试"))
    }

    @Test fun roundTripsEscapedPostsAndForwardProposalsWithoutTreatingEitherAsSent() {
        val forward = ProactivePolicy.Action.Forward("私聊甲", listOf("引号\"和换行\n不会变字段"), "测试群", "转发提议", 0.8)
        val items = ProactiveQueue.add(ProactiveQueue.add(emptyList(), post("有引号\"的草稿"), 1000), forward, 2000)
        assertEquals(items, ProactiveQueue.decode(ProactiveQueue.encode(items)))
        assertTrue(items.all { it.state == ProactiveQueue.State.PENDING })
        assertFalse(ProactiveQueue.State.entries.any { it.name.contains("SENT") || it.name.contains("PUBLISHED") })
    }
    @Test fun canceledProposalsAreDeduplicatedAndCanOnlyBeReplacedAfterOneDay() {
        val old = one()
        val canceled = ProactiveQueue.transition(old, old.single().id, ProactiveQueue.State.PENDING, ProactiveQueue.State.CANCELED, "用户取消")
        assertEquals(canceled, ProactiveQueue.add(canceled, post(), 3000))
        val later = ProactiveQueue.add(canceled, post(), 1000 + 24 * 60 * 60_000L + 1)
        assertEquals(1, later.size)
        assertEquals(ProactiveQueue.State.PENDING, later.single().state)
        assertEquals(later, ProactiveQueue.decode(ProactiveQueue.encode(later)))
    }
    @Test fun staleCallbacksCannotOverwriteCancellationAndRestartsNeverResumePreparation() {
        val pending = one()
        val id = pending.single().id
        val active = ProactiveQueue.transition(pending, id, ProactiveQueue.State.PENDING, ProactiveQueue.State.PREPARING, "准备")
        val canceled = ProactiveQueue.transition(active, id, ProactiveQueue.State.PREPARING, ProactiveQueue.State.CANCELED, "取消")
        assertEquals(canceled, ProactiveQueue.transition(canceled, id, ProactiveQueue.State.PREPARING, ProactiveQueue.State.DRAFT_READY, "过期回调"))
        val recovered = ProactiveQueue.age(active, 3000, recover = true)
        assertEquals(ProactiveQueue.State.INTERRUPTED, recovered.single().state)
        assertEquals(recovered, ProactiveQueue.transition(recovered, id, ProactiveQueue.State.INTERRUPTED, ProactiveQueue.State.PREPARING, "不应重启"))
    }
    @Test fun expiresOldOrFutureProposalsAndNeverEvictsAnActiveItemForNewContent() {
        assertEquals(ProactiveQueue.State.EXPIRED, ProactiveQueue.age(one(), ProactiveQueue.TTL_MS + 1001).single().state)
        assertEquals(ProactiveQueue.State.EXPIRED, ProactiveQueue.age(one(), 500).single().state)
        var items = emptyList<ProactiveQueue.Item>()
        repeat(ProactiveQueue.MAX_ITEMS) { items = ProactiveQueue.add(items, post("草稿$it"), 1000 + it.toLong()) }
        assertEquals(items, ProactiveQueue.add(items, post("不能挤掉未处理内容"), 2000))
    }
    @Test fun rejectsTamperedActionIdentityInsteadOfExecutingItUnderAnExistingId() {
        val original = ProactiveQueue.encode(one())
        assertTrue(runCatching { ProactiveQueue.decode(original.replace("本鱼今天先冒一个泡", "被替换的文案")) }.isFailure)
    }

    @Test fun deliveryStatesRequirePreparationAndKeepUnconfirmedSeparate() {
        val pending = one()
        val id = pending.single().id
        val preparing = ProactiveQueue.transition(pending, id, ProactiveQueue.State.PENDING,
            ProactiveQueue.State.PREPARING, "执行")
        val unconfirmed = ProactiveQueue.transition(preparing, id, ProactiveQueue.State.PREPARING,
            ProactiveQueue.State.POSTED_UNCONFIRMED, "没有结果页")
        assertEquals(ProactiveQueue.State.POSTED_UNCONFIRMED, unconfirmed.single().state)
        assertEquals(unconfirmed, ProactiveQueue.transition(unconfirmed, id, ProactiveQueue.State.PREPARING,
            ProactiveQueue.State.POSTED_VERIFIED, "过期回调"))
    }

    @Test fun interruptedPublishDispatchRecoversAsUnconfirmed() {
        val pending = one()
        val id = pending.single().id
        val preparing = ProactiveQueue.transition(pending, id, ProactiveQueue.State.PENDING, ProactiveQueue.State.PREPARING, "准备")
        val dispatching = ProactiveQueue.transition(preparing, id, ProactiveQueue.State.PREPARING, ProactiveQueue.State.PUBLISH_DISPATCHING, "请求")
        val recovered = ProactiveQueue.age(ProactiveQueue.decode(ProactiveQueue.encode(dispatching)), 3000, recover = true)
        assertEquals(ProactiveQueue.State.POSTED_UNCONFIRMED, recovered.single().state)
        assertEquals(recovered, ProactiveQueue.transition(recovered, id, ProactiveQueue.State.POSTED_UNCONFIRMED, ProactiveQueue.State.PREPARING, "不能自动重试"))
    }

    @Test fun activePublishCannotBeEvictedOrReplacedByNewProposals() {
        var items = emptyList<ProactiveQueue.Item>()
        repeat(ProactiveQueue.MAX_ITEMS) { items = ProactiveQueue.add(items, post("草稿$it"), 1000 + it.toLong()) }
        val id = items.first().id
        items = ProactiveQueue.transition(items, id, ProactiveQueue.State.PENDING, ProactiveQueue.State.PREPARING, "准备")
        items = ProactiveQueue.transition(items, id, ProactiveQueue.State.PREPARING, ProactiveQueue.State.PUBLISH_DISPATCHING, "请求")
        assertEquals(items, ProactiveQueue.add(items, post("新草稿"), 2000))
        assertEquals(items, ProactiveQueue.add(items, post("草稿0"), 1000 + 24 * 60 * 60_000L + 1))
    }

    @Test fun interruptedForwardDispatchRemainsUnconfirmedAndCannotBeReplaced() {
        val forward = ProactivePolicy.Action.Forward("来源", listOf("测试正文"), "目标", "测试", 0.9)
        val pending = ProactiveQueue.add(emptyList(), forward, 1000)
        val id = pending.single().id
        val preparing = ProactiveQueue.transition(pending, id, ProactiveQueue.State.PENDING, ProactiveQueue.State.PREPARING, "准备")
        val dispatching = ProactiveQueue.transition(preparing, id, ProactiveQueue.State.PREPARING, ProactiveQueue.State.FORWARD_DISPATCHING, "请求")
        assertEquals(dispatching, ProactiveQueue.add(dispatching, forward, 1000 + 24 * 60 * 60_000L + 1))
        val recovered = ProactiveQueue.age(ProactiveQueue.decode(ProactiveQueue.encode(dispatching)), 3000, recover = true)
        assertEquals(ProactiveQueue.State.FORWARDED_UNCONFIRMED, recovered.single().state)
        assertEquals(recovered, ProactiveQueue.transition(recovered, id, ProactiveQueue.State.FORWARDED_UNCONFIRMED, ProactiveQueue.State.PREPARING, "不能自动重试"))
    }

    @Test fun unconfirmedResultsAndReadyDraftsAreNotEvictedOrAutomaticallyReplaced() {
        for (state in listOf(ProactiveQueue.State.DRAFT_READY, ProactiveQueue.State.POSTED_UNCONFIRMED,
                ProactiveQueue.State.FORWARDED_UNCONFIRMED)) {
            val original = one().single().copy(state = state)
            val pending = (1 until ProactiveQueue.MAX_ITEMS).map {
                val action = post("其他草稿$it")
                ProactiveQueue.Item(ProactiveQueue.key(action), action, 1000L + it)
            }
            val full = listOf(original) + pending
            assertEquals(full, ProactiveQueue.add(full, post("新内容"), 2000))
            assertEquals(full, ProactiveQueue.add(full, post(), 1000 + 24 * 60 * 60_000L + 1))
        }
    }

    @Test fun manuallyReviewedUnconfirmedResultKeepsItsUnknownStatusWithoutRetrying() {
        for (state in listOf(ProactiveQueue.State.POSTED_UNCONFIRMED, ProactiveQueue.State.FORWARDED_UNCONFIRMED)) {
            val items = one().map { it.copy(state = state) }
            val id = items.single().id
            val reviewed = ProactiveQueue.transition(items, id, state, ProactiveQueue.State.REVIEWED, "已检查")
            assertEquals(ProactiveQueue.State.REVIEWED, reviewed.single().state)
            assertEquals(reviewed, ProactiveQueue.decode(ProactiveQueue.encode(reviewed)))
            assertEquals(reviewed, ProactiveQueue.transition(reviewed, id, ProactiveQueue.State.REVIEWED, ProactiveQueue.State.PENDING, "不能重试"))
        }
    }
}
