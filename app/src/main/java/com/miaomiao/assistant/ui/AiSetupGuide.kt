package com.miaomiao.assistant.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.usage.AiBudgetPolicy

/**
 * In-app setup guide for a provider API key. Everything here is local text; no request is made
 * until the user saves a key and enables network access.
 */
object AiSetupGuide {
    private const val PLATFORM = "https://platform.deepseek.com"
    private const val KEYS = "https://platform.deepseek.com/api_keys"
    private const val TOP_UP = "https://platform.deepseek.com/top_up"

    fun show(activity: Activity, cfg: AppConfig, openService: () -> Unit = {}) = with(activity) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }
        body.addView(sectionTitle("现在缺什么"))
        body.addView(infoText(currentState(cfg)))
        body.addView(sectionTitle("四步配好"))
        body.addView(infoText(
            "1. 注册：用浏览器打开 platform.deepseek.com，手机号或邮箱都能注册。这是开放平台，不是网页版聊天 chat.deepseek.com，两个不通用喵。\n" +
                "2. 充值：进「充值」页充一点，第一次 10 元够聊很久。不充一定报「余额不足」喵。\n" +
                "3. 建密钥：进「API keys」点「创建 API key」，名字随便起。那串只显示一次，马上复制存好；忘了就删掉重建一个喵。\n" +
                "4. 回来填：服务地址 $PLATFORM 对应的接口是 https://api.deepseek.com，模型填 deepseek-flash，密钥粘 sk- 开头那串，最后打开「允许连接 AI 服务」喵。"
        ))
        body.addView(hint("粘贴别带空格和换行，也别把 Bearer 一起粘进来，不然会报密钥无效喵。"))
        body.addView(sectionTitle("能接哪些模型喵"))
        body.addView(infoText(AiServiceHelp.MODELS))
        body.addView(sectionTitle("填价目才能看花多少钱"))
        body.addView(infoText(
            "「用量与预算」→「设置自动回复模型的价格」。deepseek-flash 官方价，单位人民币元 / 每百万 token：\n" +
                "输入 · 缓存命中：空闲 0.02，高峰 0.04\n" +
                "输入 · 未命中：空闲 1，高峰 2\n" +
                "输出：空闲 4，高峰 8\n" +
                "高峰是周一到周五 9–12 点、14–18 点（节假日不算），其余时间半价。本鱼只能填一组，建议填高峰价，估得保守不会少算喵。"
        ))
        body.addView(sectionTitle("开始前先做好这三件事"))
        body.addView(infoText(
            "一、开限额就先填价格。「AI 服务 → 用量与预算」里设了每日金额上限，就一定要把当前模型的价格一起填上；没填价格时这个模型的 AI 请求会暂停，日志原因码是 budget_unpriced。只想先聊起来，就把上限填 0，本鱼不拦你喵。\n" +
                "二、群聊要放行才有得回。先关闭「AI 只用于私聊」，再选群聊方式；开了群名单限制的，还要把群一个一个加进白名单。「只回复 @」和群名单同时生效，@ 不会绕过名单。选「自由陪聊」按名单和参与策略回复；想让所有群的普通文字都触发，选「无限制」，这档忽略参与策略，默认只遵循群黑名单。各模式可单独勾选通用和群名单，费用和发送限频始终生效。只把「群规则」改成不限制，不会放开 AI。每小时次数填 0 可取消对应次数上限喵。\n" +
                "三、限额和价目是一对。两个都填才管用；只想快速聊几句，上限填 0、价目留空也能用，只是金额会记「待确认」喵。"
        ))
        body.addView(sectionTitle("报错了看这里"))

        body.addView(infoText(
            "密钥无效（401）：重新建一个，注意别带空格。\n" +
                "余额不足（402）：去充值页充钱。\n" +
                "请求太频繁（429）：等一会儿，或把群冷却调大。\n" +
                "连不上：地址是不是写错了，检查 https://api.deepseek.com。\n" +
                "金额待确认：先把价目填上喵。"
        ))
        body.addView(sectionTitle("密钥等于钱"))
        body.addView(hint("别发群、别截图、别给「帮你调试」的人。怀疑泄露，立刻去平台删掉那串再建新的，旧的一删就失效喵。"))
        body.addView(Button(this).apply {
            text = "复制服务地址喵"
            setOnClickListener {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("AI 服务地址", AiEndpoint.DEEPSEEK_BASE_URL))
                Toast.makeText(this@with, "地址复制好了，粘到「服务地址」那一栏喵", Toast.LENGTH_LONG).show()
            }
        })
        body.addView(Button(this).apply {
            text = "打开 DeepSeek 开放平台"
            setOnClickListener { openUrl(this@with, PLATFORM) }
        })
        body.addView(Button(this).apply {
            text = "打开 API keys 页"
            setOnClickListener { openUrl(this@with, KEYS) }
        })
        body.addView(Button(this).apply {
            text = "打开充值页"
            setOnClickListener { openUrl(this@with, TOP_UP) }
        })
        val dialog = SettingsDialogBuilder(this)
            .setTitle("怎么配置 AI 和 API 密钥喵")
            .setView(SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(body) }))
            .setNegativeButton("关闭", null)
            .setPositiveButton("去填密钥", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener { dialog.dismiss(); openService() }
        }
        dialog.show()
    }

    /** Short, factual status so the guide starts from what is actually missing. */
    fun currentState(cfg: AppConfig): String = buildString {
        val base = cfg.aiBaseUrl.trim()
        val key = cfg.aiApiKey.trim()
        val priceReady = AiBudgetPolicy.price(cfg, cfg.aiUsageBase, cfg.aiUsageModel) != null
        append(if (base.isBlank()) "· 服务地址：还没填喵" else "· 服务地址：$base")
        append('\n').append(if (key.isBlank()) "· 密钥：还没填喵" else "· 密钥：已填（本机保存，不会外发）")
        append('\n').append(if (cfg.allowNetwork) "· 允许联网：已开喵" else "· 允许联网：没开，AI 不会请求喵")
        append('\n').append(if (priceReady) "· 价目：已填，能算钱喵" else "· 价目：没填，只统计 token，金额显示待确认喵")
    }

    private fun openUrl(activity: Activity, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { activity.startActivity(intent) }
            .onFailure { Toast.makeText(activity, "无法打开浏览器，请手动访问 $url 喵", Toast.LENGTH_LONG).show() }
    }
}
