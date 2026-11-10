package com.miaomiao.assistant.core

/** Resume only pending proposals. A draft or an unknown send from an earlier run is never auto-replayed. */
object QqAutonomousPolicy {
    fun candidates(items: List<ProactiveQueue.Item>, page: QqPageEvidence.Page): List<ProactiveQueue.Item> = items.filter {
        it.state == ProactiveQueue.State.PENDING && when (it.action) {
            is ProactivePolicy.Action.Forward -> page in setOf(QqPageEvidence.Page.MESSAGE_LIST, QqPageEvidence.Page.CHAT)
            is ProactivePolicy.Action.PostMoment -> page in setOf(QqPageEvidence.Page.MESSAGE_LIST, QqPageEvidence.Page.CHAT,
                QqPageEvidence.Page.DYNAMIC_HOME, QqPageEvidence.Page.MOMENT_HOME)
            ProactivePolicy.Action.None -> false
        }
    }
}
