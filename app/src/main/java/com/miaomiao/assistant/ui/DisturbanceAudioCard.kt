package com.miaomiao.assistant.ui

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import com.miaomiao.assistant.core.DisturbanceMode
import com.miaomiao.assistant.service.DisturbanceAudioService
import com.miaomiao.assistant.service.DisturbanceAudioState

/** Shared optional audio controls. Selecting a radio button alone never starts playback. */
object DisturbanceAudioCard {
    fun build(context: Context): LinearLayout = with(context) {
        val dashboard = HomeDashboard(this)
        val card = dashboard.card("打扰与噪音喵")
        val modes = RadioGroup(this)
        var selected = DisturbanceAudioState.current.mode ?: DisturbanceMode.MINUTE
        val descriptions = mapOf(
            DisturbanceMode.MINUTE to "打扰模式（每分钟随机一段）",
            DisturbanceMode.CONTINUOUS to "强打扰模式（一段接一段）",
            DisturbanceMode.NOISE to "噪音模式（三段同时播放）"
        )
        DisturbanceMode.values().forEach { mode ->
            modes.addView(UiAnnotations.label(RadioButton(this).apply {
                id = View.generateViewId()
                text = descriptions.getValue(mode)
                isChecked = selected == mode
                setOnCheckedChangeListener { _, checked -> if (checked) selected = mode }
            }))
        }
        card.addView(modes)
        card.addView(hint("启动后立即播放。打扰模式每隔一分钟换下一段，超过一分钟的音频到点切换；强打扰模式完整播完后随机接下一段；噪音模式保持三路，哪一路结束就单独补一段。"))
        val count = runCatching { assets.list("disturbance_audio").orEmpty().size }.getOrDefault(0)
        card.addView(hint("内置 $count 段本地音频。三个模式互斥，点击启动才生效；切到后台也能播放，页面和播放通知都能停止。使用媒体音量，不会自动调高音量。"))
        val status = infoText("未启动")
        card.addView(status)
        val start = dashboard.button("启动所选模式", primary = true) {
            DisturbanceAudioService.start(this, selected)
        }
        val stop = dashboard.button("停止所有音频") { DisturbanceAudioService.stop(this) }
        card.addView(dashboard.actionRow(start, stop))
        card.addView(hint("与 QQ 自动回复、彩蛋总开关独立。来电、耳机断开或其他音频接管时停止；停止、进程结束或重启手机后不会自行恢复。"))

        val observer: (DisturbanceAudioState.Status) -> Unit = { state ->
            status.text = state.mode?.let { it.title + " · " + state.message } ?: state.message
            stop.isEnabled = state.mode != null
        }
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) { DisturbanceAudioState.observe(observer) }
            override fun onViewDetachedFromWindow(view: View) { DisturbanceAudioState.remove(observer) }
        })
        observer(DisturbanceAudioState.current)
        card
    }
}
