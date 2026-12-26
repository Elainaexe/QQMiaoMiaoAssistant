package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.config.MatchMode
import com.miaomiao.assistant.config.ReplyRule
import com.miaomiao.assistant.core.AchievementTracker
import com.miaomiao.assistant.service.QQAccessibilityService
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.ReplyIdentity
import com.miaomiao.assistant.util.ReplyWatermark
import com.miaomiao.assistant.util.AssistantSentMessageCache
import kotlin.random.Random

/**
 * 自动回复引擎：关键词命中 → 从回复语料里随机挑一条 → 延迟后写入输入框并模拟点击发送。
 *
 * 安全机制：冷却时间、同消息去重、频率限制、黑名单（见 SafetyGuard）。
 */
object AutoReplyEngine {

    private data class AiDecision(val allowed: Boolean, val reason: String)

    private val rnd = Random.Default

    /** 没有人设尾巴时的中性变体；具体人设优先使用 TextProcessor 的尾巴池。 */
    private val NEUTRAL_SUFFIXES = listOf("呀", "哟", "哦", "啦", "喔", "呢", "啦~", "喔~")

    /** 全局「同会话同文本」短期去重：不同入口（前台监控/息屏挂机跳转）对同一句可能各触发一次 */
    private val recentReplied = LinkedHashMap<String, Long>()
    private const val GLOBAL_DEDUP_MS = 10_000L

    // 每会话独立冷却：A 会话回复过，不应挡住 B 会话（全局限频由 SafetyGuard 负责），LinkedHashMap 按 FIFO 防涨
    private val lastReplyByChat = LinkedHashMap<String, Long>()
    private const val COOLDOWN_MAP_CAP = 50
    /** 已进入发送/生成流程的消息键，防止 cooldown=0 时重复事件并发排队。 */
    private val pendingReplyKeys = HashSet<String>()

    private val aiFailureCount = HashMap<String, Int>()
    private val aiCircuitOpenedAt = HashMap<String, Long>()
    private val aiUseTimes = ArrayDeque<Long>()
    private val aiGroupGate get() = GroupReplyRuntime.replies

    /** AI 兜底是否正在生成（异步网络请求）。挂机据此知道"还不能离开会话页" */
    @Volatile private var aiPending = false

    @Volatile private var selectingGroup = false
    fun isAiPending(): Boolean = aiPending || selectingGroup

