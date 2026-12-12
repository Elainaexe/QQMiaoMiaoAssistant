package com.miaomiao.assistant

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.miaomiao.assistant.ui.SettingsDialogBuilder
import com.miaomiao.assistant.util.HistoryLog
import java.io.File

/** User-selected local APK, validated before opening Android's package installer. */
internal class LocalUpdateInstaller(private val activity: MainActivity) {
    companion object {
        private const val PICK_APK = 2101
        private const val INSTALL_PERMISSION = 2102
        private const val INSTALL_APK = 2103
        private const val PENDING = "local_update_pending"
        private const val WAITING = "local_update_waiting"
        private const val APK_MIME = "application/vnd.android.package-archive"
    }

    private val directory get() = File(activity.cacheDir, "apk")
    private var pending: File? = null
    private var copying = false
    private var waitingForSystem = false

    fun restore(state: Bundle?) {
        waitingForSystem = state?.getBoolean(WAITING) == true
        pending = state?.getString(PENDING)?.let { name ->
            File(directory, name).takeIf { name.startsWith("local-update-") && it.name == name && it.isFile }
        }
        // A confirmation dialog is Activity-owned; restore only an outstanding system request.
        if (!waitingForSystem) clearPending()
    }

    fun save(state: Bundle) {
        pending?.let { state.putString(PENDING, it.name) }
        state.putBoolean(WAITING, waitingForSystem)
    }

    fun open() {
        if (copying || pending != null) {
            Toast.makeText(activity, "安装包正在处理中", Toast.LENGTH_SHORT).show()
            return
        }
        // Remove abandoned caches from an earlier process, including after a successful self-update.
        directory.listFiles { f -> f.name.startsWith("local-update-") && f.name.endsWith(".apk") }
            ?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }
            ?.forEach { it.delete() }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // QQ and some document providers report APKs as application/octet-stream.
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (Build.VERSION.SDK_INT >= 26) putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                Uri.parse("content://com.android.providers.downloads.documents/root/downloads"))
        }
        runCatching { activity.startActivityForResult(intent, PICK_APK) }
            .onFailure { fail("无法打开系统文件选择器，请在文件管理器中打开 APK 安装", it) }
    }

    fun handleResult(request: Int, result: Int, data: Intent?): Boolean {
        when (request) {
            PICK_APK -> {
                val uri = data?.data
                if (result == Activity.RESULT_OK && uri != null) readApk(uri)
                else HistoryLog.add("本地更新：已取消选择安装包")
            }
            INSTALL_PERMISSION -> {
                waitingForSystem = false
                if (activity.canInstallUnknownApps()) launchInstaller()
                else {
                    clearPending()
                    fail("未开启安装未知应用权限，请重新选择安装包并授权")
                }
            }
            INSTALL_APK -> {
                HistoryLog.add("本地更新：系统安装器返回 result=$result")
                clearPending()
                if (result != Activity.RESULT_OK) Toast.makeText(activity,
                    "安装未完成，请检查系统安装界面的提示", Toast.LENGTH_LONG).show()
            }
            else -> return false
        }
        return true
    }

    private fun readApk(uri: Uri) {
        if (copying) return
        copying = true
        Toast.makeText(activity, "正在读取并校验安装包…", Toast.LENGTH_SHORT).show()
        Thread {
            var file: File? = null
            val result = runCatching {
                check(directory.isDirectory || directory.mkdirs()) { "无法创建安装缓存" }
                val out = File.createTempFile("local-update-", ".apk", directory)
                file = out
                activity.contentResolver.openInputStream(uri)?.use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                } ?: error("无法读取所选文件")
                val manager = activity.packageManager
                val archive = manager.getPackageArchiveInfo(out.absolutePath, 0) ?: error("所选文件不是完整的 APK 安装包")
                check(archive.packageName == activity.packageName) { "安装包属于其他应用或其他版本分支（${archive.packageName}）" }
                val current = manager.getPackageInfo(activity.packageName, 0)
                val oldCode = PackageInfoCompat.getLongVersionCode(current)
                val newCode = PackageInfoCompat.getLongVersionCode(archive)
                check(newCode >= oldCode) { "安装包版本过低（${archive.versionName}，版本代码 $newCode），当前为 ${current.versionName}（$oldCode）" }
                "当前版本：${current.versionName}（$oldCode）\n安装版本：${archive.versionName}（$newCode）\n\n系统将校验签名并询问是否覆盖安装。"
            }
            activity.runOnUiThread {
                copying = false
                if (activity.isFinishing || activity.isDestroyed) file?.delete()
                else result.fold(onSuccess = { message ->
                    pending = file
                    HistoryLog.add("本地更新：安装包读取与包名、版本校验通过")
                    SettingsDialogBuilder(activity)
                        .setTitle("本地覆盖更新")
                        .setMessage(message)
                        .setPositiveButton("安装") { _, _ -> requestInstall() }
                        .setNegativeButton("取消") { _, _ -> clearPending() }
                        .setOnCancelListener { clearPending() }
                        .show()
                }, onFailure = {
                    file?.delete()
                    fail(it.message ?: "读取 APK 失败", it)
                })
            }
        }.start()
    }

    private fun requestInstall() {
        if (activity.canInstallUnknownApps()) {
            launchInstaller()
            return
        }
        SettingsDialogBuilder(activity)
            .setTitle("需要安装权限")
            .setMessage("请允许本应用安装未知应用。返回后会继续安装所选 APK。")
            .setPositiveButton("去开启") { _, _ ->
                runCatching {
                    waitingForSystem = true
                    activity.startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")), INSTALL_PERMISSION)
                }.onFailure {
                    clearPending()
                    fail("无法打开安装权限设置", it)
                }
            }
            .setNegativeButton("取消") { _, _ -> clearPending() }
            .setOnCancelListener { clearPending() }
            .show()
    }

    private fun launchInstaller() {
        val apk = pending?.takeIf { it.isFile }
        if (apk == null) {
            clearPending()
            fail("安装缓存已失效，请重新选择 APK")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
            fun installerIntent(action: String) = Intent(action).apply {
                setDataAndType(uri, APK_MIME)
                clipData = ClipData.newRawUri("APK", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_RETURN_RESULT, true)
            }
            waitingForSystem = true
            try {
                activity.startActivityForResult(installerIntent(Intent.ACTION_INSTALL_PACKAGE), INSTALL_APK)
            } catch (_: android.content.ActivityNotFoundException) {
                // Some OEM installers only advertise ACTION_VIEW and do not return a result.
                activity.startActivity(installerIntent(Intent.ACTION_VIEW))
                waitingForSystem = false
                pending = null
            }
            HistoryLog.add("本地更新：已打开系统安装确认界面")
        }.onFailure {
            clearPending()
            fail("无法打开系统安装器", it)
        }
    }

    private fun clearPending() {
        waitingForSystem = false
        pending?.delete()
        pending = null
    }

    private fun fail(message: String, error: Throwable? = null) {
        HistoryLog.add("本地更新：$message${error?.let { "（${it.javaClass.simpleName}）" }.orEmpty()}")
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }
}
