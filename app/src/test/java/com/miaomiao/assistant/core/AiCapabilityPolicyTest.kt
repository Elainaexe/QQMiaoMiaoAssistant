package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiCapabilityPolicyTest {
    @Test fun basicEditionTruthfullyDeclinesFavoriteSendingEvenWithFullEditionFlags() {
        assertTrue(AiCapabilityPolicy.instruction.contains("没有 AI 全自动接管"))
        assertTrue(AiCapabilityPolicy.connectedFavoriteIssues("本版不能发送表情包", "发个表情包", true).isEmpty())
        assertTrue(AiCapabilityPolicy.issues("已经发出去了", "发个表情包", emptyList()).any { it.blocking })
    }

    @Test fun theLatestLogsQueueClaimNeedsAnActualReceipt() {
        val history = listOf(ChatMemoryMessage("user", "你发个说说给我看看", 1))
        for (answer in listOf("已经排上队了 你等空闲的时候看", "帮你放进队列了", "给你排队了", "刚入队", "已加入队列"))
            assertTrue(answer, AiCapabilityPolicy.issues(answer, "你发啊", history).any { it.blocking && it.code == "queue_claim" })
        // An unrelated limitation in the same answer must not excuse the fabricated queue receipt.
        assertTrue(AiCapabilityPolicy.issues("表情包还没接通，说说已经排上队了", "发个说说和表情包", emptyList()).any { it.blocking })
    }

    @Test fun queueLimitationsConditionalDescriptionsAndOrdinaryQueuesAreAllowed() {
        for (answer in listOf("不知道是否已经入队", "不能说已经排上队了", "如果已经排上队了，可以在本机检查", "通过评估后可进入队列", "没有入队回执"))
            assertTrue(answer, AiCapabilityPolicy.issues(answer, "发个说说", emptyList()).isEmpty())
        assertTrue(AiCapabilityPolicy.issues("已经排上队了，等食堂开饭", "你吃饭了吗", emptyList()).isEmpty())
        assertTrue(AiCapabilityPolicy.instruction.contains("没有 AI 全自动接管、主动提议或动作队列"))
    }
    @Test fun unavailableMomentActionsCanBeDeclinedWithoutSuggestingAnEnableSwitch() {
        for (request in listOf("你发个说说给我看看", "发条说说呗", "整一个说说", "往空间发一下"))
            assertTrue(request, AiCapabilityPolicy.connectedActionIssues("基础版不能发表说说，可以帮写文案", request, true, true).isEmpty())
        assertTrue(AiCapabilityPolicy.issues("已经发表了", "发个说说", emptyList()).any { it.blocking })
    }

    @Test fun unavailableForwardsAreNotAdvertisedAsConnectedPageActions() {
        assertTrue(AiCapabilityPolicy.connectedActionIssues("基础版不转发，只能帮你写文字", "转发一下消息", true, true, true).isEmpty())
        assertTrue(AiCapabilityPolicy.issues("已经转发好了", "转发一下消息", emptyList()).any { it.blocking })
    }

    @Test fun bareAffirmationsDoNotPromiseUnsupportedActions() {
        for (answer in listOf("能", "可以啊", "当然"))
            assertTrue(answer, AiCapabilityPolicy.issues(answer, "你能发说说吗", emptyList()).any { it.blocking })
        assertTrue(AiCapabilityPolicy.issues("能理解", "你能理解吗", emptyList()).isEmpty())
    }
    @Test fun unsupportedPublicationAndStickerClaimsAreBlocking() {
        assertTrue(AiCapabilityPolicy.issues("能发，但你这臭字不改，本鱼不挂", "发个说说", emptyList()).any { it.blocking })
        assertTrue(AiCapabilityPolicy.issues("已经转发好了", "转发聊天记录", emptyList()).any { it.blocking })
        assertTrue(AiCapabilityPolicy.issues("刚那个鳄鱼就是，你别得寸进尺", "表情包呢", emptyList()).any { it.blocking })
    }
    @Test fun followupUsesTheRecentUserRequestButNotUnrelatedAssistantClaims() {
        assertTrue(AiCapabilityPolicy.issues("能发", "你能不能发啊", listOf(ChatMemoryMessage("user", "发个说说", 1))).isNotEmpty())
        assertTrue(AiCapabilityPolicy.issues("能发", "邮件能发吗", emptyList()).isEmpty())
    }
    @Test fun truthfulLimitationsAndWritingHelpRemainAvailable() {
        for (answer in listOf("现在还不能自动发表，要你手动操作", "我可以帮你写说说文案", "🐊", "表情包发送还没接通"))
            assertTrue(answer, AiCapabilityPolicy.issues(answer, "发个说说或表情包", emptyList()).isEmpty())
    }
}
