package com.miaomiao.assistant

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.text.InputType
import android.widget.HorizontalScrollView
import com.miaomiao.assistant.config.MatchMode
import com.miaomiao.assistant.config.ReplacementRule
import com.miaomiao.assistant.config.ReplyRule
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.ReplyBank
import com.miaomiao.assistant.core.BasicAssistantTutorial
import com.miaomiao.assistant.core.ReplyScopePolicy
import com.miaomiao.assistant.core.TextProcessor
import org.json.JSONObject
import com.miaomiao.assistant.ui.dp
import com.miaomiao.assistant.ui.infoText
import com.miaomiao.assistant.ui.hint
import com.miaomiao.assistant.ui.compactRepeatedLineBreaks
import com.miaomiao.assistant.ui.normalizeMultilineLines
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.SkipLog

/**
 * 设置页的「解析/格式化」与「弹窗」两块逻辑。
 *
 * 从 MainActivity 里整段搬出来（原来占约 350 行），让启动文件只保留页面骨架与状态读写。
 * Activity 相关的都写成 MainActivity 的扩展函数，因此 MainActivity 里的调用处写法完全不变；
 * 纯函数（解析/映射）则是顶层内部函数。
 */

// ================= 解析 / 格式化 =================

/** 每行「原文=替换文」，正则用 regex: 前缀 */
internal fun parseCustomRules(text: String): List<ReplacementRule> {
    val out = mutableListOf<ReplacementRule>()
    text.lines().forEachIndexed { i, line ->
        val l = line.trim()
        if (l.isEmpty() || l.startsWith("#")) return@forEachIndexed
        val regex = l.startsWith("regex:")
        val body = if (regex) l.removePrefix("regex:") else l
        val eq = body.indexOf('=')
        if (eq <= 0) return@forEachIndexed
        val pattern = body.substring(0, eq).trim()
        val replacement = body.substring(eq + 1)
        if (pattern.isNotEmpty()) {
            out.add(ReplacementRule("u${System.nanoTime()}$i", pattern, replacement, regex))
        }
    }
    return out
}

internal fun rulesToText(rules: List<ReplacementRule>): String = rules.joinToString("\n") {
    (if (it.useRegex) "regex:" else "") + it.pattern + "=" + it.replacement
}

internal fun MainActivity.customRulesText(): String = rulesToText(cfg.customRules)

/** 人设效果预览文案 */
internal fun personaExample(name: String): String = when (name) {
    "猫娘" -> "你好吗 → 主人好喵~"
    "哦齁齁齁" -> "你好 → 主..主人♥哦齁齁齁♥"
    "轻萌" -> "你好 → 你好~"
    "傲娇" -> "你喜欢我吗 → 笨蛋才不是喜欢哼~"
    "软萌" -> "你在吗 → 小可爱在呀~"
    "御姐" -> "你好 → 小朋友好嗯哼"
    "自定义" -> "你好吗 → 你好吗（仅套用你填的自定义内容）"
    else -> "你好吗 → 主人好喵~"
}

internal fun splitComma(s: String): List<String> =
    s.replace("\r\n", "\n")
        .replace('\r', '\n')
        .split(',', '，', ';', '；', '\n')
        .asSequence()
        .map { it.trim().replace(Regex("[ \\t]{2,}"), " ") }
        .filter { it.isNotEmpty() }
        .distinct()
        .toList()

internal fun modeLabel(m: MatchMode): String = when (m) {
    MatchMode.EQUALS -> "完全匹配"
    MatchMode.STARTS_WITH -> "开头匹配"
    else -> "包含关键词"
}

internal fun modeFromLabel(label: String): MatchMode = when (label) {
    "完全匹配" -> MatchMode.EQUALS
    "开头匹配" -> MatchMode.STARTS_WITH
    else -> MatchMode.CONTAINS
}

// ================= 弹窗 =================

