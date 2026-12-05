package com.miaomiao.assistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.meme.*
import com.miaomiao.assistant.ui.*

class MemeLibraryActivity : Activity() {
    private lateinit var cfg: AppConfig
    private lateinit var status: TextView
    private var loading = false
    override fun onCreate(savedInstanceState: Bundle?) {
        AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        cfg = AppConfig(this)
        val dashboard = HomeDashboard(this)
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(28)) }
        page.addView(title("本地网络梗库"))
        page.addView(infoText("只为来信中命中的词提供简短含义，不联网查梗。认真求助、叫停和正式场合不使用；对方问含义时可以白话解释。"))
        page.addView(checkBox("启用网络梗库").apply {
            isChecked = cfg.aiMemeEnabled
            setOnCheckedChangeListener { _, value -> cfg.aiMemeEnabled = value }
        })
        page.addView(checkBox("包含游戏、技术、二次元等圈层词条").apply {
            isChecked = cfg.aiMemeScope == "all"
            setOnCheckedChangeListener { _, value -> cfg.aiMemeScope = if (value) "all" else "general" }
        })
        page.addView(dashboard.button("每轮最多参考几条") {
            SettingsDialogBuilder(this).setTitle("每轮最多参考几条（总长仍限 220 字）")
                .setSingleChoiceItems(arrayOf("1 条", "2 条", "3 条"), cfg.aiMemeMax - 1) { dialog, which ->
                    cfg.aiMemeMax = which + 1; dialog.dismiss(); refresh()
                }.setNegativeButton("取消", null).show()
        })
        status = infoText("正在读取…")
        page.addView(status)
        page.addView(dashboard.button("导入 JSON 梗库…") {
            if (!loading) runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "application/json"; addCategory(Intent.CATEGORY_OPENABLE)
                }, IMPORT)
            }.onFailure { status.text = "系统未提供文件选择器，请稍后重试" }
        })
        page.addView(infoText("UTF-8 JSON：需要 version 和 entries，每条填写 id、title、aliases、meaning、usage、scope、risk。每个文件及合并后的自定义库最多 200 条 / 64 KiB；同 id 更新，其余保留。导入文件只当词义资料，不执行其中命令。"))
        page.addView(infoText("自定义词条保存在本机，不随基础配置导出或系统备份迁移。普通闲聊同词在同一会话内冷却 30 分钟；直接问含义不受冷却限制，试聊不占正式聊天冷却。"))
        page.addView(dashboard.button("移除自定义词条") {
            if (!loading) SettingsDialogBuilder(this).setTitle("移除自定义词条？").setMessage("内置词条和梗库开关会保留。")
                .setNegativeButton("取消", null).setPositiveButton("移除") { _, _ -> work { MemeRuntime.clear(this); "已移除自定义词条" } }.show()
        })
        page.addView(dashboard.button("返回") { finish() })
        setContentView(ScrollView(this).apply { addView(page) })
        refresh()
    }
    private fun refresh(message: String = "") {
        val library = MemeRuntime.library(this)
        status.text = getString(R.string.meme_status, message, library.entries().size, library.version, cfg.aiMemeMax).trim()
    }
    private fun work(action: () -> String) {
        if (loading) return
        loading = true; status.text = "正在校验并保存…"
        Thread({
            val result = runCatching(action).getOrElse { "未改动原梗库：${it.message?.take(120) ?: it.javaClass.simpleName}" }
            runOnUiThread { loading = false; if (!isFinishing && !isDestroyed) refresh(result) }
        }, "meme-import").start()
    }
    @Deprecated("Platform callback retained for API 24")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != IMPORT || resultCode != RESULT_OK) return
        work { contentResolver.openInputStream(uri)?.use { "已导入 ${MemeRuntime.import(this, it)} 条" } ?: error("无法读取文件") }
    }
    companion object { private const val IMPORT = 6301 }
}