    /** Only pure, unrestricted AI can choose across ordinary speakers. Local rules keep their own routing. */
    fun tryGroupChoice(svc: QQAccessibilityService, cfg: AppConfig, chatName: String,
                       turns: List<GroupTurnSelector.Turn>, stillVisible: (GroupTurnSelector.Turn) -> Boolean): Boolean {
        fun deliver(turn: GroupTurnSelector.Turn) {
            onNewMessage(svc, cfg, turn.text, chatName, true, occurrenceId = turn.id,
                sender = turn.sender, burst = turn.burst())
        }
    // COMMON-BEGIN: engine.group-choice
        if (turns.size < 2 || GroupTurnSelector.direct(turns) != null || isAiPending() || cfg.replyMode != ReplyModePolicy.AI_ONLY ||
            cfg.aiGroupMode != GroupReplyPolicy.UNRESTRICTED) return false
        val chat = normalizeChat(chatName)
        val runId = AssistantRuntime.generation
        fun enabled() = AssistantRuntime.running && AssistantRuntime.generation == runId &&
            cfg.autoReplyEnabled && !cfg.silentMode && !svc.isUserTakeoverActive() && !svc.isReplyPending() &&
            cfg.replyMode == ReplyModePolicy.AI_ONLY && cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED &&
            ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, true, chat, cfg.neverSkip) == null &&
            SafetyGuard.canSend(cfg) && SafetyGuard.replyAllowed(cfg, chat) &&
            replyCooldownRemainingMs(cfg, chat) == 0L && aiBudgetAvailable(cfg) && !aiCircuitOpen(cfg)
        if (!enabled()) return false
        val now = System.currentTimeMillis()
        val context = GroupReplyRuntime.samples.context(chat, now)
        val options = GroupTurnSelector.candidates(turns).filter { turn ->
            val text = turn.text
            ChatMemoryPolicy.safeText(text) && !SafetyGuard.isSensitive(text) && !SafetyGuard.replyBlocked(cfg, text, chat) &&
                !AssistantSentMessageCache.isLikelyAssistantMessage(text, chat) && !ReplyWatermark.hasReplied(chat, text) &&
                GroupAutomationPolicy.reason(text, turn.sender, cfg.groupIgnoredSenders) == null &&
                GroupMediaQuestionPolicy.reason(text, turn.sender, context) == null &&
                GroupReplyRuntime.rhythm.allow(chat, now,
                    GroupTurnFocus.directFollowUp(text, turn.sender, context, now),
                    text, turn.sender) &&
                aiAllowed(cfg, chat, true, text).allowed &&
                GroupReplyRuntime.decide(cfg, chat, text, false, sender = turn.sender).action == GroupParticipationPolicy.Action.REPLY
        }
        val followUp = GroupTurnSelector.localFollowUp(options, context, now)
        if (followUp != null && stillVisible(followUp)) {
            HistoryLog.add("AI 群选信[$chat]：同成员紧接本账号追问，省去远程选信")
            deliver(followUp)
            return true
        }
        if (options.map { it.sender }.distinct().size < 2) return false
        val endpoint = cfg.aiBaseUrl
        val model = cfg.aiModel
        val abstentions = GroupReplyRuntime.selectionAbstentions
        val window = abstentions.window(chat, runId, listOf(endpoint, model), options, context)
        if (abstentions.contains(window, now)) return true
        if (!aiBudgetAvailable(cfg, 2)) return false
        selectingGroup = true
        markAiAttempt()
        Thread {
            val selected = runCatching {
                if (AssistantRuntime.running && AssistantRuntime.generation == runId && !svc.isUserTakeoverActive() &&
                    AiReply.ready(cfg) && cfg.aiBaseUrl == endpoint && cfg.aiModel == model)
                    AiReply.chooseGroupTurn(cfg, chat, options, context, onAbstain = {
                        if (AssistantRuntime.running && AssistantRuntime.generation == runId &&
                            cfg.aiBaseUrl == endpoint && cfg.aiModel == model)
                            abstentions.remember(window, System.currentTimeMillis())
                    }) else null
            }.getOrNull()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                selectingGroup = false
                if (selected == null) return@post
                if (aiPending || !enabled() || cfg.aiBaseUrl != endpoint || cfg.aiModel != model ||
                    System.currentTimeMillis() - selected.at !in 0..30_000L ||
                    ReplyWatermark.hasReplied(chat, selected.text) || !stillVisible(selected)) {
                    HistoryLog.add("AI 群选信[$chat]：原气泡、优先级或运行条件已变化，放弃这次选择")
                    return@post
                }
                deliver(selected)
            }
        }.start()
        return true
    // COMMON-END: engine.group-choice
    }

    fun onBurst(svc: QQAccessibilityService, cfg: AppConfig, observed: IncomingBurst, chatName: String, isGroup: Boolean?, mentionEvidence: Boolean = false) {
    // COMMON-BEGIN: engine.media-burst
        val readable = if (ReplyModePolicy.usesAi(cfg.replyMode)) observed.textTurn() else observed
    // COMMON-END: engine.media-burst
        val burst = readable.excluding { AssistantSentMessageCache.isLikelyAssistantMessage(it, chatName) }
        if (burst == null) {
            HistoryLog.add("自动回复跳过：这批内容都是助手自己的消息")
            return
        }
        if (!UnreadMessageSelector.batchReadable(isGroup, cfg.autoReplyScope)) return
        if (burst.texts.any { SafetyGuard.isSensitive(it) || SafetyGuard.replyBlocked(cfg, it, chatName) }) {
            HistoryLog.add("自动回复：整批来信命中敏感内容或黑名单，未请求 AI、未标记已回复")
            return
        }
        if (burst.texts.any { MessageDescriptionParser.mediaPreview(it) != null }) {
            HistoryLog.add("自动回复：未读批中有媒体占位，仅按最后一条的媒体设置处理；不猜图片或文件内容")
            onNewMessage(svc, cfg, burst.latest, chatName, isGroup,
                sameUnreadBatch = burst.evidence == "observed_during_send",
                occurrenceId = burst.occurrenceIds.last().takeIf { it.isNotBlank() }, mentionEvidence = mentionEvidence)
            return
        }
        onNewMessage(svc, cfg, burst.latest, chatName, isGroup,
            sameUnreadBatch = burst.evidence == "observed_during_send",
            occurrenceId = burst.occurrenceIds.last().takeIf { it.isNotBlank() }, mentionEvidence = mentionEvidence, burst = burst)
    }

    private fun markBurstReplied(chat: String, burst: IncomingBurst?) {
        burst?.texts?.forEachIndexed { index, text ->
            ReplyWatermark.markReplied(chat, text, burst.occurrenceIds[index].takeIf { it.isNotBlank() })
            ReplyWatermark.markReplied(chat, text)
            markHandled(ReplyIdentity.key(chat, text, burst.occurrenceIds[index].takeIf { it.isNotBlank() }))
            markHandled(ReplyIdentity.key(chat, text))
            markHandled(ReplyIdentity.key(chat, GroupSpeakerPolicy.identityText(text, burst.senders.getOrNull(index))))
        }
    }

    /** A local formation is its own action; replying to the same text must not suppress it. */
    fun tryGroupFormation(svc: QQAccessibilityService, cfg: AppConfig, chatName: String, priorityCheck: () -> String?): Boolean {
        val policyChat = chatName
    // COMMON-BEGIN: engine.local-formation
        val chat = normalizeChat(chatName)
        val now = System.currentTimeMillis()
        val turn = GroupReplyRuntime.formationTurn(cfg, policyChat, now, chat) ?: return false
        val text = turn.copyText ?: return false
        if (GroupReplyQuality.skipReason(text, directHit = false, mentioned = false) != null) return false
        if (!AssistantRuntime.running || !cfg.autoReplyEnabled || cfg.silentMode || svc.isUserTakeoverActive() ||
            !SafetyGuard.canSend(cfg) || !SafetyGuard.replyAllowed(cfg, policyChat) ||
            SafetyGuard.replyBlocked(cfg, text, policyChat) || SafetyGuard.isSensitive(text) ||
            ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, true, policyChat, cfg.neverSkip) != null ||
            replyCooldownRemainingMs(cfg, chat, now) > 0 || priorityCheck() != null ||
            (cfg.replyMode == 2 && matchingRule(cfg, text) != null)) return false
        val gate = aiAllowed(cfg, policyChat, true, text, identity = chat, groupTurn = turn)
        if (!gate.allowed) {
            HistoryLog.add("AI 群队形[$chat]：待发送；${gate.reason}")
            return false
        }
        val identity = ledgerIdentity(cfg, chat, "【群队形复制】\n$text", null)
        val key = "formation:$identity"
        synchronized(pendingReplyKeys) { if (!pendingReplyKeys.add(key)) return false }
        val persona = PersonaProvider.reply(cfg)
        fun blockReason(): String? = when {
            !GroupReplyRuntime.formationEnabled(cfg) -> "跟队形设置已改变"
            !SafetyGuard.canSend(cfg) || !SafetyGuard.replyAllowed(cfg, policyChat) ||
                SafetyGuard.replyBlocked(cfg, text, policyChat) -> "群队形守护条件已改变"
            priorityCheck() != null -> "优先处理 @，本次队形稍后再评估"
            GroupReplyRuntime.formationTurn(cfg, policyChat, System.currentTimeMillis(), chat)?.copyText != text -> "队形已过期或已发送"
            else -> aiAllowed(cfg, policyChat, true, text, identity = chat, groupTurn = turn).takeUnless { it.allowed }?.reason
        }
        HistoryLog.add("AI 群队形[$chat]：FOLLOW；直接复制 ${text.length} 字原文，不请求模型；${GroupReplyRuntime.samples.formationSummary(policyChat, now)}")
        sendDelayed(svc, cfg, text, chat, actionIdentity = identity, expectedPersona = persona,
            achievementSource = ReplySource.AI, policyCheck = ::blockReason,
            onSent = {
                GroupReplyRuntime.sent(cfg, chat, turn, System.currentTimeMillis())
                markChatReplyTime(chat)
                HistoryLog.add("AI 群队形[$chat]：原句复制发送已点击；三分钟内不再跟随、同文十分钟不重复")
            }, onFinished = { synchronized(pendingReplyKeys) { pendingReplyKeys.remove(key) } })
        return true
    // COMMON-END: engine.local-formation
    }

    fun onNewMessage(
        svc: QQAccessibilityService, cfg: AppConfig, text: String, chatName: String,
        isGroup: Boolean?, sameUnreadBatch: Boolean = false, occurrenceId: String? = null,
        forceFallback: Boolean = false, mentionEvidence: Boolean = false, burst: IncomingBurst? = null,
    // COMMON-BEGIN: engine.background-callback-signature
        sender: String? = null, onBackgroundSkip: () -> Unit = {}
    // COMMON-END: engine.background-callback-signature
    ) {
    // COMMON-BEGIN: engine.group-speaker
        val speaker = sender.takeIf { isGroup == true }?.let(GroupSpeakerPolicy::cleanName)
        if (isGroup == true && GroupMediaQuestionPolicy.isCancellation(text)) {
            GroupReplyRuntime.mentionDeferrals.defer(chatName, text, System.currentTimeMillis())
            GroupReplyRuntime.mentionBacklog.replied(chatName, text)
            onBackgroundSkip()
            return
        }
        val mediaQuestion = GroupMediaQuestionPolicy.reason(text, speaker ?: burst?.senders?.lastOrNull(),
            if (isGroup == true) GroupReplyRuntime.samples.context(chatName, System.currentTimeMillis()) else emptyList())
        if (mediaQuestion != null) {
            HistoryLog.add("自动回复·媒体提问[$chatName]：$mediaQuestion；不请求 AI、不走规则或备用话术")
            if (isGroup == true) {
                GroupReplyRuntime.mentionDeferrals.defer(chatName, text, System.currentTimeMillis())
                GroupReplyRuntime.mentionBacklog.replied(chatName, text)
            }
            onBackgroundSkip()
            return
        }
        if (isGroup == true) {
            val blocked = GroupAutomationPolicy.reason(text, speaker ?: burst?.senders?.lastOrNull(), cfg.groupIgnoredSenders)
                ?: burst?.texts?.mapIndexedNotNull { index, item ->
                    GroupAutomationPolicy.reason(item, burst.senders.getOrNull(index), cfg.groupIgnoredSenders)
                }?.firstOrNull()
            if (blocked != null) {
                HistoryLog.add("自动回复跳过：$blocked；群机器人过滤在所有群聊方式下生效")
                onBackgroundSkip()
                return
            }
        }
        if (speaker != null && burst == null && text.isNotBlank()) {
            onNewMessage(svc, cfg, text, chatName, isGroup, sameUnreadBatch, occurrenceId, forceFallback, mentionEvidence,
                IncomingBurst(listOf(text), listOf(occurrenceId.orEmpty()), "group_speaker", true, 0, listOf(speaker)),
                onBackgroundSkip = onBackgroundSkip)
            return
        }
    // COMMON-END: engine.group-speaker
        com.miaomiao.assistant.util.DecisionLog.event("reply", chatName, "incoming", "RECEIVED", trace = occurrenceId.orEmpty())
        if (svc.isUserTakeoverActive()) {
            HistoryLog.add("自动回复跳过：你正在操作手机")
            return
        }
        if (!AssistantRuntime.running) {
            HistoryLog.add("自动回复跳过：助手未启动")
            return
        }
        if (!cfg.autoReplyEnabled || cfg.silentMode || text.isBlank()) {
            HistoryLog.add("自动回复跳过：未启用自动回复或文本为空")
            return
        }
        // 归一会话名：去掉 QQ 聚合通知的 "(N条新消息)" 尾巴，冷却/白名单/去重都按同一个人算
        val chat = normalizeChat(chatName)
        val normText = text.trim()
        // An occurrence identifies a message instance, not its sender. Keep this
        // final guard before history, AI requests, rule matching and fallbacks.
        if (AssistantSentMessageCache.isLikelyAssistantMessage(normText, chat) ||
            burst?.texts?.any { AssistantSentMessageCache.isLikelyAssistantMessage(it, chat) } == true) {
            HistoryLog.add("自动回复跳过：助手自己的发送回显，不作为对方来信")
            return
        }
        val media = MessageDescriptionParser.mediaPreview(normText)
        if (media == MessageDescriptionParser.MediaPreview.OTHER ||
            (media == MessageDescriptionParser.MediaPreview.STICKER && !cfg.replyToStickers) ||
            (media == MessageDescriptionParser.MediaPreview.IMAGE && (!cfg.replyToNonTextPrivate || isGroup != false))) {
            HistoryLog.add("自动回复跳过：此类媒体来信未启用；文件、语音、视频暂不处理")
            return
        }
        if (MessageDescriptionParser.isAutomaticReceipt(normText)) {
            HistoryLog.add("自动回复跳过：QQ 系统回执，不是对方来信")
            return
        }
        if (burst != null) {
            burst.texts.forEachIndexed { index, incoming ->
                HistoryLog.received(chat, incoming, burst.occurrenceIds[index].takeIf { it.isNotBlank() })
            }
        } else HistoryLog.received(chat, normText, occurrenceId)
        val durableReady = runCatching {
            val id = ledgerIdentity(cfg, chat, normText, occurrenceId, burst?.senders?.lastOrNull())
            val journal = com.miaomiao.assistant.util.ActionJournal.get(cfg.applicationContext)
            !journal.hasIntent("ui_text_reply", chat, id) && !journal.hasIntent("ui_text_reply", chat, "$id:0")
        }.getOrElse { false }
        if (!durableReady) {
            HistoryLog.add("自动回复跳过：这条来信已有派发记录或账本不可读，未重新生成或补发")
            return
        }
        val replyKey = ReplyIdentity.key(chat, normText, occurrenceId)
        val textKey = ReplyIdentity.key(chat, GroupSpeakerPolicy.identityText(normText, burst?.senders?.lastOrNull()))
        // 同一未读批次里的两条相同文字有不同实例；跨入口重复事件仍用文本短期拦截。
        if (alreadyHandled(replyKey) || (!sameUnreadBatch && alreadyHandled(textKey))) {
            HistoryLog.add("自动回复跳过：这句刚回过（10 秒内不重复）")
            return
        }
        if (SafetyGuard.replyBlocked(cfg, normText, chat)) {
            HistoryLog.add("自动回复跳过：在黑名单里")
            return
        }
        if (SafetyGuard.isSensitive(normText)) {
            HistoryLog.add("自动回复跳过：有敏感词（钱、紧急之类），先不回")
            return
        }
        if (!SafetyGuard.replyAllowed(cfg, chat)) {
            HistoryLog.add("自动回复跳过：不在你的名单里")
            return
        }
        if (!SafetyGuard.canSend(cfg)) {
            if (cfg.nightMode && SafetyGuard.isNightTime(cfg)) {
                AchievementTracker.recordNightBlocked(svc, cfg)
            }
            HistoryLog.add("自动回复跳过：发太快、夜间时段或已紧急停止（看「守护」设置）")
            return
        }

        val scopeVerdict = ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, isGroup, chat, cfg.neverSkip)
        if (scopeVerdict != null) {
            HistoryLog.add("自动回复跳过：${scopeVerdict.reason}")
            return
        }

        if (!sameUnreadBatch && replyCooldownRemainingMs(cfg, chat) > 0L) {
            HistoryLog.add("自动回复跳过：还没到再回复的时间[$chat]（${cfg.replyCooldownSec} 秒内不重复回复）")
            return
        }

        val rule = matchingRule(cfg, normText)
        val pendingKey = replyKey
        synchronized(pendingReplyKeys) {
            if (!pendingReplyKeys.add(pendingKey)) {
                HistoryLog.add("自动回复跳过：这条消息已在回复流程中")
                return
            }
        }
        ProactiveEngine.noteIncoming()
        val groupPolicyChat = chat
    // COMMON-BEGIN: engine.group-decision
        var groupTurn = if (isGroup == true && cfg.aiGroupMode > 0 && cfg.aiEnabled && cfg.replyMode >= 2) GroupReplyRuntime.decide(cfg, groupPolicyChat, normText,
            mentionEvidence || GroupReplyRuntime.mentionsMe(cfg, chat, normText), identity = chat,
            sender = burst?.senders?.lastOrNull() ?: sender) else null
        if (cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED &&
            groupTurn?.action == GroupParticipationPolicy.Action.REPLY) {
            val now = System.currentTimeMillis()
            val targetSender = burst?.senders?.lastOrNull() ?: sender
            val directed = groupTurn.address != null || burst?.verifiedMentionAt != null ||
                GroupReplyRuntime.mentionsMe(cfg, chat, normText) || mentionEvidence ||
                GroupTurnFocus.directFollowUp(normText, targetSender, GroupReplyRuntime.samples.context(chat, now), now)
            if (directed) GroupReplyRuntime.rhythm.resume(chat, now)
            if (!GroupReplyRuntime.rhythm.allow(chat, now, directed, normText, targetSender)) {
                HistoryLog.add("AI 群降温[$chat]：本条普通来信未到四条一次的回复位置，继续旁听")
                groupTurn = groupTurn.copy(action = GroupParticipationPolicy.Action.SKIP, reason = "群聊降温")
            }
        }
    // COMMON-END: engine.group-decision
        val aiDecision = aiAllowed(cfg, chat, isGroup, text, mentionEvidence, groupTurn = groupTurn)
    // COMMON-BEGIN: engine.group-background
        if (cfg.aiEnabled && cfg.aiGroupMode >= 2 && cfg.replyMode >= 2 && (cfg.replyMode in 3..4 || rule == null) &&
            groupTurn?.action == GroupParticipationPolicy.Action.SKIP) {
            if (GroupReplyRuntime.skipDiagnostics.shouldLog(chat, "${cfg.aiGroupParticipation}:${groupTurn.reason.substringBefore('；')}", System.currentTimeMillis()))
                HistoryLog.add("AI 群参与[$chat]：SKIP（${groupTurn.reason}；策略=${cfg.aiGroupParticipation}），不转规则／备用话术")
            onBackgroundSkip()
            markHandled(pendingKey); markHandled(textKey)
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
    // COMMON-END: engine.group-background
        val aiReadyForChat = aiDecision.allowed
        val groupRulesDecision = groupRulesAllowed(cfg, chat, isGroup, text, mentionEvidence)
        val politeRuleReply = isGroup == true && cfg.replyRulesInGroupMode == 2 &&
            cfg.aiGroupWhitelistOnly && cfg.aiGroupWhitelist.isNotEmpty() &&
            cfg.aiGroupWhitelist.any { chat.contains(it.trim()) } &&
            (mentionEvidence || MentionDetector.mentionsMe(normText, MentionDetector.nicknameForChat(chat, cfg.myNickname)))
        val aiBudgetOk = aiBudgetAvailable(cfg)
        val aiCircuitOpen = aiCircuitOpen(cfg)
        val plan = ReplyPipeline.decide(ReplyInput(
            ruleMatched = rule != null,
            aiCostBlockReason = AiReply.automaticReplyBlockReason(cfg),
            aiReady = aiReadyForChat,
            aiReason = aiDecision.reason.takeIf { !aiReadyForChat },
            aiBudgetOk = aiBudgetOk,
            aiCircuitOpen = aiCircuitOpen,
            fallbackEnabled = cfg.fallbackEnabled || forceFallback,
            fallbackForced = forceFallback,
            mode = cfg.replyMode,
            groupRulesAllowed = groupRulesDecision.allowed,
            groupRulesReason = groupRulesDecision.reason
        ))
        val source = when (plan.source) {
            ReplySource.AI -> "AI"
            ReplySource.RULE -> "回复规则"
            ReplySource.FALLBACK -> "改用备用话术"
            ReplySource.NONE -> "不回复"
        }
        val reason = if (plan.source == ReplySource.RULE && cfg.replyMode == 3) {
            "${plan.reason}；${when {
                !aiReadyForChat -> aiDecision.reason
                aiCircuitOpen -> "AI 暂时停用中"
                !aiBudgetOk -> "AI 已到每小时上限"
                else -> "AI 用不了"
            }}"
        } else if (plan.source == ReplySource.AI) {
            "${plan.reason}；${aiDecision.reason}"
        } else if (plan.source == ReplySource.FALLBACK) {
            "${plan.reason}；${when {
                !aiReadyForChat -> aiDecision.reason
                aiCircuitOpen -> "AI 暂时停用中"
                !aiBudgetOk -> "AI 已到每小时上限"
                else -> "AI 未启用"
            }}；固定文案不使用 AI 人格"
        } else plan.reason
        com.miaomiao.assistant.util.DecisionLog.event("reply", chat, "decision", "$source：$reason")
        HistoryLog.add("回复决策[$chat]：$source（$reason）")
    // COMMON-BEGIN: engine.group-dispatch
        if (isGroup == true && ReplyModePolicy.usesAi(cfg.replyMode) &&
            (plan.source == ReplySource.FALLBACK || groupTurn?.action == GroupParticipationPolicy.Action.FOLLOW)) {
            GroupReplyQuality.skipReason(normText, directHit = false, mentioned = mentionEvidence)?.let {
                markHandled(pendingKey)
                markHandled(textKey)
                synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
                HistoryLog.add("AI 群旁听[$chat]：$it，不跟队形或转备用话术")
                return
            }
        }
        if (groupTurn?.action in setOf(GroupParticipationPolicy.Action.INTERJECT, GroupParticipationPolicy.Action.FOLLOW) &&
            plan.source != ReplySource.AI) {
            HistoryLog.add("AI 群参与[$chat]：${groupTurn?.action} 被预算、限频或服务设置挡下，放弃；不转规则／备用话术")
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
        if (plan.source == ReplySource.AI) {
            val participation = if (isGroup == true && cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED)
                AiGroupParticipation.Decision(groupTurn?.action != GroupParticipationPolicy.Action.SKIP, groupTurn?.reason.orEmpty())
                else AiGroupParticipation.decide(normText, isGroup,
                    mentionEvidence || GroupReplyRuntime.mentionsMe(cfg, chat, normText))
            if (groupTurn != null) HistoryLog.add("AI 群参与[$chat]：${groupTurn.action}（${groupTurn.reason}；策略=${cfg.aiGroupParticipation}）")
            if (!participation.allowed || groupTurn?.action == GroupParticipationPolicy.Action.SKIP) {
                HistoryLog.add("AI群聊留白[$chat]：${groupTurn?.reason ?: participation.reason}（未请求 AI，不触发失败兜底）")
                markHandled(pendingKey)
                markHandled(textKey)
                synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
                return
            }
            maybeAiFallback(svc, cfg, normText, chat, pendingKey, occurrenceId, isGroup, mentionEvidence, burst, groupTurn)
            return
        }
        if (isGroup == true && plan.source in setOf(ReplySource.RULE, ReplySource.FALLBACK))
            HistoryLog.add("群规则／备用回复[$chat]：不受群 AI 次数限制，仍遵守全局发送限频和守护设置")
    // COMMON-END: engine.group-dispatch
        if (plan.source == ReplySource.FALLBACK) {
            sendFallback(svc, cfg, normText, chat, pendingKey, occurrenceId, isGroup, burst, mentionEvidence)
            return
        }
        if (plan.source == ReplySource.NONE) {
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            val reasonText = if (rule != null && !groupRulesDecision.allowed) {
                "回复规则被群聊设置挡下[$chat]（${groupRulesDecision.reason}）"
            } else {
                "${plan.reason}（启用 ${cfg.replyRules.count { it.enabled }} / 共 ${cfg.replyRules.size} 条）"
            }
            HistoryLog.add(
                "自动回复跳过：$reasonText：" + normText.replace('\n', ' ').replace('\r', ' ').take(60)
            )
            return
        }
        val matchedRule = rule ?: run {
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
        sendMatchedRule(svc, cfg, normText, chat, matchedRule, pendingKey, occurrenceId, isGroup, politeRuleReply, burst, mentionEvidence)
    }

    private fun sendMatchedRule(
        svc: QQAccessibilityService, cfg: AppConfig, normText: String, chat: String,
        matchedRule: ReplyRule, pendingKey: String, occurrenceId: String?,
        isGroup: Boolean? = false,
        politeRuleReply: Boolean = false, burst: IncomingBurst? = null, mentionEvidence: Boolean = false
    ) {
        localReplyBlockReason(svc, cfg, chat, isGroup, normText, mentionEvidence)?.let {
            HistoryLog.add("规则回复取消[$chat]：$it")
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
        val rawReply = matchedRule.replies.filter { it.isNotBlank() }.randomOrNull(rnd)
        if (rawReply.isNullOrBlank()) {
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }

        // 模板变量：{name}/{昵称}、{time}/{时间}
        val name = ReplyTemplate.resolveName(normText, chat)
        val base = applyPersonalizedTemplate(rawReply, name, chat, cfg)
        // 随机尾巴：让同样的见面语每回都不一样（可选，默认开）
        val reply = if (cfg.replyVariety) vary(base, cfg) else base
        // 辱骂语境里软话术（呀～/嘿嘿/抱抱）会显得人格分裂：换成带态度的短句，用户规则本身不改。
        val hostileRuleContext = AiChatStylePolicy.hardenRuleContext(normText, PersonaProvider.reply(cfg), cfg.aiBanterEnabled)
        val hardened = if (hostileRuleContext) AiChatStylePolicy.hardenedForHostile(reply) else null
    // COMMON-BEGIN: engine.rule-mention-reply
        val unaddressed = if (hardened != null) {
            HistoryLog.add("规则回复[$chat]：收到辱骂，软话术已换成嘴硬回应，原规则仍保留")
            hardened
        } else reply
        val spoken = manualMentionReply(cfg, chat, unaddressed, isGroup, normText,
            burst?.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chat, normText), burst?.senders?.lastOrNull())
        if (spoken.isBlank()) {
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }

    // COMMON-END: engine.rule-mention-reply
        // 冷却从决定回复时开始，避免异步延迟期间重复排队；同时把已排队消息暂记为水位线，
        // 这样聊天页刷新时不会在发送延迟窗口再次把同一条来信交给 AI。
        markChatReplyTime(chat)
        markPendingWatermarks(chat, normText, pendingKey)
        HistoryLog.add("准备发送[$chat]（按回复规则）：${normText.take(20)} → $spoken")
        // 【关键】持久的 ReplyWatermark 仍只在**真的发送成功**之后写；内存中的临时水位线
        // 会在发送失败时清掉，保留失败可重试语义。
        // 以前是在这里（决定回复时）就写，于是发送失败的那次也记成"已回过"，
        // 之后同样的消息永远被判成"已回过/自己发的"而不再回复 ——
        // 用户的真实体验就是"它说回过了，可我一条都没收到"（实测：14:52 那条 666 发送失败，
        // 15:05 再发 666 就被跳过）。
        val extraReply = if (!hostileRuleContext && burst == null && cfg.multiReply && matchedRule.replies.size > 1 && rnd.nextInt(100) < 35) {
            matchedRule.replies.filter { it != rawReply }.randomOrNull(rnd)?.takeIf { it.isNotBlank() }?.let {
                val extraBase = applyPersonalizedTemplate(it, name, chat, cfg)
                if (cfg.replyVariety) vary(extraBase, cfg) else extraBase
            }
        } else null
        sendDelayed(svc, cfg, spoken, chat, actionIdentity = ledgerIdentity(cfg, chat, normText, occurrenceId, burst?.senders?.lastOrNull()), achievementSource = ReplySource.RULE, achievementPolite = politeRuleReply,
            policyCheck = { localReplyBlockReason(svc, cfg, chat, isGroup, normText, mentionEvidence) },
    // COMMON-BEGIN: engine.rule-mention-guard
            continuation = burst?.let { AiBubblePolicy.Continuation(it.latest, "", requiresMultiBubble = false,
                addressedToMe = isGroup == true && (it.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chat, it.latest)),
                sender = it.senders.lastOrNull(), group = isGroup == true,
                verifiedMentionAt = it.verifiedMentionAt, selectedAt = it.selectedAt) }, onSent = {
            if (isGroup == true) GroupReplyRuntime.mentionBacklog.replied(chat, normText)
            if (isGroup == true) ReplyWatermark.markReplied(chat, normText)
            if (isGroup == true && cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED)
                GroupReplyRuntime.rhythm.sent(chat, System.currentTimeMillis())
    // COMMON-END: engine.rule-mention-guard
            markChatReplyTime(chat)
            ReplyWatermark.markReplied(chat, normText, occurrenceId)
            markBurstReplied(chat, burst)
            AiReply.recordSuccessfulTurn(cfg, chat, burst?.memoryText() ?: normText, spoken, isGroup)
            markHandled(pendingKey)
            markHandled(ReplyIdentity.key(chat, normText))
            if (extraReply != null) {
                HistoryLog.add("准备发送[$chat]：再随机追加一条 → $extraReply")
                // 追加内容属于同一条来信的同一批回复，不重复累计回复数或成就进度。
                sendDelayed(svc, cfg, extraReply, chat, actionIdentity = ledgerIdentity(cfg, chat, normText, occurrenceId, burst?.senders?.lastOrNull()) + ":extra",
                    policyCheck = { localReplyBlockReason(svc, cfg, chat, isGroup, normText, mentionEvidence) })
            }
        }, onFinished = { ok ->
            if (!ok) {
                lastReplyByChat.remove(chat)
                clearPendingWatermarks(chat, normText, pendingKey)
            }
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
        })
    }

    /** AI 优先或规则未命中时调用；结果不经过内置人格改写。 */
    private fun maybeAiFallback(
        svc: QQAccessibilityService, cfg: AppConfig, text: String, chatName: String,
        pendingKey: String, occurrenceId: String?, isGroup: Boolean?, mentionEvidence: Boolean, burst: IncomingBurst? = null,
        groupTurn: GroupParticipationPolicy.Decision? = null
    ) {
        if (!aiAllowed(cfg, chatName, isGroup, text, mentionEvidence, groupTurn = groupTurn).allowed ||
            !aiBudgetAvailable(cfg) || aiCircuitOpen(cfg)) {
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
        if (groupTurn?.action != GroupParticipationPolicy.Action.FOLLOW) markAiAttempt()
        // 标记"AI 正在生成"：AI 兜底是异步网络请求，这段时间 isReplyPending() 还是 false。
        // 挂机若据此认为"没排队任何回复"而立刻离开会话页，等 AI 生成完再写输入框就找不到了。
        aiPending = true
        val runId = AssistantRuntime.generation
    // COMMON-BEGIN: engine.mode-snapshot
        val expectedMode = cfg.replyMode
    // COMMON-END: engine.mode-snapshot
        Thread {
            var sendScheduled = false
    // COMMON-BEGIN: engine.mention-generation-result
            var unsentReason = "生成阶段提前结束，见前述日志"
    // COMMON-END: engine.mention-generation-result
            try {
                val aiPersona = PersonaProvider.reply(cfg)
    // COMMON-BEGIN: engine.group-generation
                val bubblePlan = AiBubblePolicy.replyPlan(cfg.aiMultiBubble, burst?.texts?.size ?: 1,
                    groupTurn?.action == GroupParticipationPolicy.Action.INTERJECT, maxBubbles = cfg.aiMaxBubbles,
                    group = isGroup == true, incoming = burst?.texts?.joinToString("\n") ?: text,
                    busy = isGroup == true && GroupReplyRuntime.audience(cfg, chatName, System.currentTimeMillis()).busy)
                if (isGroup == true) HistoryLog.add("AI 群回复[$chatName]：目标=${burst?.evidence ?: "单条来信"}；发言人=${burst?.senders?.lastOrNull() ?: "未知"}；只回复本条")
    // COMMON-END: engine.group-generation
                var aiFailure: AiFailurePolicy.Failure? = null
                var groupSkip: String? = null
                val generateReply = { AiReply.generate(cfg, text, chatName, isGroup, personaSnapshot = aiPersona, burst = burst,
    // COMMON-BEGIN: engine.generation-result
                    replyPlan = bubblePlan, participation = groupTurn,
                    onGroupSkip = { groupSkip = it; unsentReason = it },
                    onFailure = { aiFailure = it; unsentReason = it.reason }) }
    // COMMON-END: engine.generation-result
    // COMMON-BEGIN: engine.group-answer
                val generated = if (groupTurn?.action == GroupParticipationPolicy.Action.FOLLOW) groupTurn.copyText else generateReply()
                val reply = generated?.takeIf { groupTurn?.action != GroupParticipationPolicy.Action.INTERJECT ||
                    (it.codePointCount(0, it.length) <= 20 && !it.contains('@') && !it.contains('＠') &&
                        !it.contains('?') && !it.contains('？') && !it.contains('\n')) }
                if (generated != null && reply == null) HistoryLog.add("AI 插话[$chatName]：输出超过 20 字或带提问／@，放弃，不重试")
    // COMMON-END: engine.group-answer
                if (!AssistantRuntime.running || AssistantRuntime.generation != runId || svc.isUserTakeoverActive() ||
                    PersonaProvider.reply(cfg) != aiPersona) {
                    val reason = when {
                        !AssistantRuntime.running -> "助手已停止"
                        AssistantRuntime.generation != runId -> "本次托管已结束或重新启动"
                        PersonaProvider.reply(cfg) != aiPersona -> "AI 人格已切换"
                        else -> "你正在操作手机"
                    }
                    HistoryLog.add("AI回复取消：$reason")
    // COMMON-BEGIN: engine.generation-guard
                    unsentReason = reason
    // COMMON-END: engine.generation-guard
                    return@Thread
                }
    // COMMON-BEGIN: engine.mode-recheck
                if (ReplyModePolicy.changed(expectedMode, cfg.replyMode) != null) {
                    HistoryLog.add("AI回复取消：回复模式已改变")
                    unsentReason = "回复模式已改变"
                    return@Thread
                }
    // COMMON-END: engine.mode-recheck
                if (groupSkip != null) {
                    markHandled(pendingKey)
                    markHandled(ReplyIdentity.key(chatName, GroupSpeakerPolicy.identityText(text, burst?.senders?.lastOrNull())))
                    GroupReplyRuntime.mentionDeferrals.defer(chatName, text, System.currentTimeMillis())
                    GroupReplyRuntime.mentionBacklog.replied(chatName, text)
                    if (isGroup == true) GroupReplyRuntime.noteNoReply(chatName, System.currentTimeMillis(),
                        mentionEvidence || burst?.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chatName, text))
                    HistoryLog.add("AI 群旁听[$chatName]：$groupSkip，不重试、不转备用话术")
                    return@Thread
                }
                val currentAiPolicy = aiAllowed(cfg, chatName, isGroup, text, mentionEvidence, checkRate = false, groupTurn = groupTurn)
                if (!currentAiPolicy.allowed) {
                    HistoryLog.add("AI回复取消：${currentAiPolicy.reason}（不降级为备用话术）")
    // COMMON-BEGIN: engine.generation-policy
                    unsentReason = currentAiPolicy.reason
    // COMMON-END: engine.generation-policy
                    return@Thread
                }
                if (reply == null) {
                    if (groupTurn?.action == GroupParticipationPolicy.Action.INTERJECT) {
                        if (isGroup == true) GroupReplyRuntime.noteNoReply(chatName, System.currentTimeMillis(),
                            mentionEvidence || burst?.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chatName, text))
                        HistoryLog.add("AI 插话[$chatName]：未发送，失败或输出不合要求；不重试、不转备用话术")
                        return@Thread
                    }
                    if (aiFailure?.countsAsServiceFailure != false) markAiFailure(cfg)
    // COMMON-BEGIN: engine.pure-ai-failure
                    if (cfg.replyMode == ReplyModePolicy.AI_ONLY) {
                        if (isGroup == true) GroupReplyRuntime.noteNoReply(chatName, System.currentTimeMillis(),
                            mentionEvidence || burst?.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chatName, text))
                        HistoryLog.add("AI 失败[$chatName]：${aiFailure?.reason ?: "未生成回复"}；本条不回，未回落规则或备用话术")
                        return@Thread
                    }
    // COMMON-END: engine.pure-ai-failure
                    if (aiFailure?.code == -4) {
                        val localBlock = localReplyBlockReason(svc,cfg,chatName,isGroup,text,mentionEvidence)
                        val rule = if (localBlock == null) matchingRule(cfg,text) else null
                        if (rule != null) {
                            sendMatchedRule(svc,cfg,text,chatName,rule,pendingKey,occurrenceId,isGroup,burst = burst,mentionEvidence = mentionEvidence)
                            sendScheduled = true
                        } else HistoryLog.add("AI 回复暂停[$chatName]：${aiFailure?.reason}；未发送备用话术")
                        return@Thread
                    }
                    if (aiFailure?.permitsFallback == false) {
                        HistoryLog.add("AI 回复暂停[$chatName]：${aiFailure?.reason}；不计连续失败，不熔断，不发送规则或备用话术")
                        return@Thread
                    }
                    val localBlock = localReplyBlockReason(svc, cfg, chatName, isGroup, text, mentionEvidence)
                    val fallbackRule = if (localBlock == null && cfg.replyMode == 3) matchingRule(cfg, text) else null
                    when {
                        localBlock != null -> HistoryLog.add("AI回复失败：$localBlock，未发送规则或备用话术")
                        fallbackRule != null -> {
                            HistoryLog.add("AI回复失败：改用匹配到的回复规则")
                            sendMatchedRule(svc, cfg, text, chatName, fallbackRule, pendingKey, occurrenceId, isGroup, burst = burst, mentionEvidence = mentionEvidence)
                            sendScheduled = true
                        }
                        cfg.aiFallbackToText -> {
                            HistoryLog.add("AI回复：没生成（AI 服务没响应或出错），改用备用话术")
                            sendFallback(svc, cfg, text, chatName, pendingKey, occurrenceId, isGroup, burst, mentionEvidence)
                            sendScheduled = true
                        }
                        else -> {
                            if (isGroup == true) GroupReplyRuntime.noteNoReply(chatName, System.currentTimeMillis(),
                                mentionEvidence || burst?.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chatName, text))
                            HistoryLog.add("AI回复：没生成（AI 服务没响应或出错），这次不回复")
                        }
                    }
                } else {
                    if (groupTurn?.action != GroupParticipationPolicy.Action.FOLLOW) markAiSuccess()
                    HistoryLog.add("准备发送[$chatName]（AI回复）：${text.take(20)} → $reply")
                    val chat = normalizeChat(chatName)
                    markChatReplyTime(chat)
                    markPendingWatermarks(chat, text, pendingKey)
    // COMMON-BEGIN: engine.mention-send-call
                    sendAiBubbles(svc, cfg, reply, chat, text, aiPersona, runId, bubblePlan, isGroup, checkIncoming = true, addressedToMe = isGroup == true && (burst?.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chat, text)), sender = burst?.senders?.lastOrNull(), actionIdentity = ledgerIdentity(cfg, chat, text, occurrenceId, burst?.senders?.lastOrNull()),
                        verifiedMentionAt = burst?.verifiedMentionAt, selectedAt = burst?.selectedAt,
    // COMMON-END: engine.mention-send-call
                        policyCheck = {
    // COMMON-BEGIN: engine.mode-send-check
                            ReplyModePolicy.changed(expectedMode, cfg.replyMode) ?:
    // COMMON-END: engine.mode-send-check
                            aiAllowed(cfg, chatName, isGroup, text, mentionEvidence, checkRate = false, groupTurn = groupTurn).takeUnless { it.allowed }?.reason }, onFirstSent = {
    // COMMON-BEGIN: engine.sent-quota
                        if (isGroup == true) GroupReplyRuntime.sent(cfg, chat,
                            groupTurn ?: GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.REPLY, "群回复"), System.currentTimeMillis())
                        if (isGroup == true && (mentionEvidence || GroupReplyRuntime.mentionsMe(cfg, chat, text)))
                            GroupReplyRuntime.mentionBacklog.replied(chat, text)
                        if (isGroup == true) ReplyWatermark.markReplied(chat, text)
    // COMMON-END: engine.sent-quota
                        ReplyWatermark.markReplied(chat, text, occurrenceId)
                        markBurstReplied(chat, burst)
                        markHandled(pendingKey)
                        markHandled(ReplyIdentity.key(chat, text))
                    }, onFinished = { actual ->
                        if (actual.isBlank()) {
                            lastReplyByChat.remove(chat)
                            clearPendingWatermarks(chat, text, pendingKey)
                        } else {
                            AiReply.recordSuccessfulTurn(cfg, chat, burst?.memoryText() ?: text, actual, isGroup)
                        }
                        synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
                    })
                    sendScheduled = true
                }
            } finally {
    // COMMON-BEGIN: engine.mention-generation-finish
                if (!sendScheduled && isGroup == true && burst?.verifiedMentionAt != null)
                    HistoryLog.add("AI 群 @ 未回[$chatName]：目标=${IncomingBurst.compact(text, 80)}；原因=$unsentReason")
    // COMMON-END: engine.mention-generation-finish
                // 生成阶段异常时也必须释放键，否则这条消息会永久卡在“回复流程中”。
                if (!sendScheduled) synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
                aiPending = false
            }
        }.start()
    }

    // COMMON-BEGIN: engine.ai-allowed
    private fun aiAllowed(
        cfg: AppConfig, chat: String, isGroup: Boolean?, text: String = "", mentionEvidence: Boolean = false, identity: String = chat, checkRate: Boolean = true,
        groupTurn: GroupParticipationPolicy.Decision? = null
    ): AiDecision {
        if (!ReplyModePolicy.usesAi(cfg.replyMode)) return AiDecision(false, "回复模式已改变，AI 回复已关闭")
        if (!AiReply.ready(cfg)) return AiDecision(false, "AI 未配置或网络未允许")
        if (isGroup == true) GroupMediaQuestionPolicy.reason(text, context =
            GroupReplyRuntime.samples.context(chat, System.currentTimeMillis()))?.let {
            GroupReplyRuntime.mentionDeferrals.defer(chat, text, System.currentTimeMillis())
            return AiDecision(false, it)
        }
        if (isGroup == true) {
            if (cfg.aiGroupMode == 0) return AiDecision(false, "你的设置是不回复群聊")
            GroupReplyRuntime.participationBlock(chat, groupTurn?.action)?.let { return AiDecision(false, it) }
            GroupReplyRuntime.load(cfg)
            if (GroupReplyRuntime.recoveryBlocked(System.currentTimeMillis())) return AiDecision(false, "群额度记录异常，暂缓一小时")
            val mentioned = mentionEvidence || GroupReplyRuntime.mentionsMe(cfg, chat, text)
            if (cfg.aiGroupMode == 1 && !mentioned) return AiDecision(false, "群聊未 @ 我")
            val interject = groupTurn?.action == GroupParticipationPolicy.Action.INTERJECT
            val meta = groupTurn?.address == GroupParticipationPolicy.Address.META_COMPLAINT
            GroupReplyRuntime.metaBlock(identity, groupTurn, System.currentTimeMillis())?.let { return AiDecision(false, it) }
            // Interjections also respect the gap since ANY confirmed group AI send.
            if (interject && aiGroupGate.sinceLastSent(identity, System.currentTimeMillis()) <
                GroupParticipationPolicy.interjectionReplyGapMs(cfg.aiGroupCooldownSec, cfg.aiGroupFloodGuardSec))
                return AiDecision(false, "距上次 AI 回复未到插话间隔")
            val rateGate = if (interject) GroupReplyRuntime.interjections else aiGroupGate
            val gate = rateGate.check(
                chat, cfg.activeGroupBlacklist, cfg.aiGroupWhitelist, cfg.groupLists.white,
                System.currentTimeMillis(), if (checkRate) (if (interject) 90 else if (meta) 30 else cfg.aiGroupCooldownSec) else 0,
                if (checkRate) cfg.aiGroupFloodGuardSec else 0, if (checkRate) (if (interject) 2 else cfg.aiGroupMaxPerHour) else 0, rateKey = identity,
                mentioned = mentioned
            )
            if (!gate.allowed) return AiDecision(false, gate.reason)
            if (cfg.aiGroupMode == 1) {
                val mentionedByContext = mentionEvidence
                val mentionedByText = GroupReplyRuntime.mentionsMe(cfg, chat, text)
                return if (mentionedByContext || mentionedByText) {
                    AiDecision(true, "检测到本条来信 @ 我；${gate.reason}")
                } else {
                    AiDecision(false, "群聊未 @ 我")
                }
            }
            return AiDecision(gate.allowed, gate.reason)
        }
        return when {
            isGroup == false -> AiDecision(true, "私聊允许用 AI 回复")
            !cfg.aiPrivateOnly -> AiDecision(true, "会话类型未确认；按当前允许未知类型的范围使用 AI")
            else -> AiDecision(false, "不知道是群还是私聊，而 AI 只回私聊")
        }
    }


    // COMMON-END: engine.ai-allowed

    /** 规则和备用话术共用群名单/@ 判断。 */
    // COMMON-BEGIN: engine.group-rules
    private fun groupRulesAllowed(
        cfg: AppConfig, chat: String, isGroup: Boolean?, text: String, mentionEvidence: Boolean
    ): AiDecision {
        val decision = GroupReplyPolicy.check(chat, isGroup, cfg.replyRulesInGroupMode,
            cfg.aiGroupWhitelistOnly, cfg.aiGroupWhitelist, cfg.aiGroupBlacklist,
            mentionEvidence || MentionDetector.mentionsMe(text, MentionDetector.nicknameForChat(chat, cfg.myNickname)))
        return AiDecision(decision.allowed, decision.reason)
    }

    // COMMON-END: engine.group-rules

    private fun localReplyBlockReason(svc: QQAccessibilityService, cfg: AppConfig, chat: String,
                                      isGroup: Boolean?, text: String, mentionEvidence: Boolean): String? {
    // COMMON-BEGIN: engine.local-mode-guard
        if (!ReplyModePolicy.allowsLocalReply(cfg.replyMode)) return "当前模式不发送规则或备用话术"
    // COMMON-END: engine.local-mode-guard
        ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, isGroup, chat, cfg.neverSkip)?.let { return it.reason }
        return groupRulesAllowed(cfg, chat, isGroup, text, mentionEvidence).takeUnless { it.allowed }?.reason
    }

    @Synchronized
    private fun aiBudgetAvailable(cfg: AppConfig, required: Int = 1): Boolean {
        val now = System.currentTimeMillis()
        while (aiUseTimes.isNotEmpty() && now - aiUseTimes.first() >= 60 * 60_000L) aiUseTimes.removeFirst()
        return cfg.aiMaxPerHour <= 0 || aiUseTimes.size + required <= cfg.aiMaxPerHour
    }

    @Synchronized
    private fun markAiAttempt() { aiUseTimes.addLast(System.currentTimeMillis()) }

    @Synchronized
    private fun aiCircuitOpen(cfg: AppConfig): Boolean {
        val key = cfg.aiBaseUrl.trim()
        val opened = aiCircuitOpenedAt[key] ?: return false
        if (System.currentTimeMillis() - opened >= cfg.aiCooldownSec * 1000L) {
            aiCircuitOpenedAt.remove(key); aiFailureCount.remove(key); return false
        }
        return true
    }

    @Synchronized
    private fun markAiFailure(cfg: AppConfig) {
        val key = cfg.aiBaseUrl.trim()
        val failures = (aiFailureCount[key] ?: 0) + 1
        aiFailureCount[key] = failures
        if (failures >= cfg.aiFailThreshold) {
            aiCircuitOpenedAt[key] = System.currentTimeMillis()
            HistoryLog.add("AI回复：连续失败 $failures 次，暂时停用 ${cfg.aiCooldownSec} 秒")
        }
    }

    @Synchronized
    private fun markAiSuccess() {
        aiFailureCount.clear()
        aiCircuitOpenedAt.clear()
    }

    private fun match(keyword: String, text: String, mode: MatchMode): Boolean {
        val k = keyword.trim()
        if (k.isEmpty()) return false
        return when (mode) {
            MatchMode.CONTAINS -> text.contains(k)
            MatchMode.EQUALS -> text.trim() == k
            MatchMode.STARTS_WITH -> text.trimStart().startsWith(k)
        }
    }

    // COMMON-BEGIN: engine.matching-rule
    private fun matchingRule(cfg: AppConfig, text: String): ReplyRule? {
        if (!ReplyModePolicy.allowsLocalReply(cfg.replyMode)) return null
        val rules = cfg.replyRules.filter { rule ->
            rule.enabled && rule.replies.any { it.isNotBlank() } &&
                rule.keywords.any { keyword -> match(keyword, text, rule.mode) }
        }
        // Safety replies (money, verification codes, robot probing) must win
        // regardless of where a user moved the rule in the settings list.
        val ordered = rules.sortedByDescending { it.id.startsWith("b2_safe_") }
        return ordered.firstOrNull { it.personaTag.equals(cfg.personaName, ignoreCase = true) }
            ?: ordered.firstOrNull { it.personaTag.isNullOrBlank() }
    }

    // COMMON-END: engine.matching-rule
    /** 查询是否命中启用的规则；合并未读只按最新一条选择一次规则。 */
    fun matchesEnabledRule(cfg: AppConfig, text: String): Boolean =
        matchingRule(cfg, text.trim()) != null

    private fun applyPersonalizedTemplate(template: String, contactName: String, chat: String, cfg: AppConfig): String =
        ReplyTemplate.apply(
            template = template,
            contactName = contactName,
            contactCall = ReplyTemplate.resolveCall(chat, cfg.contactCalls),
            assistantName = cfg.assistantName
        )

    /** 随机追加语气词/颜文字尾巴；若已以这些结尾则不再加，避免叠字 */
    private fun vary(reply: String, cfg: AppConfig): String {
        val t = reply.trimEnd()
        if (t.isEmpty()) return reply
        val suffixes = TextProcessor.suffixPool(cfg).ifEmpty { NEUTRAL_SUFFIXES }
        if (suffixes.any { t.endsWith(it) } || t.endsWith(")") || t.endsWith("！") ||
            t.endsWith("。") || t.endsWith("~") || t.endsWith("～") || t.endsWith("…")) {
            return t
        }
        val pad = suffixes.randomOrNull(rnd) ?: return t
        return t + pad
    }

    /** 去掉 "昵称(N条新消息)" 之类的聚合尾巴，归一会话名 */
    private fun normalizeChat(name: String): String =
        ReplyIdentity.normalizeChat(name)

    /** 同一消息实例，或证据不足时同一文本，10 秒内是否已经回过。 */
    @Synchronized
    private fun alreadyHandled(key: String): Boolean {
        val now = System.currentTimeMillis()
        recentReplied.entries.removeAll { now - it.value > GLOBAL_DEDUP_MS }
        return recentReplied.containsKey(key)
    }

    @Synchronized
    private fun markHandled(key: String) {
        recentReplied[key] = System.currentTimeMillis()
        while (recentReplied.size > 100) recentReplied.remove(recentReplied.keys.first())
    }

    /** 规则未命中时的即时兜底：随机回一句（守护/冷却门槛已在调用前通过） */
    private fun sendFallback(
        svc: QQAccessibilityService, cfg: AppConfig, text: String, chat: String,
        pendingKey: String, occurrenceId: String?, isGroup: Boolean? = false, burst: IncomingBurst? = null,
        mentionEvidence: Boolean = false
    ) {
        localReplyBlockReason(svc, cfg, chat, isGroup, text, mentionEvidence)?.let {
            HistoryLog.add("备用话术取消[$chat]：$it")
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
        val pool = FallbackReplyText.replies(cfg.fallbackReplies)
        val raw = pool.randomOrNull(rnd) ?: run {
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
        val name = ReplyTemplate.resolveName(text, chat)
        val replyBeforeMention = applyPersonalizedTemplate(raw, name, chat, cfg)
    // COMMON-BEGIN: engine.fallback-mention-reply
        val reply = manualMentionReply(cfg, chat, replyBeforeMention, isGroup, text,
            burst?.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chat, text), burst?.senders?.lastOrNull())
        if (reply.isBlank()) {
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
            return
        }
    // COMMON-END: engine.fallback-mention-reply
        markChatReplyTime(chat)
        markPendingWatermarks(chat, text, pendingKey)
        HistoryLog.add("准备发送[$chat]（备用话术）：${text.take(20)} → $reply")
        // 与规则回复使用相同的成功确认：找不到输入框或点击发送失败时，允许后续扫描重试。
        sendDelayed(svc, cfg, reply, chat, actionIdentity = ledgerIdentity(cfg, chat, text, occurrenceId, burst?.senders?.lastOrNull()), achievementSource = ReplySource.FALLBACK,
            policyCheck = { localReplyBlockReason(svc, cfg, chat, isGroup, text, mentionEvidence) },
    // COMMON-BEGIN: engine.fallback-mention-guard
            continuation = burst?.let { AiBubblePolicy.Continuation(it.latest, "", requiresMultiBubble = false,
                addressedToMe = isGroup == true && (it.verifiedMentionAt != null || GroupReplyRuntime.mentionsMe(cfg, chat, it.latest)),
                sender = it.senders.lastOrNull(), group = isGroup == true,
                verifiedMentionAt = it.verifiedMentionAt, selectedAt = it.selectedAt) }, onSent = {
            if (isGroup == true) GroupReplyRuntime.mentionBacklog.replied(chat, text)
            if (isGroup == true) ReplyWatermark.markReplied(chat, text)
            if (isGroup == true && cfg.aiGroupMode == GroupReplyPolicy.UNRESTRICTED)
                GroupReplyRuntime.rhythm.sent(chat, System.currentTimeMillis())
    // COMMON-END: engine.fallback-mention-guard
            markChatReplyTime(chat)
            ReplyWatermark.markReplied(chat, text, occurrenceId)
            markBurstReplied(chat, burst)
            AiReply.recordSuccessfulTurn(cfg, chat, burst?.memoryText() ?: text, reply, isGroup)
            markHandled(pendingKey)
            markHandled(ReplyIdentity.key(chat, text))
        }, onFinished = { ok ->
            if (!ok) {
                lastReplyByChat.remove(chat)
                clearPendingWatermarks(chat, text, pendingKey)
            }
            synchronized(pendingReplyKeys) { pendingReplyKeys.remove(pendingKey) }
        })
    }

    /** Monitor and dispatch use the same cooldown deadline, so waiting messages stay queued. */
    fun replyCooldownRemainingMs(cfg: AppConfig, chat: String, now: Long = System.currentTimeMillis()): Long =
        ReplyHandoffPolicy.cooldownRemainingMs(lastReplyByChat[normalizeChat(chat)], cfg.replyCooldownSec, now)

    /** Short AI-group flood guard is also checked before the monitor consumes unread evidence. */
    fun incomingReplyWaitMs(cfg: AppConfig, chat: String, isGroup: Boolean?, now: Long): Long {
        val standardWait = replyCooldownRemainingMs(cfg, chat, now)
        if (isGroup != true || cfg.replyMode != ReplyModePolicy.AI_ONLY || !cfg.aiEnabled || cfg.aiGroupMode == 0)
            return standardWait
        GroupReplyRuntime.load(cfg)
        val since = aiGroupGate.sinceLastSent(normalizeChat(chat), now)
        val floodWait = (cfg.aiGroupFloodGuardSec.coerceAtLeast(0) * 1000L - since).coerceAtLeast(0L)
        return maxOf(standardWait, floodWait.takeIf { it <= 10_000 } ?: 0L)
    }

    /** 记录一次已排队的回复，防止发送延迟期间同一消息重复排队。 */
    private fun markChatReplyTime(chat: String) {
        lastReplyByChat[chat] = System.currentTimeMillis()
        if (lastReplyByChat.size > COOLDOWN_MAP_CAP) {
            lastReplyByChat.remove(lastReplyByChat.entries.first().key)
        }
    }

    private fun markPendingWatermarks(chat: String, text: String, pendingKey: String) {
        markHandled(pendingKey)
        markHandled(ReplyIdentity.key(chat, text))
    }

    @Synchronized
    private fun clearPendingWatermarks(chat: String, text: String, pendingKey: String) {
        recentReplied.remove(pendingKey)
        recentReplied.remove(ReplyIdentity.key(chat, text))
    }

    /** 自测：只用同一套匹配逻辑跑一遍、不发送，返回可读的每一步结果（给设置页「模拟来消息」用） */
    fun dryRun(cfg: AppConfig, text: String): String {
    // COMMON-BEGIN: engine.mode-dry-run
        if (cfg.replyMode == ReplyModePolicy.AI_ONLY)
            return "当前为 AI 自动回复：规则不参与发送；AI 不可用时本条不回。请到 AI 试聊测试人格与模型。"
        if (cfg.replyMode == ReplyModePolicy.OFF) return "当前全部关闭；规则与改写配置仍保留。"
    // COMMON-END: engine.mode-dry-run
        val enabled = cfg.replyRules.filter { it.enabled }
        if (enabled.isEmpty()) return "没有任何已启用的回复规则，请先去「回复规则」里开启。"
        val matched = enabled.filter { r -> r.keywords.any { k -> match(k, text, r.mode) } }
        val sb = StringBuilder()
        sb.append("测试文本：${text.ifBlank { "(空)" }}\n")
        sb.append("已启用 ${enabled.size}/${cfg.replyRules.size} 条规则\n\n")
        if (matched.isEmpty()) {
            sb.append("❌ 没有匹配到任何规则\n")
            sb.append("（提示：关键词要和消息对得上，去掉多余空格，或改成「包含」模式）")
        } else {
            sb.append("✅ 匹配到 ${matched.size} 条：\n")
            matched.forEach { r ->
                sb.append(" · 关键词「${r.keywords.joinToString("、")}」，回复「${r.replies.joinToString("、").take(48)}」\n")
            }
            sb.append("\n实际回复时：${cfg.replyCooldownSec} 秒内不重复回复，并从中随机挑一条发送。")
        }
        return sb.toString()
    }

    private fun ledgerIdentity(cfg: AppConfig, chat: String, text: String, occurrenceId: String?, sender: String? = null): String =
        com.miaomiao.assistant.util.ActionJournal.replyIdentity(cfg.applicationContext, chat, GroupSpeakerPolicy.identityText(text, sender), occurrenceId)

    /** Delayed dispatch; [onSent] confirms dispatcher success, not delivery to the recipient. */
    fun sendDelayed(
        svc: QQAccessibilityService,
        cfg: AppConfig,
        text: String,
        expectedChat: String,
        minimumDelayMs: Long = 0L,
        achievementSource: ReplySource? = null,
        achievementPolite: Boolean = false,
        achievementPersona: String = cfg.personaName,
        continuation: AiBubblePolicy.Continuation? = null,
        runId: Long = AssistantRuntime.generation,
        expectedPersona: PersonaProvider.AiPersona? = null,
        actionIdentity: String = "",
        policyCheck: (() -> String?)? = null,
        onSent: (() -> Unit)? = null,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
    // COMMON-BEGIN: engine.delayed-mode-snapshot
        val queuedMode = cfg.replyMode
    // COMMON-END: engine.delayed-mode-snapshot
        val delay = maxOf(SafetyGuard.nextDelayMs(cfg), minimumDelayMs.coerceAtLeast(0L))
        // 必须在**这里**就开始标记"回复中"：延迟是回复流程的一部分，
        // 挂机要据此知道"现在还不能离开会话页"（否则延迟结束去发送时聊天页已经没了）。
        svc.markReplyStart()
        Thread {
            try {
                Thread.sleep(delay)
                if (!AssistantRuntime.running || AssistantRuntime.generation != runId) {
                    continuation?.blockReason = "助手已停止或运行批次已改变"
                    svc.markReplyEnd()
                    HistoryLog.add("自动回复取消：助手已停止")
                    onFinished?.invoke(false)
                    return@Thread
                }
                if (svc.isUserTakeoverActive()) {
                    continuation?.blockReason = "你正在操作手机"
                    svc.markReplyEnd()
                    HistoryLog.add("自动回复取消：你正在操作手机")
                    onFinished?.invoke(false)
                    return@Thread
                }
    // COMMON-BEGIN: engine.delayed-mode-check
                val policyBlock = ReplyModePolicy.changed(queuedMode, cfg.replyMode) ?: policyCheck?.invoke()
    // COMMON-END: engine.delayed-mode-check
                if (policyBlock != null) {
    // COMMON-BEGIN: engine.delayed-result
                    continuation?.blockReason = policyBlock
    // COMMON-END: engine.delayed-result
                    svc.markReplyEnd()
                    HistoryLog.add("自动回复取消[$expectedChat]：$policyBlock")
                    onFinished?.invoke(false)
                    return@Thread
                }
                val settingsBlock = if (expectedPersona == null) null else AiBubblePolicy.settingsBlockReason(
                    PersonaProvider.reply(cfg) != expectedPersona, cfg.aiEnabled, cfg.replyMode, cfg.aiMultiBubble, continuation)
                if (settingsBlock != null) {
    // COMMON-BEGIN: engine.settings-result
                    continuation?.blockReason = settingsBlock
    // COMMON-END: engine.settings-result
                    svc.markReplyEnd()
                    HistoryLog.add("AI回复取消：$settingsBlock")
                    onFinished?.invoke(false)
                    return@Thread
                }
                svc.writeAndSend(text, expectedChat, continuation, runId, expectedPersona, actionIdentity) { ok ->
                    if (ok) {
                        achievementSource?.let { source ->
                            AchievementTracker.recordReply(svc, cfg, source, achievementPersona, achievementPolite)
                        }
                        onSent?.invoke()
                    }
                    onFinished?.invoke(ok)
                }
            } catch (_: InterruptedException) {
                continuation?.blockReason = "发送等待已中断"
                // 忽略：线程被打断则不发送
                svc.markReplyEnd()
                onFinished?.invoke(false)
            }
        }.start()
    }

    // COMMON-BEGIN: engine.manual-mention-helper
    private fun manualMentionReply(cfg: AppConfig, chat: String, answer: String,
                                   isGroup: Boolean?, incoming: String, addressedToMe: Boolean,
                                   sender: String?): String {
        if (isGroup != true) return answer
        val now = System.currentTimeMillis()
        val audience = GroupReplyRuntime.audience(cfg, chat, now)
        val outcome = GroupMentionReply.apply(answer, sender,
            addressedToMe || GroupReplyRuntime.addressedToMe(cfg, chat, incoming), GroupReplyRuntime.selfIdentity(cfg, chat).allNames,
            audience = audience)
        HistoryLog.add("AI 回复@[$chat]：" + (outcome.appliedName?.let {
            "@$it（手动文本）；忙群 ${audience.speakers} 人/${audience.messages} 条"
        } ?: "未添加：${outcome.skipReason}"))
        return outcome.text
    }
    // COMMON-END: engine.manual-mention-helper

    /** One observed incoming turn, one bounded plan. Partial success never resends earlier bubbles. */
    private fun sendAiBubbles(svc: QQAccessibilityService, cfg: AppConfig, answer: String, chat: String,
                              incoming: String, persona: PersonaProvider.AiPersona, runId: Long,
    // COMMON-BEGIN: engine.mention-send-args
                              bubblePlan: AiBubblePolicy.Plan, isGroup: Boolean?, checkIncoming: Boolean = false, addressedToMe: Boolean = false, sender: String? = null, actionIdentity: String = "", verifiedMentionAt: Long? = null, selectedAt: Long? = null, policyCheck: () -> String?, onFirstSent: () -> Unit, onFinished: (String) -> Unit) {
    // COMMON-END: engine.mention-send-args
    // COMMON-BEGIN: engine.mention-send-plan
        val rawParts = AiBubblePolicy.split(answer, bubblePlan.enabled && cfg.aiMultiBubble, minOf(bubblePlan.targetCount, cfg.aiMaxBubbles))
        val first = manualMentionReply(cfg, chat, rawParts.firstOrNull().orEmpty(), isGroup, incoming,
            addressedToMe, sender)
        val parts = if (first.isBlank()) emptyList() else listOf(first) + rawParts.drop(1)
    // COMMON-END: engine.mention-send-plan
        if (parts.isNotEmpty()) HistoryLog.add("准备发送[$chat]（最终文本）：${parts.joinToString(" / ")}")
        val sent = mutableListOf<String>()
        if (parts.size > 1) {
            svc.beginReplyBatch(runId)
            HistoryLog.add("AI 多气泡[$chat]：计划 ${parts.size} 条，每条发送前重新核对会话、草稿、开关与来信；仍遵守每分钟上限")
        }
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finish(reason: String? = null) {
            if (!finished.compareAndSet(false, true)) return
            if (isGroup == true && sent.isEmpty() && reason != null)
                GroupReplyRuntime.noteNoReply(chat, System.currentTimeMillis(),
                    addressedToMe || GroupReplyRuntime.mentionsMe(cfg, chat, incoming))
    // COMMON-BEGIN: engine.mention-deferral
            if (isGroup == true && addressedToMe && sent.isEmpty() && reason != null)
                HistoryLog.add("AI 群 @ 未回[$chat]：目标=${IncomingBurst.compact(incoming, 80)}；原因=$reason")
            if (isGroup == true && addressedToMe && sent.isEmpty() && reason?.startsWith("INCOMING_") == true) {
                GroupReplyRuntime.mentionDeferrals.defer(chat, incoming, System.currentTimeMillis())
                HistoryLog.add("AI 群 @ 暂缓[$chat]：$reason；同文六十秒内不重复生成，继续其他待办")
            }
    // COMMON-END: engine.mention-deferral
            val saved = AiReply.interruptedReplies.remember(chat, isGroup, runId, persona,
                parts.drop(sent.size), reason, System.currentTimeMillis())
            svc.endReplyBatch(runId)
            if (saved > 0) HistoryLog.add("AI 续接[$chat]：已点击发送 ${sent.size} 条，剩余 $saved 条已作为未发送草稿留给下一轮重写；不自动补发旧内容")
            if (parts.size > 1) HistoryLog.add("AI 多气泡[$chat]：发送点击成功 ${sent.size}/${parts.size}；剩余 ${parts.size - sent.size} 条未发送；原因=${reason ?: "流程完成"}；记忆仅保存已发送部分，不自动补发")
            if (sent.isEmpty()) HistoryLog.add("AI 回复结束[$chat]：未发送；${reason ?: "没有可发送正文"}")
            onFinished(sent.joinToString("\n"))
        }
        fun send(index: Int) {
            if (AssistantRuntime.generation != runId || !AssistantRuntime.running ||
                PersonaProvider.reply(cfg) != persona || (index > 0 && !cfg.aiMultiBubble)) { finish("运行、人格或分条设置已改变"); return }
    // COMMON-BEGIN: engine.mention-send-continuation
            val continuation = if (index > 0) AiBubblePolicy.Continuation(incoming, parts[index - 1], addressedToMe = addressedToMe, sender = sender, group = isGroup == true)
                else if (checkIncoming) AiBubblePolicy.Continuation(incoming, "", requiresMultiBubble = false, addressedToMe = addressedToMe, sender = sender, group = isGroup == true, verifiedMentionAt = verifiedMentionAt, selectedAt = selectedAt) else null
    // COMMON-END: engine.mention-send-continuation
            sendDelayed(svc, cfg, parts[index], chat, actionIdentity = "$actionIdentity:$index",
                minimumDelayMs = if (index == 0) AiConversationPolicy.replyDelayMs(answer, cfg.aiReplyDelaySec) else kotlin.random.Random.nextLong(1200L, 2401L),
                achievementSource = if (index == 0) ReplySource.AI else null,
                achievementPersona = if (persona.customized) "" else persona.name,
                continuation = continuation, runId = runId,
                expectedPersona = persona, policyCheck = policyCheck,
                onSent = { sent += parts[index]; if (index == 0) onFirstSent() },
                onFinished = { ok -> if (ok && index < parts.lastIndex) send(index + 1) else finish(if (ok) null else continuation?.blockReason ?: "发送中断，见前述取消原因") })
        }
        if (parts.isEmpty()) finish("没有可发送正文") else send(0)
    }
}