/** 人设详情：显示该人设改了哪些词、语气词、文案 */
internal fun MainActivity.personaDetailsDialog(name: String) {
    val p = TextProcessor.builtinPersonas().firstOrNull { it.name == name } ?: return
    val msg = buildString {
        append("【${p.name}】${p.desc}\n\n")
        append("会改哪些词：\n")
        p.defaultRules.forEach { r ->
            if (!r.useRegex) append("· ${r.pattern} → ${r.replacement}\n")
        }
        append("\n句尾加的语气词：${p.suffixPool.joinToString(" / ")}\n")
        if (p.emojiPool.isNotEmpty()) append("颜文字：${p.emojiPool.joinToString("  ")}\n")
        if (p.phrasePool.isNotEmpty()) append("小剧场文案：${p.phrasePool.joinToString(" / ")}\n")
    }
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("人设详情：$name")
        .setMessage(msg)
        .setPositiveButton("关闭", null)
        .show()
}

/** 首次启动的风险告知（需明确同意才能继续用） */
internal fun MainActivity.riskConsentDialog() {
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("风险提醒与隐私说明（请先看这里喵）")
        .setMessage(
            "本工具不是病毒，但可能会被手机系统或安全中心提示“高风险/无障碍风险/未知来源”，原因如下喵：\n" +
                "1. 需要通过无障碍权限读取 QQ 屏幕上的文字、点击和滑动界面；\n" +
                "2. 会改写你在 QQ 输入框里的内容并自动点击发送；\n" +
                "3. 可选开启自动回复和监听 QQ 通知栏；\n" +
                "4. 会在后台定时检查消息。\n" +
                "这些能力是自动回复和挂机必需的，所以部分手机会弹风险提醒；遇到时请选择信任/允许，不要误删喵。\n\n" +
                "隐私承诺：\n" +
                "本应用并不会获取你手机上的任何数据喵：不读取通讯录、短信、相册、定位、设备标识（IMEI 等），也不会把你的聊天记录收集到服务器。聊天记忆只保存在你手机本地；AI 回复只把当前需要生成的内容发给你自己配置的 AI 服务商。\n\n" +
                "不信的话，你也可以去我的项目地址看源码喵：\n" +
                "https://github.com/Elainaexe/QQMiaoMiaoAssistant\n" +
                "（GitHub 国内无法直连；电脑端推荐下载 Steam++ 就能访问了，手机端得看你自己的能力了喵）\n\n" +
                "另外，自动化操作 QQ 可能违反腾讯服务协议，存在被限制或封号的风险；也请勿用于骚扰他人。\n\n" +
                "继续使用即表示你已知晓并愿意自行承担一切后果。"
        )
        .setPositiveButton("我已知晓并同意") { _, _ ->
            cfg.riskConsentAccepted = true
            if (!cfg.tutorialSeen) {
                cfg.tutorialSeen = true
                tutorialDialog()
            }
        }
        .setNegativeButton("不同意，退出") { _, _ -> finishAffinity() }
        .setCancelable(false)
        .show()
}

internal fun MainActivity.tutorialDialog() {
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("新手指南喵")
        .setMessage(BasicAssistantTutorial.quickStart())
        .setPositiveButton("我明白了", null)
        .show()
}

internal fun MainActivity.testDialog() {
    val ctx = this
    saveFields()
    val input = EditText(this).apply {
        hint = "输入要测试的文字，如：你今天好吗？我好想你"
        minLines = 2
    }
    val preview = TextView(this).apply { minLines = 2; textSize = 14f }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), ctx.dp(8))
    }
    box.addView(input)
    box.addView(Button(this).apply {
        text = "预览改写效果"
        setOnClickListener {
            val out = TextProcessor.process(input.text.toString(), cfg)
            preview.text = "改写后：\n$out"
        }
    })
    box.addView(preview)
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("测试改写")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(box))
        .setPositiveButton("关闭", null)
        .show()
}

