package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.usage.*
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.ReplyIdentity
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date

/**
 * AI 优先 / 规则未命中时调用 OpenAI 兼容的 /chat/completions。
 * AI 正文不再通过消息改写引擎加工；默认使用独立的蓝色大肥鱼人格，也可主动开启继承改写人格。
 */
object AiReply {
    private data class SessionTurn(val incoming: String, val reply: String, val at: Long)
    private data class SentReply(val text: String, val at: Long)
    private val sessionHistory = LinkedHashMap<String, ArrayDeque<SessionTurn>>()
    private val recentReplies = LinkedHashMap<String, ArrayDeque<SentReply>>()
    private val reasoningEvidence = AiReasoningEvidence()
    private val groupRhythms = AiGroupRhythmCache()
    // COMMON-BEGIN: reply.address-diagnostics
    private val addressDiagnostics = GroupDiagnosticThrottle()
    // COMMON-END: reply.address-diagnostics
    private var draftMetadata: android.content.SharedPreferences? = null
    val runStatus = AiRunStatus()
    val interruptedReplies = InterruptedReplyStore(
        onDiscard = { chat, reason, count ->
            HistoryLog.notice("AI 草稿清理[${chat.take(24)}]：$reason，丢弃 $count 条未发送候选，不补发")
        },
        onCountChanged = { count -> draftMetadata?.edit()?.putInt("pending_count", count)?.apply() }
    )
    @Synchronized fun initDraftTracking(context: android.content.Context) {
        if (draftMetadata != null) return
        val prefs = context.applicationContext.getSharedPreferences("reply_draft_metadata", 0)
        val discarded = prefs.getInt("pending_count", 0).coerceAtLeast(0)
        draftMetadata = prefs
        prefs.edit().putInt("pending_count", 0).apply()
        if (discarded > 0) HistoryLog.notice("AI 草稿清理：进程重启，上一轮 $discarded 条未发送候选已丢弃；未保存正文，不恢复旧发送")
    }
    private val nonWord = Regex("[^\\p{L}\\p{N}]")
    private val builtinReplyTexts by lazy {
        ReplyBank.builtinReplyRules().flatMap { it.replies }.map(::comparisonText).filter { it.isNotEmpty() }.toSet()
    }

    private data class CompletionResult(val code: Int, val content: String? = null, val problem: String? = null)

    /** 是否具备调用条件（DeepSeek 还必须有密钥） */
    fun ready(cfg: AppConfig): Boolean =
        cfg.allowNetwork && cfg.aiEnabled && cfg.aiBaseUrl.isNotBlank() &&
            (!AiEndpoint.requiresKey(cfg.aiBaseUrl) || cfg.aiApiKey.isNotBlank()) &&
            AiEndpoint.modelName(cfg.aiBaseUrl, cfg.aiModel).isNotBlank()


    fun automaticReplyBlockReason(cfg: AppConfig): String? = AiBudgetPolicy.blockReason(cfg)

    /** 只有真的发送成功后才调用，发送失败不会污染上下文。 */
    fun recordSuccessfulTurn(
        cfg: AppConfig,
        contact: String,
        incoming: String,
        reply: String,
        isGroup: Boolean? = false
    ) {
        if (cfg.silentMode || cfg.emergencyStop) return
        val chat = ReplyIdentity.normalizeChat(contact)
        if (chat.isBlank() || incoming.isBlank() || reply.isBlank()) return
        ChatMemoryStore.noteChat(cfg, chat, isGroup)
        synchronized(sessionHistory) {
            if (ChatMemoryPolicy.safeText(incoming) && ChatMemoryPolicy.safeText(reply)) {
                val key = historyKey(chat, isGroup)
                val now = System.currentTimeMillis()
                if (cfg.aiHistoryTurns > 0) {
                    val turns = sessionHistory.getOrPut(key) { ArrayDeque() }
                    turns.addLast(SessionTurn(incoming.trim(), reply.trim(), now))
                    while (turns.size > cfg.aiHistoryTurns.coerceIn(0, 10)) turns.removeFirst()
                    while (sessionHistory.size > 50) sessionHistory.remove(sessionHistory.keys.first())
                }
                val recent = recentReplies.getOrPut(key) { ArrayDeque() }
                recent.addLast(SentReply(reply.trim(), now))
                while (recent.size > 8) recent.removeFirst()
                while (recentReplies.size > 50) recentReplies.remove(recentReplies.keys.first())
            }
        }
        ChatMemoryStore.appendTurn(cfg, chat, incoming, reply, isGroup)
    }

    fun forgetConversation(conversation: ChatMemoryConversation) {
        interruptedReplies.clear(conversation.name, conversation.isGroup, "已清空该会话记忆")
        if (conversation.isGroup) groupRhythms.remove(conversation.name)
    // COMMON-BEGIN: reply.forget-observations
        if (conversation.isGroup) GroupReplyRuntime.samples.forget(conversation.name)
    // COMMON-END: reply.forget-observations
        synchronized(sessionHistory) {
            sessionHistory.remove(conversation.key)
            recentReplies.remove(conversation.key)
        }
    }

    fun forgetAllConversations() {
        interruptedReplies.clearAll("已清空全部聊天记忆")
        groupRhythms.clear()
    // COMMON-BEGIN: reply.clear-observations
        GroupReplyRuntime.samples.clear()
    // COMMON-END: reply.clear-observations
        synchronized(sessionHistory) {
            sessionHistory.clear()
            recentReplies.clear()
        }
    }

