package com.miaomiao.assistant.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.miaomiao.assistant.ui.AppTheme
import com.miaomiao.assistant.ui.dp

private fun Context.sourceSurface(color: String, radius: Int) = GradientDrawable().apply {
    setColor(AppTheme.color(this@sourceSurface, color)); cornerRadius = dp(radius).toFloat()
}

/** Local site initials keep the source capsule useful without contacting third-party icon servers. */
class DirectSourcePill(context: Context, action: () -> Unit) : LinearLayout(context) {
    private var displayed: List<DirectSource>? = null
    init {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(44)
        setPadding(context.dp(10), context.dp(4), context.dp(12), context.dp(4))
        background = context.sourceSurface("#F4EEE8", 24)
        isFocusable = true
        setOnClickListener { action() }
        layoutParams = LayoutParams(-2, -2).apply { topMargin = context.dp(12) }
    }
    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
    fun bind(sources: List<DirectSource>) {
        visibility = if (sources.isEmpty()) View.GONE else View.VISIBLE
        if (displayed == sources) return
        displayed = sources.toList(); removeAllViews()
        sources.distinctBy(DirectSources::site).take(3).forEach { source ->
            addView(siteBadge(context, source, 22), LayoutParams(context.dp(22), context.dp(22)).apply { marginEnd = context.dp(3) })
        }
        addView(TextView(context).apply {
            text = "${sources.size} 个网页  ›"; textSize = 12f; setTextColor(AppTheme.color(context, "#77695F"))
            setPadding(context.dp(5), 0, 0, 0)
        })
        contentDescription = "${sources.size} 个网页，查看搜索结果"
    }
}

private fun siteBadge(context: Context, source: DirectSource, size: Int) = TextView(context).apply {
    text = DirectSources.site(source).firstOrNull()?.uppercase() ?: "↗"
    textSize = if (size < 30) 11f else 15f; gravity = Gravity.CENTER
    typeface = Typeface.DEFAULT_BOLD; setTextColor(AppTheme.color(context, "#A9472A"))
    background = context.sourceSurface("#FFE8D7", size / 2)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

object DirectSourceSheet {
    fun show(activity: Activity, references: List<DirectSource>) = with(activity) {
        val sources = references.filter { DirectChatPolicy.safeUrl(it.url) }.take(100)
        if (sources.isEmpty()) return@with
        val dialog = BottomSheetDialog(this)
        dialog.context.theme.applyStyle(AppTheme.overlay(activity), true)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = sourceSurface("#FFFFFF", 24)
        }
        val header = FrameLayout(this).apply {
            addView(TextView(this@with).apply {
                text = "搜索结果"; textSize = 19f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(AppTheme.color(activity, "#4A3B32")); gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(-1, dp(64)).apply { marginStart = dp(56); marginEnd = dp(56) })
            addView(ImageButton(this@with).apply {
                contentDescription = "关闭搜索结果"; setImageDrawable(DirectChatIcon(DirectChatIcon.Kind.CLOSE, AppTheme.color(activity, "#4A3B32")))
                setPadding(dp(12), dp(12), dp(12), dp(12)); background = sourceSurface("#F4EEE8", 24)
                setOnClickListener { dialog.dismiss() }
            }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(14) })
        }
        page.addView(header)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), dp(24)) }
        sources.forEachIndexed { index, source ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, dp(22))
                isFocusable = true; isClickable = true
                contentDescription = "来源 ${index + 1}，${DirectSources.site(source)}，${source.title}，打开网页"
                setOnClickListener {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }.onFailure {
                        Toast.makeText(activity, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            card.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(siteBadge(activity, source, 22), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
                addView(TextView(activity).apply {
                    text = listOf(DirectSources.site(source), DirectSources.date(source)).filter(String::isNotBlank).joinToString("   ")
                    textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(AppTheme.color(activity, "#77695F"))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(activity).apply {
                    text = (index + 1).toString(); textSize = 11f; gravity = Gravity.CENTER
                    setTextColor(AppTheme.color(activity, "#77695F")); background = sourceSurface("#F4EEE8", 12)
                }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(8) })
            })
            card.addView(TextView(this).apply {
                text = source.title; textSize = 16f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setTextColor(AppTheme.color(activity, "#4A3B32")); setLineSpacing(dp(4).toFloat(), 1f)
                setPadding(0, dp(12), 0, dp(8))
            })
            if (source.snippet.isNotBlank()) card.addView(TextView(this).apply {
                text = source.snippet; textSize = 14f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setTextColor(AppTheme.color(activity, "#77695F")); setLineSpacing(dp(4).toFloat(), 1f)
            })
            list.addView(card)
        }
        page.addView(ScrollView(this).apply { isFillViewport = true; addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val height = (resources.displayMetrics.heightPixels * 0.88f).toInt()
        dialog.setContentView(page, android.view.ViewGroup.LayoutParams(-1, height))
        dialog.setOnShowListener {
            dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)?.apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                BottomSheetBehavior.from(this).apply { skipCollapsed = true; state = BottomSheetBehavior.STATE_EXPANDED }
            }
        }
        dialog.show()
    }
}
