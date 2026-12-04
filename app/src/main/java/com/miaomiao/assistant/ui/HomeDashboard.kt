package com.miaomiao.assistant.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Shared home presentation for both editions; actions remain owned by MainActivity. */
class HomeDashboard(private val context: Context) {
    private val textColor get() = AppTheme.color(context, "#4A3B32")
    private val mutedColor get() = AppTheme.color(context, "#77695F")
    private val accentColor get() = AppTheme.color(context, "#A9472A")

    data class StatusCard(val view: LinearLayout, val status: TextView, val summary: TextView, val details: TextView)

    private fun surface(color: String, radius: Int = 18) = GradientDrawable().apply {
        setColor(AppTheme.color(context, color))
        cornerRadius = context.dp(radius).toFloat()
    }

    fun header(): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(2), context.dp(8), context.dp(2), context.dp(22))
        addView(TextView(context).apply {
            text = "🐾"
            textSize = 24f
            gravity = Gravity.CENTER
            background = surface("#FFE8D7", 16)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(context.dp(52), context.dp(52)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(14), 0, 0, 0)
            addView(context.title("QQ喵喵助手"))
            addView(note("消息改写 · 自动回复", explanation = false))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun card(heading: String? = null): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = surface("#FFFFFF")
        elevation = context.dp(1).toFloat()
        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(16) }
        if (heading != null) addView(UiAnnotations.label(TextView(context).apply {
            text = heading
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            setPadding(0, 0, 0, context.dp(8))
        }))
    }

    fun note(value: String, explanation: Boolean = true): TextView = TextView(context).apply {
        text = value
        textSize = 13f
        setTextColor(mutedColor)
        setLineSpacing(context.dp(3).toFloat(), 1f)
        setPadding(0, context.dp(6), 0, context.dp(6))
    }.also { if (explanation) UiAnnotations.description(it) else UiAnnotations.label(it) }

    /** Same card, but the heading carries a question mark that opens a local help sheet. */
    fun cardWithHelp(heading: String, helpLabel: String, action: () -> Unit): LinearLayout = card().apply {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, context.dp(8))
            addView(UiAnnotations.label(TextView(context).apply {
                text = heading
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(textColor)
            }), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(helpButton(helpLabel, action), LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        })
    }

    private fun helpButton(label: String, action: () -> Unit): TextView = TextView(context).apply {
        text = "?"
        textSize = 15f
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accentColor)
        background = RippleDrawable(ColorStateList.valueOf(AppTheme.color(context, "#224A3B32")), surface("#FFF1E7", 16), null)
        contentDescription = label
        isClickable = true
        isFocusable = true
        UiAnnotations.label(this)
        setOnClickListener { action() }
    }

    fun toggle(label: String) = context.checkBox(label).apply { setTextColor(textColor) }

    fun statusCard(): StatusCard {
        val box = card("运行概览")
        val status = UiAnnotations.content(TextView(context).apply {
            text = "正在检查服务状态…"
            textSize = 15f
            setTextColor(textColor)
            setLineSpacing(context.dp(6).toFloat(), 1f)
        })
        val summary = UiAnnotations.content(note("", explanation = false))
        val details = UiAnnotations.content(note("", explanation = false)).apply {
            visibility = View.GONE
            setTextIsSelectable(true)
        }
        box.addView(status)
        box.addView(summary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(8) })
        box.addView(button("查看服务详情 ▾") {
            val expanded = details.visibility == View.VISIBLE
            details.visibility = if (expanded) View.GONE else View.VISIBLE
            it.text = if (expanded) "查看服务详情 ▾" else "收起服务详情 ▴"
        })
        box.addView(details)
        return StatusCard(box, status, summary, details)
    }

    fun button(label: String, primary: Boolean = false, action: (Button) -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        gravity = Gravity.CENTER
        minWidth = 0
        minimumWidth = 0
        minHeight = context.dp(48)
        setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        setTextColor(if (primary) Color.WHITE else accentColor)
        backgroundTintList = null
        background = RippleDrawable(ColorStateList.valueOf(AppTheme.color(context, "#224A3B32")),
            surface(if (primary) "#B95535" else "#FFF1E7", 12), null)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(8) }
        setOnClickListener { action(this) }
    }

    fun actionRow(first: Button, second: Button): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = context.dp(4); topMargin = context.dp(8)
        })
        addView(second, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = context.dp(4); topMargin = context.dp(8)
        })
    }

    fun permissionRow(name: String, actionLabel: String, action: () -> Unit): Pair<View, TextView> {
        val status = note("⏳ $name", explanation = false).apply { setTextColor(textColor) }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(4), 0, context.dp(4))
            addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(8)
            })
            addView(button(actionLabel) { action() }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        return row to status
    }

    fun versionFooter(): View = note("版本 ${com.miaomiao.assistant.BuildConfig.VERSION_NAME}" + if (com.miaomiao.assistant.BuildConfig.DEBUG) " · 测试构建" else "", explanation = false).apply {
        gravity = Gravity.CENTER
        setPadding(0, context.dp(28), 0, context.dp(12))
    }
}
