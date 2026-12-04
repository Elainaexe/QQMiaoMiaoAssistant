package com.miaomiao.assistant

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.miaomiao.assistant.ui.*

/** A palette preview and selection page; choices are saved immediately. */
class PersonalizationActivity : Activity(), ThemeScopeOwner {
    companion object { const val EXTRA_CHAT_PALETTE = "chat_palette" }
    private var chatMode = false
    override val chatAppearance: Boolean get() = chatMode

    override fun onCreate(state: Bundle?) {
        chatMode = intent.getBooleanExtra(EXTRA_CHAT_PALETTE, false)
        AppTheme.apply(this)
        super.onCreate(state)
        val dashboard = HomeDashboard(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        page.addView(dashboard.button(if (chatMode) "‹ 返回对话设置" else "‹ 返回基础设置") { finish() })
        page.addView(title(if (chatMode) "AI 对话个性化喵" else "个性化喵"))
        page.addView(hint(if (chatMode) "这里只更改独立 AI 对话界面。可选一套专属配色，也可恢复跟随全局。选择自动保存。"
            else "选择喜欢的配色，首页、设置和弹窗会一起更换。AI 对话默认跟随全局，设置专属配色后会保留独立选择。"))
        if (chatMode) page.addView(dashboard.button(if (AppTheme.chatSelection == null) "✓ 正在跟随全局配色" else "跟随全局配色") {
            AppTheme.selectChat(this, null); recreate()
        })
        AppPalettes.all.forEach { palette ->
            val selected = palette.id == if (chatMode) AppTheme.chatSelection else AppTheme.palette.id
            val card = dashboard.card().apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(palette.canvas)); cornerRadius = dp(18).toFloat()
                    setStroke(dp(if (selected) 2 else 1), Color.parseColor(if (selected) palette.accent else palette.border))
                }
            }
            card.addView(TextView(this).apply {
                text = palette.name + if (selected) "  ✓ 当前配色" else ""
                textSize = 17f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(palette.ink))
            })
            card.addView(UiAnnotations.description(TextView(this).apply {
                text = palette.description; textSize = 13f; setTextColor(Color.parseColor(palette.muted))
                setPadding(0, dp(6), 0, dp(12))
            }))
            card.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                listOf(palette.header, palette.soft, palette.accent, palette.primary).forEach { fill ->
                    addView(View(this@PersonalizationActivity).apply {
                        background = GradientDrawable().apply { setColor(Color.parseColor(fill)); cornerRadius = dp(10).toFloat() }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(8) })
                }
            })
            card.contentDescription = palette.name + if (selected) "，已选中" else "，点按使用"
            card.isFocusable = true
            card.setOnClickListener {
                if (!selected) {
                    if (chatMode) AppTheme.selectChat(this, palette.id) else AppTheme.select(this, palette.id)
                    recreate()
                }
            }
            page.addView(card)
        }
        SettingsPageStyle.standalone(page)
        setContentView(ScrollView(this).apply { addView(page) })
    }
}
