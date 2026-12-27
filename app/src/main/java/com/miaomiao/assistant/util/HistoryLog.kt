package com.miaomiao.assistant.util

import android.content.Context
import com.miaomiao.assistant.config.AppConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.collections.ArrayDeque

/**
 * 处理历史日志：进程内环形缓冲（最多 MAX 条），同时落盘到应用私有目录的小文件，
 * 方便排查"为什么没回 / 为什么误回"。
 *
 * - 内存部分供设置页的"处理历史"弹窗读取；
 * - 文件部分在重启后会自动加载最近 MAX 条回内存，并可用 adb 拉到本地查看。
 */
object HistoryLog {

    private const val MAX = HistoryLogPolicy.MEMORY_ENTRIES
    private const val LOG_FILE = "miaomiao.log"
    private const val MAX_FILE_BYTES = HistoryLogPolicy.FILE_HIGH_BYTES

    private val entries = ArrayDeque<String>()
    private val receipts = HistoryReceiptPolicy()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private var ctx: Context? = null
    /** 落盘单独走一条守护线程，避免每行日志都在无障碍主线程做文件 append / 滚动裁剪。 */
    private val fileWriter = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "miaomiao-log-writer").apply { isDaemon = true }
    }

    /** 诊断日志开关：由 AppConfig.debugLogs 同步；关闭时 debug() 直接丢弃，保持历史干净 */
    @Volatile
    private var debugEnabled = false

    fun setDebugEnabled(v: Boolean) {
        debugEnabled = v
    }

    fun isDebugEnabled(): Boolean = debugEnabled

    @Synchronized
    fun init(context: Context) {
        if (ctx != null) return
        val app = context.applicationContext
        ctx = app
        debugEnabled = runCatching { AppConfig(app).debugLogs }.getOrDefault(false)
        DecisionLog.init(app)
        loadIntoMemory()
        notice("构建信息：版本=${com.miaomiao.assistant.BuildConfig.VERSION_NAME}；类型=${if (com.miaomiao.assistant.BuildConfig.DEBUG) "测试构建" else "正式构建"}；构建时间=${com.miaomiao.assistant.BuildConfig.BUILD_TIME_MS}")
    }

    @Synchronized
    fun add(msg: String) {
        if (debugEnabled) record(msg)
    }

    @Synchronized
    fun notice(message: String) { record(message) }

    @Synchronized
    fun received(chat: String, text: String, occurrenceId: String? = null) {
        if (receipts.accept(chat, text, occurrenceId.orEmpty(), System.currentTimeMillis()))
            record(HistoryLogPolicy.message("收到", chat, text))
    }

    @Synchronized
    fun sent(chat: String, text: String) {
        record(HistoryLogPolicy.message("发出", chat, text))
    }

    private fun record(msg: String) {
        val line = "[${fmt.format(Date())}] ${HistoryLogPolicy.line(msg)}"
        entries.addLast(line)
        while (entries.size > MAX) entries.removeFirst()
        appendToFile(line)
    }

    /**
     * 诊断日志（吸附球定位、跳过原因、通知三态自检等）：
     * 只在设置页打开「调试日志」时记录，避免正常使用期间刷屏、也省掉落盘开销。
     */
    fun debug(msg: String) {
        if (debugEnabled) add(msg)
    }

    @Synchronized
    fun list(): List<String> = HistoryLogPolicy.visible(entries.toList(), debugEnabled)

    @Synchronized
    fun clear() {
        entries.clear()
        receipts.clear()
        DecisionLog.clear()
        val c = ctx
        if (c != null) fileWriter.execute { logFile(c).delete() }
    }

    /** 日志文件绝对路径（排查用，可 adb pull） */
    fun filePath(): String? = ctx?.let { logFile(it).absolutePath }

    /** 读取日志文件的全部行（跨重启排查用） */
    @Synchronized fun persisted(): List<String> {
        val c = ctx ?: return emptyList()
        flushFileWrites()
        val f = logFile(c)
        if (!f.exists()) return emptyList()
        return runCatching {
            f.useLines(Charsets.UTF_8) { HistoryLogPolicy.visible(HistoryLogPolicy.tail(it, maxBytes = MAX_FILE_BYTES), debugEnabled) }
        }.getOrDefault(emptyList())
    }

    /** 导出完整落盘日志到可分享的应用私有文件，并返回文件对象。 */
    @Synchronized
    fun exportText(context: Context, redacted: Boolean = true): File {
        val dir = File(context.applicationContext.filesDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val out = File(dir, "miaomiao_history_${stamp}${if (redacted) "_redacted" else "_original"}.txt")
        val lines = persisted().let { if (redacted) HistoryExportPolicy.redact(it.joinToString("\n")).lines() else it }
        out.writeText(
            buildString {
                append("QQ 助手处理历史\n")
                append("导出时间：").append(stamp).append("\n")
                append("构建信息：版本=${com.miaomiao.assistant.BuildConfig.VERSION_NAME}；${if (com.miaomiao.assistant.BuildConfig.DEBUG) "测试构建" else "正式构建"}；构建时间=${com.miaomiao.assistant.BuildConfig.BUILD_TIME_MS}\n")
                append(if (redacted) "隐私模式：脱敏（隐藏昵称、聊天正文、手机号、邮箱与链接；不附结构化原文）\n\n" else "隐私模式：原文（包含昵称和聊天正文）\n\n")
                append(if (debugEnabled) "模式：详细日志（含排查信息）\n" else "模式：消息收发记录\n")
                append("留存范围：最近至多 ${HistoryLogPolicy.DISK_ENTRIES} 条，文件按 8 MiB 上限滚动；界面保留最近 $MAX 条。\n\n")
                if (lines.isEmpty()) append("（暂无记录）\n") else append(lines.joinToString("\n")).append('\n')
                if (debugEnabled && !redacted) {
                    append("\n结构化决策回放（JSONL）\n").append(DecisionLog.replay()).append("\n动作账本（JSONL）\n")
                    append(runCatching { ActionJournal.export(context) }.getOrElse { "账本读取失败，原文件已保留" })
                }
            },
            Charsets.UTF_8
        )
        return out
    }

    private fun logFile(c: Context): File = File(c.filesDir, LOG_FILE)

    private fun loadIntoMemory() {
        val c = ctx ?: return
        val f = logFile(c)
        if (!f.exists()) return
        val lines = runCatching { f.useLines(Charsets.UTF_8) { HistoryLogPolicy.tail(it, MAX, MAX_FILE_BYTES) } }.getOrDefault(emptyList())
        if (lines.isEmpty()) return
        val recent = lines
        recent.forEach { entries.addLast(it) }
    }

    private fun appendToFile(line: String) {
        val c = ctx ?: return
        val f = logFile(c)
        fileWriter.execute {
            runCatching {
                f.appendText(line + "\n")
                if (f.length() > MAX_FILE_BYTES) trimFile(f)
            }
        }
    }

    /** 导出/读取前等排队中的日志写完（最多 500ms），避免导出漏掉最后几行。 */
    private fun flushFileWrites() {
        runCatching { fileWriter.submit {}.get(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    private fun trimFile(f: File) {
        val keep = runCatching { f.useLines(Charsets.UTF_8) { HistoryLogPolicy.tail(it) } }.getOrNull() ?: return
        // 用临时文件替换，避免写一半导致旧文件被截空；失败时保留原文件。
        val temp = File(f.parentFile, "${f.name}.tmp")
        runCatching {
            temp.writeText(keep.joinToString("\n", postfix = if (keep.isEmpty()) "" else "\n"), Charsets.UTF_8)
            check(temp.renameTo(f))
        }.onFailure { temp.delete() }
    }
}
