package com.miaomiao.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.*
import com.miaomiao.assistant.core.StickerItem
import com.miaomiao.assistant.core.StickerStore
import com.miaomiao.assistant.core.StructuredJson
import com.miaomiao.assistant.ui.*
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.config.AppConfig

class StickerLibraryActivity : Activity() {
    @Volatile private var cancelled = false
    private var busy = false
    private lateinit var cfg: AppConfig
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); cfg = AppConfig(this); render()
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION") val uris = if (intent.action == Intent.ACTION_SEND) listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            if (uris.isNotEmpty()) importUris(uris, "qq_share")
        }
    }
    private fun render() {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        setContentView(ScrollView(this).apply { addView(body); post { com.miaomiao.assistant.ui.SettingsPageStyle.page(body) } })
        body.addView(title("本地表情库"))
        body.addView(hint("图片只存本机，不上传 AI。最多 300 张 / 60 MB，单张 2 MB。当前可导入、打标签与模拟选择；图片粘贴与 QQ 面板发送待真机验证，自动回复仍保留文字。"))
        body.addView(checkBox("启用表情选择观察（只记历史，暂不发图）").apply {
            isChecked = cfg.stickerEnabled; setOnCheckedChangeListener { _, v -> cfg.stickerEnabled = v }
        })
        fun button(text: String, action: () -> Unit) = body.addView(Button(this).apply { this.text = text; setOnClickListener { if (!busy) action() } })
        val forms = arrayOf("文字 + 表情", "只发表情（失败保留文字）", "只发文字")
        fun formButton(group: Boolean) {
            button("${if (group) "群聊" else "私聊"}形态：${forms[if (group) cfg.stickerGroupForm else cfg.stickerPrivateForm]}") {
                com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setItems(forms) { _, n -> if (group) cfg.stickerGroupForm = n else cfg.stickerPrivateForm = n; render() }.show()
            }
        }
        formButton(false); formButton(true)
        button("单个会话覆盖形态") {
            val edit = EditText(this).apply { hint = "会话完整名称" }
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("指定会话").setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(edit)).setNegativeButton("取消", null).setPositiveButton("下一步") { _, _ ->
                val name = edit.text.toString().trim()
                if (name.isNotEmpty()) com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle(name).setItems(arrayOf("私聊", "群聊")) { _, type ->
                    com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setItems(arrayOf("继承类型默认") + forms) { _, n ->
                        val key = "${if (type == 1) "group" else "private"}:$name"
                        val map = runCatching { StructuredJson.obj(cfg.stickerOverrides).toMutableMap() }.getOrDefault(linkedMapOf())
                        if (n == 0) map.remove(key) else map[key] = n - 1
                        cfg.stickerOverrides = StructuredJson.encode(map)
                    }.show()
                }.show()
            }.show()
        }
        button("从相册 / 文件多选导入") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }, 31) }
        button("从 QQ 收藏目录导入（手动授权）") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 32) }
        button("QQ 收藏导入方式与探测说明") {
            val shizuku = runCatching { com.miaomiao.assistant.core.ShizukuBridge.describe() }.getOrDefault("不可用")
            val message = "分享：本应用可接收图片，是否能分享取决于 QQ。\n目录：通过系统选择普通图片目录；Android/data 可能不可选，加密文件不导入。\nShizuku：$shizuku；收藏真实路径未知，暂不遍历读取账号私有目录。\n截图：可先用系统截图裁剪，再从相册导入；内置面板自动裁剪等待节点验证。"
            HistoryLog.add("表情探针：分享接收已注册；SAF目录导入可用；Shizuku=$shizuku；面板自动裁剪未验证")
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("QQ 收藏导入").setMessage(message).setPositiveButton("知道了", null).show()
        }
        val items = runCatching { StickerStore.items(this) }.getOrElse {
            body.addView(infoText("表情索引读取失败，已保留原文件：${it.message}")); emptyList()
        }
        body.addView(infoText("${items.size} 张 · ${items.sumOf { it.bytes.toLong() } / 1024} KB。点缩略图编辑标签、启用状态或删除。"))
        val grid = GridLayout(this).apply { columnCount = 4 }; body.addView(grid)
        val cellWidth = ((resources.displayMetrics.widthPixels - dp(64)) / 4).coerceAtLeast(dp(48))
        items.forEach { item ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = GridLayout.LayoutParams().apply { width = cellWidth; height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT }
            }
            val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val file = StickerStore.file(this, item).absolutePath
            BitmapFactory.decodeFile(file, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 200) inSampleSize *= 2
            }
            image.setImageBitmap(BitmapFactory.decodeFile(file, options))
            cell.addView(image, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, dp(72)))
            cell.addView(infoText((if (!item.enabled) "已停用 " else "") + item.tags.joinToString(" ").ifBlank { "未分类" } + if (item.animated) " · 动图" else "").apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            cell.setOnClickListener { edit(item) }; grid.addView(cell)
        }
        button("返回") { finish() }
    }
    private fun edit(item: StickerItem) {
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("管理表情").setItems(arrayOf("编辑标签", if (item.enabled) "停用" else "启用", "删除")) { _, n ->
            when (n) {
                0 -> tag(listOf(item))
                1 -> { StickerStore.update(this, item.copy(enabled = !item.enabled)); render() }
                2 -> com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setMessage("删除这张表情？").setNegativeButton("取消", null).setPositiveButton("删除") { _, _ -> StickerStore.remove(this, item); render() }.show()
            }
        }.show()
    }
    private fun tag(items: List<StickerItem>) {
        val selected = items.firstOrNull()?.tags.orEmpty().toMutableSet()
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("为 ${items.size} 张设置同一组标签（最多4个）")
            .setMultiChoiceItems(StickerStore.tags.toTypedArray(), StickerStore.tags.map { it in selected }.toBooleanArray()) { dialog, n, checked ->
                if (checked && selected.size >= 4) {
                    (dialog as AlertDialog).listView.setItemChecked(n, false); Toast.makeText(this, "最多4个标签", Toast.LENGTH_SHORT).show()
                } else if (checked) selected += StickerStore.tags[n] else selected -= StickerStore.tags[n]
            }.setPositiveButton("保存") { _, _ ->
                items.forEach { StickerStore.update(this, it.copy(tags = selected.toList())) }; render()
            }.setNegativeButton("以后再说", null).show()
    }
    private fun importUris(uris: List<Uri>, source: String) {
        if (busy) return
        busy = true; cancelled = false
        val progress = ProgressBar(this).apply { isIndeterminate = false; max = uris.size }
        val dialog = com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("导入 ${uris.size} 张图片").setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(progress)).setNegativeButton("取消") { _, _ -> cancelled = true }.setCancelable(false).create()
        dialog.show()
        Thread {
            val imported = linkedMapOf<String, StickerItem>(); var failed = 0
            uris.take(1000).forEachIndexed { index, uri ->
                if (cancelled) return@forEachIndexed
                runCatching { StickerStore.import(this, uri, source) }.onSuccess { imported[it.id] = it }.onFailure { failed++ }
                runOnUiThread { progress.progress = index + 1 }
            }
            HistoryLog.add("表情导入：来源=$source；成功/去重=${imported.size}；失败=$failed；取消=$cancelled；未读取聊天数据库")
            runOnUiThread {
                busy = false; if (!isFinishing && !isDestroyed) {
                    dialog.dismiss(); render()
                    Toast.makeText(this, "导入/去重 ${imported.size} 张，失败 $failed 张", Toast.LENGTH_LONG).show()
                    if (imported.isNotEmpty()) tag(imported.values.toList())
                }
            }
        }.start()
    }
    @Deprecated("Deprecated in Java") override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result != RESULT_OK || data == null) return
        if (request == 31) {
            val clip = data.clipData
            val uris = if (clip == null) listOfNotNull(data.data) else (0 until clip.itemCount).map { clip.getItemAt(it).uri }
            importUris(uris, "import")
        } else if (request == 32) {
            val tree = data.data ?: return
            // SAF 目录枚举走后台；只扫描授权目录两层，不递归搜整个手机。
            busy = true
            Thread {
                val uris = mutableListOf<Uri>()
                val resultUris = runCatching {
                    fun visit(id: String, depth: Int) {
                        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
                        contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { cursor ->
                            while (cursor.moveToNext() && uris.size < 300) {
                                val childId = cursor.getString(0); val mime = cursor.getString(1).orEmpty()
                                if (mime == DocumentsContract.Document.MIME_TYPE_DIR && depth < 2) visit(childId, depth + 1)
                                else if (mime.startsWith("image/") || mime == "application/octet-stream") uris += DocumentsContract.buildDocumentUriUsingTree(tree, childId)
                            }
                        }
                    }
                    visit(DocumentsContract.getTreeDocumentId(tree), 0); uris
                }
                runOnUiThread {
                    busy = false
                    if (!isFinishing && !isDestroyed) resultUris.onSuccess {
                        if (it.isEmpty()) Toast.makeText(this, "未找到图片，可能是受限目录或加密格式", Toast.LENGTH_LONG).show() else importUris(it, "qq_dir")
                    }.onFailure { Toast.makeText(this, "该目录无法读取，请用分享或相册导入", Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
    }
    override fun onDestroy() { cancelled = true; super.onDestroy() }
}
