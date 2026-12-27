package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupReplyReadinessTest {
    private fun warning(mode: Int = 0, scope: String = "all", replyMode: Int = 4,
                        ready: Boolean = true, white: Boolean = true, names: List<String> = emptyList(),
                        participation: Int = 1) = GroupReplyReadiness.warning(
        replyMode, scope, ready, mode, white, names, participation)

    @Test fun logged130SettingsExplainDisabledGroupsBeforeOpeningQq() {
        assertTrue(warning()!!.contains("AI 群聊已关闭"))
        assertFalse(warning()!!.contains("名单为空"))
        assertTrue(GroupReplyReadiness.summary(0, true, emptyList()).contains("包含群内 @"))
    }

    @Test fun intentionalPrivateOnlyOrRulesModeNeedsNoAiGroupWarning() {
        assertNull(warning(scope = "private"))
        for (mode in listOf(0, 1, 5)) assertNull(warning(replyMode = mode))
    }

    @Test fun apiSetupAndEmptyWhitelistAreSeparateProblems() {
        assertTrue(warning(ready = false)!!.contains("AI 尚未就绪"))
        assertTrue(warning(mode = 1)!!.contains("白名单"))
        assertTrue(warning(mode = 2, names = listOf(" ", ""))!!.contains("名单为空"))
        assertNull(warning(mode = 1, names = listOf("测试群")))
        assertNull(warning(mode = 3, white = false))
        assertTrue(warning(mode = 3, white = true)!!.contains("白名单"))
    }

    @Test fun freeChatConservativeStrategyStillExplainsOrdinarySilence() {
        assertTrue(warning(mode = 2, white = false, participation = 0)!!.contains("保守"))
        assertNull(warning(mode = 3, white = false, participation = 0))
    }

    @Test fun listAndEngineDiagnosticsNameTheSamePrimaryBlocker() {
        val result = GroupReplyPolicy.listSkipReason("新群", true, 0, 1, true,
            emptyList(), emptyList(), true, rulesEnabled = false)!!
        assertTrue(result.contains("AI 群聊已关闭"))
        assertFalse(result.contains("名单"))
        assertNull(GroupReplyPolicy.listSkipReason("新群", true, 0, 0, true,
            emptyList(), emptyList(), false, rulesEnabled = true))
    }
}
