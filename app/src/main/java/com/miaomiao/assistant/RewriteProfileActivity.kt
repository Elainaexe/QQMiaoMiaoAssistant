package com.miaomiao.assistant

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AchievementTracker
import com.miaomiao.assistant.core.RewriteProfile
import com.miaomiao.assistant.core.RewriteProfileLibrary
import com.miaomiao.assistant.ui.infoText
import com.miaomiao.assistant.ui.hint
import com.miaomiao.assistant.ui.normalizeMultilineInput
import com.miaomiao.assistant.ui.normalizeMultilineLines
import com.miaomiao.assistant.ui.rowEdit
import com.miaomiao.assistant.ui.sectionTitle
import com.miaomiao.assistant.ui.title
import java.util.UUID

/**
 * 自定义改写的三级页面：列表 + 编辑都在这里，不再把四条长输入框塞在人设页。
 * 每个方案独立保存替换规则、语气词、颜文字和小剧场；切换方案会立即写回运行配置。
 */
class RewriteProfileActivity : Activity() {
    private lateinit var cfg: AppConfig
    private var editing: RewriteProfile? = null
    private var dirty = false

    override fun onCreate(state: Bundle?) {
        com.miaomiao.assistant.ui.AppTheme.apply(this)
        super.onCreate(state)
        cfg = AppConfig(this)
        list()
    }

