package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.config.Persona

/** Separates the built-in persona selection from an optional custom AI prompt. */
object PersonaProvider {
    const val DEFAULT_AI_NAME = "自然聊天伙伴"
    const val DEFAULT_AI_DESCRIPTION = "友善、有自己的想法，围绕对方的具体内容自然回应；自定义人设名称指定的性格由该名称决定"
    const val DEFAULT_AI_STYLE = "自然、简短、口语化；问句直接回答，随内容调整语气，避免重复上一轮的表达"
    data class AiPersona(val name: String, val description: String, val style: String, val suffix: String, val extra: String,
                         val id: String = "natural", val group: AiPersonaGroup = AiPersonaGroup.NATURAL, val askRate: Int = 1,
                         val voice: AiPersonaVoice = AiPersonaVoice(), val serious: Boolean = false,
                         val customized: Boolean = false, val targets: Set<HumorTarget> = setOf(HumorTarget.SELF, HumorTarget.EVENT, HumorTarget.LOGIC, HumorTarget.EXPRESSION, HumorTarget.FICTION),
                         val scenes: List<AiVoiceExample> = emptyList(), val tastes: List<String> = emptyList(),
                         val aiSelfAware: Boolean = false, val stickerHabit: Int = 1, val allowBanter: Boolean = true,
                         val selfName: String = "", val boundaries: String = "") {
        // 损友是随口拆台，不应因放在锋芒分类就被要求每轮演完整的长包袱。
        val theatrical: Boolean get() = allowBanter && (group == AiPersonaGroup.PLAYFUL || (group == AiPersonaGroup.SHARP && id != "roast") || id == "chuuni")
    }

    /** 不继承首页人设时可直接使用的内置 AI 人格。 */
    val builtinAiPersonas: List<AiPersona> get() = AiPersonaCatalog.all

    fun builtIn(cfg: AppConfig): Persona = TextProcessor.currentPersona(cfg)

    fun ai(cfg: AppConfig): AiPersona {
        cfg.migrateLegacyPersona()
        if (!cfg.aiPersonaInheritMain && cfg.aiPersonaPreset.startsWith("custom:")) {
            cfg.customCards().firstOrNull { it.key == cfg.aiPersonaPreset }?.let {
                val card = it.persona()
                return card.copy(extra = listOf(card.extra, cfg.aiPromptExtra.trim()).filter { extra -> extra.isNotBlank() }.joinToString("\n"))
            }
        }
        val preset = AiPersonaCatalog.bigfishVoice(
            PersonaCatalog.selectedAi(cfg.personaName, cfg.aiPersonaPreset, cfg.aiPersonaInheritMain).ai,
            cfg.aiBigfishVoice)
        return preset.copy(
            extra = listOf(preset.extra, cfg.aiPromptExtra.trim()).filter { it.isNotBlank() }.joinToString("\n")
        )
    }

    fun proactive(cfg: AppConfig): AiPersona {
        cfg.customCards().firstOrNull { it.key == cfg.proactivePersona }?.persona()?.let { return it }
        return AiPersonaCatalog.bigfishVoice(
            AiPersonaCatalog.find(cfg.proactivePersona) ?: AiPersonaCatalog.resolve("bigfish"), cfg.aiBigfishVoice)
    }

    fun reply(cfg: AppConfig): AiPersona = if (cfg.proactiveEnabled) proactive(cfg) else ai(cfg)
}
