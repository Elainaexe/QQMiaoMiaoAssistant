package com.miaomiao.assistant.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.util.UUID

/** Picker URIs are copied into private storage; reopening history never depends on temporary grants. */
class DirectAttachmentFiles(private val context: Context) {
    private val directory = File(context.filesDir, "direct_chat/attachments").apply { mkdirs() }
    companion object {
        const val MAX_FILE_BYTES = 32L * 1024 * 1024
        private const val MAX_STORAGE_BYTES = 256L * 1024 * 1024
    }
    fun file(attachment: DirectAttachment): File {
        require(Regex("[a-f0-9-]{36}\\.[a-z0-9]{1,10}").matches(attachment.localName)) { "附件记录无效" }
        return File(directory, attachment.localName)
    }
    fun cameraFile(): File = File(directory, UUID.randomUUID().toString() + ".camera.jpg")
    fun import(uri: Uri): DirectAttachment {
        var name = "附件"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameColumn >= 0) name = cursor.getString(nameColumn).orEmpty().take(180)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) require(cursor.getLong(sizeColumn) <= MAX_FILE_BYTES) { "每个附件最多 32 MB" }
            }
        }
        name = name.replace(Regex("[\\r\\n/\\\\]"), "_").ifBlank { "附件" }
        val mime = (context.contentResolver.getType(uri) ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()))
            ?.takeIf { Regex("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+").matches(it) } ?: "application/octet-stream"
        val ext = name.substringAfterLast('.', "bin").lowercase().takeIf { Regex("[a-z0-9]{1,10}").matches(it) } ?: "bin"
        val allowed = setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "epub", "mobi", "txt", "md", "csv", "json", "xml", "html", "htm", "log", "py", "kt", "java", "c", "cpp", "h", "js", "ts", "yaml", "yml", "sql", "sh", "ini", "css")
        require(mime.startsWith("image/") || mime.startsWith("text/") || ext in allowed) { "暂不支持该文件，请选择图片、PDF、Office、电子书或文本文件" }
        require(directory.listFiles().orEmpty().sumOf { it.length() } < MAX_STORAGE_BYTES - MAX_FILE_BYTES) { "附件存储已满，请删除不需要的对话" }
        val id = UUID.randomUUID().toString()
        val copied = File(directory, "$id.$ext")
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> copied.outputStream().use { output ->
                val bytes = ByteArray(32 * 1024); var total = 0L
                while (true) {
                    val n = input.read(bytes); if (n < 0) break
                    total += n; require(total <= MAX_FILE_BYTES) { "每个附件最多 32 MB" }; output.write(bytes, 0, n)
                }
                require(total > 0) { "附件为空" }
            } } ?: error("无法打开附件，请重新选择")
            if (mime.startsWith("image/")) {
                val image = normalizedImage(copied, id)
                if (image != copied) copied.delete()
                return DirectAttachment(id, name.substringBeforeLast('.', name) + ".jpg", "image/jpeg", image.length(), image.name)
            }
            return DirectAttachment(id, name, mime, copied.length(), copied.name)
        } catch (e: Exception) { copied.delete(); throw e }
    }

    private fun normalizedImage(source: File, id: String): File {
        val output = File(directory, "$id.normalized.jpg")
        val bitmap = if (android.os.Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                val size = info.size
                require(size.width.toLong() * size.height <= 150_000_000) { "图片尺寸过大" }
                val scale = minOf(1f, 2048f / maxOf(size.width, size.height))
                decoder.setTargetSize(maxOf(1, (size.width * scale).toInt()), maxOf(1, (size.height * scale).toInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(source.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取图片" }
            val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1600)
            val decoded = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("无法读取图片")
            val orientation = runCatching { ExifInterface(source.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(1)
            val matrix = Matrix().apply {
                when (orientation) {
                    2 -> setScale(-1f, 1f); 3 -> setRotate(180f); 4 -> setScale(1f, -1f)
                    5 -> { setRotate(90f); postScale(-1f, 1f) }; 6 -> setRotate(90f)
                    7 -> { setRotate(-90f); postScale(-1f, 1f) }; 8 -> setRotate(270f)
                }
            }
            if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { if (it != decoded) decoded.recycle() }
        }
        try { output.outputStream().use { require(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it)) } }
        finally { bitmap.recycle() }
        // Keep a strict UUID + extension local name, independent of the original display name.
        val destination = File(directory, "$id.jpg")
        if (source == destination) source.delete()
        check(output.renameTo(destination)) { "无法保存图片" }
        return destination
    }

    fun recentImages(): List<DirectAttachment> = directory.listFiles().orEmpty().filter {
        Regex("[a-f0-9-]{36}\\.jpg").matches(it.name) && it.length() > 0
    }
        .sortedByDescending { it.lastModified() }.take(8).map {
            DirectAttachment(it.nameWithoutExtension, "最近图片", "image/jpeg", it.length(), it.name)
        }
    fun prune(used: Set<String>) {
        directory.listFiles().orEmpty().filter { it.name !in used && System.currentTimeMillis() - it.lastModified() > 86_400_000L }.forEach { it.delete() }
    }
}
