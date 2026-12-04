package com.miaomiao.assistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.*
import com.miaomiao.assistant.chat.*
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.PersonaProvider
import com.miaomiao.assistant.ui.*

/** A full settings page with one explicit save for connection fields and immediate persona toggles. */
class DirectChatSettingsActivity : Activity(), ThemeScopeOwner {
    override val chatAppearance: Boolean get() = true
    private lateinit var cfg: AppConfig
    private lateinit var connection: DirectChatConnection
    private lateinit var store: DirectChatStore
    private lateinit var base: EditText
    private lateinit var model: EditText
    private lateinit var key: EditText
    private lateinit var network: CheckBox
    private lateinit var personaInfo: TextView
    private lateinit var appearanceButton: Button
    private var dirty = false

    override fun onCreate(state: Bundle?) {
        com.miaomiao.assistant.ui.AppTheme.apply(this)
        super.onCreate(state)
        cfg = AppConfig(this); connection = DirectChatConnection(this); store = DirectChatStore(this)
        val dashboard = HomeDashboard(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(24))
            setBackgroundColor(AppTheme.color(this@DirectChatSettingsActivity, "#FFFBF7"))
        }
        page.addView(dashboard.button("‹ 返回对话") { leave() })
        page.addView(title("对话设置喵"))
        val persona = dashboard.card("对话人格")
        val chatId = intent.getStringExtra("conversation").orEmpty().ifBlank { store.activeId }
        val current = store.list().firstOrNull { it.id == chatId }
        persona.addView(CheckBox(this).apply {
            text = "使用现有 AI 人格"; isChecked = current?.usePersona ?: store.defaultPersona
            setOnCheckedChangeListener { button, checked ->
                try {
                    store.list().firstOrNull { it.id == chatId }?.let { store.save(it.copy(usePersona = checked)) }
                    store.defaultPersona = checked
                } catch (_: Exception) {
                    button.setOnCheckedChangeListener(null); button.isChecked = !checked
                    Toast.makeText(this@DirectChatSettingsActivity, "人格设置未能保存，请重新进入此页重试", Toast.LENGTH_LONG).show()
                }
            }
        })
        personaInfo = hint(""); persona.addView(personaInfo)
        persona.addView(dashboard.button("选择 / 管理人格") { startActivity(Intent(this, PersonaLibraryActivity::class.java)) })
        page.addView(persona)

        page.addView(dashboard.card("AI 对话外观").apply {
            addView(hint("独立对话可以使用自己的配色，不会改变助手主页和其他设置页面。"))
            appearanceButton = dashboard.button("个性化换色") {
                if (dirty && !save()) return@button
                startActivity(Intent(this@DirectChatSettingsActivity, PersonalizationActivity::class.java)
                    .putExtra(PersonalizationActivity.EXTRA_CHAT_PALETTE, true))
            }
            addView(appearanceButton)
        })

        page.addView(dashboard.card("AI 花费喵").apply {
            addView(dashboard.button("看用量 / 设每日上限喵") {
                if (dirty && !save()) return@button
                AiUsagePanel.show(this@DirectChatSettingsActivity,cfg)
            })
        })
        val service = dashboard.card("AI 服务连接")
        service.addView(hint("地址、密钥和联网许可与现有 AI 服务共用；本页模型仅用于独立对话，不会更改 QQ 自动回复的模型。换模型照服务商文档抄，本鱼实测过的只有 DeepSeek 和 OpenAI 两家喵。"))
        network = CheckBox(this).apply { text = "允许连接 AI 服务"; isChecked = cfg.allowNetwork }
        service.addView(network)
        fun field(label: String, value: String, secret: Boolean = false): EditText {
            service.addView(TextView(this).apply { text = label; setPadding(0, dp(10), 0, dp(4)) })
            return EditText(this).apply {
                isSingleLine = true; setText(value)
                inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
                if (secret && android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { dirty = true }
                    override fun afterTextChanged(s: android.text.Editable?) {}
                })
                service.addView(this, LinearLayout.LayoutParams(-1, -2))
            }
        }
        base = field("服务地址", cfg.aiBaseUrl.ifBlank { AiEndpoint.DEEPSEEK_BASE_URL })
        model = field("独立对话模型", connection.settings(cfg).model)
        key = field("API 密钥", cfg.aiApiKey, true)
        service.addView(hint(AiServiceHelp.MODELS))
        AiServiceHelp.bind(service, base, model)
        AiConnectionTest.add(this,service,cfg,
            preview = { com.miaomiao.assistant.core.AiConnectionProbe.Settings(base.text.toString().trim(),key.text.toString(),model.text.toString().trim()) },
            networkAllowed = { network.isChecked }) {
            if (!save()) null else com.miaomiao.assistant.core.AiConnectionProbe.Settings(
                cfg.aiBaseUrl,cfg.aiApiKey,connection.settings(cfg).model)
        }
        service.addView(dashboard.button("使用 DeepSeek 图片与文件模型") {
            base.setText(AiEndpoint.DEEPSEEK_BASE_URL); model.setText(DirectChatPolicy.DEEPSEEK_MODEL)
        })
        service.addView(hint("官方图片、文件和智能搜索使用 deepseek-flash。选择附件后，点发送才上传；接口及文档解析按服务商规则计费。别家模型不一定认附件，自己试喵。"))
        service.addView(dashboard.button("保存连接设置", primary = true) { save() })
        network.setOnCheckedChangeListener { _, _ -> dirty = true }
        page.addView(service)
        page.addView(dashboard.card("当前对话").apply {
            addView(dashboard.button("导出 / 重命名 / 删除当前对话") {
                if (dirty && !save()) return@button
                setResult(RESULT_OK, Intent().putExtra("conversation_options", true)); finish()
            })
        })
        setContentView(ScrollView(this).apply { addView(page) })
        SettingsPageStyle.standalone(page)
        dirty = false
    }

    override fun onResume() {
        super.onResume()
        if (::personaInfo.isInitialized) personaInfo.text = "当前人格：${PersonaProvider.ai(cfg).name}。关闭后使用普通助手，新对话沿用最后一次选择。"
        if (::appearanceButton.isInitialized) {
            val selected = AppTheme.chatSelection?.let { id -> AppPalettes.find(id).name } ?: "跟随全局"
            appearanceButton.text = "‹ 个性化换色 · $selected ›"
        }
    }

    private fun save(): Boolean {
        val url = base.text.toString().trim(); val selected = model.text.toString().trim()
        if (runCatching { com.miaomiao.assistant.core.AiProtocol.url(url, selected) }.isFailure) { base.error = "请填写完整的 http 或 https 地址"; return false }
        AiEndpoint.connectionProblem(url)?.let { base.error = it; return false }
        if (selected.isBlank()) { model.error = "请填写模型名"; return false }
        if (AiEndpoint.requiresKey(url) && key.text.isBlank()) { key.error = "此服务需要 API 密钥"; return false }
        cfg.aiBaseUrl = url; cfg.aiApiKey = key.text.toString().trim(); cfg.allowNetwork = network.isChecked
        connection.model = selected; dirty = false
        Toast.makeText(this, "已保存对话连接设置", Toast.LENGTH_SHORT).show()
        return true
    }
    private fun leave() {
        if (!dirty) { finish(); return }
        SettingsDialogBuilder(this).setTitle("保存连接设置？").setMessage("人格开关已即时保存，连接字段还没有保存。")
            .setNegativeButton("继续编辑", null).setNeutralButton("放弃更改") { _, _ -> finish() }
            .setPositiveButton("保存并返回") { _, _ -> if (save()) finish() }.show()
    }
    override fun onBackPressed() = leave()
}
