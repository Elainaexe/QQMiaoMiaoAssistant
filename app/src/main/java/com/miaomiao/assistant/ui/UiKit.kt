package com.miaomiao.assistant.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.miaomiao.assistant.config.AppConfig

/**
 * 设置页通用 UI 构造器。
 *
 * 从 MainActivity 里抽出来的纯控件工厂（原来占了文件末尾约 90 行），
 * 放到这里让设置页文件只专注业务逻辑；都是 Context 扩展 / 顶层函数，调用处写法完全不变
 * （`title("x")`、`dp(16)`、`lp(...)`、`selectRadio(group, v)` 照旧可直接调用）。
 */

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.title(text: String): TextView = UiAnnotations.label(SettingsHeading(this, pageTitle = true).apply {
    this.text = text
    textSize = 22f
    typeface = Typeface.DEFAULT_BOLD
    setTextColor(AppTheme.color(this@title, "#4A3B32"))
})

fun Context.sectionTitle(text: String): TextView = UiAnnotations.label(SettingsHeading(this, pageTitle = false).apply {
    this.text = text
    textSize = 16f
    typeface = Typeface.DEFAULT_BOLD
    setTextColor(AppTheme.color(this@sectionTitle, "#FF8A65"))
    setPadding(0, dp(18), 0, dp(4))
})

fun Context.checkBox(text: String): CheckBox = UiAnnotations.label(CheckBox(this).apply {
    this.text = text
    textSize = 14f
})

/** Explanations are optional; use infoText for state, warnings, previews and user content. */
fun Context.hint(text: String): TextView = UiAnnotations.description(infoText(text))

fun Context.infoText(text: String): TextView = UiAnnotations.content(TextView(this).apply {
    this.text = text
    textSize = 12f
    setTextColor(AppTheme.color(this@infoText, "#9B8B80"))
    setPadding(0, dp(4), 0, dp(4))
})

/**
 * 清理设置页中的多行输入：统一换行符、去掉每行首尾空白，并删除空白行。
 * 行内空格不改动，避免破坏回复文案、提示词和规则替换内容的原意。
 */
fun normalizeMultilineInput(raw: String): String {
    val cleaned = raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
    // 注意：空输入必须返回 ""，不能留下一个空元素——调用方 split 后会用 contains("") 命中所有会话。
    return cleaned
}

/** [normalizeMultilineInput] 的“行列表”版本：空输入返回空列表，不会留下空元素。 */
fun normalizeMultilineLines(raw: String): List<String> = normalizeMultilineInput(raw)
    .lines()
    .map { it.trim() }
    .filter { it.isNotEmpty() }

/**
 * 多行设置不需要连续空行。输入时保留一次换行方便继续输入，第二次及以后
 * 的连续换行（包括夹在中间的空格）会自动压成一次，避免名单和规则编辑框越写越高。
 */
fun EditText.compactRepeatedLineBreaks() {
    var adjusting = false
    fun compact(raw: String): String = raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(Regex("\\n[ \\t]*(?:\\n[ \\t]*)+"), "\n")

    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (adjusting || s == null) return
            val raw = s.toString()
            val normalized = compact(raw)
            if (normalized == raw) return
            val cursor = selectionStart.coerceIn(0, raw.length)
            val normalizedCursor = compact(raw.substring(0, cursor)).length
                .coerceAtMost(normalized.length)
            adjusting = true
            setText(normalized)
            setSelection(normalizedCursor)
            adjusting = false
        }
    })
}

/** 一行「标签 + 多行输入框」，out 用于把生成的 EditText 交给调用方保存引用 */
fun Context.rowEdit(label: String, hint: String, lines: Int, out: (EditText) -> Unit = {}): LinearLayout {
    val et = EditText(this).apply {
        this.hint = hint
        minLines = lines
        textSize = 13f
    }
    out(et)
    UiAnnotations.inputHint(et)
    if (lines > 1) et.compactRepeatedLineBreaks()
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(6), 0, dp(6))
    }
    row.addView(UiAnnotations.label(TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(AppTheme.color(this@rowEdit, "#4A3B32"))
    }))
    row.addView(et)
    if (lines > 1) {
        row.addView(this.hint("连续空行会自动合并；保存时会去掉空行和每行前后的空格。"))
    }
    return row
}

/** 等宽按钮用的 LayoutParams（左右留 4dp 间距） */
fun Context.lp(height: Int, weight: Float): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(0, height, weight).apply { marginStart = dp(4); marginEnd = dp(4) }

fun selectRadio(group: RadioGroup, value: String) {
    for (i in 0 until group.childCount) {
        val rb = group.getChildAt(i) as RadioButton
        if (rb.tag == value || rb.text.toString() == labelOf(value) ||
            valueOf(rb.text.toString()) == value) {
            group.check(rb.id)
            return
        }
    }
}

fun checkedValue(group: RadioGroup): String? {
    for (i in 0 until group.childCount) {
        val rb = group.getChildAt(i) as RadioButton
        if (rb.isChecked) return (rb.tag as? String) ?: valueOf(rb.text.toString())
    }
    return null
}

/** 把配置值映射成 RadioButton 的显示文字 */
fun labelOf(value: String): String = when (value) {
    AppConfig.MODE_PUNCTUATION -> "自动改写"
    AppConfig.MODE_SEND -> "发送时改写"
    AppConfig.SCOPE_ALL -> "私聊和群聊都回复"
    AppConfig.SCOPE_PRIVATE -> "只回复私聊"
    AppConfig.SCOPE_GROUP -> "只回复群聊"
    else -> value
}

/** labelOf 的逆映射：显示文字 → 配置值 */
fun valueOf(label: String): String = when (label) {
    "自动改写" -> AppConfig.MODE_PUNCTUATION
    "自动改写（推荐）" -> AppConfig.MODE_PUNCTUATION
    "发送时改写" -> AppConfig.MODE_SEND
    "发送时改写（照常打字，发送即改）" -> AppConfig.MODE_SEND
    "全部消息（推荐）" -> AppConfig.SCOPE_ALL
    "仅私聊（实验）" -> AppConfig.SCOPE_PRIVATE
    "仅群聊（实验）" -> AppConfig.SCOPE_GROUP
    "私聊和群聊都回复" -> AppConfig.SCOPE_ALL
    "只回复私聊" -> AppConfig.SCOPE_PRIVATE
    "只回复群聊" -> AppConfig.SCOPE_GROUP
    else -> label
}
