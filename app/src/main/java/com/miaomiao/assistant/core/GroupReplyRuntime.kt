package com.miaomiao.assistant.core

import android.content.Context
import android.content.SharedPreferences
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog
import kotlin.random.Random

/** Send-confirmed quotas survive service/process restarts; samples remain transient. */
object GroupReplyRuntime {
    private val mentionPriority = LinkedHashSet<String>()
    @Synchronized fun noteMentionPriority(chat: String, pending: Boolean) {
        if (pending) mentionPriority.add(chat) else mentionPriority.remove(chat)
        while (mentionPriority.size > 50) mentionPriority.remove(mentionPriority.first())
    }
    @Synchronized fun participationBlock(chat: String, action: GroupParticipationPolicy.Action?): String? =
        if (chat in mentionPriority && action in setOf(GroupParticipationPolicy.Action.FOLLOW, GroupParticipationPolicy.Action.INTERJECT))
            "尚有 @ 原文待处理，暂停插话和队形" else null
    @Synchronized fun clearMentionPriority() { mentionPriority.clear() }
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

    fun formationTurn(cfg: AppConfig, chat: String, now: Long, identity: String = chat): GroupParticipationPolicy.Decision? {
        if (!cfg.aiEnabled || cfg.replyMode < 2 || cfg.aiGroupMode != 2 || cfg.aiGroupParticipation == 0 || !cfg.aiGroupFollowEnabled) return null
        load(cfg)
        if (recoveryBlocked(now) || PersonaProvider.reply(cfg).serious ||
            samples.recent(chat, now).takeLast(10).any { GroupParticipationPolicy.quietScene(it.text) }) return null
        val text = samples.formationCandidate(chat, now) ?: return null
        if (formations.sinceLastSent(identity, now) < 300_000 ||
            formationTexts.sinceLastSent(identity + "\u0000" + GroupParticipationPolicy.formationKey(text), now) < 600_000) return null
        return GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.FOLLOW, "至少两位已确认成员、三次同文；直接复制原文", text)
    }

    fun decide(cfg: AppConfig, chat: String, text: String, mentioned: Boolean, identity: String = chat): GroupParticipationPolicy.Decision {
        load(cfg)
        val now = System.currentTimeMillis()
        // AI/rule gates recheck membership independently; a participation SKIP must not
        // turn an AI-only blacklist into a veto of explicitly independent local rules.
        val persona = PersonaProvider.reply(cfg)
        val recent = samples.recent(chat, now)
        val quiet = persona.serious || GroupParticipationPolicy.quietScene(text) ||
            recent.takeLast(10).any { GroupParticipationPolicy.quietScene(it.text) }
        val formation = samples.formation(chat, text, now)?.takeIf {
            formations.sinceLastSent(identity, now) >= 300_000 &&
                formationTexts.sinceLastSent(identity + "\u0000" + GroupParticipationPolicy.formationKey(it), now) >= 600_000
        }
        val hot = recent.count { it.liveAppend && now - it.at in 0..90_000 }
        val gap = GroupParticipationPolicy.interjectionGapMs(hot, cfg.aiGroupCooldownSec, cfg.aiGroupFloodGuardSec)
        val quota = interjections.check(chat, emptyList(), emptyList(), false, now, 90, 0, 2, rateKey = identity)
        val decision = GroupParticipationPolicy.decide(text, cfg.aiGroupParticipation, mentioned,
            GroupParticipationPolicy.addressed(text, cfg.myNickname, persona), formation,
            cfg.aiGroupFollowEnabled && cfg.aiGroupMode == 2, cfg.aiGroupInterjectEnabled && cfg.aiGroupMode == 2 &&
                cfg.aiGroupWhitelistOnly && replies.matchEntry(chat, cfg.aiGroupWhitelist) != null,
            quiet, hot, replies.sinceLastSent(identity, now), quota.allowed, Random.nextInt(100), gap)
        return if (decision.action == GroupParticipationPolicy.Action.SKIP) decision.copy(reason = decision.reason +
            (if (cfg.myNickname.isBlank() && MentionDetector.nicknameForChat(chat, "").isBlank()) "；QQ 昵称未设置，未确认对象的内联 @ 不猜" else "") +
            (if (!quota.allowed) "；插话额度=${quota.reason}" else "") +
            "；样本=重叠追加${recent.count { it.liveAppend }} / 未读后缀${recent.count { !it.liveAppend }}（后缀不计热聊速率）") else decision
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