    private fun content(pageTitle: String): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
            addView(this@RewriteProfileActivity.title(pageTitle))
        }
        setContentView(ScrollView(this).apply { addView(column); post { com.miaomiao.assistant.ui.SettingsPageStyle.page(column) } })
        return column
    }

    private fun button(body: LinearLayout, text: String, action: () -> Unit) =
        body.addView(Button(this).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener { action() }
        })

    private fun list() {
        editing = null
        dirty = false
        val profiles = cfg.rewriteProfiles()
        val activeId = cfg.activeRewriteProfileId
        val body = content("自定义改写方案")
        body.addView(hint("这里保存整套自定义内容，可以存多套、随时切换。选择人设里的「自定义」时，只套用当前方案；其他内置人设仍使用各自词表，并叠加当前方案。"))
        body.addView(infoText("当前共 ${profiles.size}/${RewriteProfileLibrary.MAX_PROFILES} 套。方案只保存在本机，会随设置导出；聊天正文不会写入方案。"))

        if (profiles.isEmpty()) {
            body.addView(sectionTitle("还没有保存过方案"))
            body.addView(hint("你以前填在主页面的自定义内容还在，可以先把它存成第一套，再继续新建。"))
            button(body, "把当前自定义内容保存为第一套") { saveCurrentAsProfile() }
        } else {
            profiles.forEach { profile ->
                val active = profile.id == activeId
                button(body, "${if (active) "✅ " else ""}${profile.name}\n" +
                    "规则 ${profile.rulesText.lines().count { it.isNotBlank() }} 条 · " +
                    "语气词 ${splitCount(profile.suffixesText)} 个 · " +
                    "颜文字 ${profile.emojisText.lines().count { it.isNotBlank() }} 个 · " +
                    "小剧场 ${profile.phrasesText.lines().count { it.isNotBlank() }} 条" +
                    if (active) "\n使用中，点开可编辑或切换" else "\n点开使用 / 编辑 / 复制 / 删除") {
                    showProfileMenu(profile, active)
                }
            }
        }
        body.addView(sectionTitle("管理"))
        button(body, "新建空白方案") {
            edit(RewriteProfile(name = RewriteProfileLibrary.uniqueName("自定义方案", cfg.rewriteProfiles())))
        }
        if (profiles.isNotEmpty()) {
            button(body, "把当前运行内容另存为新方案") { saveCurrentAsProfile() }
        }
        button(body, "返回人设页") { finish() }
    }

    private fun splitCount(text: String) =
        text.split(',', '，', ';', '；', '\n').count { it.isNotBlank() }

    private fun showProfileMenu(profile: RewriteProfile, active: Boolean) {
        val actions = if (active) arrayOf("编辑", "复制", "删除")
        else arrayOf("使用这套", "编辑", "复制", "删除")
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle(profile.name).setItems(actions) { _, which ->
            val action = actions[which]
            when (action) {
                "使用这套" -> use(profile)
                "编辑" -> edit(profile)
                "复制" -> edit(profile.copy(
                    id = UUID.randomUUID().toString(),
                    name = RewriteProfileLibrary.uniqueName(profile.name + "副本", cfg.rewriteProfiles())
                ))
                "删除" -> confirmDelete(profile, active)
            }
        }.show()
    }

    private fun use(profile: RewriteProfile) {
        applyProfile(profile)
        Toast.makeText(this, "已切换到「${profile.name}」，人设页会立即使用", Toast.LENGTH_SHORT).show()
        list()
    }

    private fun confirmDelete(profile: RewriteProfile, active: Boolean) {
        val message = if (active) "这是当前使用中的方案。删除后不会清空已经生效的自定义内容，但下次不能再切回这套。" else "删除后无法恢复。"
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("删除「${profile.name}」？").setMessage(message)
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                cfg.deleteRewriteProfile(profile.id)
                list()
            }.show()
    }

    private fun saveCurrentAsProfile() {
        val name = RewriteProfileLibrary.uniqueName("当前方案", cfg.rewriteProfiles())
        val profile = RewriteProfile(
            name = name,
            rulesText = rulesToText(cfg.customRules),
            suffixesText = cfg.customSuffixes.joinToString(","),
            emojisText = cfg.customEmojis.joinToString("\n"),
            phrasesText = cfg.customPhrases.joinToString("\n")
        )
        runCatching { cfg.saveRewriteProfile(profile); applyProfile(profile) }
            .onSuccess { list() }
            .onFailure { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
    }

    private fun edit(profile: RewriteProfile) {
        editing = profile
        dirty = false
        val body = content(if (cfg.rewriteProfiles().any { it.id == profile.id }) "编辑改写方案" else "新建改写方案")
        val fields = linkedMapOf<String, EditText>()
        fun field(key: String, label: String, hintText: String, value: String, lines: Int) {
            body.addView(rowEdit(label, hintText, lines) { fields[key] = it; it.setText(value) })
        }

        field("name", "方案名（1～12 字）", "例如：猫娘加料版、冷淡短句、我的口癖", profile.name, 1)
        body.addView(sectionTitle("替换规则"))
        field("rules", "自定义替换规则", "每行一条：原文=替换文\n例如：你=主人\n正则：regex:你{2,}=你你\n以 # 开头的行为注释，不生效", profile.rulesText, 6)
        body.addView(sectionTitle("句末装饰"))
        field("suffixes", "自定义句末语气词", "逗号分隔，每次随机挑一个加在句末\n例如：喵,喵喵~,nya~", profile.suffixesText, 2)
        field("emojis", "自定义颜文字 / 表情", "每行一个，每次随机挑一个加在消息末尾\n例如：\n(>ω<)\n(ฅ´ω`ฅ)", profile.emojisText, 4)
        field("phrases", "自定义小剧场文案", "每行一条，随机追加在消息末尾\n例如：\n抱抱你\n摸摸头", profile.phrasesText, 3)
        body.addView(hint("保存后会立即成为当前方案。留空表示该部分不加自定义内容；内置人设自己的词表仍会叠加。"))

        val save = Button(this).apply {
            text = "保存并启用这套方案"
            isAllCaps = false
        }
        body.addView(save)
        fields.values.forEach { editText ->
            editText.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { dirty = true }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        save.setOnClickListener {
            fun value(key: String) = normalizeMultilineInput(fields.getValue(key).text.toString())
            runCatching {
                val updated = profile.copy(
                    name = value("name"),
                    rulesText = value("rules"),
                    suffixesText = value("suffixes"),
                    emojisText = value("emojis"),
                    phrasesText = value("phrases")
                )
                cfg.saveRewriteProfile(updated)
                applyProfile(updated)
            }.onSuccess {
                Toast.makeText(this, "已保存并启用「${value("name")}」", Toast.LENGTH_SHORT).show()
                list()
            }.onFailure { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
        }
        button(body, "返回方案列表") { leaveEditor() }
    }

    private fun applyProfile(profile: RewriteProfile) {
        cfg.activeRewriteProfileId = profile.id
        cfg.customRules = parseCustomRules(profile.rulesText)
        cfg.customSuffixes = splitComma(profile.suffixesText)
        cfg.customEmojis = normalizeMultilineLines(profile.emojisText)
        cfg.customPhrases = normalizeMultilineLines(profile.phrasesText)
        AchievementTracker.recordMiaoKaomojiState(this, cfg)
    }

    private fun leaveEditor() {
        if (!dirty) list()
        else com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setMessage("有未保存的修改，放弃吗？")
            .setNegativeButton("继续编辑", null)
            .setPositiveButton("放弃") { _, _ -> list() }.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (editing != null) leaveEditor() else super.onBackPressed()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}