package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.Persona

/** 靶子是集合，不是等级：允许吐槽方案不等于允许攻击真人。 */
enum class HumorTarget(val instruction: String) {
    SELF("角色自己与自己的排场"), EVENT("眼前事情和物件"), LOGIC("本轮说法、方案和逻辑"),
    EXPRESSION("当前表达的绕圈或夸大"), CONCEPT("抽象现象和资历崇拜"), FICTION("显然虚构的角色敌人")
}

data class PersonaProfile(val id: String, val name: String, val short: String, val group: AiPersonaGroup,
                          val description: String, val ai: PersonaProvider.AiPersona, val rewrite: Persona)

/** 两个槽位共享这份目录。旧显示名与稳定 ID 都能读，切一个槽位不覆盖另一个。 */
object PersonaCatalog {
    private val legacyNames = mapOf("猫娘" to "cat", "御姐" to "senior", "冷淡" to "terse", "中二" to "chuuni",
        "咸鱼" to "fish", "贫嘴" to "snark", "大叔" to "elder", "哦齁齁齁" to "oho", "轻萌" to "light",
        "傲娇" to "tsundere", "软萌" to "soft", "元气" to "energetic", "黏人" to "clingy", "社恐" to "shy", "自定义" to "custom")

    val all: List<PersonaProfile> by lazy {
        val old = TextProcessor.rewriteDefinitions()
        val definitions = AiPersonaCatalog.definitions() + ExtraPersonaDefinitions.all
        definitions.map { source ->
            val oldRewrite = old.firstOrNull { (legacyNames[it.name] ?: definitions.firstOrNull { p -> p.name == it.name }?.id) == source.id }
            val name = oldRewrite?.name ?: source.name
            val short = oldRewrite?.short ?: ExtraPersonaDefinitions.short(source.id) ?: name.take(1)
            val scenes = AiPersonaScenes.builtinExamples(source.id)
            val ai = source.copy(name = name, scenes = scenes, tastes = AiPersonaTastes.builtin(source.id))
            val rewrite = oldRewrite?.copy(name = name, desc = source.description)
                ?: Persona(name, short, source.description, emptyList(), emptyList(), emptyList(), emptyList())
            PersonaProfile(source.id, name, short, source.group, source.description, ai, rewrite)
        }
    }

    fun find(value: String): PersonaProfile? {
        val clean = value.removePrefix("main:").trim()
        val id = legacyNames[clean] ?: clean
        return all.firstOrNull { it.id == id || it.name == clean }
            ?: AiPersonaCatalog.definitions().firstOrNull { it.name == clean }?.let { original -> all.firstOrNull { it.id == original.id } }
    }
    fun resolve(value: String): PersonaProfile = find(value) ?: all.first { it.id == "natural" }
    fun selectedAi(rewrite: String, ai: String, followRewrite: Boolean): PersonaProfile =
        resolve(if (followRewrite) rewrite else ai)
}
