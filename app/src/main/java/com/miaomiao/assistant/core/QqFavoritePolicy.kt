package com.miaomiao.assistant.core

/** This action explicitly chooses ANY visible favourite. It never claims to recognize a named picture. */
object QqFavoritePolicy {
    enum class ReplyAction { REQUESTED, RANDOM, SKIP }
    fun afterReplyAction(incoming: String, isGroup: Boolean?, enabled: Boolean, form: Int, habit: Int,
                         serious: Boolean, replyCount: Int, random: Double): ReplyAction {
        if (!enabled || isGroup == null || form != 0 || habit == 0 || serious) return ReplyAction.SKIP
        if (QqActionIntentPolicy.anyFavoriteRequested(incoming)) return ReplyAction.REQUESTED
        // Do not substitute an arbitrary image for a named one, a refusal, or an image capability question.
        if (Regex("表情|图片|照片").containsMatchIn(incoming)) return ReplyAction.SKIP
        return if (replyCount >= 4 && random < .25) ReplyAction.RANDOM else ReplyAction.SKIP
    }

    fun dispatchAttempts(json: String): List<Long> {
        if (json.isBlank()) return emptyList()
        val root = StructuredJson.obj(json)
        require(root.number("version") == 1L)
        return (root["attempts"] as List<*>).map { (it as Number).toLong().also { at -> require(at > 0) } }
    }

    const val MIN_INTERVAL_MS = 5 * 60_000L
    fun mayDispatch(attempts: List<Long>, now: Long): Boolean = now > 0 && attempts.none { it > now } &&
        (attempts.maxOrNull()?.let { now - it >= MIN_INTERVAL_MS } ?: true) &&
        attempts.count { now - it < 60 * 60_000L } < 8 && attempts.count { now - it < 24 * 60 * 60_000L } < 30

    fun candidates(snapshot: QqPageEvidence.Snapshot, chat: String, latestReply: String): List<QqPageEvidence.Node> {
        if (QqPageEvidence.page(snapshot) != QqPageEvidence.Page.EMOJI_PANEL ||
            snapshot.nodes.filter { it.visible && it.id == "com.tencent.mobileqq:id/3kc" }.singleOrNull()?.text != chat ||
            snapshot.nodes.any { it.visible && it.editable && it.text.isNotBlank() }) return emptyList()
        val latest = snapshot.nodes.filter { it.visible && it.bounds?.hasArea == true &&
            it.id in setOf("com.tencent.mobileqq:id/mjn", "com.tencent.mobileqq:id/mkj") }
            .maxByOrNull { it.bounds!!.bottom } ?: return emptyList()
        if (latest.id != "com.tencent.mobileqq:id/mjn" || latest.text != latestReply) return emptyList()
        return QqPageEvidence.targets(snapshot, QqPageEvidence.Action.EMOJI_ITEM).map { it.node }.filter {
            val b = it.bounds!!
            b.right - b.left >= 50 && b.bottom - b.top >= 50 && it.description.startsWith("表情，")
        }
    }
}
