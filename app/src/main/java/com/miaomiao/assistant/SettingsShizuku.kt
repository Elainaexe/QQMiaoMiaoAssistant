package com.miaomiao.assistant

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.EditText
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.miaomiao.assistant.core.AutoReplyEngine
import com.miaomiao.assistant.core.ShizukuBridge
import com.miaomiao.assistant.service.QQAccessibilityService
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.QqSignal
import com.miaomiao.assistant.util.QqNodeProbe
import java.io.File
import java.io.FileOutputStream

/**
 * 设置页的「自检 / 适配 / Shizuku 安装 / 本地更新」逻辑（原来约占 MainActivity 270 行）。
 *
 * 全部是 MainActivity 的扩展函数，所以 MainActivity 里的调用处写法不变；
 * 注意：扩展函数里不能再用继承自 Context 的静态常量简写（如 ACCESSIBILITY_SERVICE），
 * 必须写成 Context.ACCESSIBILITY_SERVICE，否则解析不到。
 */

/** 一键自检：把「为什么收不到 QQ 消息」要看的开关全查一遍，结果可复制发我 */
internal fun MainActivity.diagnoseDialog() {
    // 1) 通知使用权：后台自动回复的命门，关了就一条消息都收不到（而且不会有任何报错）
    val nlPackages = runCatching {
        NotificationManagerCompat.getEnabledListenerPackages(this)
    }.getOrDefault(emptySet())
    val nlOn = nlPackages.contains(packageName)

    // 2) 无障碍服务
    val a11yOn = runCatching {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo.serviceInfo.packageName == packageName }
    }.getOrDefault(false)

    // 3) 悬浮窗
    val overlayOn = Settings.canDrawOverlays(this)

    // 4) 电池优化
    val batteryOk = runCatching {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    }.getOrDefault(false)

    // 5) Shizuku
    val szOk = runCatching { ShizukuBridge.hasShellPower() }.getOrDefault(false)
    val szDesc = runCatching { ShizukuBridge.describe() }.getOrDefault("未知")

    // 6) QQ 系应用：普通版 / 国际版 / TIM / 轻聊版
    val qqPkg = QQAccessibilityService.QQ_PACKAGES.firstOrNull {
        runCatching { packageManager.getPackageInfo(it, 0) }.getOrNull() != null
    }

    // 7) QQ 通知心跳：收没收到一眼看清
    val qqHeartbeat = when {
        QqSignal.lastAt == 0L -> "⚠ 从来没收到 QQ 通知：多半是 QQ 自己不提醒（查 QQ 通知权限、省电名单）"
        System.currentTimeMillis() - QqSignal.lastAt > 30 * 60_000L -> "⚠ 30 多分钟没收到 QQ 通知了（最近：${QqSignal.summary()}）"
        else -> "✅ 刚收到过 QQ 通知（最近：${QqSignal.summary()}）"
    }

    val report = buildString {
        appendLine(if (nlOn) "✅ 通知使用权：已开启" else "❌ 通知使用权：未开启 ← 收不到消息就是它")
        appendLine(if (a11yOn) "✅ 无障碍服务：已开启" else "❌ 无障碍服务：未开启（跳转、输入、发送都用不了）")
        appendLine(if (overlayOn) "✅ 悬浮窗：已允许" else "❌ 悬浮窗：未允许（悬浮球和假息屏都用不了）")
        appendLine(if (batteryOk) "✅ 电池优化：已忽略，能一直在后台运行" else "⚠ 电池优化：没忽略，系统可能清后台，建议允许")
        appendLine(if (szOk) "✅ Shizuku：已连接，可以控制亮度" else "❌ Shizuku：没连上，假息屏调不暗（去设置页重连）")
        appendLine(
            when (qqPkg) {
                null -> "⚠ 没找到 QQ（普通版/国际版/TIM/轻聊版都没装）← 收不到消息就是它"
                QQAccessibilityService.PKG_QQ -> "✅ 已装 QQ（普通版）"
                QQAccessibilityService.PKG_QQI -> "✅ 已装 QQ 国际版（可以用）"
                else -> "✅ 已装 QQ 系应用（可以用；如果用不了就看说明）"
            }
        )
        appendLine(qqHeartbeat)
        appendLine("———— 当前设置 ————")
        val engine = when (cfg.replyMode) {
            4 -> "只用 AI（失败不回落规则）"
            5 -> "全部关闭（配置保留）"
            3 -> "先问 AI，答不上来用固定规则"
            2 -> "先用固定规则，没匹配到再问 AI"
            else -> "只用固定规则"
        }
        val triggers = buildList {
            if (cfg.triggerCurrentPage) add("当前页")
            if (cfg.triggerHeartbeat) add("后台定时检查")
            if (cfg.standbyScanEnabled) add("扫描")
            if (cfg.triggerNotification) add("通知")
        }.joinToString("+").ifBlank { "无" }
        appendLine("回复方式：$engine")
        appendLine("什么时候会回：$triggers")
        appendLine("文字改写：${if (cfg.masterEnabled) "已开启" else "未开启"}")
        appendLine("自动回复：${if (cfg.autoReplyEnabled) "已开启" else "未开启"}")
        appendLine("假息屏（把屏幕调到最暗）：${if (cfg.sleepStandby) "已开启" else "未开启"}")
        appendLine("处理历史：${if (cfg.debugLogs) "详细排查日志" else "消息收发记录"}")
    }.trim()

    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("🔍 一键检查一下")
        .setMessage(report)
        .setPositiveButton("复制结果") { _, _ ->
            runCatching {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("miaomiao_diag", report))
                Toast.makeText(this, "已复制，可直接发我", Toast.LENGTH_SHORT).show()
            }
        }
        .setNeutralButton("去开通知使用权") { _, _ ->
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        .setNegativeButton("关闭", null)
        .show()

    HistoryLog.add(
        "【一键检查】通知使用权=${if (nlOn) "开" else "关"}，无障碍=${if (a11yOn) "开" else "关"}" +
            "，悬浮窗=${if (overlayOn) "开" else "关"}，Shizuku=${if (szOk) "可用" else "不可用"}"
    )
}