    private fun historyKey(chat: String, isGroup: Boolean?): String =
        ChatMemoryConversation.of(chat, isGroup)?.key ?: "unknown:${ReplyIdentity.normalizeChat(chat)}"

    fun observeGroupPage(chat: String, incoming: List<String>, now: Long) {
        groupRhythms.update(ReplyIdentity.normalizeChat(chat), AiGroupRhythm.snapshot(incoming), now)
    }

    /** 阻塞调用（务必在后台线程使用）。成功返回正文；失败返回 null 并写一条历史。 */
    fun generate(cfg: AppConfig, incoming: String, contact: String, isGroup: Boolean? = false, preview: Boolean = false,
                 previewHistory: List<ChatMemoryMessage> = emptyList(), previewPersona: PersonaProvider.AiPersona? = null,
                 personaSnapshot: PersonaProvider.AiPersona? = null, burst: IncomingBurst? = null, replyPlan: AiBubblePolicy.Plan? = null,
                 participation: GroupParticipationPolicy.Decision? = null,
                 onGroupSkip: (String) -> Unit = {},
                 onFailure: ((AiFailurePolicy.Failure) -> Unit)? = null): String? {
        if (!ready(cfg)) return null
        if (incoming.isBlank() || MessageDescriptionParser.isAutomaticReceipt(incoming)) return null
        val chat = ReplyIdentity.normalizeChat(contact)
        val now = System.currentTimeMillis()
        val selectedPersona = if (preview) previewPersona ?: PersonaProvider.ai(cfg) else personaSnapshot ?: PersonaProvider.reply(cfg)
        // 试聊不读取真实聊天或防重复资料，也不写入；不会让随便输入的测试昵称命中私聊档案。
        val memoryContext = if (preview) ChatMemoryContext() else ChatMemoryStore.context(cfg, chat, isGroup)
        val memory = memoryContext.messages
        // 防重复的提示也必须精确按会话类型隔离，清空后不再从防自聊缓存带回旧正文。
        val priorReplies = if (preview) previewHistory.filter { it.role == "assistant" }.takeLast(8).map { it.text } else if (memoryContext.enabled) {
            memory.filter { it.role == "assistant" }.takeLast(8).map { it.text }
        } else {
            synchronized(sessionHistory) {
                recentReplies[historyKey(chat, isGroup)]?.filter { now - it.at in 0..AiConversationPolicy.SESSION_GAP_MS }
                    ?.takeLast(8)?.map { it.text }.orEmpty()
            }
        }
        // 档案已开启但被清空时，也不回退到进程内旧上下文，让“清空”立即生效。
        val availableHistory = if (preview) previewHistory else if (memoryContext.enabled) {
            memory
        } else {
            synchronized(sessionHistory) {
                sessionHistory[historyKey(chat, isGroup)]?.takeLast(cfg.aiHistoryTurns.coerceIn(0, 10))
                    ?.flatMap { turn -> listOf(ChatMemoryMessage("user", turn.incoming, turn.at), ChatMemoryMessage("assistant", turn.reply, turn.at)) }
                    .orEmpty()
            }
        }
    // COMMON-BEGIN: reply.context-selection
        val contextNow = System.currentTimeMillis()
        val observed = if (!preview && isGroup == true) GroupObservedContext.snapshot(
            GroupReplyRuntime.samples.context(chat, contextNow), incoming, burst?.senders?.lastOrNull(),
            contextNow, cfg.groupIgnoredSenders, rebuilt = GroupReplyRuntime.samples.isRebuilt(chat)) else null
        val focus = observed?.let { GroupTurnFocus.select(incoming, it, availableHistory, now) }
        val groupContext = focus?.snapshot
        val scopedHistory = focus?.history ?: availableHistory
        val context = if (focus?.currentOnly == true) AiConversationPolicy.Context(emptyList(), true, focus.reason)
            else AiConversationPolicy.context(incoming, scopedHistory, memoryContext.enabled, now, chat.takeIf { isGroup == false }.orEmpty())
        // Keep the duplicate and rhythm guards independent from the narrowed group focus.
        // A focus can legitimately be current-only (for example after a rebuilt page or
        // while the previous bubble is off-screen); using only that context made recentSelf
        // empty and allowed the same opening to be generated again. The session/memory ring
        // is the authoritative recent-self buffer, while focused assistant turns are a small
        // supplement when an older profile was selected.
        val recentSelf = (priorReplies + context.messages.filter { it.role == "assistant" }.map { it.text })
            .filter { it.isNotBlank() }.distinct().takeLast(8)
        val styleHistory = if (focus == null) recentSelf else priorReplies.takeLast(3)
        val hints = if (observed != null && !context.currentOnly)
            GroupMemberHints.derive(incoming, observed, availableHistory, now) else GroupMemberHints.Hints()
        val activeHistory = scopedHistory.filter { now - it.at in 0..AiConversationPolicy.SESSION_GAP_MS }
    // COMMON-END: reply.context-selection
        val persona = AiPersonaCatalog.forIncoming(selectedPersona, incoming,
            hints.plain || (groupContext != null && GroupTurnFocus.correcting(incoming)) || AiChatStylePolicy.banterPaused(incoming, activeHistory))
        val baseLength = AiConversationPolicy.lengthPlan(cfg.aiReplyLength, persona = persona, incoming = incoming, history = context.messages)
    // COMMON-BEGIN: reply.bubble-plan
        val bubblePlan = replyPlan ?: AiBubblePolicy.replyPlan(!preview && cfg.aiMultiBubble,
            burst?.texts?.size ?: 1, participation?.action == GroupParticipationPolicy.Action.INTERJECT,
            maxBubbles = cfg.aiMaxBubbles, group = !preview && isGroup == true,
            incoming = burst?.texts?.joinToString("\n") ?: incoming,
            busy = !preview && isGroup == true && GroupReplyRuntime.audience(cfg, chat, now).busy)
    // COMMON-END: reply.bubble-plan
        val length = if (bubblePlan.targetCount > 1) baseLength.copy(
            instruction = "以下字数目标按每条气泡参考，各条合起来覆盖本轮来信：" + baseLength.instruction,
            maxTokens = (baseLength.maxTokens * bubblePlan.targetCount).coerceAtMost(2240)
        ) else baseLength
        val groupRhythm = if (!preview && isGroup == true && !persona.customized && !persona.serious) groupRhythms.get(chat, now) else null
        val user = IncomingBurst.compact(incoming.trim())
        val turnLevel = PersonaDelivery.turnLevel(cfg.aiBanterLevel, persona, user, context.messages)
        val register = AiRegisterPolicy.plan(persona, incoming, activeHistory, isGroup, length.mode, now, groupRhythm, turnLevel)
    // COMMON-BEGIN: reply.group-history
        val shortHistory = (if (groupContext != null) GroupObservedContext.history(context.messages, incoming,
            groupContext.sender, groupContext, now) else context.messages).map { it.role to it.text }
    // COMMON-END: reply.group-history
        val facts = if (context.currentOnly) emptyList() else ChatMemoryPolicy.relevantFacts(memoryContext.facts, incoming)
        val origin = if (preview) "试聊窗口上下文（不读取真实聊天）" else if (memoryContext.enabled) "本地聊天记忆" else "临时上下文（不跨重启）"
        HistoryLog.add("AI 上下文[${if (isGroup == true) "群聊" else "私聊"} · ${chat.take(24)}]：$origin；参考 ${shortHistory.size} 条往来、${facts.size} 条长期信息；${context.reason}")
    // COMMON-BEGIN: reply.log-chat
        val logChat = chat.replace(Regex("[\r\n\t]"), " ").take(24)
    // COMMON-END: reply.log-chat
        val localTime = SimpleDateFormat("yyyy-MM-dd HH:mm EEEE z", Locale.SIMPLIFIED_CHINESE).format(Date(now))
        val favoriteAvailable = false
    // COMMON-BEGIN: reply.prompt
        if (isGroup == true) {
            val speaker = burst?.senders?.lastOrNull()?.let(GroupSpeakerPolicy::cleanName)
            HistoryLog.add("AI 群发言人[$logChat]：${speaker?.let { "本轮发言人=${StructuredJson.encode(it)}；只接选中来信" } ?: "未知；不从群名或旧预览猜测"}")
        }
        val memeLibrary = com.miaomiao.assistant.core.meme.MemeRuntime.library(cfg.applicationContext)
        val memeConversation = historyKey(chat, isGroup)
        val memeReference = if (cfg.aiMemeEnabled && focus?.currentOnly != true) memeLibrary.reference(user,
            serious = persona.serious || AiChatStylePolicy.seriousRequest(user) ||
                AiChatStylePolicy.banterPaused(user, activeHistory) ||
                Regex("正式|工作汇报|商务|悼念|讣告|停止|别玩梗|不要玩梗|别用梗|正常说话").containsMatchIn(user),
            limit = cfg.aiMemeMax, scope = cfg.aiMemeScope, conversation = memeConversation, preview = preview, nowMs = now, groupName = chat.takeIf { isGroup == true },
            window = groupContext?.messages.orEmpty().takeLast(3).filter { !it.outgoing && it.sender != null &&
                it.sender == groupContext?.sender && hints.adjacent }, member = hints.takeIf { groupContext != null })
            else com.miaomiao.assistant.core.meme.MemeLibrary.Reference("", emptyList(), emptyList(), emptyList())
        HistoryLog.add("AI 梗库[${if (preview) "试聊" else if (isGroup == true) "群聊" else "私聊"} · $logChat]：" +
            "群名命中=${memeReference.groupTopic ?: "无"}；模式=${if (memeReference.listing) "举例" else if (memeReference.byTopic) "成员点梗" else "来信匹配"}；" +
            "命中=${memeReference.hits.size}(${memeReference.hits.joinToString { it.entry.id + if (it.entry.id in memeReference.windowIds) "@上文" else "@来信" }})；" +
            "注入=${memeReference.selected.size} 条 ${memeReference.text.length} 字；跳过=${memeReference.skipped.joinToString().ifEmpty { if (cfg.aiMemeEnabled) "无" else "已关闭" }}")
        val liveGroup = isGroup == true && !preview
        val memberMemoryBrief = if (liveGroup) GroupMemoryStore.memberBrief(cfg, chat, groupContext?.sender) else ""
    // COMMON-BEGIN: reply.mention-lease
        val pinnedMention = liveGroup && !burst?.senders?.lastOrNull().isNullOrBlank() &&
            burst?.verifiedMentionAt?.let { now - it in 0..15_000L } == true
        val directHit = GroupReplyQuality.grounded(memeReference)
        val observedCount = groupContext?.messages?.count { !AiGroupParticipation.isMediaOnly(it.text) &&
            !UnreadMessageSelector.trailingMedia(it.text) } ?: 0
        if (liveGroup && !pinnedMention) GroupReplyQuality.skipReason(user, directHit,
            GroupReplyRuntime.mentionsMe(cfg, chat, user) || participation?.address != null,
            observedCount)?.let {
            onGroupSkip(it)
            return null
        }
    // COMMON-END: reply.mention-lease
        val tsundereScene = TsundereVoice.scene(user)
        val tsundereActions = if (TsundereVoice.applies(persona, cfg.aiTsundere)) TsundereVoice.recentActions(recentSelf) else emptyList()
        val tsundereModelChanged = TsundereVoice.modelSwitched(cfg.aiBaseUrl, AiEndpoint.modelName(cfg.aiBaseUrl, cfg.aiModel), preview)
        val prompt = AiPromptBuilder.system(persona, cfg.assistantName,
            cfg.aiPersonaInheritMain && (preview || !cfg.proactiveEnabled) && !(preview && previewPersona != null),
            cfg.aiBanterEnabled, AiCapabilityPolicy.instruction(cfg, favoriteAvailable), turnLevel,
            tsundere = cfg.aiTsundere,
            tsundereScene = tsundereScene,
            tsundereSeed = user.hashCode(),
            tsundereRecentActions = tsundereActions,
            tsundereModelChanged = tsundereModelChanged,
            memeInstruction = memeReference.text,
            banterRecent = recentSelf,
            discloseAiIdentity = cfg.aiIdentityDisclosureEnabled)
    // COMMON-END: reply.prompt
        val normalBrief = AiPromptBuilder.brief(persona, chat, isGroup == true, length.instruction, context, facts, recentSelf, user, localTime, register, groupRhythm, cfg.aiBanterEnabled, turnLevel) +
            if (MessageDescriptionParser.mediaPreview(user) == MessageDescriptionParser.MediaPreview.STICKER) "\n本条是表情消息，方括号内只是表情名称，不是对方报告的事实。看不到图片，不把感冒了之类的表情名当成对方真的生病；根据当下语境接一个反应。" else ""
    // COMMON-BEGIN: reply.group-brief
        val interjecting = participation?.action == GroupParticipationPolicy.Action.INTERJECT
        val self = GroupReplyRuntime.selfIdentity(cfg, chat)
        val accountNickname = self.allNames.firstOrNull { MentionDetector.mentionsMe(user, it) } ?: self.primaryName
        val accountMention = isGroup == true && SelfIdentity.isMe(user, self.allNames)
        val playfulAddress = isGroup == true && GroupParticipationPolicy.playfulAddress(user,
            accountNickname, persona, cfg.aiGroupAliases)
        if (isGroup == true) {
            val source = when {
                accountMention && accountNickname == SelfIdentity.normalizeName(cfg.myNickname) -> "配置昵称"
                accountMention && accountNickname == MentionDetector.nicknameForChat(chat, "") -> "QQ@证据（本群）"
                accountMention -> "人格或设置别名"
                GroupParticipationPolicy.address(user, accountNickname, persona, cfg.aiGroupAliases) != null -> "正文外号或别名"
                else -> "普通正文／昵称未匹配"
            }
            if (source != "普通正文／昵称未匹配" || addressDiagnostics.shouldLog(chat, "ordinary", now))
                HistoryLog.add("AI 群点名[$logChat]：来源=$source；文本=${StructuredJson.encode(user.take(120))}")
        }
        val brief = normalBrief + "\n" + PersonaDelivery.instruction(persona, user, styleHistory) + "\n" + hints.instruction() + memberMemoryBrief + when {
            participation?.address == GroupParticipationPolicy.Address.META_COMPLAINT ->
                "\n本轮是同一群成员刚呼叫后抱怨没回应：先用所选人格简短表示在，再接当前这句；不编造掉线、忙别的、漏看或后台故障的原因，不承诺每句必回，不把抱怨当挑衅开战。"
            interjecting -> "\n本轮是群聊热聊中的偶尔插话：只接当前最后一句，用所选人格表达一个不超过20字的反应；不@人、不提问、不换行、不另起话题，不把群成员拉进一对一对话。"
            else -> ""
        } + (if (playfulAddress) "\n本轮是外号呼叫或昵称玩笑，去掉外号后没有明确辱骂/求骂：用当前人格嘴硬顶一句再接内容；不升级到亲属、性或智力辱骂，不套用大量档硬脏话下限。" else "") +
            if (accountMention) AiPromptBuilder.accountMentionBrief(user, accountNickname, persona) else ""
    // COMMON-END: reply.group-brief
        val unsentDraft = if (preview) null else interruptedReplies.peek(chat, isGroup, AssistantRuntime.generation, selectedPersona, now)
        if (unsentDraft != null) HistoryLog.add("AI 续接[$logChat]：参考上一轮未发送草稿，按新来信重写，不原样补发")
    // COMMON-BEGIN: reply.observed-context
        groupContext?.let {
            HistoryLog.add("AI 群上下文[$logChat]：观察窗 ${it.messages.size} 条（${it.speakers} 人）；尝试=${it.attempted} 条；${it.reason}；${it.diagnostic}；最多${GroupObservedContext.MAX_MESSAGES}条/${GroupObservedContext.MAX_CHARS}字/120秒；临时资料，不写入记忆")
            HistoryLog.add("AI 群记忆[$logChat]：${focus.reason}；原观察=${observed.messages.size}条；同成员=${context.messages.size}条；观察去重后=${shortHistory.size}条；相关标签=${hints.tags.size}；防重复=${styleHistory.size}条")
        }
        val finalBrief = if (liveGroup) brief + "\n" + GroupReplyQuality.guidance(directHit, pinnedMention, observedCount < 2) else brief
        val originalMessages = AiPromptBuilder.messages(prompt, shortHistory, user, finalBrief, burst, bubblePlan, unsentDraft, groupContext)
    // COMMON-END: reply.observed-context
        val label = "${if (preview) "试聊" else if (isGroup == true) "群聊" else "私聊"} · $logChat"
        HistoryLog.add("AI 口吻[$label]：${persona.name}；${if (persona.serious) "认真回应" else persona.group.label}；接话=${AiChatStylePolicy.turn(user, context.messages, persona.takeIf { cfg.aiBanterEnabled }).move}")
    // COMMON-BEGIN: reply.tsundere-log
        if (TsundereVoice.applies(persona, cfg.aiTsundere)) {
            HistoryLog.add("AI 傲娇[$label]：场景=${tsundereScene.name}；${if (tsundereScene == TsundereVoice.Scene.NONE) "无场景走默认节奏" else "按场景句式"}；结巴上限=2；复查已豁免脏话与动作数")
            if (tsundereModelChanged) HistoryLog.add("AI 傲娇护食[$label]：本次与上次请求之间切换了服务或模型，本轮注入护食口吻，只作角色反应")
        }
    // COMMON-END: reply.tsundere-log
        groupRhythm?.let { HistoryLog.add("AI 群聊节奏[$label]：当屏样本=${it.samples}；文字=${it.textSamples}；字数中位=${it.medianChars}；P90=${it.p90Chars}；只作整体表达参考") }
        if (register.instruction.isNotBlank()) HistoryLog.add("AI 表达计划[$label]：${if (register.targetChars == null) "按内容展开" else "短闲聊参考 ${register.targetChars} 字"}；" +
            (register.profile?.let { "仅参考当前私聊来信 ${it.samples} 条，中位 ${it.medianChars} 字" } ?: "没有建立个人表达画像"))
        if (!preview) HistoryLog.add("AI 气泡计划[$label]：开关=${if (bubblePlan.enabled) "开" else "关"}；实际读到=${bubblePlan.incomingCount} 条；目标=${bubblePlan.targetCount} 条；概率=多1条60%/少1条30%/多2条10%；单轮上限=${cfg.aiMaxBubbles}")
        fun cleanAnswer(value: String) = AiBubblePolicy.clean(value, bubblePlan)
        var requests = 0
        var compatible = false
        var latestFailure: AiFailurePolicy.Failure? = null
        fun complete(messages: JSONArray, retry: Boolean = false, phase: String = "生成"): CompletionResult {
            fun once(): CompletionResult {
                if (requests >= (if (interjecting) 1 else 3)) return CompletionResult(-2, problem = "本轮请求次数已达上限")
                requests++
                val plan = AiRequestPolicy.plan(cfg.aiBaseUrl, cfg.aiModel, cfg.aiThinkingMode, cfg.aiThinkingEffort,
                    user, facts.isNotEmpty(), retry, length, compatible,
                    reasoningEvidence.observed(cfg.aiBaseUrl, AiEndpoint.modelName(cfg.aiBaseUrl, cfg.aiModel), System.currentTimeMillis()))
                return request(cfg, messages, plan, label, if (compatible) "$phase/兼容" else phase,
                    if (preview) AiUsageKind.TRIAL else if (phase == "生成") AiUsageKind.AUTO_REPLY else AiUsageKind.REVIEW)
            }
            var result = once()
            if (!interjecting && !compatible && result.code in setOf(400, 422) && requests < 3) {
                compatible = true
                HistoryLog.add("AI请求[$label]：服务拒绝当前参数，尝试最小兼容请求；这次不传思考控制，是否推理由服务决定")
                result = once()
            }
            latestFailure = if (result.content == null) AiFailurePolicy.Failure(result.code, result.problem) else null
            return result
        }
        val messages = jsonMessages(originalMessages)

        var result = complete(messages)
        // 推理占满额度/正文截断时只补救一次；绝不把 reasoning_content 当 QQ 正文。
        if (!interjecting && result.content == null && result.code == 200 && result.problem != null && requests < 3) {
            HistoryLog.add("AI回复：${result.problem}，增加正文预算后重试一次")
            result = complete(messages, retry = true, phase = "正文补救")
        }
        fun passed(content: String?): Boolean {
            if (!liveGroup || content?.contains(GroupReplyQuality.PASS, ignoreCase = true) != true) return false
    // COMMON-BEGIN: reply.pinned-pass
            if (pinnedMention) {
                val failure = AiFailurePolicy.Failure(-3, "已定位 @ 的定向回复未得到正文")
                runStatus.record(false, requests, failure, System.currentTimeMillis())
                onFailure?.invoke(failure)
                return true
            }
    // COMMON-END: reply.pinned-pass
            runStatus.record(false, requests, null, System.currentTimeMillis())
            onGroupSkip("模型判断缺少接话依据")
            return true
        }
        if (passed(result.content)) return null
        var answer = result.content?.let(::cleanAnswer)?.takeIf { it.isNotEmpty() }
        if (answer == null) {
            runStatus.record(preview, requests, AiFailurePolicy.Failure(result.code, result.problem), System.currentTimeMillis())
            logFailure(result)
            onFailure?.invoke(AiFailurePolicy.Failure(result.code, result.problem))
            HistoryLog.add("AI 请求汇总[$label]：本轮 $requests 次，未得到可发送正文")
            return null
        }

    // COMMON-BEGIN: reply.interject-result
        if (interjecting) {
            runStatus.record(preview, requests, null, System.currentTimeMillis())
            HistoryLog.add("AI 插话[$label]：一次生成，不审稿重试；发送前校验长度、@ 与问句")
            return answer
        }
    // COMMON-END: reply.interject-result
    // COMMON-BEGIN: reply.style-issues
        fun issues(value: String) = AiChatStylePolicy.issues(value, user, persona, context.messages, styleHistory, cfg.aiBanterEnabled, turnLevel, cfg.aiTsundere,
            gentleAddress = playfulAddress) +
            (if (groupContext != null) GroupObservedContext.replyIssues(user, value) else emptyList()) +
            listOfNotNull(if (preview) null else SafetyGuard.generatedReplyIssue(user, value)) +
    // COMMON-END: reply.style-issues
            // Basic has no autonomous execution path; the capability instruction already keeps proposals honest.
            emptyList<AiChatStylePolicy.Issue>() +
            AiCapabilityPolicy.connectedFavoriteIssues(value, user, favoriteAvailable) +
            AiBubblePolicy.split(value, bubblePlan.enabled, bubblePlan.targetCount)
                .flatMap { AiRegisterPolicy.issues(it, register, turnLevel) } +
            listOfNotNull(AiBubblePolicy.countIssue(value, bubblePlan)?.let {
                AiChatStylePolicy.Issue("bubble_count", it, weight = 3)
            })
        val problems = issues(answer)
    // COMMON-BEGIN: reply.review
        val contentReview = if (playfulAddress) null else AiChatStylePolicy.reviewInstruction(persona, user, context.messages, cfg.aiBanterEnabled, turnLevel, cfg.aiTsundere)
    // COMMON-END: reply.review
        if (AiReviewPolicy.shouldReview(problems.isNotEmpty(), contentReview != null,
                AiChatStylePolicy.turn(user, context.messages, persona.takeIf { cfg.aiBanterEnabled }).move,
                cfg.aiBanterEnabled && turnLevel >= BanterPolicy.HEAVY)) {
            val hint = problems.joinToString(" ") { it.instruction } + contentReview.orEmpty() + "\n" + AiBubblePolicy.instruction(bubblePlan)
            HistoryLog.add("AI回复复核[$label]：${problems.joinToString { it.code }.ifEmpty { "内容与角色二次审稿" }}；${if (requests < 3) "审稿/重写一次" else "请求预算已用完"}")
            // 给重写提供明确待修稿，避免模型在没有看到原答案时重新抽到同一错误。
            val retryMessages = jsonMessages(AiPromptBuilder.reviewMessages(originalMessages, answer, hint))
            val revision = if (requests < 3) complete(retryMessages, retry = true, phase = "审稿").content else null
    // COMMON-BEGIN: reply.mention-review
            if (!pinnedMention && passed(revision)) return null
            val revised = revision?.takeUnless { pinnedMention &&
                it.contains(GroupReplyQuality.PASS, ignoreCase = true) }?.let(::cleanAnswer)?.takeIf { it.isNotBlank() }
    // COMMON-END: reply.mention-review
            val chosen = AiChatStylePolicy.better(answer, revised, preferRevisedOnTie = contentReview != null, evaluate = ::issues)
            if (chosen == null) {
                val failure = latestFailure ?: AiFailurePolicy.Failure(-3, "回复复核未得到可用正文")
                runStatus.record(preview, requests, failure, System.currentTimeMillis())
                onFailure?.invoke(failure)
                HistoryLog.add("AI 请求汇总[$label]：本轮 $requests 次，复核未得到可发送正文")
                HistoryLog.add("AI回复复核[$label]：未得到可用的接话结果，交给已配置的规则/备用话术")
                return null
            }
            answer = chosen
            HistoryLog.add("AI回复复核[$label]：${if (issues(chosen).isEmpty()) "本地检查无已知问题" else "保留较合适的候选，仍有口吻偏差"}")
        }

    // COMMON-BEGIN: reply.final-repair
        if (liveGroup && !pinnedMention && !directHit && GroupReplyQuality.guessesMeaning(user, answer)) {
            runStatus.record(false, requests, null, System.currentTimeMillis())
            onGroupSkip("缺少梗依据，放弃猜测错字或追问暗号")
            return null
        }
        if (liveGroup && !pinnedMention && GroupReplyQuality.awkwardSelfTalk(user, answer)) {
            runStatus.record(false, requests, null, System.currentTimeMillis())
            onGroupSkip("没有追问时不做认错/道歉自嘲")
            return null
        }
        val repaired = if (cfg.aiBanterEnabled && !playfulAddress) AiBigfishBehavior.repair(persona, user, answer, recentSelf, context.messages, turnLevel, cfg.aiTsundere) else null
        if (repaired != null) {
            answer = repaired
            HistoryLog.add("AI回复复核[$label]：复核后仍认领挑衅，使用短角色反弹兜底")
        } else if (TsundereVoice.applies(persona, cfg.aiTsundere)) {
            if (TsundereVoice.shouldDecorate(user, answer, persona, context.messages)) {
                val bitten = TsundereVoice.bite(answer, tsundereScene, recentSelf)
                HistoryLog.add("AI 傲娇收尾[$label]：原句没带嘴硬，已补「${bitten.removePrefix(answer).trim().take(24)}」")
                answer = bitten
            } else HistoryLog.add("AI 傲娇收尾[$label]：${if (TsundereVoice.marked(answer)) "已带嘴硬" else "本轮不适合硬加"}；未补")
        }
        if (TsundereVoice.applies(persona, cfg.aiTsundere)) {
            val emoji = if (TsundereVoice.hasEmoji(answer)) "有" else "无"
            val repeat = if (TsundereVoice.repeatRhythm(answer)) "是" else "否"
            val actions = TsundereVoice.recentActions(listOf(answer)).joinToString(" ").ifEmpty { "无" }
            HistoryLog.add("AI 傲娇统计[$label]：颜文字=$emoji；复读=$repeat；动作=$actions")
        }
        if (memeReference.selected.isNotEmpty()) {
            val literalUsed = memeReference.selected.filter { hit -> hit.entry.keys.any { answer.contains(it, ignoreCase = true) } }
            HistoryLog.add("AI 梗库采用[$label]：参考=${memeReference.selected.joinToString { it.entry.id }}；" +
                "字面采用=${literalUsed.joinToString { it.entry.id }.ifEmpty { "未检出" }}；未检出可能为意译，不据此强制重写")
        }
        if (!preview && answer.isNotBlank()) memeLibrary.markUsed(memeReference, memeConversation, now, answer)
    // COMMON-END: reply.final-repair
        if (cfg.aiBanterEnabled) {
            val acts = BanterPolicy.actionCodes(answer)
            val verdict = when {
                !BanterPolicy.provoked(user) -> "非挑衅"
                BanterPolicy.adequate(answer, turnLevel) -> "合格"
                else -> "偏软"
            }
            HistoryLog.add("AI 吐槽[$label]：配置=${BanterPolicy.label(cfg.aiBanterLevel)}(${cfg.aiBanterLevel})；本轮=${BanterPolicy.label(turnLevel)}($turnLevel)；动作=${acts.size}${acts.joinToString("") { "+$it" }}；判定=$verdict")
        }
        val normalized = comparisonText(answer)
        if (normalized.isNotEmpty() && normalized in builtinReplyTexts) {
            HistoryLog.add("AI 生成的内容和自带的回复一模一样：${answer.take(80)}")
        }
        HistoryLog.add("AI 表达观察[$label]：字数=${AiRegisterPolicy.chars(answer)}；逗号=${AiRegisterPolicy.commas(answer)}；句末类型=${AiRegisterPolicy.terminalKind(answer)}")
        HistoryLog.add("AI 表达线索[$label]：示例开头命中=${AiConversationTexture.exampleOpening(answer, persona)}；示例整句复用=${AiConversationTexture.demoCopy(answer, persona)}；同口味连续轮次=${AiConversationTexture.tasteStreak(answer, persona, recentSelf)}；人格示例=${persona.voice.examples.size}")
        if (!preview) {
            val actualCount = AiBubblePolicy.split(answer, bubblePlan.enabled, bubblePlan.targetCount).size
            HistoryLog.add("AI 气泡生成[$label]：目标=${bubblePlan.targetCount}；可发送=$actualCount" +
                if (actualCount < bubblePlan.targetCount) "；自然分句不足或内容需保持完整，不硬切、不补写" else "")
        }
        if (preview) HistoryLog.add("AI试聊预览[${persona.name}]：${user.take(100)} → $answer")
        if (!preview) interruptedReplies.clear(chat, isGroup)
        HistoryLog.add("AI 请求汇总[$label]：本轮 $requests 次（生成、补救与审稿合计）")
        runStatus.record(preview, requests, null, System.currentTimeMillis())
        return answer
    }

