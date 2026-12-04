package com.miaomiao.assistant.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.miaomiao.assistant.R
import java.lang.ref.WeakReference

/** Presentation markers only; control values, IDs, tags and listeners stay with their owners. */
internal class SettingsHeading(context: Context, val pageTitle: Boolean) : androidx.appcompat.widget.AppCompatTextView(context)

/** Shared palette and spacing for secondary pages and their custom dialog content. */
object SettingsPageStyle {
    private class PageHeader(context: Context) : LinearLayout(context)

    private fun Context.surface(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    /** Group existing top-level sections without changing control order or RadioGroup children. */
    fun page(page: LinearLayout) {
        if (page.childCount == 0 || page.getChildAt(0) is PageHeader) return
        val context = page.context
        val ink = AppTheme.color(context, "#4A3B32")
        val muted = AppTheme.color(context, "#77695F")
        val canvas = AppTheme.color(context, "#FFFBF7")
        val children = (0 until page.childCount).map(page::getChildAt)
        page.removeAllViews()
        page.setBackgroundColor(canvas)
        (page.parent as? ScrollView)?.apply {
            setBackgroundColor(canvas)
            isVerticalScrollBarEnabled = false
        }

        val heading = children.firstOrNull() as? TextView
        val hasHeading = heading != null && heading !is Button && heading !is EditText
        var firstContent = 0
        if (hasHeading) {
            val header = PageHeader(context).apply {
                orientation = LinearLayout.VERTICAL
                background = context.surface(AppTheme.color(context, "#FFE8D7"), 18)
                setPadding(context.dp(18), context.dp(24), context.dp(18), context.dp(22))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = context.dp(8); bottomMargin = context.dp(20)
                }
            }
            heading!!.apply {
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(ink)
                setPadding(0, 0, 0, 0)
                setLineSpacing(context.dp(3).toFloat(), 1f)
                // Keep the title prominent while giving its existing inline note less visual weight.
                val noteStart = text.indexOf('（').takeIf { it > 0 }
                    ?: text.indexOf('(').takeIf { it > 0 }
                if (noteStart != null) text = SpannableString(text).apply {
                    setSpan(RelativeSizeSpan(0.67f), noteStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(muted), noteStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            header.addView(heading, LinearLayout.LayoutParams(-1, -2))
            firstContent = 1
            // Keep the existing introductory note beside its title, including its annotation state.
            val intro = children.getOrNull(1)
            if (intro is TextView && intro !is Button && intro !is EditText && intro !is SettingsHeading) {
                intro.gravity = Gravity.CENTER
                header.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
                firstContent = 2
            }
            page.addView(header)
        }

        var card: LinearLayout? = null
        fun flush() { card?.let(page::addView); card = null }
        for (child in children.drop(firstContent)) {
            val existingCard = child is LinearLayout && child.background != null
            val footer = child === children.lastOrNull() && child is TextView && child !is Button &&
                child.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.CENTER_HORIZONTAL
            if (existingCard || footer) {
                flush()
                page.addView(child)
                continue
            }
            if (child is SettingsHeading || child.getTag(R.id.settings_section_start) == true) {
                flush()
                if (child is SettingsHeading) child.apply {
                    textSize = 16f
                    setTextColor(ink)
                    setPadding(0, 0, 0, context.dp(8))
                }
            }
            if (card == null) card = HomeDashboard(context).card()
            card!!.addView(child)
        }
        flush()
        controls(page)
    }

    /** Keep a standalone page's back control separate from its centred title banner. */
    fun standalone(page: LinearLayout) {
        val back = page.getChildAt(0) as? Button ?: return page(page)
        page.removeView(back)
        page(page)
        page.addView(back, 0, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = page.context.dp(20) })
        controls(back)
    }

    /** Apply once per control; never replace input types, selected values or event listeners. */
    fun <T : View> controls(root: T): T {
        if (root.getTag(R.id.settings_control_styled) != true) {
            val context = root.context
            val ink = AppTheme.color(context, "#4A3B32")
            val muted = AppTheme.color(context, "#77695F")
            val accent = AppTheme.color(context, "#A9472A")
            val disabled = AppTheme.color(context, "#B8AAA0")
            fun textColors(normal: Int) = ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(disabled, normal)
            )
            when (root) {
                is EditText -> with(context) {
                    root.apply {
                        setTextColor(textColors(ink))
                        setHintTextColor(muted)
                        textSize = 14f
                        minimumHeight = maxOf(minimumHeight, dp(48))
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        backgroundTintList = null
                        background = StateListDrawable().apply {
                            addState(intArrayOf(android.R.attr.state_focused), surface(Color.WHITE, 12, accent))
                            addState(intArrayOf(), surface(AppTheme.color(context, "#FFFAF6"), 12, AppTheme.color(context, "#EADDD2")))
                        }
                    }
                }
                is CompoundButton -> root.apply {
                    setTextColor(textColors(ink))
                    textSize = 14f
                    minimumHeight = maxOf(minimumHeight, context.dp(48))
                    setPadding(context.dp(4), context.dp(8), context.dp(4), context.dp(8))
                    val colors = ColorStateList(
                        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(disabled, accent, muted)
                    )
                    buttonTintList = colors
                    if (this is Switch) {
                        thumbTintList = colors
                        trackTintList = ColorStateList.valueOf(AppTheme.color(context, "#E7C8B4"))
                    }
                }
                is Button -> button(root)
                is Spinner -> root.minimumHeight = maxOf(root.minimumHeight, context.dp(48))
                is TextView -> root.apply {
                    if (textSize / resources.displayMetrics.scaledDensity < 13f) textSize = 13f
                    if (currentTextColor == Color.BLACK || currentTextColor == Color.DKGRAY) setTextColor(ink)
                    if (currentTextColor == AppTheme.color(context, "#9B8B80")) setTextColor(muted)
                    if (lineSpacingExtra == 0f) setLineSpacing(context.dp(3).toFloat(), 1f)
                }
            }
            root.setTag(R.id.settings_control_styled, true)
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) controls(root.getChildAt(i))
        return root
    }

    fun button(button: Button) = with(button.context) {
        val accent = AppTheme.color(this, "#A9472A")
        val disabled = AppTheme.color(this, "#B8AAA0")
        fun textColors(normal: Int) = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(disabled, normal)
        )
        button.apply {
            isAllCaps = false
            textSize = 14f
            minWidth = 0
            minimumWidth = 0
            minimumHeight = maxOf(minimumHeight, dp(48))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setTextColor(textColors(accent))
            if (text.contains('\n')) gravity = Gravity.START or Gravity.CENTER_VERTICAL
            backgroundTintList = null
            val fill = StateListDrawable().apply {
                addState(intArrayOf(-android.R.attr.state_enabled), surface(AppTheme.color(this@with, "#F1ECE7"), 12))
                addState(intArrayOf(), surface(AppTheme.color(this@with, "#FFF1E7"), 12))
            }
            background = RippleDrawable(ColorStateList.valueOf(AppTheme.color(this@with, "#224A3B32")), fill, null)
            (layoutParams as? LinearLayout.LayoutParams)?.let { params ->
                if ((parent as? LinearLayout)?.orientation == LinearLayout.VERTICAL) {
                    params.topMargin = maxOf(params.topMargin, dp(8))
                    params.bottomMargin = maxOf(params.bottomMargin, dp(2))
                }
            }
        }
    }

    /** Custom editors keep the same dialog behavior, including controls added after an edit. */
    fun <T : View> dialogContent(root: T): T {
        val canvas = AppTheme.color(root.context, "#FFFBF7")
        controls(root)
        if (root is ViewGroup) root.setBackgroundColor(canvas)
        if (root.getTag(R.id.settings_style_watched) != true) {
            root.setTag(R.id.settings_style_watched, true)
            val reference = WeakReference(root)
            val listener = ViewTreeObserver.OnGlobalLayoutListener { reference.get()?.let(::controls) }
            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    view.viewTreeObserver.addOnGlobalLayoutListener(listener)
                    controls(view)
                }
                override fun onViewDetachedFromWindow(view: View) {
                    if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                }
            })
            if (root.isAttachedToWindow) root.viewTreeObserver.addOnGlobalLayoutListener(listener)
        }
        return UiAnnotations.watch(root)
    }
}
