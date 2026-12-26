package com.miaomiao.assistant.core

import android.content.Context
import android.content.SharedPreferences
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog
import kotlin.random.Random

/** Send-confirmed quotas survive service/process restarts; samples remain transient. */
object GroupReplyRuntime {
    val rhythm = GroupReplyRhythm()
    val selectionAbstentions = GroupTurnSelector.Abstentions()
    fun audience(cfg: AppConfig, chat: String, now: Long): GroupAudience =
        GroupAudience.measure(samples.recent(chat, now), now,
            cfg.aiGroupBusySpeakers, cfg.aiGroupBusyMessages, cfg.aiGroupBusyWindowSec * 1000L)

    val mentionBacklog = GroupMentionBacklog()
    val mentionDeferrals = GroupMentionDeferrals()
    fun selfIdentity(cfg: AppConfig, chat: String, visibleSpeakers: Collection<String> = emptyList()): SelfIdentity.Resolution =
        SelfIdentity.names(cfg.myNickname, chat, PersonaProvider.reply(cfg), cfg.aiGroupAliases,
            visibleSpeakers.ifEmpty { samples.context(chat, System.currentTimeMillis()).mapNotNull { it.sender } })
    fun mentionsMe(cfg: AppConfig, chat: String, text: String): Boolean = SelfIdentity.isMe(text, selfIdentity(cfg, chat).allNames)
    fun addressedToMe(cfg: AppConfig, chat: String, text: String): Boolean =
        mentionsMe(cfg, chat, text) || turnIdentity(cfg, chat).address(text) != null
    fun turnIdentity(cfg: AppConfig, chat: String, speakers: Collection<String> = emptyList()): GroupTurnSelector.Identity {
        val members = speakers.ifEmpty { samples.context(chat, System.currentTimeMillis()).mapNotNull { it.sender } }
        return GroupTurnSelector.Identity(selfIdentity(cfg, chat, members), PersonaProvider.reply(cfg), cfg.aiGroupAliases, members)
    }
    private val mentionPriority = LinkedHashSet<String>()
    private data class NoReply(val until: Long, var mentioned: Boolean)
    private val noReplyCooldown = LinkedHashMap<String, NoReply>()
    const val NO_REPLY_COOLDOWN_MS = 10_000L
    /**
     * A group entered without a reply must stay skipped while ordinary chatter changes its preview.
     * The cooldown is released by expiry or by a fresh @ evidence (false -> true), never by
     * preview text alone. A successful reply never calls this.
     */
    @Synchronized fun noteNoReply(chat: String, now: Long, mentioned: Boolean,
                                  duration: Long = NO_REPLY_COOLDOWN_MS) {
        val key = com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)
        if (key.isBlank()) return
        noReplyCooldown[key] = NoReply(now + duration, mentioned)
        while (noReplyCooldown.size > 100) noReplyCooldown.remove(noReplyCooldown.keys.first())
    }
    @Synchronized fun noReplyCooling(chat: String, now: Long, mentioned: Boolean): Boolean {
        val key = com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)
        val state = noReplyCooldown[key] ?: return false
        if (now >= state.until || (mentioned && !state.mentioned)) {
            noReplyCooldown.remove(key)
            return false
        }
        if (!mentioned && state.mentioned) state.mentioned = false
        return true
    }
    @Synchronized fun clearNoReplyCooldown() { noReplyCooldown.clear() }
    @Synchronized fun noteMentionPriority(chat: String, pending: Boolean) {
        if (pending) mentionPriority.add(chat) else mentionPriority.remove(chat)
        while (mentionPriority.size > 50) mentionPriority.remove(mentionPriority.first())
    }
    @Synchronized fun participationBlock(chat: String, action: GroupParticipationPolicy.Action?): String? =
        if (chat in mentionPriority && action in setOf(GroupParticipationPolicy.Action.FOLLOW, GroupParticipationPolicy.Action.INTERJECT))
            "尚有 @ 原文待处理，暂停插话和队形" else null
    @Synchronized fun clearMentionPriority() {
        rhythm.clear()
        selectionAbstentions.clear()
        mentionPriority.clear()
        mentionBacklog.clear()
        mentionDeferrals.clear()
        noReplyCooldown.clear()
    }
    val samples = GroupConversationSamples()
    fun observe(cfg: AppConfig, chat: String, bubbles: List<UnreadMessageSelector.Bubble>, width: Int,
                height: Int, now: Long, unread: Int = 0, ignoredSenders: List<String> = emptyList(),
                contextOnly: Boolean = false,
                isAssistant: (UnreadMessageSelector.Bubble) -> Boolean = { false }): GroupConversationSamples.Observation {
        val observation = samples.observe(chat, bubbles, width, height, now, unread, ignoredSenders,
            contextOnly, isAssistant)
        GroupMemoryStore.observe(cfg, chat, samples.context(chat, now), now)
        if (cfg.aiEnabled && ReplyModePolicy.usesAi(cfg.replyMode) &&
            cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED && observation.incoming.isNotEmpty()) {
            val identity = turnIdentity(cfg, chat, bubbles.mapNotNull { it.sender })
            val context = samples.context(chat, now)
            val transition = rhythm.observe(chat, now, observation.incoming.map {
                GroupReplyRhythm.Incoming(it.text, it.sender,
                    identity.kind(it.text) != GroupTurnSelector.Kind.ORDINARY ||
                        GroupTurnFocus.directFollowUp(it.text, it.sender, context, now))
            })
            if (transition.lowUntil != 0L) HistoryLog.add("AI 群降温[$chat]：连续 3 条未点名，低回复至 " +
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(transition.lowUntil)) +
                "；触发本条仍照常判断，之后每 4 条普通来信最多回复 1 条")
            if (transition.resumed) HistoryLog.add("AI 群降温[$chat]：收到定向呼叫或同成员明确承接，恢复正常回复")
        }
        return observation
    }
    val skipDiagnostics = GroupDiagnosticThrottle()
    val replies = AiGroupGate()
    val interjections = AiGroupGate()
    private val formations = AiGroupGate()
    private val formationTexts = AiGroupGate()
    private val metaComplaints = AiGroupGate()
    private var prefs: SharedPreferences? = null
    // Append only: persisted gate indices from earlier versions must retain their meaning.
    private val gates get() = listOf(replies, interjections, formations, formationTexts, metaComplaints)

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

    fun formationEnabled(cfg: AppConfig): Boolean = cfg.aiEnabled && cfg.replyMode >= 2 && cfg.aiGroupFollowEnabled &&
        GroupReplyPolicy.formationModeAllowed(cfg.aiGroupMode, cfg.aiGroupParticipation)

    fun formationTurn(cfg: AppConfig, chat: String, now: Long, identity: String = chat): GroupParticipationPolicy.Decision? {
        if (!formationEnabled(cfg)) return null
        load(cfg)
        if (recoveryBlocked(now) || PersonaProvider.reply(cfg).serious ||
            samples.recent(chat, now).takeLast(10).any { GroupParticipationPolicy.quietScene(it.text) }) return null
        val text = samples.formationCandidate(chat, now) ?: return null
        if (formationBlock(identity, text, now) != null) return null
        return GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.FOLLOW, "至少两位已确认成员、三次同文；直接复制原文", text)
    }

    private fun formationBlock(identity: String, text: String, now: Long): String? = GroupParticipationPolicy.formationBlock(
        text, formations.sinceLastSent(identity, now),
        formationTexts.sinceLastSent(identity + "\u0000" + GroupParticipationPolicy.formationKey(text), now))

    fun formationDiagnostic(cfg: AppConfig, chat: String, now: Long): String {
        load(cfg)
        val candidate = samples.formationCandidate(chat, now)
        val reason = when {
            !cfg.aiEnabled || cfg.replyMode < 2 || (cfg.aiGroupMode != 2 && cfg.aiGroupMode != GroupReplyPolicy.UNRESTRICTED) -> "群 AI 陪聊未启用"
            !cfg.aiGroupFollowEnabled -> "跟队形未启用"
            !GroupReplyPolicy.formationModeAllowed(cfg.aiGroupMode, cfg.aiGroupParticipation) -> "自由陪聊策略为保守"
            recoveryBlocked(now) -> "额度恢复异常"
            participationBlock(chat, GroupParticipationPolicy.Action.FOLLOW) != null -> "尚有 @ 原文待处理"
            PersonaProvider.reply(cfg).serious || samples.recent(chat, now).takeLast(10).any { GroupParticipationPolicy.quietScene(it.text) } -> "认真、求助或叫停场景"
            candidate == null -> "未达到两位已确认成员、三次同文"
            else -> formationBlock(chat, candidate, now) ?: "队形可跟，发送前仍检查名单、预算与限频"
        }
        return "$reason；${samples.formationSummary(chat, now)}"
    }

    fun metaBlock(chat: String, turn: GroupParticipationPolicy.Decision?, now: Long): String? {
        if (turn?.address != GroupParticipationPolicy.Address.META_COMPLAINT) return null
        return GroupParticipationPolicy.metaBlock(replies.sinceLastSent(chat, now),
            metaComplaints.sinceLastSent(chat + "\u0000" + turn.metaKey.orEmpty(), now))
    }

    fun decide(cfg: AppConfig, chat: String, text: String, mentioned: Boolean, identity: String = chat,
               sender: String? = null): GroupParticipationPolicy.Decision {
        load(cfg)
        val now = System.currentTimeMillis()
        val identityInfo = turnIdentity(cfg, chat)
        val self = identityInfo.self
        val effectiveMention = mentioned || SelfIdentity.isMe(text, self.allNames)
        val nickname = self.primaryName
        if (GroupReplyPolicy.addressedElsewhere(text, effectiveMention, self.allNames)) {
            HistoryLog.add("AI 群对象[$chat]：@对象=${StructuredJson.encode(MentionDetector.singleRecipient(text))}；没有叫本账号的证据，旁观")
            return GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.SKIP, "正文 @ 了其他或尚未确认的对象，不冒认对方在叫自己")
        }
        val address = identityInfo.address(text)
        if (!effectiveMention && address == null &&
            GroupReplyPolicy.continuesOtherMention(samples.context(chat, now), text, sender,
                self.allNames, now)) {
            HistoryLog.add("AI 群对象[$chat]：紧邻的 @ 对话有明确对象；本账号旁观")
            return GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.SKIP, "续句承接群友之间的 @ 对话")
        }
        if (!effectiveMention && chat in mentionPriority)
            return GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.SKIP, "尚有 @ 原文待处理，普通消息让位")
        if (cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED)
            return GroupReplyPolicy.unrestrictedTurn(text, effectiveMention).copy(address = address)
        // AI/rule gates recheck membership independently; a participation SKIP must not
        // turn an AI-only blacklist into a veto of explicitly independent local rules.
        val persona = PersonaProvider.reply(cfg)
        val recent = samples.recent(chat, now)
        val quiet = persona.serious || GroupParticipationPolicy.quietScene(text) ||
            recent.takeLast(10).any { GroupParticipationPolicy.quietScene(it.text) }
        val formation = samples.formation(chat, text, now)?.takeIf { formationBlock(identity, it, now) == null }
        val confirmedSender = GroupSpeakerPolicy.cleanName(sender) ?: recent.filter { GroupSpeakerPolicy.sameBody(it.text, text) }
            .map { it.sender }.distinct().singleOrNull()
        val meta = GroupParticipationPolicy.metaDirected(text, confirmedSender, recent, now, nickname, persona, cfg.aiGroupAliases)
        if (!effectiveMention && meta) {
            val turn = GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.REPLY, "元对话：承接同一成员刚才的呼叫",
                address = GroupParticipationPolicy.Address.META_COMPLAINT, metaKey = GroupParticipationPolicy.formationKey(text))
            val block = metaBlock(identity, turn, now)
            return if (block == null) turn else turn.copy(action = GroupParticipationPolicy.Action.SKIP, reason = block)
        }
        val hot = recent.count { it.liveAppend && now - it.at in 0..90_000 }
        val gap = GroupParticipationPolicy.interjectionReplyGapMs(cfg.aiGroupCooldownSec, cfg.aiGroupFloodGuardSec)
        val quota = interjections.check(chat, emptyList(), emptyList(), false, now, 90, 0, 2, rateKey = identity)
        val decision = GroupParticipationPolicy.decide(text, cfg.aiGroupParticipation, effectiveMention,
            address != null, formation,
            cfg.aiGroupFollowEnabled && cfg.aiGroupMode == 2, cfg.aiGroupInterjectEnabled && cfg.aiGroupMode == 2 &&
                cfg.groupLists.white && replies.matchEntry(chat, cfg.aiGroupWhitelist) != null,
            quiet, hot, replies.sinceLastSent(identity, now), quota.allowed, Random.nextInt(100), gap,
            interjections.sinceLastSent(identity, now))
        if (decision.action == GroupParticipationPolicy.Action.REPLY && !effectiveMention && address != null)
            return decision.copy(address = address, reason = when (address) {
                GroupParticipationPolicy.Address.CALL -> "独立外号呼叫"
                GroupParticipationPolicy.Address.STATE -> "外号加状态"
                else -> "正文明确点名助手"
            })
        return if (decision.action == GroupParticipationPolicy.Action.SKIP) decision.copy(reason = decision.reason +
            (if (cfg.myNickname.isBlank() && MentionDetector.nicknameForChat(chat, "").isBlank()) "；QQ 昵称未设置，未确认对象的内联 @ 不猜" else "") +
            (if (!quota.allowed) "；插话额度=${quota.reason}" else "") +
            "；样本=重叠追加${recent.count { it.liveAppend }} / 未读后缀${recent.count { !it.liveAppend }}（后缀不计热聊速率）") else decision
    }

    @Synchronized fun sent(cfg: AppConfig, chat: String, turn: GroupParticipationPolicy.Decision, now: Long) {
        load(cfg)
        if (cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED) rhythm.sent(chat, now)
        replies.markSent(chat, now, countQuota = turn.action != GroupParticipationPolicy.Action.INTERJECT)
        if (turn.address == GroupParticipationPolicy.Address.META_COMPLAINT)
            metaComplaints.markSent(chat + "\u0000" + turn.metaKey.orEmpty(), now)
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
