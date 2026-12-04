package com.miaomiao.assistant.ui

import android.app.Activity
import android.text.InputType
import android.widget.*
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiReply
import com.miaomiao.assistant.core.usage.*
import com.miaomiao.assistant.chat.DirectChatConnection

/** CNY is the primary unit. Token quantities and provider rates live in the detail editor. */
object AiUsagePanel {
    class Card(val view: LinearLayout, val refresh: () -> Unit)

    /** Shows the unsaved endpoint/model too, so switching models cannot hide a pricing gap. */
    fun bindBudgetWarning(activity: Activity, parent: LinearLayout, cfg: AppConfig,
                          base: EditText, model: EditText, changed: () -> Unit): () -> Unit = with(activity) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val warning = infoText("").apply { accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE }
        warning.setTextColor(android.graphics.Color.parseColor(AppTheme.palette(this).statusColors(true).foreground))
        box.addView(warning)
        parent.addView(box)
        fun selectedModel() = com.miaomiao.assistant.core.AiEndpoint.modelName(base.text.toString(), model.text.toString())
        var current: AiBudgetDiagnostics.Warning? = null
        val primary = Button(this)
        val unlimited = Button(this).apply { text = "每日上限设为不限" }
        fun refresh() {
            val next = AiBudgetDiagnostics.warning(AiBudgetPolicy.block(cfg, base.text.toString(), selectedModel()))
            if (current != next) {
                warning.text = next?.message.orEmpty()
                primary.text = when (next?.action) {
                    AiBudgetDiagnostics.Action.PRICE -> "去填当前模型价格"
                    AiBudgetDiagnostics.Action.REBUILD -> "备份并重建账本"
                    else -> "查看用量与预算"
                }
                unlimited.visibility = if (next?.allowUnlimited == true) android.view.View.VISIBLE else android.view.View.GONE
                current = next
            }
            box.visibility = if (next != null) android.view.View.VISIBLE else android.view.View.GONE
        }
        fun refreshAll() { refresh(); changed() }
        primary.setOnClickListener {
            when (current?.action) {
                AiBudgetDiagnostics.Action.PRICE -> editPrice(activity, cfg, base.text.toString().trim(), selectedModel(), ::refreshAll)
                AiBudgetDiagnostics.Action.REBUILD -> confirmRebuild(activity, cfg, ::refreshAll)
                AiBudgetDiagnostics.Action.BUDGET -> show(activity, cfg, ::refreshAll)
                null -> refresh()
            }
        }
        unlimited.setOnClickListener {
                runCatching { cfg.aiBudgetYuan = "0" }.onSuccess {
                    AiBudgetAlerts.configurationChanged(cfg); refresh(); changed()
                    Toast.makeText(activity, AiMoneyCopy.pick(AiMoneyCopy.Scene.UNLIMITED), Toast.LENGTH_LONG).show()
                }.onFailure { Toast.makeText(activity, "上限未能保存，请检查本机存储喵。", Toast.LENGTH_LONG).show() }
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(primary, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(unlimited, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(actions)
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refresh() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        }
        base.addTextChangedListener(watcher); model.addTextChangedListener(watcher)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val poll = object : Runnable {
            override fun run() {
                if (!parent.isAttachedToWindow || activity.isDestroyed) return
                if (parent.isShown) refresh()
                handler.postDelayed(this, 1000)
            }
        }
        parent.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { handler.removeCallbacks(poll); handler.post(poll) }
            override fun onViewDetachedFromWindow(v: android.view.View) { handler.removeCallbacks(poll) }
        })
        if (parent.isAttachedToWindow) handler.post(poll)
        refresh()
        ::refresh
    }
    fun card(activity: Activity, cfg: AppConfig, openService: () -> Unit = {}): Card = with(activity) {
        val dashboard = HomeDashboard(this)
        val box = dashboard.cardWithHelp("AI 花费（今日）", "怎么配置 AI 和 API 密钥") {
            AiSetupGuide.show(this, cfg, openService)
        }
        val badge = infoText("").apply { textSize = 13f; setPadding(dp(8),dp(3),dp(8),dp(3)) }
        val value = infoText(""); box.addView(badge); box.addView(value)
        val action = dashboard.button("") { }
        box.addView(action)
        fun refresh() {
            val day = runCatching { AiBudgetPolicy.meter(cfg).today() }.getOrNull()
            val block = AiBudgetPolicy.blockReason(cfg)
            val priceReady = AiBudgetPolicy.price(cfg,cfg.aiUsageBase,cfg.aiUsageModel) != null
            val directReady = cfg.allowNetwork && cfg.aiBaseUrl.isNotBlank() &&
                runCatching { com.miaomiao.assistant.core.AiEndpoint.completionsUrl(cfg.aiBaseUrl) }.isSuccess &&
                (!com.miaomiao.assistant.core.AiEndpoint.isDeepSeek(cfg.aiBaseUrl) || cfg.aiApiKey.isNotBlank())
            val active = AiUsageDisplay.active(day,AiReply.ready(cfg) || directReady)
            val state = AiUsageDisplay.cardState(day != null,block != null,day?.unknownUsage?.let { it > 0 } ?: false,priceReady,active)
            fun badgeColors(error: Boolean) {
                val colors = AppTheme.palette(this).statusColors(error)
                badge.setTextColor(android.graphics.Color.parseColor(colors.foreground))
                badge.setBackgroundColor(android.graphics.Color.parseColor(colors.background))
            }
            badge.visibility = if (state == AiUsageDisplay.CardState.NORMAL) android.view.View.GONE else android.view.View.VISIBLE
            when (state) {
                AiUsageDisplay.CardState.BROKEN -> {
                    badge.text = "账本异常"; badgeColors(true)
                    action.text = "重建账本"; action.setOnClickListener { confirmRebuild(this,cfg,::refresh) }
                }
                AiUsageDisplay.CardState.BLOCKED -> {
                    val missingPrice = !priceReady && runCatching { AiBudgetPolicy.limit(cfg) > 0 }.getOrDefault(false)
                    badge.text = if (missingPrice) "缺少模型价格" else "AI 已停"; badgeColors(true)
                    action.text = if (missingPrice) "去填价格" else "去调额度"
                    action.setOnClickListener { if (missingPrice) editCurrentPrice(this,cfg,::refresh) else show(this,cfg,::refresh,openService) }
                }
                AiUsageDisplay.CardState.UNKNOWN -> {
                    badge.text = "金额待确认"; badgeColors(false)
                    action.text = "去填价格"; action.setOnClickListener { editCurrentPrice(this,cfg,::refresh) }
                }
                AiUsageDisplay.CardState.NORMAL -> { badge.text = ""; badge.setBackgroundColor(android.graphics.Color.TRANSPARENT); action.text = ""; action.setOnClickListener(null) }
            }
            action.visibility = if (state == AiUsageDisplay.CardState.NORMAL) android.view.View.GONE else android.view.View.VISIBLE
            value.text = AiBudgetPolicy.summary(cfg) + AiBudgetAlerts.latest(cfg)?.let { "\n\n"+it }.orEmpty() + AiReply.runStatus.snapshot(System.currentTimeMillis())?.let { "\n" + it.summary() }.orEmpty()
        }
        box.addView(dashboard.actionRow(dashboard.button("更新") { refresh() },
            dashboard.button("用量与预算") { show(this, cfg, ::refresh, openService) }))
        box.addView(hint("更新只读本机账，不联网；价钱是本鱼按你填的价目估的，真扣多少看服务商喵。"))
        refresh(); Card(box, ::refresh)
    }

    private fun editCurrentPrice(activity: Activity,cfg: AppConfig,changed: () -> Unit) =
        editPrice(activity,cfg,cfg.aiUsageBase,cfg.aiUsageModel,changed)

    private fun confirmRebuild(activity: Activity,cfg: AppConfig,changed: () -> Unit) = with(activity) {
        SettingsDialogBuilder(this).setTitle("重建本机用量账本喵？")
            .setMessage("读不动的旧账本本鱼会先留一份备份，然后从零开始记；本机统计清空，服务商账单不动喵。")
            .setNegativeButton("取消",null).setPositiveButton("备份并重建喵") { _, _ ->
                if (AiBudgetPolicy.rebuildLedger(cfg)) { AiBudgetAlerts.clear(cfg); changed(); Toast.makeText(this,AiMoneyCopy.pick(AiMoneyCopy.Scene.REBUILT),Toast.LENGTH_LONG).show() }
                else Toast.makeText(this,AiMoneyCopy.pick(AiMoneyCopy.Scene.REBUILD_FAILED),Toast.LENGTH_LONG).show()
            }.show()
    }

    fun show(activity: Activity, cfg: AppConfig, changed: () -> Unit = {}, openService: () -> Unit = {}) = with(activity) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),dp(16)) }
        val status = infoText(AiBudgetPolicy.summary(cfg)); body.addView(status)
        val blocked = infoText("").apply { setTextColor(android.graphics.Color.parseColor(AppTheme.palette(this@with).statusColors(true).foreground)) }
        body.addView(blocked)
        body.addView(Button(this).apply { text = "怎么配置 AI 和 API 密钥喵"; setOnClickListener { AiSetupGuide.show(this@with, cfg, openService) } })
        fun refreshStatus() {
            status.text = AiBudgetPolicy.summary(cfg)
            blocked.text = AiBudgetPolicy.blockReason(cfg).orEmpty()
            blocked.visibility = if (blocked.text.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
        }
        refreshStatus()
        body.addView(hint(AiMoneyCopy.pick(AiMoneyCopy.Scene.PANEL)))
        if (!androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) body.addView(infoText(AiMoneyCopy.pick(AiMoneyCopy.Scene.NO_NOTIFICATION)))
        body.addView(hint("吃到八成、九成五和空碗时，本鱼各喊你一次，同一天同一个上限不重复；点通知直接进这里喵。"))
        body.addView(sectionTitle("每天最多花多少喵"))
        val cap = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true); setText(cfg.aiBudgetYuan)
        }
        body.addView(infoText("每日金额上限（人民币元，填 0 就是不限喵）")); body.addView(cap)
        val choices = LinearLayout(this)
        listOf("0.1", "1", "5", "0").forEach { yuan -> choices.addView(Button(this).apply {
            text = if (yuan == "0") "不限" else "¥$yuan"; setOnClickListener { cap.setText(yuan) }
        }, LinearLayout.LayoutParams(0,-2,1f)) }; body.addView(choices)
        body.addView(hint("这是本机 AI 请求的总额度，自动回复、审稿、试聊和独立对话共用，次日按手机本地日期重新算。预留超额时本鱼提前停 AI，已匹配的规则照样回喵。"))
        body.addView(hint("新装和升级后默认不限，本鱼不拦你。真要开限额，先按服务商价目填好当前模型的价格；图片、文件、智能搜索、语音这几样有额外费用，限额一开本鱼就先停它们喵。"))
        body.addView(Button(this).apply { text = "保存每日金额上限喵"; setOnClickListener {
            val raw = cap.text.toString().trim()
            if (AiPriceTable.yuanMicros(raw) == null) { cap.error = "请输入 0～1000000 元，最多 6 位小数"; return@setOnClickListener }
            runCatching { cfg.aiBudgetYuan = raw }.onSuccess {
                AiBudgetAlerts.configurationChanged(cfg)
                refreshStatus(); changed()
                val missing = AiBudgetDiagnostics.missingPrice(AiBudgetPolicy.limit(cfg), AiBudgetPolicy.price(cfg,cfg.aiUsageBase,cfg.aiUsageModel) != null)
                Toast.makeText(this@with, if (missing) "限额已保存，但当前模型没填价格，AI 会暂停；请在下方设置模型价格喵。"
                    else AiMoneyCopy.pick(if (raw.toBigDecimal().signum() == 0) AiMoneyCopy.Scene.UNLIMITED else AiMoneyCopy.Scene.SAVE_LIMIT), Toast.LENGTH_LONG).show()
            }.onFailure { Toast.makeText(this@with,"没存上，本机存储出问题了，你查一下再喂喵。",Toast.LENGTH_LONG).show() }
        } })
        body.addView(sectionTitle("模型价格"))
        body.addView(hint("不同服务和模型分开计价，改价只动后面的请求，已经吃进去的按当时那口价算。没填价格不是免费，填 0 才叫这一档白吃喵。"))
        body.addView(Button(this).apply { text = "设置自动回复模型的价格"; setOnClickListener {
            editPrice(this@with,cfg,cfg.aiUsageBase,cfg.aiUsageModel) { refreshStatus(); changed() }
        } })
        body.addView(Button(this).apply { text = "设置独立对话模型的价格"; setOnClickListener {
            val settings = DirectChatConnection(this@with).settings(cfg)
            editPrice(this@with,cfg,settings.base,settings.model) { refreshStatus(); changed() }
        } })
        body.addView(Button(this).apply { text = "今日明细 / 近 7 天 / 近 30 天喵"; setOnClickListener { details(this@with,cfg) } })
        body.addView(Button(this).apply { text = "清零今日本机账"; setOnClickListener {
            SettingsDialogBuilder(this@with).setTitle("清零今日本机账？")
                .setMessage("这会清掉今日费用、待确认预留和用量，本机额度重新放开；不退费也不动服务商账单。要是还有请求在跑，本鱼不让清喵。")
                .setNegativeButton("取消",null).setPositiveButton("清零") { _, _ ->
                    runCatching { AiBudgetPolicy.meter(cfg).resetToday() }.onSuccess { ok ->
                        if (ok) AiBudgetAlerts.clear(cfg)
                        refreshStatus(); changed()
                        Toast.makeText(this@with,AiMoneyCopy.pick(if (ok) AiMoneyCopy.Scene.CLEARED else AiMoneyCopy.Scene.CLEAR_BUSY),Toast.LENGTH_LONG).show()
                    }.onFailure { Toast.makeText(this@with,AiMoneyCopy.pick(AiMoneyCopy.Scene.CLEAR_FAILED),Toast.LENGTH_LONG).show() }
                }.show()
        } })
        SettingsDialogBuilder(this).setTitle("AI 用量与预算").setView(SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(body) }))
            .setPositiveButton("完成") { _, _ -> changed() }.show()
    }

    private fun editPrice(activity: Activity, cfg: AppConfig, base: String, model: String, changed: () -> Unit) = with(activity) {
        if (runCatching { AiPriceTable.key(base,model) }.isFailure || model.isBlank()) {
            Toast.makeText(this,"先在 AI 服务里把服务地址和模型存好，本鱼才认价喵",Toast.LENGTH_LONG).show(); return@with
        }
        val price = AiBudgetPolicy.price(cfg,base,model)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),dp(16)) }
        val endpoint = runCatching { java.net.URI(base).host }.getOrNull().orEmpty()
        body.addView(infoText("服务：$endpoint\n模型：$model\n以下单位：人民币元 / 每百万 token，按服务商价目填，不是每日限额喵。"))
        fun field(label: String, value: String?): EditText {
            val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setSingleLine(true); setText(value.orEmpty()) }
            body.addView(infoText(label)); body.addView(input); return input
        }
        val hit = field("输入 · 缓存命中",price?.hit); val miss = field("输入 · 未命中",price?.miss); val out = field("输出（含服务商计费的思考用量）",price?.output)
        val claude = com.miaomiao.assistant.core.AiEndpoint.protocol(base) == com.miaomiao.assistant.core.AiEndpoint.Protocol.ANTHROPIC_MESSAGES
        if (claude) body.addView(hint("缓存命中是短时间复用已有上下文；缓存写入是保存新的上下文，两者单价可能不同。填价后才能核算，留空记待确认；金额上限开启时仍可能因预留不足暂停喵。"))
        val write = if (claude) field("输入 · 缓存写入（5分钟，可选）",price?.write) else null
        val writeHour = if (claude) field("输入 · 缓存写入（1小时，可选）",price?.writeHour) else null
        if (claude) body.addView(hint("按服务商实际价目填人民币元/每百万 token；留空时，对应缓存写入费用待确认。服务没给时长明细时，需两档都填，按较高价估算。补价不重算旧账喵。"))
        AiPriceTable.officialFlashPeak(base,model)?.let { reference ->
            body.addView(Button(this).apply {
                text = "填入 DeepSeek Flash 高峰参考价"
                setOnClickListener {
                    hit.setText(reference.hit); miss.setText(reference.miss); out.setText(reference.output)
                }
            })
            body.addView(hint("官方价目参考（2026-11-30）：¥0.04 / ¥2 / ¥8，每百万 token。点保存后生效；仅用于本机估算，服务商实际账单为准。"))
        }
        body.addView(hint("服务不给缓存明细，本鱼按未命中价估，金额会偏胖一点。没有缓存优惠就把命中与未命中填成一样；缺输入或输出用量时记「待确认」，本鱼不写成免费喵。"))
        val dialog = SettingsDialogBuilder(this).setTitle("当前模型价格").setView(SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(body) }))
            .setPositiveButton("保存",null).setNegativeButton("取消",null).setNeutralButton("移除价格",null).create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val inputs = listOf(hit,miss,out)
                if (inputs.any { AiPriceTable.rate(it.text.toString()) == null }) {
                    inputs.filter { AiPriceTable.rate(it.text.toString()) == null }.forEach { it.error = "填写 0～1000000，最多 6 位小数；不能留空" }; return@setOnClickListener
                }
                val optional = listOfNotNull(write,writeHour)
                val invalid = optional.filter { it.text.isNotBlank() && AiPriceTable.rate(it.text.toString()) == null }
                if (invalid.isNotEmpty()) {
                    invalid.forEach { it.error = "填写 0～1000000，最多 6 位小数；可留空" }; return@setOnClickListener
                }
                runCatching { AiBudgetPolicy.savePrice(cfg,base,model,AiPriceTable.Price(hit.text.toString().trim(),miss.text.toString().trim(),out.text.toString().trim(),
                    write?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: if (!claude) price?.write else null,
                    writeHour?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: if (!claude) price?.writeHour else null)) }
                    .onSuccess { AiBudgetAlerts.configurationChanged(cfg); changed(); Toast.makeText(this@with,AiMoneyCopy.pick(AiMoneyCopy.Scene.SAVE_PRICE),Toast.LENGTH_LONG).show(); dialog.dismiss() }
                    .onFailure { hit.error = "没存上，本机存储出问题了，你查一下再喂喵。" }
            }
            dialog.getButton(-3).setOnClickListener {
                SettingsDialogBuilder(this).setTitle("移除此模型价格？").setMessage("已经吃进去的费用留着；限额还开着的话，这个模型本鱼先不碰，直到你把价格填回来喵。")
                    .setNegativeButton("取消",null).setPositiveButton("移除") { _, _ ->
                        runCatching { AiBudgetPolicy.savePrice(cfg,base,model,null) }.onSuccess { AiBudgetAlerts.configurationChanged(cfg); changed(); Toast.makeText(this@with,AiMoneyCopy.pick(AiMoneyCopy.Scene.REMOVE_PRICE),Toast.LENGTH_LONG).show(); dialog.dismiss() }
                    }.show()
            }
        }; dialog.show()
    }

    private fun details(activity: Activity, cfg: AppConfig): Unit = with(activity) {
        val text = runCatching {
            val today = AiBudgetPolicy.meter(cfg).today()
            val days = AiBudgetPolicy.meter(cfg).recent(30)
            fun totals(n: Int): String {
                val cutoff = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR,-(n-1)) }.time
                val start = java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT).format(cutoff)
                val list = days.filter { it.date >= start }
                return "近 $n 天：已结算约 ${AiPriceTable.money(list.sumOf { it.costMicros })}；${list.sumOf { it.unknownUsage }} 次费用待确认"
            }
            buildString {
                append(AiBudgetPolicy.summary(cfg)).append("\n\n").append(totals(7)).append('\n').append(totals(30))
                append("\n\n服务已返回部分：输入累计 ${today.prompt} / 输出累计 ${today.completion} / 合计累计 ${today.total} token")
                if (today.unknownUsage > 0) append("\n未返回的用量保持未知，不包含在上面的累计数字中。")
                append("\n缓存命中：").append(if (today.cacheUnknown > 0) "部分未知，缺失部分按未命中计价" else if (today.prompt > 0) "${today.cacheHit * 100 / today.prompt}%" else "暂无数据")
                append("\n费用按每次返回用量计算，统计从安装此更新后开始，不回填旧日志。")
                AiUsageKind.values().filter { (today.kinds[it.name] ?: 0) > 0 }.forEach { append("\n${it.label}：${today.kinds[it.name]} 次结束的请求") }
                append("\n\n").append(AiMoneyCopy.pick(AiMoneyCopy.Scene.DETAIL))
                append("\n\n日期 / 已结算金额 / 待确认次数\n")
                days.forEach { append("${it.date} / ${if (it.unknownUsage>0 && it.costMicros==0L) "待确认" else AiPriceTable.money(it.costMicros)} / ${it.unknownUsage}\n") }
            }
        }.getOrElse { AiMoneyCopy.pick(AiMoneyCopy.Scene.LEDGER_BROKEN) }
        val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(8),dp(20),dp(8)) }
        body.addView(infoText(text))
        body.addView(Button(this).apply { this.text="重建用量账本喵"; setOnClickListener { confirmRebuild(this@with,cfg) { details(this@with,cfg) } } })
        SettingsDialogBuilder(this).setTitle("AI 饭钱明细（本机近 30 天）")
            .setView(SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(body) }))
            .setPositiveButton("完成",null).show()
    }
}
