package com.miaomiao.assistant.ui

import android.app.Activity
import android.widget.Button
import android.widget.LinearLayout
import android.os.Handler
import android.os.Looper
import android.view.View
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiConnectionProbe
import com.miaomiao.assistant.core.usage.AiBudgetPolicy
import com.miaomiao.assistant.core.usage.AiUsageKind
import com.miaomiao.assistant.util.HistoryLog

object AiConnectionTest {
    fun add(activity: Activity, parent: LinearLayout, cfg: AppConfig,
            preview: () -> AiConnectionProbe.Settings = { AiConnectionProbe.Settings(cfg.aiBaseUrl,cfg.aiApiKey,
                com.miaomiao.assistant.core.AiEndpoint.modelName(cfg.aiBaseUrl,cfg.aiModel)) },
            networkAllowed: () -> Boolean = { cfg.allowNetwork }, settings: () -> AiConnectionProbe.Settings?) {
        val status = infoText(activity, "")
        val button = Button(activity).apply { text = "测试连接" }
        parent.addView(button); parent.addView(status)
        parent.addView(activity.hint("会向当前厂商发送一次极短请求，可能产生费用，照常计入用量和每日金额上限喵。"))
        val handler = Handler(Looper.getMainLooper())
        var running = false
        var previousBlock: String? = null
        fun refresh() {
            if (running) return
            val selected = preview()
            val block = if (!networkAllowed()) "先开启允许连接 AI 服务，再测试喵。" else
                AiBudgetPolicy.blockReason(cfg,selected.base,selected.model)
            button.isEnabled = block == null
            if (block != null && block != previousBlock) status.text = block
            else if (previousBlock != null) status.text = ""
            previousBlock = block
        }
        val poll = object : Runnable {
            override fun run() {
                if (!parent.isAttachedToWindow) return
                refresh(); handler.postDelayed(this,1000)
            }
        }
        parent.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { handler.removeCallbacks(poll); handler.post(poll) }
            override fun onViewDetachedFromWindow(v: View) { handler.removeCallbacks(poll) }
        })
        if (parent.isAttachedToWindow) handler.post(poll)
        button.setOnClickListener {
            val snapshot = settings() ?: return@setOnClickListener
            AiBudgetPolicy.blockReason(cfg,snapshot.base,snapshot.model)?.let { status.text = it; button.isEnabled = false; return@setOnClickListener }
            running = true
            button.isEnabled = false; status.text = "正在测试连接…"
            Thread({
                val result = runCatching {
                    AiConnectionProbe().run(snapshot,{ cfg.allowNetwork }) { payload, output ->
                        AiBudgetPolicy.session(cfg,AiUsageKind.CONNECTION_TEST,snapshot.base,snapshot.model,payload,output)
                    }.description()
                }.getOrElse { error ->
                    when (error) {
                        is java.net.SocketTimeoutException -> "连接超时，请检查网络与服务地址喵。"
                        is java.io.IOException -> "连不上服务，请检查网络与服务地址喵。"
                        is IllegalArgumentException, is IllegalStateException -> error.message?.take(180) ?: "测试未发送，请检查配置与预算喵。"
                        else -> "连接测试未完成，请检查配置与本机账本喵。"
                    }
                }
                HistoryLog.notice("AI 连接测试：$result")
                activity.runOnUiThread {
                    running = false
                    if (!activity.isFinishing && !activity.isDestroyed) { status.text = result; refresh() }
                }
            },"ai-connection-test").start()
        }
    }

    private fun infoText(activity: Activity, value: String) = activity.infoText(value)
}
