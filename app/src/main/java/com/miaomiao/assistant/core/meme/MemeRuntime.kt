package com.miaomiao.assistant.core.meme

import android.content.Context
import android.util.AtomicFile
import com.miaomiao.assistant.util.HistoryLog
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** One process-wide immutable catalog snapshot; import writes atomically then swaps the snapshot. */
object MemeRuntime {
    @Volatile private var cached: MemeLibrary? = null
    @Synchronized fun library(context: Context): MemeLibrary = cached ?: load(context.applicationContext).also { cached = it }

    private fun load(context: Context): MemeLibrary {
        fun safe(source: MemeSource) = object : MemeSource {
            private val values = runCatching { source.entries() }.getOrElse {
                HistoryLog.add("本地梗库：目录无法读取，已跳过该来源（${it.javaClass.simpleName}）")
                emptyList()
            }
            override val version = runCatching { source.version }.getOrDefault("unavailable")
            override fun entries() = values
        }
        return MemeLibrary(listOf(safe(AssetMemeSource(context)), safe(ImportedMemeSource(context))))
    }

    @Synchronized fun import(context: Context, input: InputStream): Int {
        val bytes = input.readBytesBounded()
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val incoming = MemeCatalog.validate(decoder.decode(ByteBuffer.wrap(bytes)).toString())
        require(incoming.isNotEmpty()) { "没有可导入的词条" }
        val old = runCatching { ImportedMemeSource(context).entries() }.getOrDefault(emptyList())
        val merged = LinkedHashMap<String, MemeEntry>()
        (old + incoming).forEach { merged[it.id] = it }
        val raw = MemeCatalog.encode(merged.values.toList())
        MemeCatalog.validate(raw) // Enforces merged size/byte limits before touching the current file.
        val file = AtomicFile(File(context.filesDir, "meme_import.json"))
        val output = file.startWrite()
        try { output.write(raw.toByteArray(Charsets.UTF_8)); file.finishWrite(output) }
        catch (error: Exception) { file.failWrite(output); throw error }
        cached = load(context.applicationContext)
        return incoming.size
    }

    @Synchronized fun clear(context: Context) {
        AtomicFile(File(context.filesDir, "meme_import.json")).delete()
        cached = load(context.applicationContext)
    }

    private fun InputStream.readBytesBounded(): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            require(output.size() + n <= MemeCatalog.MAX_BYTES) { "梗库不能超过 256 KiB" }
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }
}
