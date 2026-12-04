package com.miaomiao.assistant.chat

import android.content.Context
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiEndpoint

/** Direct chat owns its model choice; changing it must not alter the QQ reply model. */
class DirectChatConnection(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("direct_chat_ui", Context.MODE_PRIVATE)
    var model: String
        get() = preferences.getString("model", "").orEmpty()
        set(value) { preferences.edit().putString("model", value.trim()).apply() }

    fun settings(cfg: AppConfig) = DirectChatClient.Settings(cfg.aiBaseUrl.trim(), cfg.aiApiKey.trim(),
        effectiveModel(cfg.aiBaseUrl, model, cfg.aiModel), cfg.aiThinkingMode, cfg.aiThinkingEffort)

    companion object {
        fun effectiveModel(base: String, selected: String, replyModel: String): String {
            if (selected.isNotBlank()) return selected.trim()
            // Old mobile installations still use these aliases, which are absent from /models.
            return if (AiEndpoint.isDeepSeek(base) && replyModel.trim() in setOf("", "deepseek-chat", "deepseek-reasoner", "gpt-4o-mini"))
                DirectChatPolicy.DEEPSEEK_MODEL else AiEndpoint.modelName(base, replyModel)
        }
    }
}