    // COMMON-BEGIN: reply.group-choice
    fun chooseGroupTurn(cfg: AppConfig, chat: String, turns: List<GroupTurnSelector.Turn>,
                        context: List<GroupConversationSamples.Message> = emptyList(),
                        onAbstain: () -> Unit = {}): GroupTurnSelector.Turn? {
        val plan = AiRequestPolicy.plan(cfg.aiBaseUrl, cfg.aiModel, "off", cfg.aiThinkingEffort,
            "", false, false, AiConversationPolicy.LengthPlan("", 12, 0.0))
        val result = request(cfg, jsonMessages(GroupTurnSelector.prompt(turns, context)), plan, chat, "群选信", AiUsageKind.REVIEW)
        val choice = GroupTurnSelector.choice(turns, result.content)
        if (GroupTurnSelector.abstained(result.code, result.content)) onAbstain()
        val reason = when {
            choice != null -> "选中第 ${turns.indexOf(choice) + 1} 条"
            result.content?.trim() == "0" -> "模型选择旁听"
            else -> "无有效编号，旁听（状态=${result.code}）"
        }
        HistoryLog.add("AI 群选信[$chat]：候选=${turns.size}；$reason")
        return choice
    }
    // COMMON-END: reply.group-choice

    private fun jsonMessages(messages: List<Pair<String, String>>): JSONArray = JSONArray().apply {
        messages.forEach { (role, content) ->
            put(JSONObject().put("role", role).put("content", content))
        }
    }

