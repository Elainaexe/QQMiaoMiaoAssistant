package com.miaomiao.assistant.core

/** A bounded, text-free status snapshot; previews cannot overwrite real QQ reply results. */
class AiRunStatus {
    data class Snapshot(val requests: Int, val failure: AiFailurePolicy.Failure?, val at: Long) {
        fun summary(): String = "最近一轮 QQ AI 请求 $requests 次 · " +
            (failure?.reason ?: "生成完成（发送结果见处理历史）")
    }
    private var latest: Snapshot? = null
    @Synchronized fun record(preview: Boolean, requests: Int, failure: AiFailurePolicy.Failure?, now: Long) {
        if (!preview) latest = Snapshot(requests.coerceAtLeast(0), failure, now)
    }
    @Synchronized fun snapshot(now: Long): Snapshot? = latest?.takeIf { now - it.at in 0..600_000L }
}
