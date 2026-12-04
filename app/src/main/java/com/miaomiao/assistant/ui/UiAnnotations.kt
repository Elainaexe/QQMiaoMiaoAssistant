package com.miaomiao.assistant.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.text.method.TransformationMethod
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import com.miaomiao.assistant.R
import com.miaomiao.assistant.config.AppConfig
import java.util.WeakHashMap

/** Live UI preference shared by both editions. Never rewrites the text used by business logic. */
object UiAnnotations {
    private enum class Kind { DESCRIPTION, LABEL, CONTENT }
    private data class Presentation(val original: TransformationMethod?, var hiddenFrom: Int? = null,
                                    var hint: CharSequence? = null, var hideHint: Boolean = false)
    private val views = WeakHashMap<TextView, Presentation>()
    private val main = Handler(Looper.getMainLooper())
    private var preferences: SharedPreferences? = null
    private var enabled = true
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == null || key == AppConfig.KEY_SHOW_UI_ANNOTATIONS) {
            main.post { refresh(prefs.getBoolean(AppConfig.KEY_SHOW_UI_ANNOTATIONS, true)) }
        }
    }

    fun init(context: Context) {
        if (preferences != null) return
        preferences = context.applicationContext.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE).also {
            enabled = it.getBoolean(AppConfig.KEY_SHOW_UI_ANNOTATIONS, true)
            it.registerOnSharedPreferenceChangeListener(changes)
        }
    }

    fun refresh(show: Boolean) {
        enabled = show
        views.keys.toList().forEach(::apply)
    }

    fun <T : TextView> description(view: T): T = mark(view, Kind.DESCRIPTION)
    fun <T : TextView> label(view: T): T = mark(view, Kind.LABEL)
    fun <T : TextView> content(view: T): T = mark(view, Kind.CONTENT)

    /** Only fields with a separate visible label opt in; placeholder examples are optional help. */
    fun inputHint(view: EditText): EditText {
        content(view)
        views[view]?.apply { hint = view.hint; hideHint = true }
        apply(view)
        return view
    }

    private fun <T : TextView> mark(view: T, kind: Kind): T {
        init(view.context)
        view.setTag(R.id.ui_annotation_kind, kind)
        views.getOrPut(view) { Presentation(view.transformationMethod) }
        apply(view)
        return view
    }

    private val compactLabels = object : TransformationMethod {
        override fun getTransformation(source: CharSequence?, view: View?): CharSequence =
            AnnotationText.withoutParentheticalNotes(source?.toString().orEmpty())
        override fun onFocusChanged(view: View?, sourceText: CharSequence?, focused: Boolean,
                                    direction: Int, previouslyFocusedRect: Rect?) = Unit
    }

    private fun apply(view: TextView) {
        val state = views[view] ?: return
        if (state.hideHint) {
            if (enabled) {
                if (view.hint == null && state.hint != null) view.hint = state.hint
                else if (view.hint != null) state.hint = view.hint
            } else {
                if (view.hint != null) {
                    state.hint = view.hint
                    view.hint = null
                }
            }
        }
        val kind = view.getTag(R.id.ui_annotation_kind) as? Kind ?: Kind.LABEL
        if (kind == Kind.DESCRIPTION && !enabled) {
            if (state.hiddenFrom == null) state.hiddenFrom = view.visibility
            if (view.visibility != View.GONE) view.visibility = View.GONE
        } else {
            state.hiddenFrom?.let { view.visibility = it }
            state.hiddenFrom = null
        }
        val method = if (!enabled && kind == Kind.LABEL) compactLabels else state.original
        if (view.transformationMethod !== method) view.transformationMethod = method
    }

    /** Includes controls added later, such as expanded persona editors and custom dialog forms. */
    fun <T : View> watch(root: T): T {
        init(root.context)
        if (root.getTag(R.id.ui_annotations_watched) == true) return root
        root.setTag(R.id.ui_annotations_watched, true)
        fun scan(view: View) {
            if (view is TextView) {
                if (view.getTag(R.id.ui_annotation_kind) != null) apply(view)
                // Multiline rows carry names, facts or message excerpts rather than inline help.
                else if (view is CompoundButton || (view is Button && !view.text.contains('\n'))) label(view)
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) scan(view.getChildAt(i))
        }
        val layout = ViewTreeObserver.OnGlobalLayoutListener { scan(root) }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.viewTreeObserver.addOnGlobalLayoutListener(layout)
                scan(view)
            }
            override fun onViewDetachedFromWindow(view: View) {
                if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnGlobalLayoutListener(layout)
            }
        })
        if (root.isAttachedToWindow) root.viewTreeObserver.addOnGlobalLayoutListener(layout)
        scan(root)
        return root
    }
}
