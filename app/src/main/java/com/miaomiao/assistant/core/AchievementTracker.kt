package com.miaomiao.assistant.core

import android.content.Context
import android.widget.Toast
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

object AchievementTracker {
    private const val CHECKPOINT_INTERVAL_MS = 60_000L
    private const val TAP_WINDOW_MS = 10_000L
    private var processInitialized = false
    private var lastCorruptJsonHash: Int? = null

    internal data class Data(
        val stats: AchievementStats,
        val unlocked: Map<String, Long>,
        val valid: Boolean = true,
        val individualStats: Map<String, AchievementStats> = emptyMap()
    )

    @Synchronized
    fun onAppOpened(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        if (!processInitialized) {
            recoverPreviousRun(cfg)
        }
        update(cfg, now) { data ->
            advanceDay(data.stats, now).copy(
                firstOpenAt = data.stats.firstOpenAt.takeIf { it > 0L } ?: now,
                miaoKaomojiSeen = data.stats.miaoKaomojiSeen || cfg.customEmojis.any { it.contains("喵喵喵") }
            ).let { data.copy(stats = it) }
        }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun startRun(
        context: Context,
        cfg: AppConfig,
        now: Long = System.currentTimeMillis(),
        forceNew: Boolean = false
    ) {
        if (!processInitialized) recoverPreviousRun(cfg)
        update(cfg, now) { data ->
            val old = advanceDay(data.stats, now)
            // 服务重连会重复调用这里，但首页主动再次启动代表新的一轮。
            // forceNew 时先收起遗留的运行标记，避免旧标记让新一轮被静默忽略。
            if (!forceNew && old.runStartedAt > 0L) return@update data.copy(stats = old)
            val base = if (forceNew) finalizeOpenRunStats(old, now) else old
            data.copy(stats = base.copy(
                startCount = base.startCount + 1,
                runStartedAt = now,
                lastCheckpointAt = now,
                streakDays = when {
                    base.lastActiveDay == localEpochDay(now) -> base.streakDays.coerceAtLeast(1)
                    base.lastActiveDay == localEpochDay(now) - 1L -> base.streakDays + 1
                    else -> 1
                },
                lastActiveDay = localEpochDay(now),
                sessionReplies = 0,
                todayKey = localEpochDay(now)
            ))
        }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun stopRun(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { data ->
            data.copy(stats = finalizeOpenRunStats(data.stats, now))
        }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun checkpoint(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis(), force: Boolean = false) {
        val old = read(cfg)
        if (!old.valid) return
        val updated = updateData(old, now) { data ->
            val stats = data.stats
            val from = stats.lastCheckpointAt.takeIf { it > 0L } ?: stats.runStartedAt
            val elapsed = (now - from).coerceAtLeast(0L)
            if (stats.runStartedAt > 0L && (force || elapsed >= CHECKPOINT_INTERVAL_MS))
                data.copy(stats = stats.copy(totalRunMs = stats.totalRunMs + elapsed, lastCheckpointAt = now))
            else data
        }
        if (updated != old) write(cfg, updated)
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordReply(
        context: Context,
        cfg: AppConfig,
        source: ReplySource,
        personaName: String,
        polite: Boolean = false,
        now: Long = System.currentTimeMillis()
    ) {
        if (source != ReplySource.RULE && source != ReplySource.AI) return
        update(cfg, now) { data ->
            val old = advanceDay(data.stats, now)
            val day = localEpochDay(now)
            val isAi = source == ReplySource.AI
            val profile = PersonaCatalog.find(personaName)?.takeIf { it.id != "custom" }
            val personas = if (profile != null) {
                old.personasUsed + profile.name
            } else old.personasUsed
            val sessionReplies = old.sessionReplies + if (old.runStartedAt > 0L) 1 else 0
            data.copy(stats = old.copy(
                totalReplies = old.totalReplies + 1,
                ruleReplies = old.ruleReplies + if (source == ReplySource.RULE) 1 else 0,
                aiReplies = old.aiReplies + if (isAi) 1 else 0,
                sessionReplies = sessionReplies,
                burstMax = maxOf(old.burstMax, sessionReplies),
                politeReplies = old.politeReplies + if (polite) 1 else 0,
                personasUsed = personas,
                todayKey = day,
                todayReplies = old.todayReplies + 1
            ))
        }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordTakeover(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { it.copy(stats = it.stats.copy(takeoverCount = it.stats.takeoverCount + 1)) }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordNightBlocked(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { it.copy(stats = it.stats.copy(nightBlocked = it.stats.nightBlocked + 1)) }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordNamedState(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        if (cfg.assistantName.isNotBlank()) recordNamed(context, cfg, now)
    }

    @Synchronized
    fun recordMiaoKaomojiState(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        if (cfg.customEmojis.any { it.contains("喵喵喵") }) {
            update(cfg, now) { it.copy(stats = it.stats.copy(miaoKaomojiSeen = true)) }
            refresh(context, cfg, now = now)
        }
    }

    @Synchronized
    fun recordSelfHeal(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { it.copy(stats = it.stats.copy(selfHealCount = it.stats.selfHealCount + 1)) }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordAwayStage(context: Context, cfg: AppConfig, stage: Int, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { it.copy(stats = it.stats.copy(awayStage = maxOf(it.stats.awayStage, stage.coerceIn(0, 4)))) }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordFloatingTap(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { data ->
            val taps = (data.stats.ballTapTimes + now).filter { now - it in 0..TAP_WINDOW_MS }
            data.copy(stats = data.stats.copy(ballTapTimes = taps))
        }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordPageOpened(context: Context, cfg: AppConfig, pageIndex: Int, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { data ->
            val stats = data.stats
            val isNightVisit = Calendar.getInstance().apply { timeInMillis = now }
                .let { it.get(Calendar.HOUR_OF_DAY) == 3 }
            data.copy(stats = stats.copy(
                pagesVisited = if (pageIndex in 1..8) stats.pagesVisited + pageIndex.toString() else stats.pagesVisited,
                nightVisitor = stats.nightVisitor || isNightVisit,
                miaoKaomojiSeen = stats.miaoKaomojiSeen || cfg.customEmojis.any { it.contains("喵喵喵") }
            ))
        }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordNamed(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { it.copy(stats = it.stats.copy(namedOnce = true)) }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordLauncherEntry(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        update(cfg, now) { it.copy(stats = it.stats.copy(fromLauncher = true)) }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun recordGenshinLaunch(context: Context, cfg: AppConfig, now: Long = System.currentTimeMillis()) {
        // 前台检测每秒运行一次；已经记录过就不重复写配置和刷新整面成就墙。
        val data = read(cfg)
        if (data.stats.genshinLaunched && data.individualStats["genshin_start"]?.genshinLaunched != false) return
        update(cfg, now) { it.copy(stats = it.stats.copy(genshinLaunched = true)) }
        refresh(context, cfg, now = now)
    }

    @Synchronized
    fun refresh(
        context: Context,
        cfg: AppConfig,
        permissionsReady: Boolean = false,
        now: Long = System.currentTimeMillis()
    ): Map<String, Long> {
        val data = read(cfg)
        if (!data.valid) return emptyMap()
        fun refreshStats(stats: AchievementStats) = advanceDay(stats, now).copy(
            ballTapTimes = stats.ballTapTimes.filter { now - it in 0..TAP_WINDOW_MS },
            miaoKaomojiSeen = stats.miaoKaomojiSeen || cfg.customEmojis.any { it.contains("喵喵喵") }
        )
        val stored = refreshStats(data.stats)
        val storedIndividual = data.individualStats.mapValues { refreshStats(it.value) }
        val currentStats = effectiveStats(stored, now)
        val inputs = AchievementInputs(
            customKaomojiCount = cfg.customEmojis.size,
            replyRulesCount = AchievementCatalog.customReplyRuleCount(cfg.replyRules),
            whitelistGroups = cfg.aiGroupWhitelist.size,
            aiConfigured = AiReply.ready(cfg),
            permissionsReady = permissionsReady,
            todayUnlockedCount = data.unlocked.values.count { localEpochDay(it) == localEpochDay(now) },
            hiddenUnlockedCount = data.unlocked.keys.count { id ->
                id != "all_hidden" && AchievementCatalog.all.any { it.id == id && it.hidden }
            },
            nowMs = now
        )
        val newUnlocks = AchievementCatalog.newlyEligible(currentStats, inputs, data.unlocked.keys,
            storedIndividual.mapValues { effectiveStats(it.value, now) })
        val unlocked = data.unlocked.toMutableMap()
        newUnlocks.forEach { unlocked[it.id] = now }
        if (stored != data.stats || storedIndividual != data.individualStats || newUnlocks.isNotEmpty()) {
            write(cfg, data.copy(stats = stored, unlocked = unlocked, individualStats = storedIndividual))
        }
        val hadHiddenBefore = data.unlocked.keys.any { id ->
            AchievementCatalog.all.any { it.id == id && it.hidden }
        }
        newUnlocks.forEach { achievement ->
            if (achievement.hidden) {
                // 成就解锁是关键行为，不能跟随调试日志开关被丢掉；隐藏内容仍只记内部 id。
                HistoryLog.add("隐藏成就已点亮：${achievement.id}")
            } else {
                HistoryLog.add("成就已点亮：${achievement.name}")
            }
        }
        if (cfg.achievementToastEnabled && newUnlocks.isNotEmpty()) {
            val visible = newUnlocks.filterNot { it.hidden }
            val hidden = newUnlocks.filter { it.hidden }
            val messages = buildList {
                if (visible.isNotEmpty()) add("喵！点亮了 ${visible.size} 个成就：${visible.joinToString("、") { it.name }}")
                hidden.forEachIndexed { index, achievement ->
                    if (!hadHiddenBefore && index == 0) add("成就墙被点亮了喵！")
                    // 第一个隐藏成就也要显示它自己的解锁文案，不能被“成就墙被点亮”吞掉。
                    add(achievement.unlockedMessage(cfg.assistantName))
                }
            }
            if (messages.isNotEmpty()) {
                val text = messages.joinToString("\n")
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
                }
            }
        }
        return unlocked
    }

    @Synchronized
    fun stats(cfg: AppConfig, now: Long = System.currentTimeMillis()): AchievementStats {
        val data = read(cfg)
        if (!data.valid) return AchievementStats()
        return effectiveStats(data.stats, now)
    }

    private fun effectiveStats(stats: AchievementStats, now: Long): AchievementStats {
        if (stats.runStartedAt <= 0L) return stats
        val from = stats.lastCheckpointAt.takeIf { it > 0L } ?: stats.runStartedAt
        return stats.copy(totalRunMs = stats.totalRunMs + (now - from).coerceAtLeast(0L))
    }

    @Synchronized
    fun unlocked(cfg: AppConfig): Map<String, Long> = read(cfg).let { if (it.valid) it.unlocked else emptyMap() }

    @Synchronized
    fun reset(cfg: AppConfig) {
        cfg.achievementDataJson = emptyDataJson()
    }

    @Synchronized
    fun reset(cfg: AppConfig, achievementId: String, now: Long = System.currentTimeMillis()): Boolean {
        val old = read(cfg)
        if (!old.valid || AchievementCatalog.all.none { it.id == achievementId }) return false
        write(cfg, resetAchievement(old, achievementId, now))
        return true
    }

    /** Independent counters let one achievement start over without erasing shared lifetime totals. */
    internal fun resetAchievement(data: Data, achievementId: String, now: Long): Data {
        if (!data.valid || AchievementCatalog.all.none { it.id == achievementId }) return data
        val running = data.stats.runStartedAt > 0L
        val fresh = AchievementStats(
            firstOpenAt = if (achievementId == "zero_for_week") now else 0L,
            runStartedAt = if (running) now else 0L,
            lastCheckpointAt = if (running) now else 0L,
            todayKey = localEpochDay(now)
        )
        return data.copy(
            unlocked = data.unlocked - achievementId,
            individualStats = data.individualStats + (achievementId to fresh)
        )
    }

    @Synchronized
    fun individualStats(cfg: AppConfig, now: Long = System.currentTimeMillis()): Map<String, AchievementStats> =
        read(cfg).let { data ->
            if (data.valid) data.individualStats.mapValues { effectiveStats(it.value, now) } else emptyMap()
        }

    private fun inputs(cfg: AppConfig, permissionsReady: Boolean = false, now: Long = System.currentTimeMillis()) = AchievementInputs(
        customKaomojiCount = cfg.customEmojis.size,
        replyRulesCount = AchievementCatalog.customReplyRuleCount(cfg.replyRules),
        whitelistGroups = cfg.aiGroupWhitelist.size,
        aiConfigured = AiReply.ready(cfg),
        permissionsReady = permissionsReady,
        nowMs = now
    )

    private fun update(cfg: AppConfig, now: Long, transform: (Data) -> Data) {
        val old = read(cfg)
        if (!old.valid) return
        write(cfg, updateData(old, now, transform))
    }

    internal fun updateData(old: Data, now: Long, transform: (Data) -> Data): Data {
        if (!old.valid) return old
        val updated = transform(old.copy(stats = advanceDay(old.stats, now)))
        val individual = old.individualStats.mapValues { (_, stats) ->
            transform(Data(advanceDay(stats, now), old.unlocked)).stats
        }
        return updated.copy(individualStats = individual)
    }

    private fun recoverPreviousRun(cfg: AppConfig) {
        processInitialized = true
        val old = read(cfg)
        if (!old.valid) return
        val recovered = recoverPreviousRunStats(old.stats)
        val individual = old.individualStats.mapValues { recoverPreviousRunStats(it.value) }
        if (recovered != old.stats || individual != old.individualStats)
            write(cfg, old.copy(stats = recovered, individualStats = individual))
    }

    /**
     * Checkpoints already move elapsed time into totalRunMs. After a process death,
     * only clear the open run marker; adding runStartedAt..lastCheckpointAt again
     * would double-count every interval that had already been checkpointed.
     */
    internal fun recoverPreviousRunStats(stats: AchievementStats): AchievementStats =
        if (stats.runStartedAt <= 0L) stats else stats.copy(
            burstMax = maxOf(stats.burstMax, stats.sessionReplies),
            runStartedAt = 0L,
            lastCheckpointAt = 0L,
            sessionReplies = 0
        )

    /** Close a run while preserving the time since its last checkpoint. */
    internal fun finalizeOpenRunStats(stats: AchievementStats, now: Long): AchievementStats {
        if (stats.runStartedAt <= 0L) return stats
        val from = stats.lastCheckpointAt.takeIf { it > 0L } ?: stats.runStartedAt
        val elapsed = (now - from).coerceAtLeast(0L)
        return stats.copy(
            totalRunMs = stats.totalRunMs + elapsed,
            runStartedAt = 0L,
            lastCheckpointAt = 0L,
            burstMax = maxOf(stats.burstMax, stats.sessionReplies),
            sessionReplies = 0
        )
    }

    private fun read(cfg: AppConfig): Data = runCatching {
        val root = JSONObject(cfg.achievementDataJson)
        val statsObject = root.optJSONObject("stats") ?: JSONObject()
        val unlockedObject = root.optJSONObject("unlocked") ?: JSONObject()
        val unlocked = unlockedObject.keys().asSequence().mapNotNull { id ->
            if (AchievementCatalog.all.any { it.id == id }) id to unlockedObject.optLong(id).takeIf { it > 0L }
            else null
        }.mapNotNull { (id, at) -> at?.let { id to it } }.toMap()
        val individualObject = statsObject.optJSONObject("individualStats") ?: JSONObject()
        val individual = individualObject.keys().asSequence().mapNotNull { id ->
            if (AchievementCatalog.all.none { it.id == id }) return@mapNotNull null
            individualObject.optJSONObject(id)?.let { id to readStats(it) }
        }.toMap()
        Data(readStats(statsObject), unlocked, individualStats = individual)
    }.getOrElse {
        val hash = cfg.achievementDataJson.hashCode()
        if (lastCorruptJsonHash != hash) {
            lastCorruptJsonHash = hash
            HistoryLog.debug("成就数据解析失败，已跳过本次刷新")
        }
        Data(AchievementStats(), emptyMap(), valid = false)
    }

    internal fun advanceDay(stats: AchievementStats, now: Long): AchievementStats {
        val day = localEpochDay(now)
        if (stats.todayKey == day) return stats
        val runningMs = if (stats.runStartedAt > 0L) {
            stats.totalRunMs + (now - (stats.lastCheckpointAt.takeIf { it > 0L } ?: stats.runStartedAt)).coerceAtLeast(0L)
        } else stats.totalRunMs
        val quiet = stats.todayKey == day - 1L && stats.todayReplies == 0 &&
            runningMs >= 24 * AchievementCatalog.HOUR_MS
        val active = stats.runStartedAt > 0L
        val streak = if (active) when {
            stats.lastActiveDay == day -> stats.streakDays.coerceAtLeast(1)
            stats.lastActiveDay == day - 1L -> stats.streakDays + 1
            else -> 1
        } else {
            stats.streakDays
        }
        return stats.copy(
            todayKey = day,
            todayReplies = if (stats.todayKey == day) stats.todayReplies else 0,
            streakDays = streak,
            lastActiveDay = if (active) day else stats.lastActiveDay,
            quietDayQualified = stats.quietDayQualified || quiet
        )
    }

    private fun write(cfg: AppConfig, data: Data) {
        cfg.achievementDataJson = JSONObject()
            .put("stats", statsJson(data.stats).put("individualStats", JSONObject().apply {
                data.individualStats.forEach { (id, stats) -> put(id, statsJson(stats)) }
            }))
            .put("unlocked", JSONObject().apply { data.unlocked.forEach { (id, at) -> put(id, at) } })
            .toString()
    }

    private fun statsJson(stats: AchievementStats): JSONObject = JSONObject()
        .put("firstOpenAt", stats.firstOpenAt)
        .put("startCount", stats.startCount)
        .put("totalRunMs", stats.totalRunMs)
        .put("runStartedAt", stats.runStartedAt)
        .put("lastCheckpointAt", stats.lastCheckpointAt)
        .put("streakDays", stats.streakDays)
        .put("lastActiveDay", stats.lastActiveDay)
        .put("totalReplies", stats.totalReplies)
        .put("ruleReplies", stats.ruleReplies)
        .put("aiReplies", stats.aiReplies)
        .put("sessionReplies", stats.sessionReplies)
        .put("burstMax", stats.burstMax)
        .put("takeoverCount", stats.takeoverCount)
        .put("selfHealCount", stats.selfHealCount)
        .put("awayStage", stats.awayStage)
        .put("nightBlocked", stats.nightBlocked)
        .put("politeReplies", stats.politeReplies)
        .put("nightVisitor", stats.nightVisitor)
        .put("personasUsed", JSONArray(stats.personasUsed.toList()))
        .put("pagesVisited", JSONArray(stats.pagesVisited.toList()))
        .put("ballTapTimes", JSONArray(stats.ballTapTimes))
        .put("namedOnce", stats.namedOnce)
        .put("miaoKaomojiSeen", stats.miaoKaomojiSeen)
        .put("genshinLaunched", stats.genshinLaunched)
        .put("fromLauncher", stats.fromLauncher)
        .put("todayKey", stats.todayKey)
        .put("todayReplies", stats.todayReplies)
        .put("quietDayQualified", stats.quietDayQualified)

    private fun readStats(o: JSONObject) = AchievementStats(
        firstOpenAt = o.optLong("firstOpenAt"),
        startCount = o.optInt("startCount"),
        totalRunMs = o.optLong("totalRunMs"),
        runStartedAt = o.optLong("runStartedAt"),
        lastCheckpointAt = o.optLong("lastCheckpointAt"),
        streakDays = o.optInt("streakDays"),
        lastActiveDay = o.optLong("lastActiveDay", -1L),
        totalReplies = o.optInt("totalReplies"),
        ruleReplies = o.optInt("ruleReplies"),
        aiReplies = o.optInt("aiReplies"),
        sessionReplies = o.optInt("sessionReplies"),
        burstMax = o.optInt("burstMax"),
        takeoverCount = o.optInt("takeoverCount"),
        selfHealCount = o.optInt("selfHealCount"),
        awayStage = o.optInt("awayStage"),
        nightBlocked = o.optInt("nightBlocked"),
        politeReplies = o.optInt("politeReplies"),
        nightVisitor = o.optBoolean("nightVisitor"),
        personasUsed = readStrings(o.optJSONArray("personasUsed")),
        pagesVisited = readStrings(o.optJSONArray("pagesVisited")),
        ballTapTimes = readLongs(o.optJSONArray("ballTapTimes")),
        namedOnce = o.optBoolean("namedOnce"),
        miaoKaomojiSeen = o.optBoolean("miaoKaomojiSeen"),
        genshinLaunched = o.optBoolean("genshinLaunched"),
        fromLauncher = o.optBoolean("fromLauncher"),
        todayKey = o.optLong("todayKey", -1L),
        todayReplies = o.optInt("todayReplies"),
        quietDayQualified = o.optBoolean("quietDayQualified")
    )

    private fun readStrings(array: JSONArray?): Set<String> = array?.let { a ->
        (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.toSet()
    } ?: emptySet()

    private fun readLongs(array: JSONArray?): List<Long> = array?.let { a ->
        (0 until a.length()).map { a.optLong(it) }.filter { it > 0L }
    } ?: emptyList()

    private fun localEpochDay(now: Long): Long {
        val local = Calendar.getInstance().apply { timeInMillis = now }
        return GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis / 86_400_000L
    }

    private fun emptyDataJson(): String = """{"stats":{},"unlocked":{}}"""
}
