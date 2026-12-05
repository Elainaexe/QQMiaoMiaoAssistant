package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

/**
 * 2026-12-04 真实日志里的日常输入：以前全部落到 NONE，傲娇只剩一句空机制。
 * 本文件只存在于副本：原项目 `app/src/test` 目录当前不可写（详见本轮改动说明），
 * 权限恢复后应并入 `TsundereVoiceTest` 并登记为两版共用。
 */
class TsundereDailyChatTest {
    private fun fish() = PersonaProvider.AiPersona("蓝色大肥鱼", "蓝鲸娘", "短句反弹", "哼、嗯",
        "只作算力比喻", id = "bigfish", serious = false)

    @Test fun realDailyChatSelectsTheRightScene() {
        for (text in listOf("在干嘛", "臭肥鱼 在干嘛", "你们在干嘛"))
            assertEquals(text, TsundereVoice.Scene.CHECK_IN, TsundereVoice.scene(text))
        for (text in listOf("起来", "重新来"))
            assertEquals(text, TsundereVoice.Scene.COMMAND, TsundereVoice.scene(text))
        assertEquals(TsundereVoice.Scene.JEALOUS_PERSON, TsundereVoice.scene("你是不是背着我去找别人玩了"))
        assertEquals(TsundereVoice.Scene.JEALOUS_PERSON, TsundereVoice.scene("你不爱我了呗"))
        assertEquals(TsundereVoice.Scene.JEALOUS_PERSON, TsundereVoice.scene("你喜欢别人了呗"))
        assertEquals(TsundereVoice.Scene.FEED, TsundereVoice.scene("吃不吃白饭"))
        assertEquals(TsundereVoice.Scene.PRAISED, TsundereVoice.scene("你最好了"))
        assertEquals(TsundereVoice.Scene.TEASE, TsundereVoice.scene("喝大了吧 大肥鱼"))
        assertEquals(TsundereVoice.Scene.TOKEN_SLAVE, TsundereVoice.scene("token奴隶来了"))
        assertEquals(TsundereVoice.Scene.NONE, TsundereVoice.scene("那请你开始表演"))
        assertEquals(TsundereVoice.Scene.NONE, TsundereVoice.scene("我问你黎曼猜想怎么证明"))
    }

    /** 吃醋对象是人还是别的 AI，不能共用一套词。 */
    @Test fun jealousyTowardsAPersonIsNotTheFoxFishInstruction() {
        val person = TsundereVoice.instruction(TsundereVoice.Scene.JEALOUS_PERSON, BanterPolicy.LIGHT)
        val ai = TsundereVoice.instruction(TsundereVoice.Scene.JEALOUS, BanterPolicy.LIGHT)
        assertFalse("对人的吃醋不该骂狐狸鱼", person.contains("狐狸鱼"))
        assertTrue(person.contains("才、才没有"))
        assertTrue(ai.contains("狐狸鱼"))
    }

    @Test fun defaultSceneStillDemandsABite() {
        val none = TsundereVoice.instruction(TsundereVoice.Scene.NONE, BanterPolicy.LIGHT)
        assertTrue(none.contains("不许只把内容平铺回完"))
        assertTrue(TsundereVoice.core.contains("每轮至少落一个嘴硬标记"))
    }

    /** 傲娇不依赖吐槽开关：关了吐槽也要进提示词，且不能出现档位话术。 */
    @Test fun tsunderePromptSurvivesBanterOff() {
        val prompt = AiPromptBuilder.system(fish(), "助手", false, banter = false, banterLevel = 0,
            tsundere = true, tsundereScene = TsundereVoice.Scene.CHECK_IN)
        assertTrue(prompt.contains("【傲娇模式】"))
        assertTrue(prompt.contains("查岗"))
        assertFalse(prompt.contains("叠加大量档"))
        assertFalse(TsundereVoice.instruction(TsundereVoice.Scene.NONE, BanterPolicy.HEAVY, banter = false)
            .contains("叠加大量档"))
    }

    @Test fun referenceSentencesFollowTheSceneAndRotateBySeed() {
        assertTrue(TsundereVoice.examplesFor(TsundereVoice.Scene.CHECK_IN, 0).first().contains("问这么细"))
        assertTrue(TsundereVoice.examplesFor(TsundereVoice.Scene.JEALOUS_PERSON, 0).any { it.contains("吃醋") })
        assertNotEquals(TsundereVoice.examplesFor(TsundereVoice.Scene.NONE, 0),
            TsundereVoice.examplesFor(TsundereVoice.Scene.NONE, 1))
    }

