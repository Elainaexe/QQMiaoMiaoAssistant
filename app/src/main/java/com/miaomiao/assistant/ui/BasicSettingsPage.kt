package com.miaomiao.assistant.ui

import android.content.Context
import android.widget.CheckBox
import android.widget.LinearLayout
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.ShizukuBridge
import com.miaomiao.assistant.service.QQAccessibilityService

/** General preferences shared verbatim by the full and Basic editions. */
object BasicSettingsPage {
    const val PAGE_INDEX = 19
    data class Controls(val view: LinearLayout, val annotations: CheckBox, val floating: CheckBox,
                        val mischief: CheckBox, val gameLaunchHint: CheckBox,
                        val achievementToast: CheckBox, val hiddenHints: CheckBox,
                        val debugLogs: CheckBox, val batteryReminder: CheckBox, val memeEnabled: CheckBox,
                        val memeSummary: android.widget.TextView)

    fun build(context: Context): Controls = with(context) {
        val dashboard = HomeDashboard(this)
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(title("基础设置喵"))
        val appearance = dashboard.card("界面显示")
        val annotations = dashboard.toggle("显示功能注释（包含按钮下说明和括号提示）")
        appearance.addView(annotations)
        appearance.addView(hint("熟悉功能后可以关闭说明，随时回到这里重新开启。运行状态、错误、教程正文和输入内容会保留。"))
        val floating = dashboard.toggle("显示悬浮球")
        appearance.addView(floating)
        appearance.addView(hint("点悬浮球展开控制面板，拖动边框可移动或缩放。"))
        appearance.addView(dashboard.button("‹ 个性化 · 界面配色 ›") {
            startActivity(android.content.Intent(this, com.miaomiao.assistant.PersonalizationActivity::class.java))
        })
        page.addView(appearance)

        val extras = dashboard.card("彩蛋与成就")
        val gameLaunchHint = dashboard.toggle("游戏启动提示（默认开启）")
        extras.addView(gameLaunchHint)
        extras.addView(hint("助手运行时，打开游戏会显示启动提示；原神会先播放音频，约 1 秒后显示提示。独立于彩蛋和自动回复开关，无需 Shizuku。"))
        val mischief = dashboard.toggle("开启彩蛋功能（默认关闭）")
        extras.addView(mischief)
        extras.addView(hint("助手运行期间可能遇到一些小惊喜，内容留给你自己去发现。开启后可能切后台、拉回 QQ、锁屏；锁屏需要已启动并授权的 Shizuku。"))
        val achievementToast = dashboard.toggle("成就提示（点亮时弹一句提示）")
        val hiddenHints = dashboard.toggle("隐藏成就显示谜语")
        extras.addView(achievementToast)
        extras.addView(hiddenHints)
        page.addView(extras)

        val memes = dashboard.card("本地网络梗库")
        val memeEnabled = dashboard.toggle("启用网络梗库")
        memes.addView(memeEnabled)
        val memeSummary = infoText("")
        memes.addView(memeSummary)
        memes.addView(hint("只参考命中的词义，不联网；默认只用通用词条。"))
        memes.addView(dashboard.button("管理 / 导入梗库…") {
            startActivity(android.content.Intent(this, com.miaomiao.assistant.MemeLibraryActivity::class.java))
        })
        page.addView(memes)

        val maintenance = dashboard.card("运行与排查")
        val batteryReminder = dashboard.toggle("启动时提醒电池白名单")
        val debugLogs = dashboard.toggle("记录详细日志（只在排查问题时开启）")
        maintenance.addView(batteryReminder)
        maintenance.addView(debugLogs)
        maintenance.addView(hint("详细日志默认关闭，只记录收到和发出的消息。开启后才记录页面识别、跳过原因、AI 决策等排查信息，导出也遵循此开关。"))
        maintenance.addView(hint("电池白名单的系统设置入口仍在首页权限检查中；页面采集、配置导入导出在本页的「工具与数据」中。"))
        page.addView(maintenance)
        Controls(page, annotations, floating, mischief, gameLaunchHint, achievementToast, hiddenHints, debugLogs, batteryReminder, memeEnabled, memeSummary)
    }

    fun load(controls: Controls, cfg: AppConfig) {
        controls.memeEnabled.setOnCheckedChangeListener(null)
        controls.memeEnabled.isChecked = cfg.aiMemeEnabled
        controls.memeEnabled.setOnCheckedChangeListener { _, value -> cfg.aiMemeEnabled = value }
        val library = com.miaomiao.assistant.core.meme.MemeRuntime.library(cfg.applicationContext)
        controls.memeSummary.text = controls.view.context.getString(com.miaomiao.assistant.R.string.meme_summary, library.entries().size, library.version)
        controls.annotations.setOnCheckedChangeListener(null)
        controls.annotations.isChecked = cfg.showUiAnnotations
        controls.annotations.setOnCheckedChangeListener { _, checked ->
            cfg.showUiAnnotations = checked
            UiAnnotations.refresh(checked)
        }
        controls.batteryReminder.setOnCheckedChangeListener(null)
        controls.batteryReminder.isChecked = !cfg.batteryReminderDismissed
        controls.batteryReminder.setOnCheckedChangeListener { _, checked -> cfg.batteryReminderDismissed = !checked }
        controls.mischief.setOnCheckedChangeListener(null)
        controls.mischief.isChecked = cfg.mischiefEnabled
        controls.mischief.setOnCheckedChangeListener { button, checked ->
            cfg.mischiefEnabled = checked
            if (checked && !ShizukuBridge.hasShellPower()) {
                SettingsDialogBuilder(button.context)
                    .setTitle("彩蛋已开启，Shizuku 尚未就绪")
                    .setMessage("${ShizukuBridge.describe()}\n\n彩蛋的锁屏效果需要启动 Shizuku，并授权本应用；目前其他彩蛋效果仍可运行喵。")
                    .setPositiveButton("知道了喵", null)
                    .setNeutralButton("查看 Shizuku 教程") { _, _ ->
                        button.context.startActivity(android.content.Intent(
                            button.context, com.miaomiao.assistant.ShizukuGuideActivity::class.java))
                    }.show()
            }
        }
        controls.gameLaunchHint.setOnCheckedChangeListener(null)
        controls.gameLaunchHint.isChecked = cfg.gameLaunchHintEnabled
        controls.gameLaunchHint.setOnCheckedChangeListener { _, checked ->
            cfg.gameLaunchHintEnabled = checked
            QQAccessibilityService.instance?.refreshGameLaunchHint()
        }
        UiAnnotations.refresh(cfg.showUiAnnotations)
    }
}