/** 自测：输入一段文本，走一遍匹配逻辑（不发送），回显哪些规则命中 */
internal fun MainActivity.selfTestDialog() {
    val et = EditText(this).apply {
        hint = "输入要测试的消息，如：在吗"
        setText("在吗")
    }
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .annotatedTitle("🧪 模拟来消息（只测匹配，不真发）")
        .setView(com.miaomiao.assistant.ui.UiAnnotations.watch(et))
        .setPositiveButton("测试") { _, _ ->
            val txt = et.text.toString().trim()
            HistoryLog.add("试了一条来消息: ${txt.take(30)}")
            val result = AutoReplyEngine.dryRun(cfg, txt)
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
                .setTitle("测试结果")
                .setMessage(result)
                .setPositiveButton("好", null)
                .show()
        }
        .setNegativeButton("取消", null)
        .show()
}

/** Give the user time to open QQ; capturing the settings activity itself is useless. */
internal fun MainActivity.exportNodeTree() {
    scheduleQqNodeProbe()
}

internal fun MainActivity.scheduleQqNodeProbe(button: android.widget.Button? = null) {
    val svc = QQAccessibilityService.instance
    if (svc == null) {
        Toast.makeText(this, "请先开启无障碍服务", Toast.LENGTH_LONG).show()
        return
    }
    val token = svc.beginNodeProbe()
    if (token == null) {
        Toast.makeText(this, "当前正在回复、准备草稿或采集，请等动作结束后再采集", Toast.LENGTH_LONG).show()
        return
    }
    button?.isEnabled = false
    Toast.makeText(this, "托管已暂缓。请在 8 秒内切到 QQ 打开目标页面；连续采集 3 次，看到完成提示再切回", Toast.LENGTH_LONG).show()
    val app = applicationContext
    val handler = android.os.Handler(android.os.Looper.getMainLooper())
    val samples = mutableListOf<String>()
    fun finish() {
        try {
            if (samples.isEmpty()) {
                HistoryLog.add("QQ 节点探针：未采集；服务断开、窗口不可用或当前前台不是 QQ。已有快照保留")
                Toast.makeText(app, "未采集：请确认无障碍已开启且当前前台是 QQ", Toast.LENGTH_LONG).show()
            } else {
                val report = com.miaomiao.assistant.util.NodeProbePolicy.bundle(samples)
                QqNodeProbe.save(app, report)
                Toast.makeText(app, "已保存 ${samples.size} 次多窗口采样，保留最近 12 份；可回来选择分享", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            HistoryLog.add("QQ 节点探针：采集失败=${e.javaClass.simpleName}")
            Toast.makeText(app, "采集失败，可查看处理历史", Toast.LENGTH_LONG).show()
        } finally { svc.endNodeProbe(token); button?.isEnabled = true }
    }
    fun sample(index: Int) {
        try {
            if (QQAccessibilityService.instance !== svc || !svc.isNodeProbeActive()) { finish(); return }
            val report = svc.captureQqWindows()
            // QQ left the foreground: retain earlier samples, never collect a different application's content.
            if (report == null) { finish(); return }
            samples += report
            if (index == 2) finish() else handler.postDelayed({ sample(index + 1) }, 900L)
        } catch (e: Exception) {
            HistoryLog.add("QQ 节点探针：采样异常=${e.javaClass.simpleName}；保留已采样内容")
            finish()
        }
    }
    handler.postDelayed({ sample(0) }, 8_000L)
}

internal fun MainActivity.shareLatestQqNodeProbe() {
    val archives = QqNodeProbe.history(this)
    if (archives.isNotEmpty()) {
        val format = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this).annotatedTitle("选择 QQ 页面采集记录（最近 12 次）")
            .setItems(archives.map { "${format.format(java.util.Date(it.lastModified()))} · ${it.length() / 1024} KB" }.toTypedArray()) { _, index ->
                shareQqProbeFile(archives[index])
            }.setNegativeButton("取消", null).show()
    } else shareQqProbeFile(QqNodeProbe.latest(this))
}

private fun MainActivity.shareQqProbeFile(file: java.io.File) {
    if (!file.isFile) {
        Toast.makeText(this, "还没有快照，请先采集 QQ 页面", Toast.LENGTH_LONG).show()
        return
    }
    runCatching {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, "分享所选 QQ 页面采集记录"))
    }.onFailure { Toast.makeText(this, "分享失败：${it.javaClass.simpleName}", Toast.LENGTH_LONG).show() }
}

