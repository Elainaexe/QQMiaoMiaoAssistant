package com.miaomiao.assistant.core

import java.util.UUID

data class CustomPersonaCard(
    val id: String = UUID.randomUUID().toString(), val name: String = "", val role: String = "",
    val mechanism: String = "", val selfCall: String = "我", val callPeer: String = "你",
    val suffix: String = "", val emojiHints: String = "", val examples: List<AiVoiceExample> = emptyList(),
    val tastes: String = "", val avoid: String = "", val relation: String = "朋友",
    val register: AiPersonaGroup = AiPersonaGroup.NATURAL, val allowSelfDisclosure: Boolean = true,
    val allowBanter: Boolean = true, val stickerHabit: Int = 1, val deriveFrom: String = "",
    val createdAt: Long = System.currentTimeMillis(), val updatedAt: Long = System.currentTimeMillis()
) {
    val key get() = "custom:$id"
    fun problem(): String? = when {
        name.length !in 1..12 || name.none { it.isLetterOrDigit() } -> "名称需为 1～12 字，不能只有标点"
        role.length > 40 || mechanism.length > 200 || name.length + role.length + mechanism.length > 260 -> "定位最多 40 字，机制最多 200 字，三者合计最多 260 字"
        avoid.length > 120 -> "边界最多 120 字"
        examples.size > 3 || examples.any { it.incoming.length !in 1..40 || it.reply.length !in 1..80 } -> "最多 3 组示例，来信 1～40 字，回复 1～80 字"
        selfCall.length > 20 || callPeer.length > 20 || suffix.length > 80 || emojiHints.length > 80 -> "称呼最多 20 字，语气词和表情提示最多 80 字"
        stickerHabit !in 0..3 -> "表情习惯应为 0～3"
        StructuredJson.encode(toMap()).toByteArray().size > 8192 -> "卡片不能超过 8 KB"
        else -> null
    }
    fun persona(): PersonaProvider.AiPersona {
        val base = AiPersonaCatalog.find(deriveFrom) ?: AiPersonaCatalog.resolve("natural")
        val voice = base.voice.copy(mechanism = mechanism.ifBlank { base.voice.mechanism },
            examples = examples.ifEmpty { base.voice.examples }, emojiHints = emojiHints.ifBlank { base.voice.emojiHints },
            markers = suffix.split(Regex("[、,，|\\n]+" )).map { it.trim() }.filter { it.isNotEmpty() })
        return base.copy(id = key, name = name, description = role.ifBlank { base.description },
            style = mechanism.ifBlank { base.style }, suffix = suffix.ifBlank { base.suffix }, voice = voice,
            group = register, customized = true, scenes = emptyList(),
            askRate = if (voice.examples.size >= 2) 1 else 0,
            tastes = AiPersonaTastes.parse(tastes).ifEmpty { base.tastes.takeIf { deriveFrom.isNotBlank() }.orEmpty() },
            aiSelfAware = allowSelfDisclosure, allowBanter = allowBanter, stickerHabit = stickerHabit,
            selfName = selfCall.trim().ifBlank { "我" }, boundaries = avoid.trim(),
            extra = "自称：$selfCall；称对方：$callPeer。关系语气：$relation，仅为角色表达，不证明真实关系。" +
                (if (!allowBanter) "本角色关闭整活和吐槽。" else ""))
    }
    fun toMap(): Map<String, Any?> = linkedMapOf("id" to id, "name" to name, "role" to role, "mechanism" to mechanism,
        "selfCall" to selfCall, "callPeer" to callPeer, "suffix" to suffix, "emojiHints" to emojiHints,
        "examples" to examples.map { mapOf("incoming" to it.incoming, "reply" to it.reply) }, "tastes" to AiPersonaTastes.normalize(tastes),
        "avoid" to avoid, "relation" to relation, "register" to register.name, "allowSelfDisclosure" to allowSelfDisclosure,
        "allowBanter" to allowBanter, "stickerHabit" to stickerHabit, "deriveFrom" to deriveFrom, "createdAt" to createdAt, "updatedAt" to updatedAt)
    companion object {
        fun from(o: Map<String, Any?>) = CustomPersonaCard(
            id = o.text("id").ifBlank { UUID.randomUUID().toString() }, name = o.text("name"), role = o.text("role"), mechanism = o.text("mechanism"),
            selfCall = o.text("selfCall", "我"), callPeer = o.text("callPeer", "你"), suffix = o.text("suffix"), emojiHints = o.text("emojiHints"),
            examples = (o["examples"] as? List<*>)?.map { item ->
                val e = item as? Map<String, Any?> ?: error("示例格式无效"); AiVoiceExample(e.text("incoming"), e.text("reply"))
            }.orEmpty(), tastes = AiPersonaTastes.normalize(o.text("tastes")), avoid = o.text("avoid"), relation = o.text("relation", "朋友"),
            register = runCatching { AiPersonaGroup.valueOf(o.text("register", "NATURAL")) }.getOrDefault(AiPersonaGroup.NATURAL),
            allowSelfDisclosure = o.flag("allowSelfDisclosure", true), allowBanter = o.flag("allowBanter", true),
            stickerHabit = o.number("stickerHabit", 1).toInt(), deriveFrom = o.text("deriveFrom"),
            createdAt = o.number("createdAt", System.currentTimeMillis()), updatedAt = o.number("updatedAt", System.currentTimeMillis()))
        fun derive(base: PersonaProvider.AiPersona, name: String) = CustomPersonaCard(name = name, role = base.description.take(40),
            mechanism = base.voice.mechanism.take(200), selfCall = base.selfName.ifBlank { "我" },
            avoid = base.boundaries.take(120), suffix = base.suffix, emojiHints = base.voice.emojiHints,
            examples = base.voice.examples.take(3).map { AiVoiceExample(it.incoming.take(40), it.reply.take(80)) },
            tastes = base.tastes.joinToString("\n"), register = base.group,
            deriveFrom = base.id, stickerHabit = base.stickerHabit, allowSelfDisclosure = base.aiSelfAware)
    }
}

object CustomPersonaLibrary {
    const val MAX_CARDS = 20
    fun decode(raw: String): List<CustomPersonaCard> = (StructuredJson.parse(raw) as? List<*>)?.map {
        CustomPersonaCard.from(it as? Map<String, Any?> ?: error("无效人格卡")).also { card -> require(card.problem() == null) { card.problem().orEmpty() } }
    }?.also { cards ->
        require(cards.size <= MAX_CARDS && cards.map { it.id }.distinct().size == cards.size && cards.map { it.name }.distinct().size == cards.size)
    } ?: error("人格库需要数组")
    fun encode(cards: List<CustomPersonaCard>) = StructuredJson.encode(cards.map { it.toMap() })
    fun save(cards: List<CustomPersonaCard>, card: CustomPersonaCard): List<CustomPersonaCard> {
        require(card.problem() == null) { card.problem().orEmpty() }
        require(cards.none { it.id != card.id && it.name == card.name }) { "名称已存在" }
        val result = cards.filterNot { it.id == card.id } + card.copy(updatedAt = System.currentTimeMillis())
        require(result.size <= MAX_CARDS) { "最多保存 20 张人格卡" }
        return result.sortedByDescending { it.updatedAt }
    }
    fun uniqueName(base: String, cards: List<CustomPersonaCard>): String {
        val clean = base.ifBlank { "我的人格" }.take(12)
        if (cards.none { it.name == clean }) return clean
        for (n in 2..100) { val name = clean.take(12 - n.toString().length - 1) + " " + n; if (cards.none { it.name == name }) return name }
        error("名称已满")
    }
}