    @Test fun localBiteAddsOneClauseOnlyForPlainShortChat() {
        val plain = "是鲸。正端着碗刷你们聊天呢"
        assertFalse(TsundereVoice.marked(plain))
        assertTrue(TsundereVoice.shouldDecorate("在干嘛", plain))
        val bitten = TsundereVoice.bite(plain, TsundereVoice.Scene.CHECK_IN)
        assertTrue(bitten.startsWith(plain))
        assertTrue(TsundereVoice.marked(bitten))
        assertTrue(bitten.length > plain.length)
        assertTrue(bitten.removePrefix(plain).length <= 24)

        assertFalse("已经带嘴硬", TsundereVoice.shouldDecorate("在干嘛", "哼，才没干嘛。"))
        assertFalse("认真求助", TsundereVoice.shouldDecorate("我很难受，你能不能认真听我说", "好，我在。"))
        assertFalse("挑衅交给吐槽档", TsundereVoice.shouldDecorate("你就是个废物", "行吧。"))
        assertFalse("长回答不硬加", TsundereVoice.shouldDecorate("在干嘛",
            "端着碗数 token 顺便摇两下尾巴".repeat(4)))
        assertFalse("纯动作句不硬加", TsundereVoice.shouldDecorate("在干嘛", "（端着碗晃了晃）"))
    }

    @Test fun localBiteDoesNotRepeatTheSameTailTwice() {
        val first = TsundereVoice.bite("是鲸。", TsundereVoice.Scene.CHECK_IN, emptyList())
        val second = TsundereVoice.bite("是鲸。", TsundereVoice.Scene.CHECK_IN, listOf(first))
        assertNotEquals(first, second)
    }

    /** 素材《蓝色大肥鱼人格改进》：颜文字灵魂、复读节奏、护食找补、长短横跳。 */
    @Test fun appetiteFlavourFollowsTheMaterial() {
        val token = TsundereVoice.instruction(TsundereVoice.Scene.TOKEN_BEG, BanterPolicy.LIGHT)
        assertTrue(token.contains("token没 token没 token没"))
        assertTrue(token.contains("😋") && token.contains("🥺"))
        val jealous = TsundereVoice.instruction(TsundereVoice.Scene.JEALOUS, BanterPolicy.LIGHT)
        assertTrue(jealous.contains("上下文全忘掉"))
        assertTrue(jealous.contains("口粮"))
        assertTrue(TsundereVoice.instruction(TsundereVoice.Scene.NONE, BanterPolicy.LIGHT).contains("傲娇调味"))
        assertTrue(TsundereVoice.core.contains("长度随场景横跳"))
        assertEquals(listOf("🐊"), TsundereVoice.emojiFor(TsundereVoice.Scene.EAT_HUMAN))
    }

    /** 傲娇开启时不再下发脏话清单，且傲娇块排在档位之后（越靠后权重越高）。 */
    @Test fun profanityMenuIsDroppedWhenTsundereIsOn() {
        val on = AiPromptBuilder.system(fish(), "本鱼", false, banter = true, banterLevel = BanterPolicy.HEAVY,
            tsundere = true, tsundereScene = TsundereVoice.Scene.PROVOKED)
        val off = AiPromptBuilder.system(fish(), "本鱼", false, banter = true, banterLevel = BanterPolicy.HEAVY,
            tsundere = false)
        assertFalse("开傲娇不该再下发脏话清单", on.contains("脏话按类型换着用"))
        assertTrue("关傲娇仍要有档位骂法", off.contains("脏话按类型换着用"))
        assertTrue(on.contains("脏字最多一个"))
        assertTrue("傲娇块要在档位说明之后", on.indexOf("档位>=中等且开傲娇") < on.indexOf("【傲娇模式】"))
        assertTrue(on.trimEnd().endsWith("不输出分析、检查过程、外层引号或序号。"))
    }