internal fun MainActivity.historyDialog() {
    val list = HistoryLog.list()
    fun shareLog(redacted: Boolean) {
        runCatching {
            val file = HistoryLog.exportText(this, redacted)
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, "QQ喵喵助手处理历史：${file.name}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "分享处理历史"))
            Toast.makeText(this, "已生成处理历史：${file.name}", Toast.LENGTH_LONG).show()
        }.onFailure { Toast.makeText(this, "导出失败：${it.message ?: "未知错误"}", Toast.LENGTH_LONG).show() }
    }
    var page = 0
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
    val range = TextView(this)
    body.addView(range)
    val nav = LinearLayout(this)
    val older = Button(this).apply { text = "更早记录" }
    val newer = Button(this).apply { text = "较新记录" }
    nav.addView(older, LinearLayout.LayoutParams(0, -2, 1f))
    nav.addView(newer, LinearLayout.LayoutParams(0, -2, 1f))
    body.addView(nav)
    val content = TextView(this).apply {
        setTextIsSelectable(true)
        textSize = if (HistoryLog.isDebugEnabled()) 12f else 15f
        setLineSpacing(dp(5).toFloat(), 1f)
    }
    val scroll = ScrollView(this).apply { addView(content) }
    val historyHeight = minOf(dp(380), (resources.displayMetrics.heightPixels * 0.45f).toInt())
    body.addView(scroll, LinearLayout.LayoutParams(-1, historyHeight))
    fun render() {
        val slice = com.miaomiao.assistant.util.HistoryLogPolicy.page(list, page)
        content.text = if (slice.isEmpty()) "（暂无记录）" else slice.joinToString("\n")
        range.text = if (HistoryLog.isDebugEnabled())
            "详细日志 · 共 ${list.size} 条，第 ${page + 1} 页；导出包含更多排查记录。"
        else "消息收发 · 共 ${list.size} 条，第 ${page + 1} 页。详细日志可在基础设置开启。"
        older.isEnabled = (page + 1) * com.miaomiao.assistant.util.HistoryLogPolicy.PAGE_ENTRIES < list.size
        newer.isEnabled = page > 0
        scroll.post { scroll.scrollTo(0, 0) }
    }
    older.setOnClickListener { page++; render() }
    newer.setOnClickListener { page--; render() }
    render()
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("处理历史")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(body))
        .setPositiveButton("清空") { _, _ -> HistoryLog.clear() }
        .setNeutralButton("导出为文本") { _, _ ->
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
                .setTitle("选择日志导出方式")
                .setItems(arrayOf("脱敏导出（推荐）", "原文导出（含昵称和聊天正文）")) { _, choice ->
                    if (choice == 0) shareLog(true) else
                        com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
                            .setTitle("导出完整原文")
                            .setMessage("文件包含对方昵称、聊天正文，以及详细模式下的结构化排查记录。确认后再选择分享对象。")
                            .setPositiveButton("导出原文") { _, _ -> shareLog(false) }
                            .setNegativeButton("取消", null).show()
                }.setNegativeButton("取消", null).show()
        }
        .setNegativeButton("关闭", null)
        .show()
}

internal fun MainActivity.exportDialog() {
    val ctx = this
    val et = EditText(this).apply {
        setText(JSONObject(cfg.exportJson()).toString(2))
        minLines = 8
        gravity = Gravity.START or Gravity.TOP
    }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), ctx.dp(8))
    }
    box.addView(et)
    box.addView(Button(this).apply {
        text = "复制到剪贴板"
        setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("config", et.text.toString()))
            Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
        }
    })
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .annotatedTitle("导出配置（可复制的文字）")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(box))
        .setPositiveButton("关闭", null)
        .show()
}

/**
 * 群聊/私聊名单：手动指定会话类型（优先于一切自动判定），并可查看/清空自动记忆。
 *
 * 为什么需要手动：QQ 界面元素会变（有的版本标题栏不显示成员数、页面没渲染全时标题会残缺），
 * 自动判定再怎么做也可能有几个会话判错。用户直接告诉它"这个就是群聊"是最可靠的兜底，
 * 而且填一次就永久生效。
 */
