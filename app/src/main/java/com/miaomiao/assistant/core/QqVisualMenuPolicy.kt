package com.miaomiao.assistant.core

/** Local OCR is only a source of visible labels. Require an actual menu row, never a lone word. */
object QqVisualMenuPolicy {
    data class Label(val text: String, val bounds: QqPageEvidence.Bounds)
    private val labels = setOf("复制", "转发", "部分选中", "撤回", "多选", "存表情", "相关表情", "删除")

    fun forwardLabel(items: List<Label>, width: Int, height: Int): Label? {
        val normalized = items.map { it.copy(text = it.text.filterNot(Char::isWhitespace)) }
        val forward = normalized.filter { it.text == "转发" }.singleOrNull() ?: return null
        val b = forward.bounds
        if (!b.hasArea || b.left < 0 || b.right > width || b.top < height / 10 || b.bottom > height * 9 / 10) return null
        val h = b.bottom - b.top
        if (h !in 12..(height / 15) || b.right - b.left !in h..(h * 5)) return null
        val row = normalized.filter {
            it.text in labels && it.bounds.hasArea &&
                kotlin.math.abs((it.bounds.top + it.bounds.bottom) - (b.top + b.bottom)) <= h &&
                it.bounds.left >= 0 && it.bounds.right <= width &&
                kotlin.math.abs(it.bounds.left - b.left) <= width * 4 / 5
        }
        if (row.map { it.text }.distinct().size < 4 || row.none { it.text == "多选" }) return null
        if (row.none { it.text in setOf("复制", "存表情") && it.bounds.right < b.left } ||
            row.none { it.text in setOf("部分选中", "相关表情", "删除", "撤回") && it.bounds.left > b.right }) return null
        return forward
    }
}
