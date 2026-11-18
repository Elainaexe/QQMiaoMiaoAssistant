package com.miaomiao.assistant.core

/**
 * 当前进程内的助手运行态。
 *
 * 配置里的开关描述“下次一键启动时怎么运行”，这里描述“现在是否已经按下了一键启动”。
 * 前台服务仅恢复用户已启动且未停止的会话；发送账本里的未知动作不会补发。
 */
object AssistantRuntime {
    @Volatile var generation: Long = 0L
        private set
    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    var settings: StartupSettings? = null
        private set

    @Volatile
    var decision: StartupDecision? = null
        private set

    @Synchronized fun start(settings: StartupSettings, decision: StartupDecision) {
        generation++
        this.settings = settings
        this.decision = decision
        running = true
    }

    @Synchronized fun stop() {
        generation++
        com.miaomiao.assistant.service.SessionRecovery.disarm()
        ProactiveEngine.stop()
        running = false
        settings = null
        decision = null
    }
}