internal fun MainActivity.chatTypeListDialog() {
    val ctx = this
    val groupEt = EditText(this).apply {
        minLines = 4
        gravity = Gravity.START or Gravity.TOP
        hint = "群聊名（一行一个，也可以是名字的一部分）"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        setText(cfg.manualGroups.joinToString("\n"))
    }
    groupEt.compactRepeatedLineBreaks()
    val privateEt = EditText(this).apply {
        minLines = 4
        gravity = Gravity.START or Gravity.TOP
        hint = "私聊名（一行一个）"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        setText(cfg.manualPrivates.joinToString("\n"))
    }
    privateEt.compactRepeatedLineBreaks()
    val memText = TextView(this).apply {
        textSize = 12f
        val mem = cfg.chatTypeMemory
        text = if (mem.isEmpty()) {
            "自动记住：还没有记录任何聊天"
        } else {
            "自动记住（${mem.size} 个）：\n" +
                mem.keys.take(40).joinToString("\n") { name ->
                    val label = when (cfg.chatTypeOf(name)) { true -> "群"; false -> "私"; null -> "还没判断" }
                    "  $label · $name"
                }
        }
    }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), ctx.dp(8))
    }
    box.addView(com.miaomiao.assistant.ui.UiAnnotations.label(TextView(this).apply { text = "群聊（写名字的一部分即可）"; textSize = 13f }))
    box.addView(groupEt)
    box.addView(TextView(this).apply { text = "私聊"; textSize = 13f })
    box.addView(privateEt)
    box.addView(Button(this).apply {
        text = "保存名单"
        setOnClickListener {
            cfg.manualGroups = normalizeMultilineLines(groupEt.text.toString())
            cfg.manualPrivates = normalizeMultilineLines(privateEt.text.toString())
            groupEt.setText(cfg.manualGroups.joinToString("\n"))
            privateEt.setText(cfg.manualPrivates.joinToString("\n"))
            Toast.makeText(ctx, "已保存", Toast.LENGTH_SHORT).show()
        }
    })
    box.addView(Button(this).apply {
        text = "清空自动记住的（判断错了就点这个）"
        setOnClickListener {
            cfg.chatTypeMemory = emptyMap()
            cfg.chatTypeMemoryEvidence = emptyMap()
            cfg.chatTypeMemoryAt = emptyMap()
            memText.text = "自动记住：已清空"
            Toast.makeText(ctx, "已清空，下次会重新判断", Toast.LENGTH_SHORT).show()
        }
    })
    box.addView(HorizontalScrollView(this).apply { addView(memText) })
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("🏷 群聊 / 私聊名单")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(box) }))
        .setPositiveButton("关闭", null)
        .show()
}

/**
 * 「跳过名单 / 白名单」页：**逐条**显示每个会话现在会不会被跳过，并能逐条改。
 *
 * 用户的原话："在自动回复里面再新做一个三级页面吧，这个页面就去显示哪些消息会被跳过
 * （分模式的，仅私聊或者仅群聊这种模式，目前好像没有分），然后我们可以手动加入白名单
 * 然后永远不跳过。虽然我看到你确实做了，但是并不是每一条都是可以增减的。"
 *
 * 所以这一页要解决三件事：
 *  ① **显示"现在会不会被跳过"**：静态信息（类型 + 当前模式）在这里算，运行期真正跳过的记录从
 *     `SkipLog.recent()` 读 —— 两者合起来才是完整的"哪些消息被跳过了"。
 *  ② **分模式**：顶部直接写明当前模式，并对每一条给出结论（会被跳过 / 会正常回复）。
 *  ③ **逐条可增减**：每条都有自己的「加白名单 / 改为群聊 / 改为私聊 / 删掉」按钮，
 *     不再只有一个大文本框。白名单优先级高于一切判据 —— 判错时一键救回来。
 */
