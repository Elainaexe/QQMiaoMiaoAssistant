package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiSocialReplyTest {
    private val persona = AiPersonaCatalog.resolve("natural")
    private fun issues(answer: String, incoming: String, p: PersonaProvider.AiPersona = persona) =
        AiChatStylePolicy.issues(answer, incoming, p, emptyList(), emptyList())

    @Test fun everydaySharingIsNotTreatedAsARequestForTeaching() {
        for (incoming in listOf("试试新手柄", "刚买了个新键盘", "下课了", "终于通关了", "今天换了个鼠标"))
            assertEquals(incoming, AiChatStylePolicy.Move.SHARE, AiChatStylePolicy.turn(incoming, emptyList()).move)
        assertNotEquals(AiChatStylePolicy.Move.SHARE, AiChatStylePolicy.turn("刚买了个手柄怎么连接", emptyList()).move)
        assertTrue(issues("你可以先测试一下按键，提升使用体验", "试试新手柄").any { it.code == "unsolicited_advice" })
        assertTrue(issues("这说明你的游戏体验又提升了一步", "终于换了个手柄").any { it.code == "share_lecture" })
        assertTrue(issues("终于下手了", "刚买了个新键盘").isEmpty())
    }

    @Test fun briefAcknowledgementIsAllowedForSharingButNotARealQuestion() {
        assertTrue(issues("哈哈", "它也罢工了").isEmpty())
        assertTrue(issues("确实", "周五晚上比周末还爽").isEmpty())
        assertTrue(issues("确实", "今晚吃什么？").any { it.code == "empty_acknowledgement" })
        assertTrue(issues("嗯", "帮我写几句祝福").any { it.code == "empty_acknowledgement" })
        assertTrue(issues("哈哈", "你今天又抽到了什么？").any { it.code == "empty_acknowledgement" })
    }

    @Test fun socialReactionDoesNotAuthorizeFabricatedSharedExperience() {
        assertTrue(issues("我刚买了同款", "刚买了个手柄").any { it.code == "invented_biography" })
        assertFalse(issues("配色还挺好看", "买了个白色手柄").any { it.blocking })
        val playful = AiPersonaCatalog.resolve("leader")
        assertFalse(issues("关于新键盘上岗事宜，原则同意，旧键盘正式退休", "刚买了个键盘", playful)
            .any { it.code == "share_lecture" || it.code == "flat_character" })
    }
}
