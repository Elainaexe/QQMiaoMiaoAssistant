package com.miaomiao.assistant.core

import kotlin.random.Random

/** Plan once per observed incoming turn; split only at natural, unquoted boundaries. */
object AiBubblePolicy {
    const val MAX_BUBBLES = 7 // Up to five observed incoming messages, plus two.

    data class Plan(val enabled: Boolean, val incomingCount: Int, val targetCount: Int, val flexible: Boolean = false)

    fun normalizeLimit(value: Int): Int = value.coerceIn(2, MAX_BUBBLES)

    fun plan(enabled: Boolean, incomingCount: Int, roll: Int = Random.nextInt(100),
             maxBubbles: Int = MAX_BUBBLES): Plan {
        require(roll in 0..99)
        val observed = incomingCount.coerceIn(1, 5)
        val offset = when (roll) { in 0..59 -> 1; in 60..89 -> -1; else -> 2 }
        return Plan(enabled, observed, if (enabled) (observed + offset).coerceIn(1, normalizeLimit(maxBubbles)) else 1)
    }

    private val detailed = Regex("详细|展开|步骤|教程|解释|分析|比较|对比|代码|证明|计算|列出|总结|写一|写个|写段|实现|示例|排查|生成|为什么|怎么|如何|\\b(?:code|explain|steps|compare|summarize)\\b", RegexOption.IGNORE_CASE)

    /** Group replies use content and observed activity to bound bubbles without padding. */
    fun replyPlan(multiBubble: Boolean, incomingCount: Int, interjecting: Boolean,
                  roll: Int = Random.nextInt(100), maxBubbles: Int = MAX_BUBBLES,
                  group: Boolean = false, incoming: String = "", busy: Boolean = false): Plan {
        val base = plan(multiBubble && !interjecting, incomingCount, roll, maxBubbles)
        if (!group) return base
        val contentRequest = incoming.length >= 80 || detailed.containsMatchIn(incoming)
        val cap = when {
            !base.enabled -> 1
            contentRequest -> if (busy) 2 else 3
            busy || incomingCount <= 1 -> 1
            else -> 2
        }
        return base.copy(targetCount = minOf(base.targetCount, cap), flexible = true)
    }

    fun instruction(plan: Plan): String = if (!plan.enabled || plan.targetCount == 1) {
        "本轮气泡计划：只回一条可直接发送的聊天正文，普通闲聊不换行，不加气泡序号或说明。代码、链接和必要的列表格式保留在同一条内。" +
            if (plan.flexible) "接住当前这句话，回答完就停，不额外补追问或重复总结。必要答案仍要完整。" else ""
    } else if (plan.flexible) {
        "本轮群聊最多回复 ${plan.targetCount} 条气泡，有几层必要内容就说几条，每条独占一行。" +
            "短回应一条就够，回答完就停；不为凑数量补追问、总结、重复立场或另起话题。" +
            "保留必要的解释、步骤与事实，不省略关键答案；链接、引用和代码保持完整，不加气泡编号。"
    } else {
        "本轮实际读到 ${plan.incomingCount} 条来信，目标回复 ${plan.targetCount} 条气泡。" +
            "直接写出 ${plan.targetCount} 条自然、各有内容的聊天短句，每条独占一行，换行就是下一条气泡，不加序号、标签或说明。" +
            "各条合起来回答本轮来信，最后一条来信的修正或取消优先；不能为了凑数复读、灌水或编造事实。" +
            "字数目标按每条气泡理解，不把所有回复挤成一条；内容确实不足时允许少一条，链接、引用和代码保持完整。"
    }

    /** Preserve model-authored bubble boundaries through generation and review. */
    fun clean(answer: String, plan: Plan): String = if (protected(answer)) {
        answer.replace("\r\n", "\n").replace('\r', '\n').trim()
    } else if (!plan.enabled || plan.targetCount == 1) {
        AiConversationPolicy.cleanReply(answer)
    } else {
        answer.replace("\r\n", "\n").replace('\r', '\n').lineSequence()
            .map { it.replace(Regex("[^\\S\\n]+"), " ").trim() }
            .filter { it.isNotEmpty() }.joinToString("\n")
    }

    fun countIssue(answer: String, plan: Plan): String? {
        if (plan.flexible || !plan.enabled || plan.targetCount == 1 || protected(answer)) return null
        val actual = split(answer, true, plan.targetCount).size
        return if (actual == plan.targetCount) null else
            "按本轮气泡计划重排为 ${plan.targetCount} 条独立短消息，每条独占一行；当前只能分出 $actual 条。保留必要信息，不复读、不凑字、不添加序号。"
    }

    private fun protected(answer: String) = Regex("https?://|www\\.|`|(?:^|\\n)\\s*\\d+[.)、]").containsMatchIn(answer)