internal fun MainActivity.skipListDialog() {
    val ctx = this
    val head = TextView(this).apply { textSize = 13f }
    val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val recentTv = TextView(this).apply { textSize = 12f }

    fun typeOf(name: String): Pair<Boolean?, String> {
        cfg.manualPrivates.filter { it.isNotBlank() }.firstOrNull { name.contains(it) }?.let { return false to "手动·私聊" }
        cfg.manualGroups.filter { it.isNotBlank() }.firstOrNull { name.contains(it) }?.let { return true to "手动·群聊" }
        cfg.chatTypeOf(name)?.let { return it to "记住的·${if (it) "群聊" else "私聊"}" }
        return null to "还没判断"
    }

    fun rebuild() {
        val scope = cfg.autoReplyScope
        val scopeLabel = when (scope) {
            AppConfig.SCOPE_PRIVATE -> "仅私聊"
            AppConfig.SCOPE_GROUP -> "仅群聊"
            else -> "全部"
        }
        head.text = "当前模式：$scopeLabel\n" + if (scope == AppConfig.SCOPE_ALL) {
            "全部模式下不会因为「类型」跳过任何聊天。"
        } else {
            "下面逐条标了「现在会不会被跳过」。加了白名单的一律永不跳过。"
        }
        listBox.removeAllViews()
        val names = LinkedHashSet<String>()
        names.addAll(cfg.neverSkip)
        names.addAll(cfg.manualPrivates)
        names.addAll(cfg.manualGroups)
        names.addAll(cfg.chatTypeMemory.keys)
        if (names.isEmpty()) {
            listBox.addView(TextView(ctx).apply {
                textSize = 12f
                text = "（还没有记录。自动回复时判断过的聊天会自动出现在这里）"
            })
        }
        names.forEach { name ->
            val (isGroup, src) = typeOf(name)
            val inWhite = ReplyScopePolicy.isNeverSkipped(name, cfg.neverSkip)
            val verdict = ReplyScopePolicy.scopeVerdict(scope, isGroup, name, cfg.neverSkip)
            val line = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, ctx.dp(8), 0, ctx.dp(4))
            }
            line.addView(TextView(ctx).apply {
                textSize = 13f
                text = "$name\n  $src" +
                    (if (inWhite) " · 白名单（永不跳过）" else "") +
                    " → " + if (verdict != null) "❗${verdict.reason}" else "✅不会因为聊天类型跳过"
            })
            fun mini(label: String, tap: () -> Unit) = Button(ctx).apply {
                text = label
                textSize = 11f
                setOnClickListener {
                    tap()
                    Toast.makeText(ctx, "已保存", Toast.LENGTH_SHORT).show()
                    rebuild()
                }
            }
            val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(mini(if (inWhite) "取消白名单" else "加白名单（永不跳过）") {
                if (inWhite) cfg.removeFromNeverSkip(name) else cfg.addToNeverSkip(name)
            })
            btns.addView(mini("改为群聊") {
                cfg.manualGroups = (cfg.manualGroups + name).distinct()
                cfg.manualPrivates = cfg.manualPrivates.filterNot { it == name }
            })
            btns.addView(mini("改为私聊") {
                cfg.manualPrivates = (cfg.manualPrivates + name).distinct()
                cfg.manualGroups = cfg.manualGroups.filterNot { it == name }
            })
            btns.addView(mini("删掉这条") {
                cfg.chatTypeMemory = cfg.chatTypeMemory - name
                cfg.chatTypeMemoryEvidence = cfg.chatTypeMemoryEvidence - name
                cfg.chatTypeMemoryAt = cfg.chatTypeMemoryAt - name
                cfg.manualGroups = cfg.manualGroups.filterNot { it == name }
                cfg.manualPrivates = cfg.manualPrivates.filterNot { it == name }
                cfg.removeFromNeverSkip(name)
            })
            line.addView(HorizontalScrollView(ctx).apply { addView(btns) })
            listBox.addView(line)
        }
        val rec = SkipLog.recent()
        recentTv.text = if (rec.isEmpty()) {
            "本次运行还没有跳过记录。\n" +
                "（注意：如果日志里是「前 N 行没有该回的聊天…其余是没有未读」，那说明**根本没有未读消息**，\n" +
                "不是被跳过 —— 常见原因是消息到达时你正看着那个聊天，QQ 已经把它标成已读了。）"
        } else {
            "本次运行**真的被跳过**的（新的在后，共 ${rec.size} 条）：\n" + rec.joinToString("\n")
        }
    }
    rebuild()

    val addEt = EditText(this).apply {
        hint = "聊天名（可只写一部分）"
        textSize = 13f
    }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), ctx.dp(8))
    }
    box.addView(head)
    box.addView(com.miaomiao.assistant.ui.UiAnnotations.label(TextView(this).apply { text = "— 逐条管理（当前模式会不会跳过）—"; textSize = 13f }))
    box.addView(listBox)
    box.addView(com.miaomiao.assistant.ui.UiAnnotations.label(TextView(this).apply { text = "— 手动加白名单（永不跳过）—"; textSize = 13f }))
    box.addView(addEt)
    box.addView(Button(this).apply {
        text = "加入白名单"
        setOnClickListener {
            cfg.addToNeverSkip(addEt.text.toString())
            addEt.setText("")
            Toast.makeText(ctx, "已加入白名单（永不跳过）", Toast.LENGTH_SHORT).show()
            rebuild()
        }
    })
    box.addView(Button(this).apply {
        text = "打开群聊 / 私聊名单（可批量粘贴）"
        setOnClickListener { chatTypeListDialog() }
    })
    box.addView(com.miaomiao.assistant.ui.UiAnnotations.label(TextView(this).apply { text = "— 这次运行真正跳过的记录 —"; textSize = 13f }))
    box.addView(HorizontalScrollView(this).apply { addView(recentTv) })

    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("🚦 跳过名单 / 白名单")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(box) }))
        .setPositiveButton("关闭", null)
        .show()
}

