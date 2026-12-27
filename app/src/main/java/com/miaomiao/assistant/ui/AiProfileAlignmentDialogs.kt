package com.miaomiao.assistant.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import com.miaomiao.assistant.MainActivity
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiProfileAlignment
import com.miaomiao.assistant.core.exportAiProfileJson
import com.miaomiao.assistant.core.importAiProfileJson
import com.miaomiao.assistant.util.HistoryLog
import org.json.JSONObject

/** 复制 / 粘贴 AI 表达配置的对话框；正式版与测试版各装一个时用来对齐体验。 */
internal object AiProfileAlignmentDialogs {
    fun copy(activity: MainActivity) {
        activity.saveFields()
        val profile = AppConfig(activity).exportAiProfileJson()
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI 表达配置", profile))
        val summary = AiProfileAlignment.summary(JSONObject(profile))
        HistoryLog.add("AI 表达配置已复制：$summary")
        Toast.makeText(activity, "已复制 AI 表达配置，去另一版本点「粘贴对齐 AI 配置」", Toast.LENGTH_LONG).show()
    }

    fun paste(activity: MainActivity) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            ?.coerceToText(activity)?.toString().orEmpty().trim()
        val profile = runCatching { JSONObject(text) }.getOrNull()
        if (profile == null) {
            Toast.makeText(activity, "剪贴板里没有 AI 表达配置", Toast.LENGTH_LONG).show()
            return
        }
        val current = AppConfig(activity)
        val merged = runCatching { AiProfileAlignment.merge(JSONObject(current.exportJson()), profile) }.getOrNull()
        if (merged == null) {
            Toast.makeText(activity, "剪贴板内容不是可用的 AI 表达配置", Toast.LENGTH_LONG).show()
            return
        }
        val summary = AiProfileAlignment.summary(profile)
        SettingsDialogBuilder(activity)
            .annotatedTitle("粘贴对齐 AI 配置")
            .setMessage("将应用以下 AI 表达设置：\n$summary\n\n只改人格、思考、模型和群聊表达，不改 API 密钥、名单、记忆和额度；API 密钥仍需在本机各自填写。")
            .setPositiveButton("对齐") { _, _ ->
                val ok = AppConfig(activity).importAiProfileJson(profile.toString())
                if (ok) {
                    activity.loadFields()
                    HistoryLog.add("AI 表达配置已粘贴对齐：$summary")
                    Toast.makeText(activity, "AI 表达配置已对齐", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(activity, "AI 表达配置导入失败，未改动设置", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