/** 安装未知应用是否可用（Android 8+ 需运行时授权；更早版本默认允许） */
internal fun MainActivity.canInstallUnknownApps(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

/**
 * Shizuku 应用的包名候选。
 *
 * 正确包名是 `moe.shizuku.privileged.api`；`moe.shizuku.manager` 只是它内部的类名前缀，
 * 保留一份只为兼容极老的版本，正常情况下第一个就会命中。
 * 这两个也都写进了 AndroidManifest 的 `<queries>`，否则 Android 11+ 下根本查不到。
 */
private val SHIZUKU_PACKAGES = listOf("moe.shizuku.privileged.api", "moe.shizuku.manager")

/** Shizuku 快捷入口：已连接未授权 → 发起授权；否则 → 安装 / 打开 */
internal fun MainActivity.openShizukuAction() {
    if (ShizukuBridge.isAvailable() && !ShizukuBridge.isGranted()) {
        Toast.makeText(this, ShizukuBridge.request(), Toast.LENGTH_LONG).show()
        return
    }
    installBundledShizuku()
}

/** 一键安装 / 打开内置的官方 Shizuku */
internal fun MainActivity.installBundledShizuku() {
    // 已在运行
    if (ShizukuBridge.isAvailable()) {
        if (ShizukuBridge.hasShellPower()) {
            Toast.makeText(this, "Shizuku 已连接，可以控制亮度了", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Shizuku 开着但还没连上：打开 Shizuku，点「通过无线调试启动」", Toast.LENGTH_LONG).show()
        }
        return
    }
    // 已安装：直接打开去配对。
    // 包名必须是 moe.shizuku.privileged.api —— 以前这里写的是 moe.shizuku.manager，
    // 那只是 Shizuku 内部的**类名前缀**（moe.shizuku.manager.MainActivity），不是应用包名，
    // 所以查出来永远是 null，于是"已装好但没启动"的用户会被错误地推进"重新安装"流程。
    // 另外 Android 11+ 还需要 AndroidManifest 里声明 <queries>，两者缺一都会导致这里拿不到入口。
    val launch = SHIZUKU_PACKAGES
        .firstNotNullOfOrNull { runCatching { packageManager.getLaunchIntentForPackage(it) }.getOrNull() }
    if (launch != null) {
        startActivity(launch)
        Toast.makeText(this, "已装好：在 Shizuku 里点「通过无线调试启动」完成配对", Toast.LENGTH_LONG).show()
        return
    }
    // 未安装：先确认「安装未知应用」权限（Android 8+ 才有该运行时授权）
    val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()
    if (!canInstall) {
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
            .setTitle("需要开启「安装未知应用」")
            .setMessage("本 App 内置了官方 Shizuku 安装包（无需联网下载）。\n\n下一步将带你到系统设置，请打开「允许安装未知应用」开关，返回本 App 再点一次本按钮即可安装。\n\n装好后跟着教程：打开 Shizuku → 通过无线调试启动（配对）→ 回来点授权 → 看到「权限正常」就成功了。")
            .setPositiveButton("去开启") { _, _ -> openUnknownAppSources() }
            .setNegativeButton("取消", null)
            .show()
        return
    }
    // 权限已开：复制内置 APK 到缓存并拉起系统安装
    val apk = copyBundledApkToCache() ?: run {
        Toast.makeText(this, "内置 Shizuku 安装包打不开，请重装本 App", Toast.LENGTH_SHORT).show()
        return
    }
    installApk(apk)
}

internal fun MainActivity.openUnknownAppSources() {
    if (android.os.Build.VERSION.SDK_INT >= 26) {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
    }
    startActivity(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))
}

internal fun MainActivity.copyBundledApkToCache(): File? = runCatching {
    val dir = File(cacheDir, "apk")
    if (!dir.exists()) dir.mkdirs()
    val out = File(dir, "shizuku-manager.apk")
    if (!out.exists() || out.length() == 0L) {
        assets.open("shizuku-manager.apk").use { input ->
            FileOutputStream(out).use { output -> input.copyTo(output) }
        }
    }
    out
}.getOrNull()

internal fun MainActivity.installApk(apk: File) {
    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { startActivity(intent) }
}

/** 本地 APK 覆盖更新：扫描 Download 目录里属于本 App 的 APK，选最新版本安装（无需联网） */
internal fun MainActivity.localUpdateDialog() {
    val current = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
    val curStr = "v${current?.versionName ?: "?"}"
    val candidates = runCatching {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        (dir.listFiles { f -> f.isFile && f.name.endsWith(".apk", ignoreCase = true) } ?: emptyArray())
            .mapNotNull { f ->
                val info = packageManager.getPackageArchiveInfo(f.absolutePath, 0) ?: return@mapNotNull null
                if (info.packageName != packageName) null
                else Triple(f, info.versionName ?: "?", info.versionCode)
            }
            .sortedByDescending { it.third }
    }.getOrElse { emptyList() }

    if (candidates.isEmpty()) {
        HistoryLog.add("本地更新：Download 里没找到本 App 的安装包（当前 $curStr）")
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
            .setTitle("没找到本地更新包")
            .setMessage("把新版本安装包放到手机的「Download/下载」目录，\n再点这里就能覆盖升级。\n\n当前版本：$curStr")
            .setPositiveButton("好", null)
            .show()
        return
    }
    val newest = candidates.first()
    val msg = buildString {
        append("当前版本：").append(curStr).append('\n')
        append("在 Download 找到 ").append(candidates.size).append(" 个本 App 安装包：\n")
        candidates.take(6).forEach { append("· ").append(it.first.name).append(" → v").append(it.second).append("(").append(it.third).append(")\n") }
        append("\n将安装最新：v").append(newest.second).append("（").append(newest.third).append("）")
    }
    HistoryLog.add("本地更新：找到 ${candidates.size} 个安装包，最新 v${newest.second}(${newest.third})")
    com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
        .setTitle("本地覆盖更新")
        .setMessage(msg)
        .setPositiveButton("安装") { _, _ ->
            val cacheApk = runCatching {
                val d = File(cacheDir, "apk"); if (!d.exists()) d.mkdirs()
                val out = File(d, "update.apk")
                newest.first.copyTo(out, overwrite = true)
                out
            }.getOrNull()
            if (cacheApk != null) installApk(cacheApk)
            else Toast.makeText(this, "复制更新包失败", Toast.LENGTH_SHORT).show()
        }
        .setNegativeButton("取消", null)
        .show()
}

internal fun MainActivity.isAccessibilityServiceEnabled(): Boolean {
    val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
    val expected = ComponentName(this, QQAccessibilityService::class.java)
    return enabled.any {
        ComponentName(
            it.resolveInfo.serviceInfo.packageName,
            it.resolveInfo.serviceInfo.name
        ) == expected
    }
}

/** 通知使用权是否已开启（RemoteInput 探针能触发的前提） */
internal fun MainActivity.isNotificationAccessEnabled(): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)

internal fun MainActivity.openAccessibilitySettings() {
    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
}
