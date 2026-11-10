package com.miaomiao.assistant.core

import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.miaomiao.assistant.util.HistoryLog
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.FileInputStream

/**
 * Shizuku 桥接（路线 2：免 root 的 adb-shell 级能力）。
 *
 * 现在只做「连通性确认 + 授权 + 跑 shell」，不产生任何自动行为；
 * 供「假息屏（亮度 0）/ 解锁 / input 兜底」等后台方案按需调用。
 */
object ShizukuBridge {

    private const val REQUEST_CODE = 8201

    @Volatile
    private var initialized = false

    /** 进程启动时调用一次：注册 binder / 授权监听（幂等），把连通状态写进处理历史 */
    fun init() {
        if (initialized) return
        initialized = true
        runCatching {
            Shizuku.addBinderReceivedListenerSticky {
                HistoryLog.add("Shizuku：已连接（版本 ${version()}）")
            }
        }
        runCatching {
            Shizuku.addBinderDeadListener { HistoryLog.add("Shizuku：已断开") }
        }
        runCatching {
            Shizuku.addRequestPermissionResultListener { requestCode, grantResult ->
                HistoryLog.add(
                    "Shizuku 授权结果（编号 $requestCode）：" +
                        if (grantResult == PackageManager.PERMISSION_GRANTED) "已允许" else "被拒绝"
                )
            }
        }
    }

    /** Shizuku 服务是否在运行（未安装 / 未启动 = false） */
    fun isAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /** 本 App 是否已被 Shizuku 授权（注意：该记录会持久化，Shizuku 本次没以 adb/root 启动时也会返回已授权） */
    fun isGranted(): Boolean =
        runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    /**
     * 是否「真正可用」：已连接 + 已授权 + 服务以 adb(shell)/root 启动（远端 uid 为 2000 或 0）。
     * 只靠 pingBinder + checkSelfPermission 会在「Shizuku 装好了、却没点「通过无线调试启动」」时误报已就绪，
     * 而此时 shell 命令不会生效（远端 uid 仍是 Shizuku 自己的 uid）。这个才是判断色块该不该绿的依据。
     */
    fun hasShellPower(): Boolean {
        if (!isAvailable() || !isGranted()) return false
        val u = uid()
        return u == 2000 || u == 0
    }

    fun version(): Int = runCatching { Shizuku.getVersion() }.getOrDefault(-1)

    /** 请求授权。返回一段状态说明，让按钮能给出明确反馈而不是静默失效 */
    fun request(): String {
        if (isGranted()) return "已经授权过了，不用再点"
        if (!isAvailable()) return "Shizuku 没连接：先打开 Shizuku，用「通过无线调试」启动后再点这里"
        return runCatching {
            Shizuku.requestPermission(REQUEST_CODE)
            "已发送授权请求：请在 Shizuku 弹出的授权界面点「允许」"
        }.getOrElse { "授权请求失败，请重试" }
    }

    /** 远端服务 uid：无线调试 / adb 启动时为 2000(shell)，root 启动时为 0 */
    fun uid(): Int = runCatching { Shizuku.getUid() }.getOrDefault(-1)

    /** 远端服务 SELinux 上下文（如 u:r:shell:s0） */
    fun selinuxContext(): String = runCatching { Shizuku.getSELinuxContext() }.getOrDefault("")

    /** 一句话状态描述，供设置页显示 */
    fun describe(): String {
        if (!isAvailable()) return "Shizuku：没安装或没运行（先装好并启动、配对）"
        if (!isGranted()) return "Shizuku：已连接（版本 ${version()}），本 App 还没授权"
        val u = uid()
        return if (u == 2000 || u == 0) {
            "Shizuku：已连接（版本 ${version()}），已授权，功能可用 ✓"
        } else {
            "Shizuku：已授权但还没生效 —— 没通过「无线调试」启动，假息屏（把屏幕调到最暗）和回主页会失效，请打开 Shizuku 点「通过无线调试启动」"
        }
    }

    /** 详细自检结果，供「测试」按钮显示 */
    fun probe(): String {
        if (!isAvailable()) return "Shizuku 用不了：没安装或没启动\n先装好并启动、配对后再试"
        if (!isGranted()) return "Shizuku 已连接（版本 ${version()}），本 App 还没授权\n点「去授权」后再测"
        val u = uid()
        return buildString {
            append("Shizuku 已连接，版本 ").append(version()).append('\n')
            append("权限检查=").append(u).append('\n')
            append("系统环境=").append(selinuxContext()).append('\n')
            append(
                when (u) {
                    2000 -> "✓ 权限正常（相当于用数据线调试的权限），可以用"
                    0 -> "✓ 权限正常（已 root）"
                    else -> "✗ 还没生效：Shizuku 只是打开了，却没通过「无线调试」启动，命令不会生效"
                }
            )
        }
    }

    /** Shell 命令执行结果 */
    data class ShellResult(val code: Int, val stdout: String, val stderr: String) {
        val ok: Boolean get() = code == 0
        val output: String get() = (stdout + stderr).trim()
    }

    /**
     * 通过 AIDL IShizukuService.newProcess 执行 shell 命令（阻塞 IO）。
     * 务必在后台线程调用，或直接用 [runShellAsync]。
     */
    fun runShell(script: String): ShellResult {
        if (!isAvailable()) return ShellResult(-1, "", "Shizuku 没连接（没安装或没启动）")
        if (!isGranted()) return ShellResult(-1, "", "Shizuku 未授权，点「去授权」后再用")
        if (!hasShellPower()) return ShellResult(-1, "", "Shizuku 还没生效：请打开 Shizuku 点「通过无线调试启动」再试")
        return runCatching {
            val service = IShizukuService.Stub.asInterface(Shizuku.getBinder())
                ?: return ShellResult(-1, "", "连不上 Shizuku 服务")
            val process = service.newProcess(arrayOf("/system/bin/sh", "-c", script), null, null)
                ?: return ShellResult(-1, "", "Shizuku 没能启动命令（可能是版本不支持）")
            val stdout = readFd(process.getInputStream())
            val stderr = readFd(process.getErrorStream())
            val code = try { process.waitFor() } catch (e: Exception) { -1 }
            ShellResult(code, stdout, stderr)
        }.getOrElse { ShellResult(-1, "", "执行失败，请重试") }
    }

    /** 后台线程执行 shell，结果回主线程 */
    fun runShellAsync(script: String, onResult: (ShellResult) -> Unit) {
        Thread {
            val r = runShell(script)
            Handler(Looper.getMainLooper()).post { onResult(r) }
        }.start()
    }

    private fun readFd(pfd: ParcelFileDescriptor?): String {
        if (pfd == null) return ""
        return runCatching {
            FileInputStream(pfd.fileDescriptor).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("")
    }
}