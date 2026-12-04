package com.miaomiao.assistant.chat

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan

/** Small native renderer: selectable text, headings, bold and code without HTML/WebView execution. */
object DirectChatMarkdown {
    fun render(raw: String): CharSequence {
        val out = SpannableStringBuilder()
        var fenced = false
        raw.lines().forEachIndexed { index, original ->
            if (original.trimStart().startsWith("```")) {
                fenced = !fenced
                return@forEachIndexed
            }
            if (index > 0 && out.isNotEmpty()) out.append('\n')
            val start = out.length
            if (fenced) {
                out.append(original)
                out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                val heading = Regex("^(#{1,6})\\s+(.+)$").find(original)
                val line = heading?.groupValues?.get(2) ?: original
                var cursor = 0
                Regex("\\*\\*([^*]+)\\*\\*|`([^`]+)`").findAll(line).forEach { match ->
                    out.append(line.substring(cursor, match.range.first))
                    val begin = out.length
                    val code = match.groupValues[2].isNotEmpty()
                    out.append(match.groupValues[if (code) 2 else 1])
                    out.setSpan(if (code) TypefaceSpan("monospace") else StyleSpan(Typeface.BOLD), begin, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    cursor = match.range.last + 1
                }
                out.append(line.substring(cursor))
                if (heading != null && out.length > start) {
                    out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(RelativeSizeSpan(1.15f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        return out
    }
}
