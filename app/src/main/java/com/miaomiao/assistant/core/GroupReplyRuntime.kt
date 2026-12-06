package com.miaomiao.assistant.core

import android.content.Context
import android.content.SharedPreferences
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog
import kotlin.random.Random

/** Send-confirmed quotas survive service/process restarts; samples remain transient. */
object GroupReplyRuntime {
    val samples = GroupConversationSamples()
    val replies = AiGroupGate()
    val interjections = AiGroupGate()
    private val formations = AiGroupGate()
    private val formationTexts = AiGroupGate()
    private var prefs: SharedPreferences? = null
    private val gates get() = listOf(replies, interjections, formations, formationTexts)

    @Synchronized fun load(cfg: AppConfig) {
        if (prefs != null) return
        val storage = cfg.applicationContext.getSharedPreferences("group_reply_quotas_v1", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        var restored = 0
        gates.forEachIndexed { index, gate ->
            storage.getString("gate_$index", null)?.let { raw ->
                runCatching { restored += gate.restore(raw, now) }.onFailure {
                    HistoryLog.add("群回复额度恢复失败：记录格式异常；本小时暂停群 AI，避免清零后超额")
                    blockedUntil = now + 3_600_000L
                }
            }
        }
        prefs = storage
        if (restored > 0) HistoryLog.add("群回复额度已恢复：$restored 组计数（包含独立插话与队形记录）")
    }

    @Volatile private var blockedUntil = 0L
    fun recoveryBlocked(now: Long): Boolean = now < blockedUntil

    fun decide(cfg: AppConfig, chat: String, text: String, mentioned: Boolean, identity: String = chat): GroupParticipationPolicy.Decision {
        load(cfg)
        val now = System.currentTimeMillis()
        val persona = PersonaProvider.reply(cfg)
        val recent = samples.recent(chat, now)
        val quiet = persona.serious || GroupParticipationPolicy.quietScene(text) ||
            recent.takeLast(10).any { GroupParticipationPolicy.quietScene(it.text) }
        val formation = samples.formation(chat, text, now)?.takeIf {
            formations.sinceLastSent(identity, now) >= 300_000 &&
                formationTexts.sinceLastSent(identity + "\u0000" + GroupParticipationPolicy.formationKey(it), now) >= 600_000
        }
        val quota = interjections.check(chat, emptyList(), emptyList(), false, now, 300, 0, 2, rateKey = identity).allowed
        return GroupParticipationPolicy.decide(text, cfg.aiGroupParticipation, mentioned,
            GroupParticipationPolicy.addressed(text, cfg.myNickname), formation,
            cfg.aiGroupFollowEnabled && cfg.aiGroupMode == 2, cfg.aiGroupInterjectEnabled && cfg.aiGroupMode == 2 &&
                cfg.aiGroupWhitelistOnly && replies.matchEntry(chat, cfg.aiGroupWhitelist) != null &&
                replies.sinceLastSent(identity, now) >= maxOf(300_000L, cfg.aiGroupCooldownSec * 1000L, cfg.aiGroupFloodGuardSec * 1000L),
            quiet, recent.count { it.liveAppend && now - it.at in 0..90_000 }, replies.sinceLastSent(identity, now), quota, Random.nextInt(100))
    }

    @Synchronized fun sent(cfg: AppConfig, chat: String, turn: GroupParticipationPolicy.Decision, now: Long) {
        load(cfg)
        replies.markSent(chat, now, countQuota = turn.action != GroupParticipationPolicy.Action.INTERJECT)
        when (turn.action) {
            GroupParticipationPolicy.Action.INTERJECT -> interjections.markSent(chat, now)
            GroupParticipationPolicy.Action.FOLLOW -> {
                formations.markSent(chat, now)
                formationTexts.markSent(chat + "\u0000" + GroupParticipationPolicy.formationKey(turn.copyText.orEmpty()), now)
            }
            else -> Unit
        }
        val edit = prefs!!.edit()
        gates.forEachIndexed { index, gate -> edit.putString("gate_$index", gate.encode(now)) }
        edit.apply()
    }
}
