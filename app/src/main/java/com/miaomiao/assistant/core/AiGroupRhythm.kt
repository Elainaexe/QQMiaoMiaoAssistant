package com.miaomiao.assistant.core

import kotlin.math.ceil

/** 当前一屏可见来信的聚合参考，不是个人画像，也不把页面采样次数当作群消息频率。 */
object AiGroupRhythm {
    data class Snapshot(val samples: Int, val textSamples: Int, val medianChars: Int, val p90Chars: Int,
                        val periodRate: Double, val commaRate: Double, val mediaRate: Double)

    fun snapshot(incoming: List<String>): Snapshot? {
        val samples = incoming.takeLast(12).map(AiGroupParticipation::body).filter { ChatMemoryPolicy.safeText(it) }
        val media = Regex("^(?:表情)?\\[(?:图片|表情|动画表情|视频|语音|文件)(?:[:：][^\\]]*)?\\]$")
        val texts = samples.filterNot { media.matches(it.trim()) }
        // 同一屏太少时不作推断；不跨次拼接，避免同一个气泡被反复计数。
        if (samples.size < 4 || texts.size < 3) return null
        val lengths = texts.map(AiRegisterPolicy::chars).sorted()
        return Snapshot(samples.size, texts.size, lengths[(lengths.size - 1) / 2],
            lengths[ceil(lengths.size * 0.9).toInt() - 1],
            texts.count { AiRegisterPolicy.terminalKind(it) == AiRegisterPolicy.TerminalKind.PERIOD }.toDouble() / texts.size,
            texts.count { AiRegisterPolicy.commas(it) > 0 }.toDouble() / texts.size,
            (samples.size - texts.size).toDouble() / samples.size)
    }

    fun instruction(snapshot: Snapshot): String = buildString {
        append("当前可见群来信的整体节奏参考：${snapshot.samples} 个气泡，其中 ${snapshot.textSamples} 条文字，字数中位 ${snapshot.medianChars}，P90 ${snapshot.p90Chars}。")
        append("这只是这一屏，不代表过去半小时的活跃度，也不是任何成员的个人习惯、年龄或身份；群名同样不能推断这些信息。")
        if (snapshot.medianChars <= 10) append("大家在随口接话，普通分享接一个贴切反应即可，不做评测和总结。角色人格用一个紧凑的角色反差，不丢所选人格。")
        if (snapshot.periodRate <= 0.25) append("普通收尾可省略句号，有意义的问号和感叹号照常保留。")
        append("这屏文字约 ${(snapshot.commaRate * 100).toInt()}% 使用逗号；不把多个独立意思串成书面语，短句可以直接收住，不为了模仿而机械删标点。")
        if (snapshot.mediaRate > 0) append("部分来信只有媒体占位，没看到画面；不据此判断谁在晒什么，也不描述或评价看不到的图。")
    }
}

/** 只缓存聚合值；一次页面采样覆盖上次，不保留气泡正文。 */
class AiGroupRhythmCache {
    private data class Entry(val snapshot: AiGroupRhythm.Snapshot, val at: Long)
    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized fun update(chat: String, snapshot: AiGroupRhythm.Snapshot?, now: Long) {
        if (snapshot == null) entries.remove(chat) else entries[chat] = Entry(snapshot, now)
        entries.entries.removeAll { now - it.value.at !in 0..MAX_AGE_MS }
        while (entries.size > 50) entries.remove(entries.keys.first())
    }

    @Synchronized fun get(chat: String, now: Long): AiGroupRhythm.Snapshot? =
        entries[chat]?.takeIf { now - it.at in 0..MAX_AGE_MS }?.snapshot

    @Synchronized fun remove(chat: String) { entries.remove(chat) }
    @Synchronized fun clear() { entries.clear() }

    companion object { const val MAX_AGE_MS = 30_000L }
}
