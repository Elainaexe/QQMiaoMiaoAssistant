package com.miaomiao.assistant.core

/** Explains persisted settings without changing scope, lists, credentials or participation. */
object GroupReplyReadiness {
    fun warning(replyMode: Int, scope: String, aiReady: Boolean, groupMode: Int,
                whitelistEnabled: Boolean, whitelist: List<String>, participation: Int): String? {
        if (!ReplyModePolicy.usesAi(replyMode) || scope == "private") return null
        return when {
            !aiReady -> "AI 尚未就绪，请检查允许联网、AI 开关、服务地址、模型和密钥。连接测试通过后，还需要在试聊中验证实际回复。"
            groupMode == 0 -> "AI 群聊已关闭，群消息和群内 @ 都不会交给 AI。若要回复群聊，请选择只回复 @、自由陪聊或无限制，并核对该方式的群名单。"
            whitelistEnabled && whitelist.none { it.isNotBlank() } ->
                "当前群聊方式启用了白名单，但名单为空，所有群都会被拦截。请填写允许回复的群名，或自行取消该方式的白名单限制。"
            groupMode == 2 && participation == 0 -> "自由陪聊当前使用保守策略，只回 @ 或明确点名，普通闲聊会旁听。想参与普通聊天，可在群聊参与策略中选择标准或积极。"
            else -> null
        }
    }

    fun summary(groupMode: Int, whitelistEnabled: Boolean, whitelist: List<String>): String = when {
        groupMode == 0 -> "AI 群聊已关闭，包含群内 @"
        whitelistEnabled && whitelist.none { it.isNotBlank() } -> "AI 群白名单为空，所有群均不回复"
        else -> "AI 群聊${GroupReplyPolicy.modeLabel(groupMode)} · " +
            if (whitelistEnabled) "白名单 ${whitelist.count { it.isNotBlank() }} 项" else "未限制群白名单"
    }
}
