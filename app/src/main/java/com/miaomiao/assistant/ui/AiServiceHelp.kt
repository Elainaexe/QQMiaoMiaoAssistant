package com.miaomiao.assistant.ui

import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.AiRequestPolicy

object AiServiceHelp {
    const val MODELS = "支持 DeepSeek、OpenAI 及 OpenAI 兼容的 Kimi、通义千问、智谱、豆包、Grok、OpenRouter、硅基流动喵。\n" +
        "Claude 原生接口填 https://api.anthropic.com；Gemini 原生接口填 https://generativelanguage.googleapis.com；模型名称照服务商文档填喵。\n" +
        "自建网关按 OpenAI 兼容格式连接；Ollama / LM Studio 可填带 /v1 的地址。localhost 是手机自身，连接电脑请用局域网 HTTPS 地址喵。\n" +
        "原生 Claude / Gemini 当前支持文字对话；图片、文件和搜索仍使用官方 DeepSeek 对应接口喵。\n" +
        "ds效果是最好的喵 其他的我不知道喵 你自己去试喵"

    fun bind(parent: LinearLayout, base: EditText, model: EditText, modes: RadioGroup? = null, efforts: RadioGroup? = null) {
        val status = TextView(parent.context).apply { textSize = 13f; setPadding(0, 12, 0, 12) }
        parent.addView(status)
        fun refresh() {
            val address = base.text.toString()
            val selected = AiEndpoint.modelName(address, model.text.toString())
            val supported = AiRequestPolicy.supportsThinking(address, selected)
            status.text = when (AiEndpoint.protocol(address)) {
                AiEndpoint.Protocol.ANTHROPIC_MESSAGES -> "已识别：Anthropic Messages（Claude）"
                AiEndpoint.Protocol.GEMINI_CONTENT -> "已识别：Gemini generateContent"
                else -> if (AiEndpoint.providerOf(address) == AiEndpoint.Provider.CUSTOM) "未识别厂商，按 OpenAI 兼容格式连接" else "已识别：${AiEndpoint.providerOf(address)} · OpenAI Chat Completions"
            } + if (selected.isBlank()) "\n请填写所选厂商的模型名喵。" else "\n模型：$selected"
            if (!supported) status.append("\n此模型未适配思考开关，跟随模型默认行为喵。")
            AiEndpoint.connectionProblem(address)?.let { status.append("\n$it") }
            modes?.let { group -> for (i in 0 until group.childCount) {
                group.getChildAt(i).isEnabled = supported || group.getChildAt(i).tag == "follow"
            } }
            efforts?.let { group -> for (i in 0 until group.childCount) group.getChildAt(i).isEnabled = supported }
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refresh() }
            override fun afterTextChanged(s: Editable?) {}
        }
        base.addTextChangedListener(watcher); model.addTextChangedListener(watcher)
        refresh()
    }
}
