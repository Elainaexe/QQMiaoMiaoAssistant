package com.miaomiao.assistant.util

import android.content.Context
import java.io.File
import com.miaomiao.assistant.core.QqPageEvidence

/** Latest full snapshot plus twelve archives; sharing is a separate, explicit user action. */
object QqNodeProbe {
    fun latest(context: Context): File = File(context.filesDir, "exports/qq_node_probe_latest.txt")
    fun history(context: Context): List<File> = File(context.filesDir, "exports/qq_probes").listFiles()
        .orEmpty().filter { it.isFile && it.extension == "txt" }.sortedByDescending { it.name }.take(12)

    fun save(context: Context, report: String) {
        val file = latest(context)
        file.parentFile?.mkdirs()
        writeAtomic(file, report)
        val archive = File(context.filesDir, "exports/qq_probes/${System.currentTimeMillis()}_qq.txt")
        archive.parentFile?.mkdirs()
        writeAtomic(archive, report)
        history(context).let { keep -> archive.parentFile?.listFiles().orEmpty().filter { it !in keep }.forEach { it.delete() } }
        // Full multi-window samples are in the shared file; avoid filling processing history with repeated backgrounds.
        val chunks = NodeProbePolicy.historyChunks(NodeProbePolicy.primary(report))
        HistoryLog.add("QQ 节点探针：已保存多窗口／连续采样文件；${QqPageEvidence.summary(report)}；${NodeProbePolicy.captureAdvice(report)}；当前窗口共 ${chunks.size} 段。保留最近 12 次，可选择分享")
        chunks.forEachIndexed { index, part -> HistoryLog.add("QQ 节点探针 ${index + 1}/${chunks.size}：$part") }
    }

    private fun writeAtomic(file: File, report: String) {
        val atomic = android.util.AtomicFile(file)
        val stream = atomic.startWrite()
        try { stream.write(report.toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }
}
