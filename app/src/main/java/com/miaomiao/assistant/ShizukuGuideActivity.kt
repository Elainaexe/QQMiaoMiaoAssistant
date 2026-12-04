package com.miaomiao.assistant

import com.miaomiao.assistant.ui.AppTheme
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.miaomiao.assistant.core.ShizukuBridge

/**
 * Shizuku 独立教程页：把「装 Shizuku → 配对 → 各品牌适配 → 授权 → 验证」整套步骤写清楚，
 * 覆盖 ColorOS/一加、MIUI/小米、华为 EMUI、魅族 Flyme、索尼及通用注意项。
 * 与设置页 / 处理历史完全分开，新手照着一步步点即可。
 */
class ShizukuGuideActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        com.miaomiao.assistant.ui.AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }

        root.addView(title("🪄 Shizuku 使用教程"))

        root.addView(hint(
            "想让它在你黑屏的时候也自动回复，就要先做完下面这些设置。\n\n" +
                "这些操作有点绕，别怕，照着一步步点就行；卡住了可以截图问我。",
            "#6B4F3A", 14f
        ))

        // ---- 一、通用步骤 ----
        root.addView(section("一、通用步骤（所有手机都要做）"))
        val steps = listOf(
            "第 1 步 · 连 WiFi：手机连到一个 WiFi 网络（不能用移动数据 / 热点）。",
            "第 2 步 · 装 Shizuku：回设置页点「一键安装 / 打开 Shizuku（内置）」，按提示装好。",
            "第 3 步 · 开开发者选项：设置 → 关于本机 → 连点「版本号」7 次。",
            "第 4 步 · 开无线调试：开发者选项 →「无线调试」→ 打开开关。",
            "第 5 步 · 配对（手机自己配自己，不用电脑）：打开 Shizuku →「通过无线调试启动」→ 按提示到系统「无线调试」点「使用配对码配对设备」→ 记下 6 位配对码 → 回 Shizuku 输入（或自动弹出）→ 显示「Shizuku 正在运行」。",
            "第 6 步 · 授权：回设置页点「去 Shizuku 授权」→ 在 Shizuku 弹出的授权页点「允许」；没弹就去通知栏找那条通知点开。",
            "第 7 步 · 验证：点「测试 Shizuku」看到「权限正常」就说明成功了；设置页的检查里「Shizuku 已连接」会变绿 ✅。"
        )
        steps.forEach { root.addView(step(it)) }

        // ---- 二、各品牌适配 ----
        root.addView(section("二、各品牌专属设置（遇到对应问题看这里）"))

        root.addView(sub("一加 / OPPO（ColorOS，含 ColorOS 16）"))
        root.addView(hint(
            "会遇到：提示「adb 权限受限」。\n" +
                "ColorOS 16 把这个开关藏起来了：\n" +
                "① 设置 → 搜「语言」→ 系统语言切到 English；\n" +
                "② 进 Developer Options（开发者选项）→ 拉到最底部 → 打开「Disable system optimization」（弹窗选 Turn on anyway）；\n" +
                "③ 语言切回中文；④ 重新启动 Shizuku（重配一次）。\n" +
                "旧版 ColorOS：开发者选项底部直接找「禁止权限监控」→ 打开。"
        ))

        root.addView(sub("小米 / POCO（MIUI / 澎湃 OS）"))
        root.addView(hint(
            "① 点「输入配对码」立刻失败 → 系统「通知管理」里把通知样式改成「原生样式」；\n" +
                "② 「adb 权限受限」→ 开发者选项里开「USB 调试（安全设置）」（注意它和「USB 调试」是分开的两个开关）；\n" +
                "③ 别用「手机管家」扫描清理，它会关掉开发者选项。"
        ))

        root.addView(sub("华为 / 荣耀（EMUI / HarmonyOS）"))
        root.addView(hint("在开发者选项里开启「“仅充电”模式下允许 ADB 调试」。"))

        root.addView(sub("魅族（Flyme）"))
        root.addView(hint("在开发者选项里关闭「Flyme 支付保护」。"))

        root.addView(sub("索尼（Sony）"))
        root.addView(hint("连接 USB 后别点弹出的那个对话框，它会改掉 USB 使用模式。"))

        root.addView(sub("所有设备通用注意"))
        root.addView(hint(
            "· 让 Shizuku 允许后台运行，并在最近任务里锁定；\n" +
                "· 不要关闭「开发者选项」和「USB 调试」；\n" +
                "· USB 用法设为「仅充电」；\n" +
                "· Android 11+ 在开发者选项开启「停用 adb 授权超时」。"
        ))

        root.addView(sub("其他品牌（vivo / 三星等）"))
        root.addView(hint(
            "若提示「adb 权限受限」，到开发者选项里找类似「权限监控 / 安全」的开关关掉；\n" +
                "或按「你的品牌 + shizuku adb 权限受限」到网上搜官方解法，通常就是关掉某个「安全 / 监控 / 保护」开关。"
        ))

        // ---- 底部操作 ----
        root.addView(Button(this).apply {
            text = "🔑 去 Shizuku 授权"
            setOnClickListener {
                Toast.makeText(this@ShizukuGuideActivity, ShizukuBridge.request(), Toast.LENGTH_LONG).show()
            }
        })
        root.addView(Button(this).apply {
            text = "↩ 回设置"
            setOnClickListener { finish() }
        })

        setContentView(ScrollView(this).apply { addView(root); post { com.miaomiao.assistant.ui.SettingsPageStyle.page(root) } })
    }

    // ---- UI 工具 ----

    private fun title(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 21f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(AppTheme.color("#4A3B32"))
    }

    private fun section(text: String): TextView = com.miaomiao.assistant.ui.SettingsHeading(this, pageTitle = false).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(AppTheme.color("#FF8A65"))
        setPadding(0, dp(18), 0, dp(4))
    }

    private fun sub(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(AppTheme.color("#6D4C41"))
        setPadding(0, dp(10), 0, dp(2))
    }

    private fun step(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(AppTheme.color("#4A3B32"))
        setLineSpacing(3f, 1f)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun hint(text: String, color: String = "#9B8B80", size: Float = 13f): TextView = com.miaomiao.assistant.ui.UiAnnotations.description(TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(AppTheme.color(color))
        setLineSpacing(3f, 1f)
        setPadding(0, dp(4), 0, dp(4))
    })

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}