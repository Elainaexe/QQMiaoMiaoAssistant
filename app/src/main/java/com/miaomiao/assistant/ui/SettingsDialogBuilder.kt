package com.miaomiao.assistant.ui

import android.app.AlertDialog
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.miaomiao.assistant.R

/** Native dialog chrome follows the selected palette, including default lists and buttons. */
class SettingsDialogBuilder(context: Context) : AlertDialog.Builder(
    ContextThemeWrapper(context, R.style.Theme_Miaomiao_SettingsDialog), AppTheme.overlay(context)
) {
    private var explanatoryTitle: CharSequence? = null

    /** Opt in only static settings headings; conversation/card names keep their parentheses. */
    fun annotatedTitle(title: CharSequence): SettingsDialogBuilder = apply {
        explanatoryTitle = title
        setTitle(title)
    }

    override fun create(): AlertDialog = super.create().also { dialog ->
        // Attach monitoring before show, without taking over the caller's OnShowListener.
        dialog.window?.decorView?.let { root ->
            UiAnnotations.watch(root)
            val title = explanatoryTitle
            if (title != null) root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    fun markTitle(child: View) {
                        if (child is TextView && child.text.toString() == title.toString()) UiAnnotations.label(child)
                        if (child is ViewGroup) for (i in 0 until child.childCount) markTitle(child.getChildAt(i))
                    }
                    markTitle(view)
                }
                override fun onViewDetachedFromWindow(view: View) = Unit
            })
        }
    }
}
