package com.miaomiao.assistant.core

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest

data class StickerItem(val id: String, val file: String, val tags: List<String>, val animated: Boolean,
    val bytes: Int, val source: String, val addedAt: Long, val enabled: Boolean = true, val usedCount: Int = 0, val lastUsedAt: Long = 0)

object StickerStore {
    val tags = listOf("笑死", "无语", "赞", "抱抱", "委屈", "震惊", "生气", "困了", "馋了", "打招呼", "晚安", "猫")
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_TOTAL = 60 * 1024 * 1024
    const val MAX_ITEMS = 300
    private fun dir(ctx: Context) = File(ctx.filesDir, "stickers").apply { mkdirs() }
    @Synchronized fun items(ctx: Context): List<StickerItem> {
        val file = File(dir(ctx), "index.json")
        if (!file.exists()) return emptyList()
        // 索引损坏时显式报错，不覆盖为一个空索引。
        val raw = AtomicFile(file).openRead().bufferedReader().use { it.readText() }
        return (StructuredJson.parse(raw) as List<*>).map { entry ->
            val o = entry as Map<String, Any?>
            val id = o.text("id"); require(id.matches(Regex("[a-f0-9]{64}")))
            val filename = o.text("file"); require(filename.matches(Regex("[a-f0-9]{64}\\.(?:png|gif|jpg|webp)")))
            StickerItem(id, filename, (o["tags"] as? List<*>)?.filterIsInstance<String>().orEmpty(), o.flag("animated"),
                o.number("bytes").toInt(), o.text("source"), o.number("addedAt"), o.flag("enabled", true), o.number("usedCount").toInt(), o.number("lastUsedAt"))
        }
    }
    @Synchronized private fun write(ctx: Context, items: List<StickerItem>) {
        val data = StructuredJson.encode(items.map { mapOf("id" to it.id, "file" to it.file, "tags" to it.tags,
            "animated" to it.animated, "bytes" to it.bytes, "source" to it.source, "addedAt" to it.addedAt,
            "enabled" to it.enabled, "usedCount" to it.usedCount, "lastUsedAt" to it.lastUsedAt) }).toByteArray()
        val file = AtomicFile(File(dir(ctx), "index.json")); val stream = file.startWrite()
        try { stream.write(data); file.finishWrite(stream) } catch (e: Exception) { file.failWrite(stream); throw e }
    }
    @Synchronized fun update(ctx: Context, item: StickerItem) = write(ctx, items(ctx).map { if (it.id == item.id) item else it })
    @Synchronized fun remove(ctx: Context, item: StickerItem) {
        write(ctx, items(ctx).filterNot { it.id == item.id }); File(dir(ctx), item.file).delete()
    }
    @Synchronized fun import(ctx: Context, uri: Uri, source: String = "import"): StickerItem {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (out.size() <= MAX_BYTES) {
                val n = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - out.size()))
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: error("无法读取文件")
        require(bytes.size <= MAX_BYTES) { "单张不能超过 2 MB" }
        val ext = format(bytes) ?: error("不是可识别的 PNG / GIF / WebP / JPG（不支持加密收藏文件）")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..16384 && bounds.outHeight in 1..16384 && bounds.outWidth.toLong() * bounds.outHeight <= 40_000_000L) { "图片尺寸无效或过大" }
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val current = items(ctx); current.firstOrNull { it.id == id }?.let { return it }
        require(current.size < MAX_ITEMS && current.sumOf { it.bytes.toLong() } + bytes.size <= MAX_TOTAL) { "表情库已满（300 张 / 60 MB），请先清理" }
        val animated = ext == "gif" || (ext == "webp" && bytes.toString(Charsets.ISO_8859_1).contains("ANIM"))
        val item = StickerItem(id, "$id.$ext", emptyList(), animated, bytes.size, source, System.currentTimeMillis())
        val file = File(dir(ctx), item.file); file.writeBytes(bytes)
        try { write(ctx, current + item) } catch (e: Exception) { file.delete(); throw e }
        return item
    }
    fun file(ctx: Context, item: StickerItem) = File(dir(ctx), item.file)
    fun format(bytes: ByteArray): String? {
        fun prefix(vararg values: Int) = bytes.size >= values.size && values.indices.all { (bytes[it].toInt() and 255) == values[it] }
        return when {
            prefix(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) -> "png"
            bytes.size >= 6 && bytes.copyOfRange(0, 6).toString(Charsets.US_ASCII) in setOf("GIF87a", "GIF89a") -> "gif"
            prefix(0xff, 0xd8, 0xff) -> "jpg"
            bytes.size >= 12 && bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" && bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == "WEBP" -> "webp"
            else -> null
        }
    }
}
