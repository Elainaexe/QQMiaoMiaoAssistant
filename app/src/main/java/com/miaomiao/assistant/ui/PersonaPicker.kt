package com.miaomiao.assistant.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 名称与描述独立换行，按内容撑高；长描述、大字体可以滚动，不挤进固定高度的单选行。 */
fun Activity.showPersonaChoices(title: String, choices: List<Pair<String, String>>, selected: Int = -1,
                                onSelected: (Int) -> Unit) {
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }
    val scroll = ScrollView(this).apply { addView(content) }
    val dialog = com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle(title).setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(scroll))
        .setNegativeButton("取消", null).create()
    val rows = choices.mapIndexed { index, (name, description) ->
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(AppTheme.color(this@showPersonaChoices, if (index == selected) "#FFF0E6" else "#F6F4F2"))
                setStroke(dp(1), AppTheme.color(this@showPersonaChoices, if (index == selected) "#DF895D" else "#E7E1DC"))
            }
            val heading = LinearLayout(this@showPersonaChoices).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            heading.addView(TextView(this@showPersonaChoices).apply {
                text = name
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(AppTheme.color(this@showPersonaChoices, "#4A3B32"))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (index == selected) heading.addView(TextView(this@showPersonaChoices).apply {
                text = "已选"
                textSize = 13f
                setTextColor(AppTheme.color(this@showPersonaChoices, "#A6532B"))
                setPadding(dp(12), 0, 0, 0)
            })
            addView(heading)
            if (description.isNotBlank()) addView(TextView(this@showPersonaChoices).apply {
                text = description
                textSize = 14f
                setTextColor(AppTheme.color(this@showPersonaChoices, "#6E625B"))
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(8), 0, 0)
            })
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                onSelected(index)
            }
        }.also { content.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }) }
    }
    dialog.show()
    val metrics = resources.displayMetrics
    val width = minOf(metrics.widthPixels - dp(24), dp(720)).coerceAtLeast(1)
    dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    scroll.measure(View.MeasureSpec.makeMeasureSpec((width - dp(48)).coerceAtLeast(1), View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    scroll.layoutParams = scroll.layoutParams.apply { height = minOf(scroll.measuredHeight, (metrics.heightPixels * 0.68f).toInt()) }
    if (selected in rows.indices) scroll.post { scroll.scrollTo(0, rows[selected].top - dp(8)) }
}
