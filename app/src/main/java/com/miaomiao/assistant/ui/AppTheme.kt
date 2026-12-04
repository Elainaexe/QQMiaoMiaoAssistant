package com.miaomiao.assistant.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import com.miaomiao.assistant.R
import java.util.WeakHashMap

interface ThemeScopeOwner { val chatAppearance: Boolean }

/** Apply before creating widgets; a conversation override stays separate from global settings. */
object AppTheme {
    private const val PREFS = "appearance"
    private const val KEY = "palette"
    private const val CHAT_KEY = "chat_palette"
    @Volatile private var current = AppPalettes.find("warm")
    @Volatile private var chatId: String? = null
    private val applied = WeakHashMap<Activity, String>()
    val palette: AppPalette get() = current
    val chatSelection: String? get() = chatId?.takeIf { id -> AppPalettes.all.any { it.id == id } }
    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        current = AppPalettes.find(prefs.getString(KEY, "warm"))
        chatId = prefs.getString(CHAT_KEY, null)
    }
    fun color(legacy: String): Int = Color.parseColor(palette.resolve(legacy))
    fun color(context: Context, legacy: String): Int = Color.parseColor(palette(context).resolve(legacy))
    private fun chatScope(context: Context): Boolean {
        var candidate = context
        repeat(20) {
            (candidate as? ThemeScopeOwner)?.let { return it.chatAppearance }
            val base = (candidate as? ContextWrapper)?.baseContext ?: return false
            if (base === candidate) return false
            candidate = base
        }
        return false
    }
    fun palette(context: Context): AppPalette = AppPalettes.effective(current.id, chatId, chatScope(context))
    private fun overlayFor(palette: AppPalette): Int = when (palette.id) {
        "ocean" -> R.style.ThemeOverlay_Miaomiao_Ocean
        "mint" -> R.style.ThemeOverlay_Miaomiao_Mint
        "lilac" -> R.style.ThemeOverlay_Miaomiao_Lilac
        "rose" -> R.style.ThemeOverlay_Miaomiao_Rose
        "stone" -> R.style.ThemeOverlay_Miaomiao_Stone
        "ice" -> R.style.ThemeOverlay_Miaomiao_Ice
        "teal" -> R.style.ThemeOverlay_Miaomiao_Teal
        "jade" -> R.style.ThemeOverlay_Miaomiao_Jade
        "olive" -> R.style.ThemeOverlay_Miaomiao_Olive
        "lemon" -> R.style.ThemeOverlay_Miaomiao_Lemon
        "amber" -> R.style.ThemeOverlay_Miaomiao_Amber
        "peach" -> R.style.ThemeOverlay_Miaomiao_Peach
        "coral" -> R.style.ThemeOverlay_Miaomiao_Coral
        "berry" -> R.style.ThemeOverlay_Miaomiao_Berry
        "grape" -> R.style.ThemeOverlay_Miaomiao_Grape
        "indigo" -> R.style.ThemeOverlay_Miaomiao_Indigo
        "cocoa" -> R.style.ThemeOverlay_Miaomiao_Cocoa
        else -> R.style.ThemeOverlay_Miaomiao_Warm
    }
    fun overlay(context: Context): Int = overlayFor(palette(context))

    fun select(context: Context, id: String) {
        init(context)
        current = AppPalettes.find(id)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, current.id).apply()
    }
    fun selectChat(context: Context, id: String?) {
        chatId = id?.takeIf { value -> AppPalettes.all.any { it.id == value } }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (chatId == null) remove(CHAT_KEY) else putString(CHAT_KEY, chatId)
        }.apply()
    }

    fun apply(activity: Activity) {
        init(activity)
        activity.theme.applyStyle(overlay(activity), true)
        applied[activity] = palette(activity).id
        activity.window.apply {
            setBackgroundDrawable(ColorDrawable(color(activity, "#FFFBF7")))
            statusBarColor = color(activity, "#FFFBF7")
            navigationBarColor = color(activity, if (android.os.Build.VERSION.SDK_INT >= 26) "#FFFBF7" else "#4A3B32")
            decorView.systemUiVisibility = decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (android.os.Build.VERSION.SDK_INT >= 26)
                decorView.systemUiVisibility = decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    /** A theme change happens on its own page; rebuild the returning activity with saved state. */
    fun refresh(activity: Activity) {
        val selected = palette(activity).id
        if (applied[activity]?.let { it != selected } == true && !activity.isFinishing) {
            applied[activity] = selected
            activity.recreate()
        }
    }
}