    private fun request(
        cfg: AppConfig,
        messages: JSONArray,
        plan: AiRequestPolicy.Plan,
        label: String,
        phase: String,
        kind: AiUsageKind = AiUsageKind.OTHER
    ): CompletionResult {
        val reservation = AiBudgetPolicy.beforeRequest(cfg, kind, cfg.aiUsageBase, plan.model,
            messages.toString().toByteArray(Charsets.UTF_8).size.toLong(), (plan.parameters["max_tokens"] as? Number)?.toLong() ?: 32768L)
        val ticket = reservation.ticket ?: run {
            HistoryLog.notice("AI 请求停止：" + reservation.reason)
            return CompletionResult(-4, problem = reservation.reason)
        }
    // COMMON-BEGIN: reply.direct-transport
        val started = System.nanoTime()
        var resultCode = -1
        var reasoningPresent = false
        var finishReason = ""
        var usage = AiTokenUsage()
        val host = runCatching { URI(cfg.aiBaseUrl.trim()).host }.getOrNull().orEmpty()
        val con = runCatching { URL(AiProtocol.url(cfg.aiBaseUrl, plan.model)).openConnection() as HttpURLConnection }.getOrNull()
            ?: run { AiBudgetPolicy.afterRequest(cfg,ticket,null,0); return CompletionResult(-1) }
        return try {
            con.requestMethod = "POST"
            con.connectTimeout = 8000
            con.readTimeout = if (plan.mayReason) 45000 else 20000
            con.instanceFollowRedirects = false
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            AiProtocol.headers(cfg.aiBaseUrl, cfg.aiApiKey).forEach { (key, value) -> con.setRequestProperty(key, value) }
            val body = JSONObject().apply {
                put("model", plan.model)
                put("messages", messages)
                plan.parameters.forEach { (key, value) ->
                    put(key, if (value is Map<*, *>) JSONObject(value) else value)
                }
                if (AiBudgetPolicy.limit(cfg) > 0 && !has("max_tokens")) put("max_tokens",32768)
            }
            val payload = StructuredJson.encode(AiProtocol.body(cfg.aiBaseUrl, StructuredJson.obj(body.toString())))
            AiBudgetPolicy.meter(cfg).sent(ticket)
            con.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = con.responseCode
            resultCode = code
            if (code !in 200..299) return CompletionResult(code)
            val response = con.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val responseJson = JSONObject(AiProtocol.Decoder(cfg.aiBaseUrl).decode(response))
            val usageJson = responseJson.optJSONObject("usage")
            usage = AiTokenUsage.parse(listOf("prompt_tokens", "completion_tokens", "total_tokens", "prompt_cache_hit_tokens", "prompt_cache_miss_tokens", "cost_unavailable", "cache_write_tokens", "cache_write_5m_tokens", "cache_write_1h_tokens")
                .associateWith { usageJson?.opt(it) }, usageJson?.optJSONObject("prompt_tokens_details")?.opt("cached_tokens"))
            val choice = responseJson.optJSONArray("choices")?.optJSONObject(0)
            val message = choice?.optJSONObject("message")
            finishReason = choice?.optString("finish_reason").orEmpty()
            val parsed = AiRequestPolicy.reply(message?.optString("content"), message?.optString("reasoning_content"), finishReason)
            reasoningPresent = parsed.reasoningPresent
            // 显式开/关的响应不能代表 follow 模式的默认行为，也不从错误/空响应学习。
            if (!plan.controlled && (parsed.text != null || parsed.reasoningPresent)) {
                reasoningEvidence.record(cfg.aiBaseUrl, plan.model, parsed.reasoningPresent, System.currentTimeMillis())
            }
            CompletionResult(code, parsed.text, parsed.problem)
        } catch (_: Throwable) {
            CompletionResult(-1)
        } finally {
            con.disconnect()
            val costSummary = AiBudgetPolicy.afterRequest(cfg,ticket,usage.takeIf { it.prompt != null || it.completion != null || it.total != null },resultCode)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            com.miaomiao.assistant.util.DecisionLog.event("ai", label, phase, "HTTP_$resultCode", elapsedMs, usage.total ?: 0)
            // 不写密钥、完整 URL/query、服务错误正文或推理原文。
            HistoryLog.add("AI请求[$label]：阶段=$phase；服务=$host；模型=${plan.model.replace(Regex("[\\r\\n]"), " ").take(80)}；思考控制=${plan.thinkingLabel}；返回推理字段=${if (reasoningPresent) "有" else "无"}；预算依据=${plan.evidenceLabel}；输出额度=${plan.parameters["max_tokens"] ?: "服务默认"}；采样=${if (plan.parameters.containsKey("temperature")) "启用" else "未传"}；${usage.summary()}；$costSummary；耗时=${elapsedMs}ms；HTTP=$resultCode；结束=${finishReason.take(24)}")
        }
    }

    // COMMON-END: reply.direct-transport
    private fun comparisonText(text: String): String = text.replace(nonWord, "").lowercase(Locale.ROOT)

    private fun logFailure(result: CompletionResult) {
        val status = if (result.code > 0) "；HTTP=${result.code}" else ""
        HistoryLog.add("AI回复失败：${AiFailurePolicy.reason(result.code, result.problem)}$status")
    }
}