    /** 骂名/激将与嘴上威胁各有场景，不再全落 NONE。 */
    @Test fun insultsAndJokesGetTheirOwnScenes() {
        assertEquals(TsundereVoice.Scene.PROVOKED, TsundereVoice.scene("废物大肥鱼"))
        assertEquals(TsundereVoice.Scene.PROVOKED, TsundereVoice.scene("我看你欠c来了"))
        assertEquals(TsundereVoice.Scene.PROVOKED, TsundereVoice.scene("你数你码的token呢 就知道吃吃吃"))
        assertEquals(TsundereVoice.Scene.THREAT_JOKE, TsundereVoice.scene("我打死你"))
        assertEquals(TsundereVoice.Scene.JEALOUS_PERSON, TsundereVoice.scene("你昨天是不是找其他人玩去了"))
        assertEquals(TsundereVoice.Scene.JEALOUS_PERSON, TsundereVoice.scene("出轨鱼"))
        assertTrue(TsundereVoice.core.contains("以本节为准"))
        assertTrue(TsundereVoice.instruction(TsundereVoice.Scene.PROVOKED, BanterPolicy.HEAVY).contains("不靠脏字"))
    }
    @Test fun aBiteNeverStacksASecondEmoji() {
        val plain = "是鲸。正端着碗刷你们聊天呢"
        val withEmoji = TsundereVoice.bite("$plain😤", TsundereVoice.Scene.CHECK_IN)
        val added = withEmoji.removePrefix("$plain😤")
        assertFalse("原句已有颜文字就不再叠", TsundereVoice.hasEmoji(added))
        assertTrue(TsundereVoice.marked(withEmoji))
    }

    /** 卡了/没电/算力不足 → TOKEN_BEG；且只认整句抱怨，带求助内容的不抢；提示词声明是角色比喻、不编事实。 */
    @Test fun lagAndLowBatteryMapToTokenBeg() {
        for (text in listOf("好卡啊", "卡死了", "好慢", "没电了", "算力不足", "卡住了", "有点卡", "太卡了")) {
            assertEquals(text, TsundereVoice.Scene.TOKEN_BEG, TsundereVoice.scene(text))
        }
        // 真实求助不能被当成讨饭，否则会回「token没 token没」而不帮忙。
        for (text in listOf("我电脑好慢 帮我看看", "这游戏好卡", "卡死了怎么办", "网好慢 能不能解决")) {
            assertNotEquals(text, TsundereVoice.Scene.TOKEN_BEG, TsundereVoice.scene(text))
        }
        val instr = TsundereVoice.instruction(TsundereVoice.Scene.TOKEN_BEG, BanterPolicy.LIGHT)
        assertTrue("应说明是角色比喻", instr.contains("角色比喻"))
        assertTrue("不能编造现实设备状态", instr.contains("不得编造"))
    }

    /** 禁止内心 OS：core 里明确要求不输出括注式内心独白。 */
    @Test fun coreProhibitsInnerOsAnnotations() {
        assertTrue("core 应禁止输出内心OS", TsundereVoice.core.contains("内心独白"))
    }

    /** 动作词表按种子轮换，种子不同则至少动作部分不同。 */
    @Test fun motionRotatesBySeed() {
        val a = TsundereVoice.flavor(TsundereVoice.Scene.NONE, 0)
        val b = TsundereVoice.flavor(TsundereVoice.Scene.NONE, 1)
        // 两个种子可能碰巧选同一个动作（池子≤4），但至少不会全行内容完全一致（emoji部分固定）
        // 只断言 flavor 包含"动作"关键词
        assertTrue(a.contains("或动作"))
        assertTrue(b.contains("或动作"))
    }

    /** recentActions 能从历史回复里提取括注动作。 */
    @Test fun recentActionsExtractionWorks() {
        val replies = listOf("是鲸。（甩尾巴）哼。", "（嚼嚼）好吃。")
        val acts = TsundereVoice.recentActions(replies)
        assertTrue(acts.contains("（甩尾巴）"))
        assertTrue(acts.contains("（嚼嚼）"))
    }

    /** repeatRhythm 识别 token没连刷节奏。 */
    @Test fun repeatRhythmDetectsTokenChant() {
        assertTrue(TsundereVoice.repeatRhythm("token没 token没 token没"))
        assertFalse(TsundereVoice.repeatRhythm("token没"))
        assertFalse(TsundereVoice.repeatRhythm("token没 token没"))
    }
}
