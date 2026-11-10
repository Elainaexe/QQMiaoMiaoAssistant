package com.miaomiao.assistant.core

/** One actionable reason shared by the queue UI and execution entry points. */
enum class QqActionStartResult(val message: String) {
    DISABLED_IN_EDITION("本版不提供 AI 主动接管、说说、转发或随机收藏发送"),
    STARTED("已排队，请切回 QQ 对应页面并停止操作"),
    STOPPED("助手未运行，请先启动助手"),
    SWITCH_OFF("对应的主动行为开关已关闭，请先在接管页开启"),
    AUTO_REPLY_OFF("自动回复开关已关闭，请先开启自动回复以允许 QQ 执行"),
    PAUSED("当前为静默、演示或紧急停止状态，请先恢复运行"),
    BUSY("正在回复、采集页面或执行其他 QQ 动作，请等待结束"),
    VERSION_MISMATCH("当前 QQ 版本未核验，仅支持标准 QQ 9.3.70"),
    STATE_CHANGED("提议已过期或状态已变化，请刷新队列"),
    BLOCKED_TARGET("这个会话禁止用作转发目标"),
    UNSUPPORTED_CONTENT("当前只支持单条纯文字原生转发"),
    GUARD_REJECTED("当前本地护栏未通过，具体原因已写入处理历史"),
    SAVE_FAILED("状态保存失败，尚未执行，请检查存储并刷新队列")
}
