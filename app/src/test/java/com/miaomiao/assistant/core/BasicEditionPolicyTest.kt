package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class BasicEditionPolicyTest {
    @Test fun oneTimeMigrationPlanIncludesOnlyForbiddenKeysAndExistingLegacyFiles() {
        val plan = BasicEditionPolicy.migrationPlan(
            setOf("proactive_enabled", "bridge_token", "ai_enabled", "astrbot_path"),
            setOf("proactive_queue.json", "unrelated.json")
        )
        assertEquals(listOf("astrbot_path", "bridge_token", "proactive_enabled"), plan.forbiddenKeys)
        assertEquals(listOf("proactive_queue.json"), plan.legacyFiles)
    }

    @Test fun fullEditionNumericsTextQueuesAndFutureFlagsAreStrippedTogether() {
        val imported = StructuredJson.obj("""{"proactive_enabled":true,"proactive_post_interval_min":5,
            "proactive_persona":"bigfish","proactive_queue_json":"old work","proactive_new_future_flag":true,
            "bridge_token":"private","astrbot_path":"old","ai_enabled":true,"reply_cooldown":3}""")
        val clean = BasicEditionPolicy.sanitizeForBasic(imported)
        assertEquals(setOf("ai_enabled", "reply_cooldown"), clean.keys)
        assertEquals(7, imported.size - clean.size)
    }

    @Test fun importedOrPersistedFullEditionFlagsCannotEnableAutonomousActions() {
        val imported = StructuredJson.obj("""{"proactive_enabled":true,"proactive_post_enabled":true,
            "proactive_forward_enabled":true,"proactive_quote_today":true,"proactive_draft_enabled":true,
            "proactive_auto_execute":true,"proactive_favorite_enabled":true,
            "proactive_idle_trigger":true,"proactive_timer_trigger":true}""")
        imported.forEach { (key, value) ->
            assertFalse(key, BasicEditionPolicy.booleanSetting(key, value as Boolean))
            assertFalse(key, BasicEditionPolicy.booleanSetting(key, false))
        }
    }

    @Test fun ordinaryAiRulesRewriteMemoryAndUserControlsKeepTheirRequestedSettings() {
        for (key in listOf("autoreply_enabled", "ai_enabled", "master_enabled", "ai_memory_enabled",
                "ai_multi_bubble", "emergency_stop", "silent_mode", "sticker_enabled")) {
            assertTrue(key, BasicEditionPolicy.booleanSetting(key, true))
            assertFalse(key, BasicEditionPolicy.booleanSetting(key, false))
        }
    }

    @Test fun bothManualAndAutomaticActionEntryPointsRejectWithoutAnAndroidService() {
        val moments = QqMomentDraftRunner()
        val forwards = QqForwardRunner()
        for (auto in listOf(false, true)) {
            assertEquals(QqActionStartResult.DISABLED_IN_EDITION, moments.start("old-proposal", auto))
            assertEquals(QqActionStartResult.DISABLED_IN_EDITION, moments.publish("old-draft", auto))
            assertEquals(QqActionStartResult.DISABLED_IN_EDITION, forwards.start("old-forward", auto))
        }
        moments.onWindowChanged()
        moments.cancel()
        forwards.cancel()
        assertFalse(moments.busy)
        assertFalse(moments.blocksAutomation())
        assertFalse(forwards.busy)
        assertFalse(forwards.blocksAutomation())
        assertFalse(QqFavoriteRunner().busy)
    }

    @Test fun noScreenshotOrOcrTaskStartsForAForwardMenu() {
        val visual = QqVisualMenu()
        assertFalse(visual.prepare(1L))
        visual.reset()
        assertFalse(visual.prepare(2L))
        visual.close()
    }
}