    data class Continuation(
        val incoming: String,
        val previousReply: String,
        val requiresMultiBubble: Boolean = true,
        val addressedToMe: Boolean = false,
        val sender: String? = null,
        val group: Boolean = false,
        val verifiedMentionAt: Long? = null,
        val selectedAt: Long? = null
    ) {
        /** Written only by the pre-click evidence check; never implies that a send was retried. */
        @Volatile var blockReason: String? = null
        @Volatile private var pinnedUnreadableFailures: Int = 0

        @Synchronized fun pinnedUnreadableRetryCount(): Int = pinnedUnreadableFailures

        @Synchronized fun clearPinnedUnreadableRetries() { pinnedUnreadableFailures = 0 }

        fun pinned(now: Long) = group && addressedToMe && !sender.isNullOrBlank() &&
            previousReply.isEmpty() && verifiedMentionAt != null && now - verifiedMentionAt in 0..15_000L

        @Synchronized fun retryDelay(reason: String, retries: Int, beforeFill: Boolean): Long? {
            if (reason.startsWith("INCOMING_UNREADABLE") && pinned(System.currentTimeMillis())) {
                val attempt = pinnedUnreadableFailures
                pinnedUnreadableFailures++
                return listOf(400L, 800L, 1600L).getOrNull(attempt)
            }
            return if (beforeFill) beforeFillRetry(reason, retries) else evidenceRetryDelay(reason, retries)
        }
    }

    /** Only before writing a draft: a transient QQ page transition may settle on its own. */
    fun beforeFillRetry(reason: String, retries: Int): Long? = when (reason) {
        "当前已不是聊天页", "无法确认当前会话标题" -> if (retries in 0..1) 450L else null
        else -> evidenceRetryDelay(reason, retries)
    }

    fun evidenceRetryDelay(reason: String, retries: Int): Long? {
        if (!reason.startsWith("INCOMING_UNREADABLE") && !reason.startsWith("PREVIOUS_REPLY_UNREADABLE")) return null
        return when (retries) { in 0..2 -> 500L; 3 -> 1000L; else -> null }
    }

    /** The first merged reply checks incoming evidence without requiring multi-bubble mode. */
    fun settingsBlockReason(personaChanged: Boolean, aiEnabled: Boolean, replyMode: Int,
                            multiBubble: Boolean, continuation: Continuation?): String? = when {
        personaChanged -> "PERSONA_CHANGED：回复人格已改变"
        !aiEnabled -> "AI_DISABLED：AI 回复已关闭"
        !ReplyModePolicy.usesAi(replyMode) -> "REPLY_MODE_CHANGED：回复模式已改变"
        continuation?.requiresMultiBubble == true && !multiBubble -> "MULTI_BUBBLE_DISABLED：多气泡续发已关闭"
        else -> null
    }
    fun continuationBlockReason(expected: Continuation, latestIncoming: String?, visibleOutgoing: List<String>): String? {
        fun normalized(value: String) = value.trim().replace(Regex("\\s+"), " ")
        if (latestIncoming == null)
            return "INCOMING_UNREADABLE：暂时读不到对方最新来信"
        if (normalized(latestIncoming) != normalized(expected.incoming))
            return "INCOMING_CHANGED：确认读到不同的左侧来信，停止旧回复并等待下一轮"
        if (expected.previousReply.isNotEmpty() && visibleOutgoing.none { normalized(it) == normalized(expected.previousReply) })
            return "PREVIOUS_REPLY_UNREADABLE：暂未回读到上一条已点击发送的气泡，不重发首条"
        return null
    }
    fun split(answer: String, enabled: Boolean, targetCount: Int = 2): List<String> {
        val target = targetCount.coerceIn(1, MAX_BUBBLES)
        if (!enabled || target == 1 || protected(answer))
            return listOf(answer)
        val closing = mapOf('（' to '）', '(' to ')', '「' to '」', '『' to '』', '“' to '”', '‘' to '’', '[' to ']')
        val stack = ArrayDeque<Char>()
        var quoted = false
        val lines = mutableListOf<Int>()
        val sentences = mutableListOf<Int>()
        val clauses = mutableListOf<Int>()
        answer.forEachIndexed { index, c ->
            if (c == '"') quoted = !quoted
            closing[c]?.let { stack.addLast(it) }
            if (stack.lastOrNull() == c) stack.removeLast()
            if (!quoted && stack.isEmpty() && index < answer.lastIndex) {
                when {
                    c == '\n' -> lines += index + 1
                    c in "。！？!?；;" && answer[index + 1] !in "。！？!?；;…" -> sentences += index + 1
                    c in "，," -> clauses += index + 1
                }
            }
        }
        if (stack.isNotEmpty() || quoted) return listOf(answer)
        val cuts = mutableListOf(0, answer.length)
        fun meaningfulChars(start: Int, end: Int): Int = answer.substring(start, end).trim().let {
            it.codePointCount(0, it.length)
        }
        // Prefer explicit model-authored lines, then sentences, then substantial clauses.
        for ((boundaries, minimum) in listOf(lines to 1, sentences to 2, clauses to 4)) {
            while (cuts.size - 1 < target) {
                val candidate = boundaries.filter { boundary ->
                    if (boundary in cuts) false else {
                        val left = cuts.last { it < boundary }
                        val right = cuts.first { it > boundary }
                        meaningfulChars(left, boundary) >= minimum && meaningfulChars(boundary, right) >= minimum
                    }
                }.maxByOrNull { boundary ->
                    minOf(boundary - cuts.last { it < boundary }, cuts.first { it > boundary } - boundary)
                } ?: break
                cuts += candidate
                cuts.sort()
            }
        }
        return cuts.zipWithNext { start, end -> answer.substring(start, end).trim() }
            .filter { it.isNotEmpty() }.ifEmpty { listOf(answer) }
    }
}