internal fun MainActivity.importDialog() {
    val ctx = this
    val et = EditText(this).apply { minLines = 8; gravity = Gravity.START or Gravity.TOP }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), ctx.dp(8))
    }
    box.addView(et)
    box.addView(Button(this).apply {
        text = "导入并覆盖当前配置"
        setOnClickListener {
            val root = runCatching { JSONObject(et.text.toString()) }.getOrNull()
            val ok = root?.let { cfg.importJson(it.toString()) } ?: false
            Toast.makeText(ctx, if (ok) "导入成功" else "导入失败：文字格式不对", Toast.LENGTH_SHORT).show()
            if (ok) loadFields()
        }
    })
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("导入配置")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(box))
        .setPositiveButton("关闭", null)
        .show()
}

/** 回复规则列表：内置 + 自定义统一展示，每条可开关/编辑/删除 */
internal fun MainActivity.replyRulesDialog() {
    val ctx = this
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(8), ctx.dp(4), ctx.dp(8), ctx.dp(4))
    }
    val scroll = ScrollView(this).apply { addView(container) }
    var refresh: () -> Unit = {}

    fun rebuild() {
        container.removeAllViews()
        val rules = cfg.replyRules
        if (rules.isEmpty()) {
            container.addView(infoText("（暂无规则。点下方「新增规则」或「恢复内置默认」。）"))
        }
        rules.forEachIndexed { i, r ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ctx.dp(4), 0, ctx.dp(4))
            }
            row.addView(CheckBox(this).apply {
                isChecked = r.enabled
                text = ""
                setOnCheckedChangeListener { _, checked ->
                    cfg.replyRules = cfg.replyRules.mapIndexed { j, x ->
                        if (j == i) x.copy(enabled = checked) else x
                    }
                }
            })
            val info = TextView(this).apply {
                text = "${r.keywords.joinToString("/")} → ${r.replies.joinToString("/")}\n（${modeLabel(r.mode)}）"
                textSize = 12f
                setTextColor(Color.parseColor("#4A3B32"))
            }
            row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "改"
                setOnClickListener { editReplyRuleDialog(i, { refresh() }) }
            })
            row.addView(Button(this).apply {
                text = "删"
                setOnClickListener {
                    cfg.replyRules = cfg.replyRules.filterIndexed { j, _ -> j != i }
                    refresh()
                }
            })
            container.addView(row)
        }
    }

    refresh = { rebuild() }
    rebuild()
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("回复规则（共 ${cfg.replyRules.size} 条）")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(scroll))
        .setPositiveButton("新增规则") { _, _ -> editReplyRuleDialog(-1, { refresh() }) }
        .setNeutralButton("恢复内置默认") { _, _ ->
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
                .setTitle("恢复内置默认")
                .setMessage("会用它自带的回复内容覆盖你现在所有规则（包括你手动加的），确定？")
                .setPositiveButton("确定") { _, _ ->
                    cfg.replyRules = ReplyBank.builtinReplyRules()
                    cfg.replyRulesSeeded = true
                    refresh()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        .setNegativeButton("关闭", null)
        .show()
}

/** 新增 / 编辑单条回复规则；index < 0 表示新增 */
internal fun MainActivity.editReplyRuleDialog(index: Int, after: () -> Unit) {
    val ctx = this
    val isNew = index < 0
    val original = if (isNew) ReplyRule("u${System.nanoTime()}", listOf(""), listOf("")) else cfg.replyRules[index]
    val etKw = EditText(this).apply {
        hint = "关键词，逗号分隔（如：晚安,睡了）"
        setText(if (isNew) "" else original.keywords.joinToString(","))
        minLines = 1
    }
    val etRep = EditText(this).apply {
        hint = "回复，竖线 | 分隔，随机挑一条（如：晚安|好梦）"
        setText(if (isNew) "" else original.replies.joinToString("|"))
        minLines = 2
    }
    val rg = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
    listOf("包含关键词", "完全匹配", "开头匹配").forEach { lb ->
        rg.addView(RadioButton(this).apply { text = lb; id = View.generateViewId() })
    }
    for (c in 0 until rg.childCount) {
        val rb = rg.getChildAt(c) as RadioButton
        if (rb.text.toString() == modeLabel(original.mode)) { rg.check(rb.id); break }
    }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), ctx.dp(8))
    }
    box.addView(hint("关键词：一句话里「包含」这些词就触发；选「完全匹配」则整句完全相等才触发"))
    box.addView(etKw)
    box.addView(hint("回复内容：竖线分隔随机取一条；{name} 会变成对方昵称，{time} 会变成当前时间"))
    box.addView(etRep)
    box.addView(infoText("匹配方式："))
    box.addView(rg)
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle(if (isNew) "新增回复规则" else "编辑回复规则")
        .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(box))
        .setPositiveButton("保存") { _, _ ->
            val kws = etKw.text.toString().split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
            val reps = etRep.text.toString().split("|", "｜").map { it.trim() }.filter { it.isNotEmpty() }
            if (kws.isEmpty() || reps.isEmpty()) {
                Toast.makeText(this, "关键词和回复都不能为空", Toast.LENGTH_SHORT).show()
            } else {
                var m = MatchMode.CONTAINS
                for (c in 0 until rg.childCount) {
                    val rb = rg.getChildAt(c) as RadioButton
                    if (rb.isChecked) { m = modeFromLabel(rb.text.toString()); break }
                }
                val newRule = original.copy(keywords = kws, replies = reps, mode = m, enabled = original.enabled)
                cfg.replyRules = if (isNew) cfg.replyRules + newRule
                    else cfg.replyRules.mapIndexed { j, x -> if (j == index) newRule else x }
                after()
            }
        }
        .setNegativeButton("取消", null)
        .show()
}
