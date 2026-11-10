package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class AiTurnRecognitionTest(private val input: String, private val expected: AiChatStylePolicy.Move) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0} -> {1}") fun cases(): List<Array<Any>> {
            val cases = linkedMapOf(
                AiChatStylePolicy.Move.IDENTITY_CHECK to listOf("。。。。 你是人机吗", "你是不是机器人", "你好像人机", "感觉你像机器人", "你是不是真人", "你是AI吗", "是不是自动回复"),
                AiChatStylePolicy.Move.TELL_JOKE to listOf("@故事里的枫 什么冷笑话", "什么冷笑话", "来个笑话", "有笑话吗", "说个段子", "讲一个笑话", "给我讲个冷笑话"),
                AiChatStylePolicy.Move.OFFER_TOPIC to listOf("啥话题", "什么话题", "聊什么好", "有话题吗", "你说个", "那聊啥", "你先说", "你就不会找话题"),
                AiChatStylePolicy.Move.ACKNOWLEDGE to listOf("没干啥", "没干嘛", "不干嘛", "嗯", "知道就好"),
                AiChatStylePolicy.Move.COMFORT to listOf("这倒是 上课累死我了", "加班烦死了", "我最近有点委屈"),
                AiChatStylePolicy.Move.RESPOND to listOf("不知道", "讲一个算法", "人机交互课作业", "他说你是机器人吗这句话很好笑", "你觉得机器人以后会怎样", "我就是喜欢放假", "什么话题都聊过了", "那部电影里有笑话吗这个片段", "你说个数", "聊什么好像都没意思")
            )
            return cases.flatMap { (move, lines) -> lines.map { arrayOf<Any>(it, move) } }
        }
    }

    @Test fun classifiesTheActualRequestWithoutThirdPersonKeywordMatches() {
        assertEquals(expected, AiChatStylePolicy.turn(input, emptyList()).move)
    }
}
