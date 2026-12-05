package com.miaomiao.assistant.pet

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.Settings
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.miaomiao.assistant.ui.*
import com.miaomiao.assistant.R

class PetActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var state: TextView
    private lateinit var start: Button
    private lateinit var stop: Button
    private lateinit var sleep: Button
    private var preview: PetAnimationView? = null
    private var catalog = emptyList<PetAssets.Animation>()
    private val tick = object : Runnable {
        override fun run() {
            state.text = if (PetService.running) getString(R.string.pet_running_status, PetService.status, PetService.animation)
                else PetService.status
            start.isEnabled = !PetService.running
            stop.isEnabled = PetService.running
            sleep.isEnabled = PetService.running
            sleep.text = if (PetService.isSleeping) "叫醒大肥鱼" else "让大肥鱼睡觉"
            main.postDelayed(this, 700L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        val dashboard = HomeDashboard(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        page.addView(title("🐋 大肥鱼宠物喵"))
        page.addView(infoText("点击互动，按住拖动后快速松手可以甩出；碰到屏幕边界会反弹并逐渐停下。飞行中点中可见身体，速度达到 400 dp/s 就会显示得分和命中速度。纯本地播放，无需 Shizuku 或 AI 密钥。"))
        page.addView(hint(getString(R.string.pet_storage_notice)))
        if (runCatching { StatFs(filesDir.absolutePath).availableBytes < 500L * 1024 * 1024 }.getOrDefault(false)) {
            page.addView(infoText(getString(R.string.pet_storage_low)))
        }
        catalog = runCatching { PetAssets.catalog(this) }.getOrDefault(emptyList())
        if (catalog.isNotEmpty()) {
            preview = PetAnimationView(this).also { view ->
                page.addView(view, LinearLayout.LayoutParams(-1, dp(150)))
                catalog.find { it.name == PetPolicy.IDLE }?.let { view.play(it, true) }
                view.failed = { state.text = "动画预览无法读取，请更新应用后重试" }
            }
        }
        val controls = dashboard.card("宠物小窗")
        state = infoText(PetService.status)
        controls.addView(state)
        start = dashboard.button("启动大肥鱼宠物", primary = true) {
            if (!Settings.canDrawOverlays(this)) {
                SettingsDialogBuilder(this).setTitle("先允许显示悬浮窗喵")
                    .setMessage("宠物要出现在其他应用上方，需要悬浮窗权限。授权回来后，请再点一次启动。")
                    .setNegativeButton("取消", null).setPositiveButton("去授权") { _, _ ->
                        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                            .onFailure { Toast.makeText(this, "请在系统设置中为本应用开启悬浮窗权限", Toast.LENGTH_LONG).show() }
                    }.show()
            } else if (catalog.isEmpty()) Toast.makeText(this, "宠物素材缺失，请更新应用", Toast.LENGTH_LONG).show()
            else PetService.start(this)
        }
        stop = dashboard.button("停止宠物") { PetService.stop(this) }
        controls.addView(dashboard.actionRow(start, stop))
        sleep = dashboard.button("让大肥鱼睡觉") { PetService.setSleep(!PetService.isSleeping) }
        controls.addView(sleep)
        controls.addView(dashboard.button("选择动作 · ${catalog.size} 段") { chooseAnimation() })
        controls.addView(dashboard.button("回到屏幕内") {
            val size = getSharedPreferences(PetService.PREFS, MODE_PRIVATE).getInt("size", 240)
            PetService.setSize(size)
        })
        controls.addView(hint("长按进入抓取，来回拖动后甩出；轻放或取消触摸不抛掷。飞行时点击身体会抓住并按速度计分，透明区域不计分。分数只在本次运行保留。管理页面可从通知打开；睡着后点击叫醒。小窗会占用矩形范围内的触摸，可缩小或停止。"))
        controls.addView(hint("息屏、锁屏、假息屏和打开本页时隐藏宠物并暂停动画；亮屏解锁或离开本页后恢复。进程结束或重启手机后不会自动启动，通知里也可停止。"))
        page.addView(controls)
        val preferences = getSharedPreferences(PetService.PREFS, MODE_PRIVATE)
        val appearance = dashboard.card("大小与动作")
        val width = PetPolicy.size(preferences.getInt("size", 240))
        val label = infoText(getString(R.string.pet_window_width, width))
        appearance.addView(label)
        appearance.addView(SeekBar(this).apply {
            max = 240; progress = width - 160
            contentDescription = "宠物小窗大小"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val size = PetPolicy.size(progress + 160)
                    label.text = getString(R.string.pet_window_width, size)
                    if (fromUser) {
                        preferences.edit().putInt("size", size).apply()
                        PetService.setSize(size)
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        })
        appearance.addView(checkBox("闲着时随机做动作").apply {
            isChecked = preferences.getBoolean("random", true)
            setOnCheckedChangeListener { _, value -> preferences.edit().putBoolean("random", value).apply() }
        })
        appearance.addView(hint("关闭随机动作后，当前动作播完就回到待机。状态表演只用于点播，不代表真实 AI 工作状态或账户余额。"))
        appearance.addView(hint(getString(R.string.pet_settings_transfer)))
        page.addView(appearance)
        val credits = dashboard.card("开源来源与形象授权")
        credits.addView(infoText(PetCredits.TEXT).apply {
            setTextIsSelectable(true)
            Linkify.addLinks(this, Linkify.WEB_URLS)
            movementMethod = LinkMovementMethod.getInstance()
        })
        credits.addView(dashboard.button("查看 MIT 许可原文") {
            val license = assets.open("dsh_pet/LICENSE-MIT.txt").bufferedReader().use { it.readText() }
            SettingsDialogBuilder(this).setTitle("dsh-pet · MIT License").setMessage(license).setPositiveButton("关闭", null).show()
        })
        page.addView(credits)
        page.addView(dashboard.button("返回设置") { finish() })
        setContentView(ScrollView(this).apply { addView(page) })
        page.post { SettingsPageStyle.page(page) }
    }

    private fun chooseAnimation() {
        val groups = catalog.groupBy { PetPolicy.category(it.name) }
        val titles = groups.keys.toList()
        SettingsDialogBuilder(this).setTitle("选择动作分类").setItems(titles.toTypedArray()) { _, i ->
            val entries = groups.getValue(titles[i])
            SettingsDialogBuilder(this).setTitle(titles[i]).setItems(entries.map { it.name }.toTypedArray()) { _, n ->
                val entry = entries[n]
                preview?.play(entry, true)
                if (PetService.running) PetService.play(entry.name)
                else Toast.makeText(this, "正在本页预览；启动宠物后也可在小窗播放", Toast.LENGTH_SHORT).show()
            }.show()
        }.show()
    }

    override fun onStart() {
        super.onStart()
        PetService.settingsVisible = true
        preview?.pause(false)
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacksAndMessages(null)
        preview?.pause(true)
        PetService.settingsVisible = false
        super.onStop()
    }

    override fun onDestroy() {
        preview?.dispose()
        preview = null
        super.onDestroy()
    }
}
