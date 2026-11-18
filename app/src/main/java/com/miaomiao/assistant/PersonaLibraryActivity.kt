package com.miaomiao.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.*
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.*
import com.miaomiao.assistant.ui.*

/** 独立列表 + 渐进展开的卡片编辑页，返回不覆盖主页面尚未保存的字段。 */
class PersonaLibraryActivity : Activity() {
    private lateinit var cfg: AppConfig
    private var editing: CustomPersonaCard? = null
    private var pendingExport = ""
    private var dirty = false
    override fun onCreate(state: Bundle?) {
        super.onCreate(state); cfg = AppConfig(this); cfg.migrateLegacyPersona(); list()
    }
    private fun content(title: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(32))
        addView(this@PersonaLibraryActivity.title(title))
        val column = this
        setContentView(ScrollView(this@PersonaLibraryActivity).apply { addView(column); post { com.miaomiao.assistant.ui.SettingsPageStyle.page(column) } })
    }
    private fun button(body: LinearLayout, text: String, action: () -> Unit) = body.addView(Button(this).apply {
        this.text = text; setOnClickListener { action() }
    })
    private fun list() {
        editing = null; dirty = false
        val body = content("我的人格")
        body.addView(hint("最多 20 张卡；选择 AI 回复或全自动接管时可各用一张。角色关系只影响语气，不代表真实关系。"))
        cfg.customCards().forEach { card ->
            button(body, "${card.name}${if (cfg.aiPersonaPreset == card.key) " · AI 使用中" else ""}\n${card.role}\n${card.examples.size} 组示例") {
                com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle(card.name).setItems(arrayOf("用于 AI 回复", "用于全自动接管", "编辑", "复制", "导出", "删除")) { _, which ->
                    when (which) {
                        0 -> { cfg.aiPersonaPreset = card.key; cfg.aiPersonaInheritMain = false; list() }
                        1 -> { cfg.proactivePersona = card.key; list() }
                        2 -> edit(card)
                        3 -> edit(card.copy(id = java.util.UUID.randomUUID().toString(), name = CustomPersonaLibrary.uniqueName(card.name + "副本", cfg.customCards())))
                        4 -> { pendingExport = StructuredJson.encode(card.toMap()); startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"; putExtra(Intent.EXTRA_TITLE, card.name + ".json")
                        }, 21) }
                        5 -> com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("删除「${card.name}」？").setMessage("正在使用此卡的槽位会回到默认人格。")
                            .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                                if (cfg.aiPersonaPreset == card.key) cfg.aiPersonaPreset = "natural"
                                if (cfg.proactivePersona == card.key) cfg.proactivePersona = "bigfish"
                                com.miaomiao.assistant.util.HistoryLog.add("人格卡已删除；使用中的槽位已回退默认人格")
                                cfg.customCardsJson = CustomPersonaLibrary.encode(cfg.customCards().filterNot { it.id == card.id }); list()
                            }.show()
                    }
                }.show()
            }
        }
        button(body, "新建 · 从内置人格派生") {
            val choices = AiPersonaCatalog.all.filter { it.id != "custom" }
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("选择底稿").setItems(choices.map { it.name }.toTypedArray()) { _, index ->
                val base = choices[index]
                edit(CustomPersonaCard.derive(base, CustomPersonaLibrary.uniqueName(base.name, cfg.customCards())))
            }.show()
        }
        button(body, "从空白开始") { edit(CustomPersonaCard(name = CustomPersonaLibrary.uniqueName("我的人格", cfg.customCards()))) }
        button(body, "导入人格卡 JSON") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }, 22) }
        button(body, "查看旧版字段（只读）") {
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("迁移前的设置").setMessage(listOf(cfg.aiPersonaName, cfg.aiPersonaDesc, cfg.aiPersonaStyle, cfg.aiPersonaSuffix, cfg.aiPersonaTastes).joinToString("\n")).setPositiveButton("关闭", null).show()
        }
        button(body, "返回") { finish() }
    }
    private fun edit(card: CustomPersonaCard) {
        editing = card
        val body = content("编辑人格卡")
        val fields = linkedMapOf<String, EditText>()
        fun field(parent: LinearLayout, key: String, label: String, value: String, lines: Int = 1) {
            parent.addView(rowEdit(label, "", lines) { fields[key] = it; it.setText(value) })
        }
        fun section(label: String, fill: (LinearLayout) -> Unit) {
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
            button(body, "$label ▾") { inner.visibility = if (inner.visibility == android.view.View.GONE) android.view.View.VISIBLE else android.view.View.GONE }
            body.getChildAt(body.childCount - 1).setTag(com.miaomiao.assistant.R.id.settings_section_start, true)
            fill(inner); body.addView(inner)
        }
        lateinit var save: Button
        save = Button(this).apply { text = "保存人格卡" }; body.addView(save)
        field(body, "name", "名称（1～12 字）", card.name)
        field(body, "role", "一句话定位（最多 40 字）", card.role)
        var register = card.register
        var relation = card.relation
        var disclose = card.allowSelfDisclosure
        var banter = card.allowBanter
        var habit = card.stickerHabit
        section("说话方式") { p ->
            field(p, "mechanism", "表达机制（最多 200 字）", card.mechanism, 4)
            field(p, "self", "自称", card.selfCall); field(p, "peer", "称呼对方", card.callPeer)
            field(p, "suffix", "语气词", card.suffix); field(p, "emoji", "表情例子", card.emojiHints)
            val groups = listOf(AiPersonaGroup.NATURAL, AiPersonaGroup.PLAYFUL, AiPersonaGroup.SHARP, AiPersonaGroup.ROLE)
            val typeButton = Button(this).apply { text = "表达类型：${register.label}" }
            p.addView(typeButton); typeButton.setOnClickListener {
                com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setItems(groups.map { it.label }.toTypedArray()) { _, n -> register = groups[n]; typeButton.text = "表达类型：${register.label}"; dirty = true }.show()
            }
            val relationships = arrayOf("陌生", "熟人", "朋友", "暧昧")
            val relationButton = Button(this).apply { text = "关系语气：$relation" }; p.addView(relationButton)
            relationButton.setOnClickListener { com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setItems(relationships) { _, n -> relation = relationships[n]; relationButton.text = "关系语气：$relation"; dirty = true }.show() }
        }
        section("示例对话 · 最多 3 组") { p -> repeat(3) { n ->
            field(p, "in$n", "示例 ${n + 1} 来信（最多 40 字）", card.examples.getOrNull(n)?.incoming.orEmpty(), 2)
            field(p, "out$n", "示例 ${n + 1} 回复（最多 80 字）", card.examples.getOrNull(n)?.reply.orEmpty(), 2)
        } }
        section("口味与边界") { p ->
            field(p, "tastes", "偏好 · 最多 5 条", card.tastes, 3)
            field(p, "avoid", "边界 · 最多 120 字", card.avoid, 3)
            p.addView(checkBox("用角色口吻承认 AI 身份（关闭也不能冒充真人）").apply { isChecked = disclose; setOnCheckedChangeListener { _, v -> disclose = v; dirty = true } })
            p.addView(checkBox("允许整活与吐槽").apply { isChecked = banter; setOnCheckedChangeListener { _, v -> banter = v; dirty = true } })
        }
        section("高级") { p ->
            val hb = Button(this).apply { text = "表情习惯：$habit（0 不用～3 较多）" }; p.addView(hb)
            hb.setOnClickListener { com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setItems(arrayOf("0 不用", "1 偶尔", "2 适量", "3 较多")) { _, n -> habit = n; hb.text = "表情习惯：$habit"; dirty = true }.show() }
            p.addView(hint("派生底稿：${card.deriveFrom.ifBlank { "空白" }}。保存后可回到 AI 人格页连续试聊并采纳为示例。"))
        }
        fields.values.forEach { field -> field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { dirty = true }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        }) }
        save.setOnClickListener {
            fun value(key: String) = normalizeMultilineInput(fields.getValue(key).text.toString())
            runCatching {
                val examples = (0..2).mapNotNull { n ->
                    val a = value("in$n"); val b = value("out$n")
                    if (a.isBlank() && b.isBlank()) null else AiVoiceExample(a, b)
                }
                val updated = card.copy(name = value("name"), role = value("role"), mechanism = value("mechanism"),
                    selfCall = value("self"), callPeer = value("peer"), suffix = value("suffix"), emojiHints = value("emoji"),
                    examples = examples, tastes = value("tastes"), avoid = value("avoid"), register = register, relation = relation,
                    allowSelfDisclosure = disclose, allowBanter = banter, stickerHabit = habit)
                cfg.saveCard(updated); cfg.aiPersonaPreset = updated.key; cfg.aiPersonaInheritMain = false
            }.onSuccess { list() }.onFailure { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
        }
        button(body, "返回人格列表") { leaveEditor() }
        dirty = false
    }
    private fun leaveEditor() {
        if (!dirty) list() else com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setMessage("有未保存的修改，放弃吗？").setNegativeButton("继续编辑", null).setPositiveButton("放弃") { _, _ -> list() }.show()
    }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (editing != null) leaveEditor() else super.onBackPressed() }
    @Deprecated("Deprecated in Java") override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        runCatching {
            if (request == 21) contentResolver.openOutputStream(uri, "wt")!!.use { it.write(pendingExport.toByteArray()) }
            if (request == 22) {
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytesLimited(8193) }
                require(bytes.size <= 8192) { "卡片超过 8 KB" }
                val card = CustomPersonaCard.from(StructuredJson.obj(bytes.toString(Charsets.UTF_8)))
                cfg.saveCard(card.copy(id = java.util.UUID.randomUUID().toString(), name = CustomPersonaLibrary.uniqueName(card.name, cfg.customCards())))
                list()
            }
        }.onFailure { Toast.makeText(this, "操作失败：${it.message}", Toast.LENGTH_LONG).show() }
    }
}

internal fun java.io.InputStream.readBytesLimited(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(4096)
    while (out.size() < max) { val read = read(buffer, 0, minOf(buffer.size, max - out.size())); if (read < 0) break; out.write(buffer, 0, read) }
    return out.toByteArray()
}
