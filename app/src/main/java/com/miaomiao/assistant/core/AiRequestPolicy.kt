package com.miaomiao.assistant.core

/** 仅对已识别的协议发送供应商专属参数；其它兼容服务保持用户填写的模型。 */
object AiRequestPolicy {
    data class Plan(val model: String, val parameters: Map<String, Any>, val thinkingLabel: String,
                    val mayReason: Boolean, val controlled: Boolean, val evidenceLabel: String)

    fun plan(base: String, configuredModel: String, mode: String, effort: String, incoming: String,
             hasFacts: Boolean, retry: Boolean, length: AiConversationPolicy.LengthPlan,
             compatible: Boolean = false, observedReasoning: Boolean? = null): Plan {
        val model = AiEndpoint.modelName(base, configuredModel)
        val official = AiEndpoint.isDeepSeek(base)
        val controllable = official && model == "deepseek-chat"
        val fixedReasoner = model == "deepseek-reasoner"
        val enabled = when (mode) {
            "off" -> false
            "always" -> true
            "auto" -> retry || hasFacts || incoming.length > 30 ||
                Regex("为什么|怎么办|你觉得|难受|委屈|帮我|认真").containsMatchIn(incoming)
            else -> null
        }
        val controlled = controllable && enabled != null && !compatible
        val reasoning = fixedReasoner || (controlled && enabled == true) ||
            (!controlled && (observedReasoning == true || (controllable && observedReasoning == null)))
        val parameters = linkedMapOf<String, Any>()
        if (!compatible) {
            parameters["max_tokens"] = if (reasoning) (if (retry) 4096 else 2048) + length.maxTokens
                else length.maxTokens * if (retry) 2 else 1
            if (!reasoning) {
                parameters["temperature"] = length.temperature
                parameters["frequency_penalty"] = 0.35
                parameters["presence_penalty"] = 0.20
            }
            if (controlled) {
                parameters["thinking"] = mapOf("type" to if (enabled == true) "enabled" else "disabled")
                if (enabled == true) parameters["reasoning_effort"] = if (effort == "high") "high" else "low"
            }
        }
        val label = when {
            compatible -> "兼容请求，跟随服务"
            controlled -> if (enabled == true) "请求开启/${if (effort == "high") "high" else "low"}" else "请求关闭"
            fixedReasoner -> "模型自带推理（保留所选模型）"
            enabled != null && !controllable -> "此服务未适配思考控制，跟随所选模型"
            else -> "跟随所选模型/服务"
        }
        val evidenceLabel = when {
            fixedReasoner -> "推理模型"
            controlled -> "显式请求"
            observedReasoning == true -> "本服务/模型近期见过推理字段"
            observedReasoning == false -> "本服务/模型近期成功正文未带推理字段"
            else -> "尚无响应证据"
        }
        return Plan(model, parameters, label, reasoning, controlled, evidenceLabel)
    }

    data class Reply(val text: String?, val problem: String?, val reasoningPresent: Boolean)
    fun reply(content: String?, reasoning: String?, finishReason: String?): Reply {
        val text = content?.trim()?.takeUnless { it.isBlank() || it == "null" }
        val hasReasoning = !reasoning.isNullOrBlank() && reasoning != "null"
        return when {
            finishReason == "length" -> Reply(null, "输出额度用尽，正文可能截断", hasReasoning)
            text != null -> Reply(text, null, hasReasoning)
            hasReasoning -> Reply(null, "只返回推理内容，没有可发送正文", true)
            else -> Reply(null, "没有可发送正文", false)
        }
    }
}
