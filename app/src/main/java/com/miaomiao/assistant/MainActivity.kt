package com.miaomiao.assistant

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.app.NotificationManagerCompat
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.config.MatchMode
import com.miaomiao.assistant.config.ReplacementRule
import com.miaomiao.assistant.config.ReplyRule
import com.miaomiao.assistant.core.AutoReplyEngine
import com.miaomiao.assistant.core.AssistantRuntime
import com.miaomiao.assistant.core.Achievement
import com.miaomiao.assistant.core.AchievementCatalog
import com.miaomiao.assistant.core.AchievementGroup
import com.miaomiao.assistant.core.AchievementInputs
import com.miaomiao.assistant.core.AchievementProgress
import com.miaomiao.assistant.core.AchievementTracker
import com.miaomiao.assistant.core.FakeScreenOff
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.AiReply
import com.miaomiao.assistant.core.AiPersonaCatalog
import com.miaomiao.assistant.core.AiPersonaGroup
import com.miaomiao.assistant.core.AiPersonaScenes
import com.miaomiao.assistant.core.AiPersonaTastes
import com.miaomiao.assistant.core.ChatMemoryStore
import com.miaomiao.assistant.core.ChatMemoryConversation
import com.miaomiao.assistant.core.ChatMemoryFact
import com.miaomiao.assistant.core.ChatMemoryMessage
import com.miaomiao.assistant.core.ChatMemoryPolicy
import com.miaomiao.assistant.core.ReplyBank
import com.miaomiao.assistant.core.ReplyChannel
import com.miaomiao.assistant.core.PersonaProvider
import com.miaomiao.assistant.core.PersonaCatalog
import com.miaomiao.assistant.core.PersonaProfile
import com.miaomiao.assistant.core.ShizukuBridge
import com.miaomiao.assistant.core.StartupPlan
import com.miaomiao.assistant.core.StartupSettings
import com.miaomiao.assistant.core.StartupRequirements
import com.miaomiao.assistant.core.TextProcessor
import com.miaomiao.assistant.service.QQAccessibilityService
import com.miaomiao.assistant.service.FakeScreenOffService
import com.miaomiao.assistant.util.QqSignal
import com.miaomiao.assistant.ui.FloatingWindow
import com.miaomiao.assistant.ui.checkBox
import com.miaomiao.assistant.ui.checkedValue
import com.miaomiao.assistant.ui.dp
import com.miaomiao.assistant.ui.hint
import com.miaomiao.assistant.ui.labelOf
import com.miaomiao.assistant.ui.lp
import com.miaomiao.assistant.ui.normalizeMultilineInput
import com.miaomiao.assistant.ui.normalizeMultilineLines
import com.miaomiao.assistant.ui.rowEdit
import com.miaomiao.assistant.ui.sectionTitle
import com.miaomiao.assistant.ui.selectRadio
import com.miaomiao.assistant.ui.showPersonaChoices
import com.miaomiao.assistant.ui.title
import com.miaomiao.assistant.ui.valueOf
import com.miaomiao.assistant.util.HistoryLog

/**
 * 设置界面（纯代码构建 UI，四个功能区块：人设 / 触发 / 自动回复 / 守护）。
 */
class MainActivity : Activity() {

    internal lateinit var cfg: AppConfig

    private lateinit var statusText: TextView
    private lateinit var startupSummaryText: TextView
    private lateinit var tvPersonaPreview: TextView

    private lateinit var rewritePersonaButton: Button
    private lateinit var homeAiPersonaButton: Button
    private var selectedRewritePersona = "猫娘"
    private lateinit var cbAiBanter: CheckBox
    private lateinit var cbRewrite: CheckBox
    private lateinit var cbSuffix: CheckBox
    private lateinit var cbEmoji: CheckBox
    private lateinit var cbPhrase: CheckBox
    private lateinit var rewriteStyleButton: Button

    private lateinit var modeGroup: RadioGroup
    private lateinit var cbNight: CheckBox
    private lateinit var etNightStart: EditText
    private lateinit var etNightEnd: EditText
    private lateinit var cbSilent: CheckBox

    private lateinit var cbAutoReply: CheckBox
    private lateinit var cbBackgroundReply: CheckBox
    private lateinit var replyChannelGroup: RadioGroup
    private lateinit var replyRulesInGroupModeGroup: RadioGroup
    private lateinit var replyRulesPolicyWarning: TextView
    private lateinit var cbBackgroundBadge: CheckBox
    private lateinit var etFakeOffSec: EditText
    private lateinit var cbAutoLock: CheckBox
    private lateinit var cbAllowNetwork: CheckBox
    private lateinit var etAiBaseUrl: EditText
    private lateinit var etAiModel: EditText
    private lateinit var etAiApiKey: EditText
    private lateinit var aiModeGroup: RadioGroup
    private lateinit var aiThinkingModeGroup: RadioGroup
    private lateinit var aiThinkingEffortGroup: RadioGroup
    private lateinit var aiGroupModeGroup: RadioGroup
    private lateinit var cbAiPrivateOnly: CheckBox
    private lateinit var cbAiFallback: CheckBox
    private lateinit var cbAiGroupWhitelistOnly: CheckBox
    private lateinit var etAiGroupWhitelist: EditText
    private lateinit var etAiGroupBlacklist: EditText
    private lateinit var etAiGroupCooldown: EditText
    private lateinit var etAiReplyDelay: EditText
    private lateinit var etAiFloodGuard: EditText
    private lateinit var etAiGroupMaxHour: EditText
    private lateinit var etAiMaxHour: EditText
    private lateinit var etAiFailThreshold: EditText
    private lateinit var etAiCircuitCooldown: EditText
    private lateinit var etAiHistoryTurns: EditText
    private lateinit var aiReplyLengthGroup: RadioGroup
    private lateinit var cbAiMemory: CheckBox
    private lateinit var aiMemoryStatus: TextView
    private lateinit var etAiPersonaName: EditText
    private lateinit var etAiPersonaDesc: EditText
    private lateinit var etAiPersonaStyle: EditText
    private lateinit var etAiPersonaTastes: EditText
    private lateinit var etAiPersonaSuffix: EditText
    private lateinit var etAiPromptExtra: EditText
    private lateinit var cbAiPersonaInheritMain: CheckBox
    private lateinit var cbAiMultiBubble: CheckBox
    private lateinit var aiPersonaPresetButton: Button
    private var selectedAiPreset = "natural"
    private var aiPreviewRunning = false
    private lateinit var aiPersonaStatus: TextView
    private lateinit var etMyNickname: EditText
    private lateinit var tvShizuku: TextView

    /** 权限自检：名字 + 判断函数 + 显示结果的 TextView（onResume 刷新） */
    private val permChecks = mutableListOf<Triple<String, () -> Boolean, TextView>>()
    private lateinit var scopeGroup: RadioGroup
    private lateinit var etCooldown: EditText
    private lateinit var cbGreeting: CheckBox
    private lateinit var cbReplyVariety: CheckBox
    private lateinit var cbMultiReply: CheckBox
    private lateinit var cbFallback: CheckBox
    private lateinit var cbReplyNonTextPrivate: CheckBox
    private lateinit var cbReplyStickers: CheckBox
    private lateinit var etFallback: EditText
    private lateinit var etGreeting: EditText
    private lateinit var etAssistantName: EditText
    private lateinit var etContactCalls: EditText

    private lateinit var etRateLimit: EditText
    private lateinit var etMinDelay: EditText
    private lateinit var etMaxDelay: EditText
    private lateinit var etBlacklist: EditText
    private lateinit var etWhitelist: EditText
    private lateinit var cbBlacklistRewrite: CheckBox
    private lateinit var btnEmergency: Button
    private lateinit var btnSleep: Button
    private lateinit var cbSleepTapLock: CheckBox
    private lateinit var cbSleepStandby: CheckBox
    private lateinit var cbStandbyScan: CheckBox
    private lateinit var cbTriggerCurrentPage: CheckBox
    private lateinit var cbTriggerHeartbeat: CheckBox
    private lateinit var cbTriggerNotification: CheckBox
    private lateinit var cbUserTakeover: CheckBox
    private lateinit var cbAutoReturnQqHomeOnly: CheckBox
    private lateinit var etUserTakeoverGrace: EditText
    private var suppressSleepSwitch = false

    private lateinit var cbFloating: CheckBox
    private lateinit var cbDebugLogs: CheckBox
    private lateinit var cbMischief: CheckBox
    private lateinit var cbAchievementToast: CheckBox
    private lateinit var cbHiddenAchievementHints: CheckBox

    /** 0 为首页，1..10 为功能页，11..17 为自动回复的三级设置。控件只构建一次。 */
    private lateinit var pageHost: LinearLayout
    private lateinit var btnBack: Button
    private lateinit var scrollRoot: ScrollView
    private val pageViews = ArrayList<View>()
    private val replyDetailPages = LinkedHashMap<Int, LinearLayout>()
    private val pageScrollPositions = HashMap<Int, Int>()
    private lateinit var autoReplyOverview: TextView
    private var currentPage = 0
    private lateinit var achievementPage: LinearLayout
    private var pendingLauncherEntry = false
    private var pendingShortcutToggle = false

    /** 等假息屏服务完成启动后再校验，避免刚点一键启动时把倒计时窗口误判成失效。 */
    private val uiHandler = Handler(Looper.getMainLooper())
    private val reconcileSleepRunnable = Runnable { reconcileSleepState() }

    private data class StartupPermissionIssue(
        val title: String,
        val detail: String,
        val blocking: Boolean,
        val open: () -> Unit,
        val batteryReminder: Boolean = false
    )

    companion object {
        /** 悬浮面板「测试回复改写」入口：打开设置页后直接弹测试改写 */
        const val EXTRA_OPEN_TEST = "open_test"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HistoryLog.init(this)
        cfg = AppConfig(this)
        cfg.migrateLegacyPersona()
        ReplyBank.seedReplyRules(cfg)
        ShizukuBridge.init()
        FakeScreenOff.recoverIfNeeded(this)   // 冷启动自愈：上次假息屏若被杀没恢复，这里补恢复亮度

        // 通知监听健康检查：ColorOS 在「应用更新/后台清理」后可能把通知监听服务搞成静默失效
        // （开关还开着，但不再回调，且没有任何报错）。这里每次启动都记一笔 + 主动请求系统重新绑定。
        val nlOn = runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        }.getOrDefault(false)
        HistoryLog.add("App 启动：通知使用权=${if (nlOn) "开" else "关"}")
        if (nlOn) {
            runCatching {
                android.service.notification.NotificationListenerService.requestRebind(
                    ComponentName(this, com.miaomiao.assistant.service.QQNotificationListener::class.java)
                )
                HistoryLog.add("已请求系统重新绑定通知监听（静默失效时靠它救回来）")
            }
        }

        buildUi()
        when (intent.getStringExtra("open_page")) {
            "about" -> { showPage(9); pendingLauncherEntry = true }
            "settings" -> showPage(1)
            "achievements" -> showPage(8)
        }
        pendingShortcutToggle = intent.getStringExtra("open_action") == "toggle"
        // 首次启动：先风险告知（同意后才能用），再看新手指南
        if (!cfg.riskConsentAccepted) {
            statusText.post { riskConsentDialog() }
        } else if (!cfg.tutorialSeen) {
            cfg.tutorialSeen = true
            statusText.post { tutorialDialog() }
        }
        // Android 13+ 通知权限（常驻状态通知用）
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100)
        }
    }

    override fun onResume() {
        super.onResume()
        loadFields()
        AchievementTracker.onAppOpened(this, cfg)
        if (pendingLauncherEntry) {
            pendingLauncherEntry = false
            AchievementTracker.recordLauncherEntry(this, cfg)
            AchievementTracker.recordPageOpened(this, cfg, currentPage)
        }
        if (pendingShortcutToggle) {
            pendingShortcutToggle = false
            toggleAssistant()
        }
        updateStatus()
        refreshShizukuStatus()
        refreshPermissionCenter()
        refreshAchievementsPage()
        uiHandler.removeCallbacks(reconcileSleepRunnable)
        uiHandler.postDelayed(reconcileSleepRunnable, 1500L)
        if (intent.getBooleanExtra(EXTRA_OPEN_TEST, false)) {
            intent.removeExtra(EXTRA_OPEN_TEST)
            testDialog()
        }
    }

    override fun onPause() {
        super.onPause()
        // 自动保存：切出 App（如去 QQ 测试）时把当前填写的设置存下来，防止忘了点「保存设置」
        saveFields()
        // 自动备份：每次保存顺手写一份到应用私有目录（最多保留 5 份）
        cfg.autoBackup(this)
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(reconcileSleepRunnable)
        super.onDestroy()
    }

    /**
     * 系统/OEM 可能直接回收黑色遮罩服务而不让用户点“退出”。此时配置还可能短暂保留 true，
     * 首页就会显示“退出息屏挂机”，点击后其实只是清一个已经失效的状态。服务端也会自愈，
     * 这里同步刷新 UI，让用户重新打开页面就能看到真实状态。
     */
    private fun reconcileSleepState() {
        // sleepStandby 是“下次启动是否压黑”的配置，不是运行态；未按一键启动时绝不能清掉它。
        if (AssistantRuntime.settings?.keepScreenOff != true || FakeScreenOffService.isAlive()) return
        FakeScreenOff.recoverIfNeeded(this)
        updateSleepButton()
        HistoryLog.add("一键启动：检测到黑屏服务已停止，保留息屏配置并刷新运行状态")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 三级设置先返回自动回复页，再返回首页。
        if (currentPage != 0) {
            goBack()
        } else {
            super.onBackPressed()
        }
    }

    // ================= 界面构建 =================

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }

        btnBack = Button(this).apply {
            text = "‹ 返回"
            isAllCaps = false
            setOnClickListener { goBack() }
            visibility = View.GONE
        }
        root.addView(btnBack)

        pageHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(pageHost)

        fun addPage(v: View) {
            v.visibility = View.GONE
            pageHost.addView(v)
            pageViews.add(v)
        }
        addPage(buildHomePage())
        addPage(buildPersonaPage())
        addPage(buildTriggerPage())
        addPage(buildAutoReplyPage())
        addPage(buildFakeScreenPage())
        addPage(buildGuardPage())
        addPage(buildToolsPage())
        addPage(buildSupportPage())
        addPage(buildAchievementPage())
        addPage(buildAboutPage())
        addPage(buildTutorialPage())
        for (index in 11..17) addPage(requireNotNull(replyDetailPages[index]))

        scrollRoot = ScrollView(this).apply { addView(root) }
        setContentView(scrollRoot)

        showPage(0)
        loadFields()
        updateStatus()
    }

    // ---------- 首页仪表盘 ----------
    private fun buildHomePage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        p.addView(title("QQ喵喵助手 2.0"))
        statusText = TextView(this).apply {
            text = "服务状态：未知"
            setTextColor(Color.parseColor("#4A3B32"))
            textSize = 14f
            setLineSpacing(4f, 1f)
        }
        p.addView(statusText)
        startupSummaryText = hint("")
        p.addView(startupSummaryText)

        p.addView(Button(this).apply {
            text = "① 前往开启无障碍服务（唯一必开的一项）"
            setOnClickListener { openAccessibilitySettings() }
        })
        p.addView(Button(this).apply {
            text = "📖 新手指南（不会用先点这里）"
            setOnClickListener { tutorialDialog() }
        })

        // 权限自检
        p.addView(sectionTitle("权限检查（无障碍必须绿，其余按你要用的功能来）"))
        fun addPerm(name: String, check: () -> Boolean, actionLabel: String, action: () -> Unit) {
            val tv = hint("⏳ $name")
            p.addView(tv)
            p.addView(Button(this@MainActivity).apply {
                text = actionLabel
                setOnClickListener { action() }
            })
            permChecks.add(Triple(name, check, tv))
        }
        addPerm("无障碍服务", { isAccessibilityServiceEnabled() }, "去开启", { openAccessibilitySettings() })
        addPerm("通知使用权", { isNotificationAccessEnabled() }, "去开启", {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        addPerm("悬浮窗", { Settings.canDrawOverlays(this@MainActivity) }, "去开启", {
            FloatingWindow.openSettings(this@MainActivity)
        })
        addPerm("Shizuku（用假息屏才需要）", { ShizukuBridge.hasShellPower() }, "去装 / 去授权", { openShizukuAction() })
        addPerm("安装未知应用", { canInstallUnknownApps() }, "去开启", { openUnknownAppSources() })
        addPerm("电池白名单（可选）", { isBatteryOptimizationExempt() }, "去设置", { openBatteryOptimizationSettings() })
        p.addView(Button(this@MainActivity).apply {
            text = "🪄 Shizuku 使用教程（分机型详细步骤）"
            setOnClickListener { startActivity(Intent(this@MainActivity, ShizukuGuideActivity::class.java)) }
        })
        p.addView(hint("🛡 建议做这两步，防止被系统清掉：\n" +
            "1. 加入电池白名单（选「无限制」）；\n" +
            "2. 在最近任务里把版应用锁定。\n" +
            "不做的话，系统可能关掉无障碍 / 通知服务，表现就是「明明显示开着，却一条都不回」。"))
        p.addView(Button(this@MainActivity).apply {
            text = "🔋 去电池优化设置（加入白名单）"
            setOnClickListener {
                openBatteryOptimizationSettings()
            }
        })
        p.addView(checkBox("启动时提醒电池白名单（可永久关闭）").apply {
            isChecked = !cfg.batteryReminderDismissed
            setOnCheckedChangeListener { _, checked -> cfg.batteryReminderDismissed = !checked }
        })

        // 快捷开关
        p.addView(sectionTitle("快捷开关"))
        btnEmergency = Button(this).apply {
            setOnClickListener {
                cfg.emergencyStop = !cfg.emergencyStop
                QQAccessibilityService.instance?.refreshRewriteControls()
                updateStatus()
                Toast.makeText(this@MainActivity, if (cfg.emergencyStop) "已紧急停止" else "已恢复", Toast.LENGTH_SHORT).show()
            }
        }
        p.addView(btnEmergency)
        p.addView(checkBox("显示悬浮球（点一下展开控制面板；拖边框可移动 / 缩放）").also { cbFloating = it })
        p.addView(Button(this).apply {
            btnSleep = this
            isAllCaps = false
            setOnClickListener { toggleAssistant() }
            updateSleepButton()
        })
        p.addView(Button(this).apply {
            text = "🔍 一键检查（收不到消息先点这里）"
            setOnClickListener { diagnoseDialog() }
        })
        p.addView(Button(this).apply {
            text = "📜 处理历史"
            setOnClickListener { historyDialog() }
        })

        // 导航
        p.addView(sectionTitle("功能设置"))
        p.addView(navButton("🐱 人设与改写（消息怎么改）", 1))
        p.addView(navButton("⚙️ 触发方式（改写时机 / 夜间 / 演示）", 2))
        p.addView(navButton("💬 自动回复（模式 / 范围 / 规则 / AI）", 3))
        p.addView(navButton("🌙 假息屏测试与 Shizuku", 4))
        p.addView(navButton("🛡 防打扰与黑名单（回复间隔 / 黑名单）", 5))
        p.addView(navButton("🧰 工具与数据（导出 / 版地安装 / 须知）", 6))
        p.addView(navButton("📖 使用教程（功能与操作）", 10))
        p.addView(navButton("🏆 成就墙", 8))
        p.addView(navButton("🎁 赞赏与支持（二维码 / QQ 群）", 7))
        return p
    }

    private fun buildAchievementPage(): View {
        achievementPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        renderAchievementPage()
        return achievementPage
    }

    private fun buildAboutPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(title("老大不要卸载我喵 🐾"))
        p.addView(hint("卸载后，版机保存的设置和成就记录也会一起清除。"))
        p.addView(Button(this).apply {
            text = "💾 先导出设置备份"
            isAllCaps = false
            setOnClickListener { exportToFile() }
        })
        p.addView(sectionTitle("隐私与联网"))
        p.addView(hint("除非你主动启用 AI 并填写服务地址，版应用不会联网发送消息内容；成就只保存在版机。"))
        val versionName = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "未知"
        }.getOrDefault("未知")
        p.addView(sectionTitle("版版"))
        p.addView(hint("QQ喵喵助手 $versionName · 提前内测"))
        p.addView(sectionTitle("卸载"))
        p.addView(Button(this).apply {
            text = "老大不要卸载我喵 🐾"
            isAllCaps = false
            setOnClickListener {
                runCatching {
                    startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")))
                }.onFailure {
                    Toast.makeText(this@MainActivity, "无法打开系统卸载页面", Toast.LENGTH_SHORT).show()
                }
            }
        })
        p.addView(hint("老大不要卸载我喵 🐾（卸载后版地设置会一起清掉）"))
        return p
    }

    private fun buildTutorialPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun section(title: String, body: String) {
            p.addView(sectionTitle(title))
            p.addView(hint(body))
        }
        p.addView(sectionTitle("📖 使用教程"))
        p.addView(hint("适用：标准 QQ 9.3.70 / 9.3.70.41925。版文按当前构建编写；实际构建时间和运行代码标识见处理历史。\n" +
            "这个助手靠系统的「无障碍服务」读 QQ 屏幕、点 QQ 按钮，不是 QQ 官方接口。QQ 改版或页面节点找不到时，它会停下来，不会猜着乱点。"))
        section("先看结论：这版到底能做什么",
            "能：文字改写、规则／AI 自动回复、可选两条气泡、聊天记忆、最多 5 条连续未读合并、QQ 页面采集、悬浮球和假息屏。\n" +
            "版版不包含 AI 全自动接管：没有主动提议、说说发表、消息转发和随机收藏表情发送；文字自动回复仍由你配置范围并一键启停。\n" +
            "尚未接通：指定图片／指定收藏表情、媒体转发、文件／语音发送、切换账号、自动登录、运维、好友或群管理。版版不执行发表和转发。")
        section("一、第一次使用：按这个顺序做",
            "1. 点首页「① 前往开启无障碍服务」，在系统设置里打开「QQ喵喵助手」。这是唯一必开的权限。\n" +
            "2. 想用悬浮球、发送时改写或假息屏，再开「悬浮窗」；想后台记录或通知回复，再开「通知使用权」；假息屏还要装 Shizuku。\n" +
            "3. 想用 AI，进「AI 服务与思考」填写服务地址、模型和密钥，并确认「允许连接 AI 服务」。\n" +
            "4. 用自动回复，进「💬 自动回复」打开总开关，选回复范围；想后台也回，再到「⚙️ 触发方式」勾选对应方式。\n" +
            "5. 回首页点「一键启动」。用不顺手就点同一个按钮停止；要立刻禁止发送，点「紧急停止」。\n" +
            "6. 收不到消息、不知道卡在哪，先点首页「🔍 一键检查」，再看「📜 处理历史」最近几条。")
        section("二、三种常用玩法，先选一种",
            "① 只改文字，不自动发：开「开启消息改写」，选人设，再选「自动改写」或「发送时改写」；不要开自动回复总开关，也不用一键启动。你打完字先看一眼，再自己点发送。\n" +
            "② 让助手自动回复：开自动回复总开关，选范围、规则和 AI 设置，再点一键启动。它只处理允许范围内的未读会话；你在操作手机时它会先让开。\n" +
            "③ 假息屏挂机：先装 Shizuku 并授权，在「🌙 假息屏测试与 Shizuku」试一次变暗，再到触发方式勾「假息屏」，最后一键启动。只勾假息屏不会回复，必须同时有自动回复和至少一种触发方式。")
        section("三、权限和开关分别管什么",
            "【无障碍】读屏、改写输入框、点发送都靠它；不开就全部不工作。覆盖安装后如果突然没反应，去系统设置把它关掉再打开一次。\n" +
            "【悬浮窗】只负责悬浮球、发送时改写和假息屏变暗；不用这些可以不开。\n" +
            "【通知使用权】负责后台消息日志、悬浮球「回」提醒和通知触发回复；它和安装时问的「手机通知权限」是两回事，要分别同意。\n" +
            "【Shizuku】只给假息屏用；不装也能改写和自动回复。\n" +
            "【电池白名单】可选，但国产系统建议加，并在最近任务里锁定版应用，否则后台容易被清掉。")
        section("四、AI 回复、群聊和记忆",
            "1. 回复模式只有两种顺序：规则优先（规则没命中再问 AI）或 AI 优先（AI 用不了再走规则）。「先检查安全项」永远在最前面。\n" +
            "2. 默认「AI 只用于私聊」。要让 AI 回群，进「群聊与名单」关掉这一项，再选用「只回 @」还是「名单群自由陪聊」；「启用群名单限制」只决定哪些群有资格，不会自动放行。\n" +
            "3. 会话类型显示「未确认」时，回复范围需要类型，助手会尝试读取聊天设置，返回同一聊天后才确认。失败仍保留未知，可在「会话范围与回复规则 → 指定哪些会话是私聊或群聊」指定。\n" +
            "4. 多条未读最多合并 5 条，以最后的取消或纠正为准；只使用屏幕上有证据的连续来信，屏外不猜。已确认群聊仍按 @ 和名单走。\n" +
            "5. 聊天记忆默认每个聊天保存 20 条，可调 4～100 条；新聊天默认不记。关总开关或单个聊天会暂停读写但保留内容，点清空才删除。\n" +
            "6. 记忆存在版机；启用 AI 时相关上下文会发给你配置的服务。配置导出不含聊天正文，卸载会删除版机记忆。")
        section("五、版版范围", "保留文字改写、规则和 AI 文字自动回复、聊天记忆及原有工具。版版不提供 AI 主动接管，不会主动提议、发表说说、转发消息或发送随机收藏表情。导入完整版配置也不会开启这些功能。")
        section("六、QQ 页面采集怎么用",
            "1. 在工具页点「8 秒后采集 QQ 页面节点」，然后切到 QQ，打开你要采集的菜单、确认页或结果页，保持不动。\n" +
            "2. 首采后约每 0.9 秒补采，共 3 次；完成后回应用点「选择 / 分享 QQ 采集记录」。最近保留 12 份。\n" +
            "3. 菜单、转发确认页、发送后的目标聊天、说说发表后的空间动态最好分别采；文件只有几 KB 不代表失败，要对照截图看节点是否真的读到了。\n" +
            "4. 采集会暂缓托管导航和自动发送，最长约 20 秒；正在回复或准备草稿时等结束再采。")
        section("七、出问题了先看这里",
            "1. 不回复：先点「🔍 一键检查」，确认无障碍还活着；再看处理历史里是「找不到未读」「类型不符」「名单跳过」还是 AI 请求失败。\n" +
            "2. 会话类型认错：手动指定私聊／群聊。显示「未确认」不是故障，但群规则可能不生效。\n" +
            "3. 群不回：确认群在名单里、AI 群名单限制有没有开、是不是要求 @；不在名单的群会被跳过。\n" +
            "4. 转发或说说卡住：先在队列看状态。显示「正在请求」「可能已点击」时先去 QQ 看现场，不要连点重试；显示「准备已中断」可以重试。\n" +
            "5. 换手机或重装：先在「🧰 工具与数据」导出配置，装好再导入；卸载会清掉设置、成就和版机记忆。\n" +
            "6. 想彻底停：首页「紧急停止」立即停掉所有自动操作；正常收工点「■ 停止助手」即可。\n" +
            "7. 处理历史保留最近 5000 条，每页 300 条；导出最多 20000 条，按 8 MiB 滚动。")
        section("八、边界和版版",
            "· 只保证标准 QQ 9.3.70 / 9.3.70.41925 的主要页面；其它版版可能读不到节点或点错位置，先采集再适配。\n" +
            "· 指定图片／指定收藏表情、媒体转发、文件、语音、红包、位置、小程序尚未接通；础础版不发送随机收藏，文版 emoji 不等于表情包。\n" +
            "· 版版不含 AI 全自动接管；不会发表说说、转发消息、随机发送收藏表情，也不会切换账号、登录或管理好友群。\n" +
            "· 无障碍能读屏幕，自动回复有被腾讯风控的风险；只用于自己的账号和正常聊天，不要群发或骚扰。\n" +
            "· 设置改完会自动保存；彩蛋默认关闭，成就只保存在版机，不联网、不排名。")
        section("九、悬浮球和其他",
            "· 点一下悬浮球：展开控制面板，开始／停止、看当前状态。\n" +
            "· 拖上边框移动；拖下边框或点面板上的 − / + 缩放；拖到屏幕边缘松手收起。\n" +
            "· 不想看到它：首页关掉「显示悬浮球」，其它功能不受影响。\n" +
            "· 新版版在 QQ 群文件发布；下载后用「🧰 工具与数据 → 安装版地安装包」覆盖安装，必须和原来同一个来源。")
        p.addView(Button(this).apply {
            text = "返回首页"
            isAllCaps = false
            setOnClickListener { goHome() }
        })
        return p
    }

    private fun renderAchievementPage() {
        if (!::achievementPage.isInitialized) return
        achievementPage.removeAllViews()
        val unlocked = AchievementTracker.unlocked(cfg)
        val stats = AchievementTracker.stats(cfg)
        val inputs = AchievementInputs(
            customKaomojiCount = cfg.customEmojis.size,
            replyRulesCount = AchievementCatalog.customReplyRuleCount(cfg.replyRules),
            whitelistGroups = cfg.aiGroupWhitelist.size,
            aiConfigured = com.miaomiao.assistant.core.AiReply.ready(cfg),
            permissionsReady = achievementPermissionsReady()
        )
        achievementPage.addView(sectionTitle("🏆 成就墙"))
        achievementPage.addView(hint("已点亮 ${unlocked.size} / ${AchievementCatalog.TOTAL_COUNT}　隐藏成就 ${unlocked.keys.count { id -> AchievementCatalog.all.firstOrNull { it.id == id }?.hidden == true }} / ${AchievementCatalog.HIDDEN_COUNT}"))
        if (unlocked.size >= AchievementCatalog.TOTAL_COUNT) {
            achievementPage.addView(hint("全部点亮，这面墙是你的了喵 🏮"))
        }

        AchievementGroup.values().forEach { group ->
            achievementPage.addView(sectionTitle(group.title))
            AchievementCatalog.all.filter { it.group == group }.forEach { achievement ->
                val earnedAt = unlocked[achievement.id]
                val progress = AchievementCatalog.progress(achievement.id, stats, inputs, unlocked.size)
                achievementPage.addView(achievementRow(achievement, earnedAt, progress))
            }
        }
        achievementPage.addView(hint("成就只记在这台手机上，不联网、不排名，也不会解锁任何特权。"))
        achievementPage.addView(Button(this).apply {
            text = "重置成就记录"
            isAllCaps = false
            setOnClickListener { confirmResetAchievements() }
        })
    }

    private fun achievementRow(
        achievement: Achievement,
        earnedAt: Long?,
        progress: AchievementProgress
    ): TextView {
        val hiddenUnknown = achievement.hidden && earnedAt == null
        val earned = earnedAt != null
        val label = if (hiddenUnknown) {
            // Hidden achievements all follow the same hint preference. The
            // unlock message is still only shown after the achievement is earned.
            val hintText = if (cfg.hiddenAchievementHints) achievement.hint else ""
            if (hintText.isNotBlank()) "❓ ???\n$hintText" else "❓ ???"
        } else if (earned) {
            val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                .format(java.util.Date(earnedAt!!))
            "${achievement.emoji} ${achievement.name}\n$date 点亮"
        } else {
            val current = when (achievement.id) {
                "run_1h", "run_8h", "run_50h" -> (AchievementTracker.stats(cfg).totalRunMs / AchievementCatalog.HOUR_MS).toInt()
                else -> progress.current
            }.coerceAtMost(progress.target)
            "🔒 ${achievement.name}\n${achievement.condition}\n$current/${progress.target}"
        }
        return TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(Color.parseColor(if (earned) "#4A3B32" else "#7D716B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor(if (earned) "#FFFFE8C2" else "#FFF1ECE8"))
            }
            val margin = dp(3)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, margin, 0, margin) }
            if (earned) setOnLongClickListener {
                Toast.makeText(
                    this@MainActivity,
                    achievement.unlockedMessage(cfg.assistantName),
                    Toast.LENGTH_LONG
                ).show()
                true
            }
        }
    }

    private fun achievementPermissionsReady(): Boolean =
        isAccessibilityServiceEnabled() && isNotificationAccessEnabled() &&
            runCatching {
                (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
            }.getOrDefault(false)

    private fun refreshAchievementsPage() {
        AchievementTracker.refresh(this, cfg, permissionsReady = achievementPermissionsReady())
        renderAchievementPage()
    }

    private fun confirmResetAchievements() {
        AlertDialog.Builder(this)
            .setTitle("重置成就记录")
            .setMessage("确定要忘记这些吗？已点亮的成就和累计统计都会清零喵。")
            .setPositiveButton("重置") { _, _ ->
                AchievementTracker.reset(cfg)
                renderAchievementPage()
                Toast.makeText(this, "成就记录已清零", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 页7：赞赏与支持 ----------
    private fun buildSupportPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("🎁 赞赏与支持"))
        p.addView(hint("赞赏是自愿支持，不解锁功能，也不会影响自动回复、规则或 AI 的使用。"))
        p.addView(ImageView(this).apply {
            setImageResource(R.drawable.appreciation_qr)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            maxHeight = dp(320)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(320)))
        p.addView(TextView(this).apply {
            text = "🐱 真的投喂了 ¥10 以上的巨额喵？欢迎加 QQ 群 1128880145，作者就在群里喵，随便骚扰喵～"
            setTextColor(Color.parseColor("#4A3B32"))
            setPadding(0, dp(4), 0, dp(4))
        })
        p.addView(hint("核心功能永久免费，赞赏只是投喂，不影响任何功能。"))
        return p
    }

    // ---------- 页1：人设与改写 ----------
    private fun buildPersonaPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("人格与消息改写"))
        p.addView(checkBox("开启消息改写（无需一键启动）").also { cbRewrite = it })
        rewritePersonaButton = Button(this).apply {
            setOnClickListener {
                showSharedPersonaPicker(selectedRewritePersona) { profile ->
                    selectedRewritePersona = profile.name
                    updateAiPersonaStatus()
                }
            }
        }
        p.addView(rewritePersonaButton)
        homeAiPersonaButton = Button(this).apply { setOnClickListener { showAiPersonaPicker() } }
        p.addView(homeAiPersonaButton)
        p.addView(hint("两个选项共用人格库：改写／规则人格用于手动改写和规则回复；AI 人格只用于 AI 生成。AI 可独立选择，也可在「AI 人格、长度与试聊」勾选跟随。部分人格侧重 AI，没有内置改写词表，可自行填写替换规则。"))
        tvPersonaPreview = hint("效果预览：${personaExample(cfg.personaName)}")
        p.addView(tvPersonaPreview)
        p.addView(Button(this).apply {
            text = "📖 当前人设详情（点开看改了哪些词）"
            setOnClickListener { personaDetailsDialog(selectedRewritePersona) }
        })
        p.addView(checkBox("句末自动添加语气词").also { cbSuffix = it })
        p.addView(checkBox("末尾自动添加颜文字（表情符号）").also { cbEmoji = it })
        p.addView(checkBox("句末随机加小剧场文案（如 蹭蹭你/要亲亲）").also { cbPhrase = it })
        rewriteStyleButton = Button(this).apply {
            isAllCaps = false
            setOnClickListener {
                saveFields()
                startActivity(Intent(this@MainActivity, RewriteProfileActivity::class.java))
            }
        }
        p.addView(rewriteStyleButton)
        updateRewriteStyleButton()
        p.addView(hint("替换规则、句末语气词、颜文字和小剧场都收进了上面的「自定义改写方案」。可以保存多套、随时切换；选择「自定义」人设时只套用当前方案，选择其他内置人设时仍叠加当前方案。"))
        p.addView(Button(this).apply {
            text = "🧪 测试改写"
            setOnClickListener { testDialog() }
        })
        return p
    }

    // ---------- 页2：触发方式 ----------
    private fun buildTriggerPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("触发方式"))
        modeGroup = RadioGroup(this)
        listOf(
            "自动改写（推荐）" to AppConfig.MODE_PUNCTUATION,
            "发送时改写（照常打字，发送即改）" to AppConfig.MODE_SEND
        ).forEach { (label, value) ->
            modeGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(modeGroup)
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            val rb = findViewById<RadioButton>(checkedId)
            if (rb != null && valueOf(rb.text.toString()) == AppConfig.MODE_SEND && !FloatingWindow.canShow(this)) {
                FloatingWindow.openSettings(this)
            }
        }
        p.addView(hint(
            "· 自动改写（推荐）：打完字停顿一下，输入框会自动变成当前人设的风格，直接点发送即可（最稳）\n" +
                "· 发送时改写：照常打字、输入框保持原样，点发送的那一刻才自动替换并发出（需悬浮窗权限）"
        ))
        p.addView(checkBox("夜间模式（这段时间内不改写、不回复）").also { cbNight = it })
        val nightRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        nightRow.addView(TextView(this).apply { text = "夜间时段 " })
        etNightStart = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT }
        nightRow.addView(etNightStart, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        nightRow.addView(TextView(this).apply { text = " - " })
        etNightEnd = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT }
        nightRow.addView(etNightEnd, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        p.addView(nightRow)
        p.addView(checkBox("演示模式（只把消息记下来看，不改写也不回复）").also { cbSilent = it })
        p.addView(sectionTitle("触发方式与假息屏（这里只是先选好，点「一键启动」后才生效）"))
        p.addView(checkBox("假息屏（只把屏幕变暗，不自动回复）").also {
            cbSleepStandby = it
            it.setOnCheckedChangeListener { _, checked ->
                if (suppressSleepSwitch) return@setOnCheckedChangeListener
                // 不在这里压黑/恢复；这只是启动组合的一项配置。
                cfg.sleepStandby = checked
                updateStatus()
                if (checked) showModePermissionHint(fakeOff = true)
            }
        })
        p.addView(checkBox("自动找出没看过的新消息并回复（和上面那条互不影响）").also { cbStandbyScan = it })
        p.addView(checkBox("我正在看的这个聊天，来消息就回").also { cbTriggerCurrentPage = it })
        p.addView(checkBox("定时检查（页面没变化也看一眼有没有新消息）").also { cbTriggerHeartbeat = it })
        p.addView(checkBox("收到 QQ 通知就回（需要通知使用权）").also {
            cbTriggerNotification = it
            it.setOnClickListener { _ -> if (it.isChecked) showModePermissionHint(notification = true) }
        })
        p.addView(checkBox("亮屏自动回复时，我一碰手机就先让开").also { cbUserTakeover = it })
        p.addView(rowEdit("让开后等几秒再继续（秒）", "你停手后过这么久才恢复；默认 3，填 0 表示关闭", 1) {
            etUserTakeoverGrace = it
        })
        p.addView(checkBox("只在停在桌面时才自动切回 QQ").also { cbAutoReturnQqHomeOnly = it })
        p.addView(hint("助手运行中如果你打开了别的应用，它不会把你顶掉；只有你停在桌面时才会试着拉回 QQ。关掉这一行就恢复原来的行为。"))
        p.addView(hint("这里的选项只决定「启动之后会做什么」。找新消息、定时检查、QQ 通知、假息屏互相独立；要点首页的「▶ 一键启动」才生效，没启动时不会改屏幕也不会回复。"))
        return p
    }

    // ---------- 页3：自动回复（含 AI 兜底） ----------
    private fun buildAutoReplyPage(): View {
        val overview = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var p = overview
        p.addView(sectionTitle("自动回复（由首页“一键启动”统一开始/停止）"))
        p.addView(hint("触发方式和息屏在上一页配置；首页“一键启动”会按这些选择运行。"))
        p.addView(sectionTitle("自动回复总开关"))
        p.addView(checkBox("允许助手自动回复收到的消息").also { cbAutoReply = it })
        p.addView(hint("关掉它，消息改写照样能用；打开后还要回首页点一下「▶ 一键启动」，助手才会开始自动回复。"))
        autoReplyOverview = hint("")
        p.addView(autoReplyOverview)
        fun detail(index: Int, name: String, description: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title(name))
            addView(hint(description))
            replyDetailPages[index] = this
        }
        val executionPage = detail(11, "执行与后台", "回复如何送出、后台消息记录与可选彩蛋。触发方式在首页的「触发方式」中设置。")
        val rulesPage = detail(12, "会话范围与回复规则", "规则决定说什么；范围限制决定哪些聊天可以回复。AI 的群聊方式与名单另见「群聊与名单」。")
        val groupsPage = detail(13, "群聊与名单", "把 AI 和规则的群聊策略放在一起：先选择群聊方式，再配置名单和 @ 识别。")
        val ratePage = detail(14, "等待、限频与失败处理", "集中管理等待时间、次数限制、失败后暂停和备用话术开关。")
        val memoryPage = detail(15, "聊天记忆", "临时上下文与跨重启记忆；按聊天选择是否保存。")
        val servicePage = detail(16, "AI 服务与思考", "填写服务、模型和密钥；选择是否请求思考。不会自动更换你填写的模型。")
        val personaPage = detail(17, "AI 人格、长度与试聊", "选择继承或独立人格，调整表达长度，在试聊窗口里比较效果。")
        p = executionPage
        p.addView(TextView(this).apply { text = "执行方式"; setTextColor(Color.DKGRAY); setPadding(0, dp(8), 0, 0) })
        replyChannelGroup = RadioGroup(this)
        listOf("留在当前聊天里回复" to "inplace", "帮你在 QQ 里跳到那个会话再回复" to "jump").forEach { (label, value) ->
            replyChannelGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(replyChannelGroup)
        p.addView(hint("你正开着某个聊天时，只能在那个聊天里回；后台扫到的未读会话和 QQ 通知来的消息，助手会自己跳到对应会话去回。"))
        p.addView(checkBox("有新消息时在悬浮球上提示（QQ 不在前面时球上会亮「回」，点一下跳回那个会话）").also { cbBackgroundBadge = it })
        p.addView(checkBox("后台消息日志（只把收到的 QQ 消息记下来，不回复）").also { cbBackgroundReply = it })
        p.addView(sectionTitle("彩蛋功能（默认关闭）"))
        p.addView(checkBox("开启彩蛋功能").also { cbMischief = it })
        p.addView(hint("助手运行期间可能遇到一些小惊喜，内容留给你自己去发现。\n注意：这个功能真的会去动你手机上的其他应用（切后台、拉回 QQ、锁屏），不想被它打扰就别开。"))

        p = rulesPage
        p.addView(sectionTitle("回复范围与规则"))
        scopeGroup = RadioGroup(this)
        listOf(
            "私聊和群聊都回复" to AppConfig.SCOPE_ALL,
            "只回复私聊" to AppConfig.SCOPE_PRIVATE,
            "只回复群聊" to AppConfig.SCOPE_GROUP
        ).forEach { (label, value) ->
            scopeGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(scopeGroup)
        p.addView(Button(this).apply {
            text = "指定哪些会话是私聊或群聊"
            setOnClickListener { chatTypeListDialog() }
        })
        p.addView(Button(this).apply {
            text = "查看跳过的会话和免跳过名单"
            setOnClickListener { skipListDialog() }
        })
        p.addView(hint("助手偶尔会把私聊当成群聊（或反过来），点上面的按钮手动改一下就好。\n「永不跳过」名单只决定助手会不会去看这个会话，和下面的「只回复这些人」是两回事。"))
        p = groupsPage
        p.addView(TextView(this).apply {
            text = "群聊中的回复规则策略"
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(8), 0, 0)
        })
        replyRulesInGroupModeGroup = RadioGroup(this)
        listOf(
            "不限制（规则会回复所有群，不推荐）" to 0,
            "只回 AI 名单里的群（推荐）" to 1,
            "只回名单里的群，且必须 @ 我" to 2
        ).forEach { (label, value) ->
            replyRulesInGroupModeGroup.addView(RadioButton(this).apply {
                text = label
                tag = value.toString()
                id = View.generateViewId()
            })
        }
        p.addView(replyRulesInGroupModeGroup)
        replyRulesInGroupModeGroup.setOnCheckedChangeListener { _, _ -> updateReplyRulesPolicyWarning() }
        replyRulesPolicyWarning = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(180, 90, 20))
            setPadding(0, dp(4), 0, 0)
        }
        p.addView(replyRulesPolicyWarning)
        p.addView(hint("推荐保持默认：回复规则和 AI 用同一份群名单。选「不限制」会让规则回复所有群（有风险）；群名单是空的时候也会按「不限制」来，免得一条都不回。AI 的群名单限制单独生效，开启限制但名单为空时 AI 不进群。"))
        ratePage.addView(rowEdit("同一会话两次回复的间隔（秒）", "默认 60 秒；同一批多条未读会依次尝试回复", 1) { etCooldown = it })
        p = rulesPage
        p.addView(sectionTitle("个性化称呼"))
        p.addView(rowEdit("自己的称呼（可选）", "模板 {self}/{我} 会替换成这里的名字；留空时用「我」", 1) { etAssistantName = it })
        p.addView(rowEdit("联系人专属称呼（可选）", "每行：聊天名=称呼\n例如：小明=老板\n小红=宝贝\n回复模板用 {call}/{称呼}；未配置时用聊天名", 5) {
            etContactCalls = it
            it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            it.gravity = Gravity.START or Gravity.TOP
        })
        p.addView(checkBox("回复随机一点：偶尔加个语气词或颜文字（同一句话回出不同花样）").also { cbReplyVariety = it })
        p.addView(checkBox("偶尔多发一条（约三分之一概率，更像真人；需要同一条规则里备了多句回复）").also { cbMultiReply = it })
        p.addView(Button(this).apply {
            text = "🗂 回复规则（内置 + 自定义，每条可开关/编辑）"
            setOnClickListener { replyRulesDialog() }
        })
        p.addView(hint("第一次启动会自动写入一批内置回复，可以逐条开关 / 修改 / 删除。\n大括号是会被自动替换的位置：{name}=对方昵称、{call}=专属称呼、{self}=你的名字、{time}=当前时间。"))
        p.addView(checkBox("进群自动打招呼").also { cbGreeting = it })
        p.addView(rowEdit("打招呼内容", "进入聊天窗口时发送", 2) { etGreeting = it })
        p.addView(checkBox("没有匹配到任何规则时，随机回一句（更活泼，默认关）").also { cbFallback = it })
        p.addView(checkBox("表情来信也可回复（默认开；群聊仍受名单与 @ 设置约束）").also { cbReplyStickers = it })
        p.addView(checkBox("私聊收到图片也回一句（默认关；不假装看到画面）").also { cbReplyNonTextPrivate = it })
        p.addView(rowEdit("没有匹配到规则时回的话", "每行一句，随机挑一句回", 3) {
            etFallback = it
            it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            it.gravity = Gravity.START or Gravity.TOP
        })

        p.addView(sectionTitle("自测"))
        p.addView(Button(this).apply {
            text = "🧪 模拟来一条消息（只看会怎么回，不会真发出去）"
            setOnClickListener { selfTestDialog() }
        })

        p = overview
        p.addView(sectionTitle("回复模式"))
        p.addView(hint("使用 AI 时，来信和相关上下文会发给所配置的服务。服务、人格、记忆与群聊设置分别在下面的入口中。"))
        p.addView(checkBox("允许连接 AI 服务").also { cbAllowNetwork = it })
        p.addView(TextView(this).apply { text = "AI 回复模式"; setTextColor(Color.DKGRAY); setPadding(0, dp(8), 0, 0) })
        aiModeGroup = RadioGroup(this)
        listOf("完全不用 AI（也不联网）" to 0, "只用规则，不联网" to 1, "规则优先（没匹配到规则再问 AI）" to 2, "AI 优先（AI 用不了时改用规则）" to 3).forEach { (label, value) ->
            aiModeGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(aiModeGroup)
        aiModeGroup.setOnCheckedChangeListener { _, _ -> refreshAutoReplyOverview() }
        cbAllowNetwork.setOnCheckedChangeListener { _, _ -> refreshAutoReplyOverview() }
        p.addView(hint("不管选哪个模式，回复前都会先检查安全项：敏感词、黑名单、回复范围、间隔和次数上限。\n规则优先：先看有没有匹配上的回复规则，没有才问 AI。\nAI 优先：先问 AI，AI 用不了或请求失败时，改用匹配上的回复规则。\n回复规则决定「说什么」，安全项决定「能不能回」，两者各管各的。"))
        groupsPage.addView(checkBox("AI 只用于私聊（默认开；想让它进群，先关掉这一项）").also { cbAiPrivateOnly = it })
        ratePage.addView(checkBox("AI 失败、又没匹配到规则时，发一句固定的备用话（默认关）").also { cbAiFallback = it })
        p = groupsPage
        p.addView(sectionTitle("AI 群聊（默认不参与）"))
        aiGroupModeGroup = RadioGroup(this)
        listOf("关闭 AI 群聊" to 0, "只回复 @ 我的消息" to 1, "名单群自由陪聊（不要求 @）" to 2).forEach { (label, value) ->
            aiGroupModeGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(aiGroupModeGroup)
        p.addView(hint("这里决定 AI 在群里怎么回复：关闭＝完全不进群；只回复 @＝必须有人 @ 你；名单群自由陪聊＝允许的群里普通消息也能聊。"))
        p.addView(checkBox("启用群名单限制（只允许下面名单里的群使用 AI）").also { cbAiGroupWhitelistOnly = it })
        p.addView(rowEdit("允许使用 AI 的群名单（每行一个群名）", "打开上面的限制后生效；留空＝AI 不进任何群", 3) { etAiGroupWhitelist = it })
        p.addView(hint("“群聊方式”决定要不要 @；“群名单限制”决定哪些群有资格使用 AI。两项会同时生效。"))
        p.addView(rowEdit("AI 不进这些群（每行一个群名）", "这里的群 AI 绝对不回，优先级最高", 3) { etAiGroupBlacklist = it })
        p.addView(rowEdit("自己的 QQ 昵称", "用来判断群里有没有人 @ 你", 1) { etMyNickname = it })
        p = ratePage
        p.addView(rowEdit("同群 AI 回复的础础间隔（秒）", "默认 3；与下方防刷屏间隔同时生效，实际取较长值", 1) { etAiGroupCooldown = it })
        p.addView(rowEdit("AI 回复前至少等几秒", "默认 3；按正文长短略有变化，0=不额外等待", 1) { etAiReplyDelay = it })
        p.addView(rowEdit("AI 在同一个群里，两次回复至少间隔（秒）", "默认 180；只限制 AI，0=不限制", 1) { etAiFloodGuard = it })
        p.addView(rowEdit("每个群每小时最多用几次 AI", "默认 10，0=不限", 1) { etAiGroupMaxHour = it })
        p.addView(rowEdit("所有会话加起来，每小时最多用几次 AI", "默认 20，0=不限", 1) { etAiMaxHour = it })
        p.addView(rowEdit("AI 连续失败几次后先停用", "默认 3", 1) { etAiFailThreshold = it })
        p.addView(rowEdit("停用多久（分钟）", "默认 15 分钟后自动恢复", 1) { etAiCircuitCooldown = it })
        memoryPage.addView(rowEdit("AI 能参考前面几轮对话", "未启用聊天记忆时生效，默认 3", 1) { etAiHistoryTurns = it })
        p = personaPage
        p.addView(sectionTitle("AI 回复长度"))
        aiReplyLengthGroup = RadioGroup(this)
        listOf(
            "极短（通常几个字）" to "tiny",
            "少量（默认，闲聊参考 9～15 字）" to "short",
            "中等（闲聊参考 16～28 字）" to "medium",
            "大量（有内容时约 40～80 字）" to "long",
            "随机（按人格变化，偏向短回复）" to "random"
        ).forEach { (label, value) ->
            aiReplyLengthGroup.addView(RadioButton(this).apply {
                text = label
                tag = value
                id = View.generateViewId()
            })
        }
        p.addView(aiReplyLengthGroup)
        p.addView(checkBox("AI 回复可分成两条气泡（默认关）").also { cbAiMultiBubble = it })
        p.addView(hint("只在 24～240 字且有完整句子边界、每条至少 8 字时拆成最多两条；短句、链接、引用和代码不硬拆。每条仍占用发送限额，切会话、改人格、用户接手或来信变化会停下；已发送部分计入一次回复，剩余部分不补发。"))
        p.addView(hint("字数只作参考，不凑字数、不截断。私聊参考近期表达节奏，群聊参考当前页面节奏；随机近六成选极短，约八成选极短或少量。整活人格短闲聊参考私聊 40／群聊 25 字以内，超长时复核；解释、文案和具体求助优先答完整。人格卡优先遵循自己的机制。"))
        p = memoryPage
        p.addView(sectionTitle("聊天记忆（版地，可选）"))
        p.addView(checkBox("启用聊天记忆总开关").also { cbAiMemory = it })
        p.addView(hint("每个私聊和群聊可以单独开启，默认都不记忆。私聊保存近期往来和少量明确个人信息；群聊只保存助手实际回复过的近期对话，不建立成员个人档案。未知类型、敏感消息、演示模式和紧急停止不会写入。\n记忆保存在版机；回复时相关上下文会发送给你配置的 AI 服务，配置导出不含聊天正文。"))
        p.addView(Button(this).apply {
            text = "管理各聊天记忆（逐个开关）"
            setOnClickListener {
                saveFields()
                showChatMemoryManager()
            }
        })
        aiMemoryStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(90, 80, 70))
            setPadding(0, dp(4), 0, dp(4))
        }
        p.addView(aiMemoryStatus)
        p.addView(Button(this).apply {
            text = "清空全部聊天记忆"
            setOnClickListener {
                saveFields()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("清空全部聊天记忆？")
                    .setMessage("删除所有聊天的近期往来、长期信息和临时对话上下文，保留每个聊天的开关和容量设置。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空") { _, _ ->
                        ChatMemoryStore.clearAll(cfg)
                        updateAiMemoryStatus()
                        Toast.makeText(this@MainActivity, "全部聊天记忆已清空", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
        })
        p = servicePage
        p.addView(rowEdit("服务地址", "DeepSeek: https://api.deepseek.com", 1) { etAiBaseUrl = it })
        p.addView(rowEdit("模型名称", "DeepSeek: deepseek-chat；也可填 deepseek-reasoner", 1) { etAiModel = it })
        p.addView(rowEdit("API 密钥", "从 AI 服务商后台获取；DeepSeek 必填", 1) { etAiApiKey = it; it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        p.addView(sectionTitle("AI 思考方式"))
        aiThinkingModeGroup = RadioGroup(this)
        listOf("跟随所选模型 / 服务（默认）" to "follow", "按需（复杂问题、求助或重写时）" to "auto",
            "请求关闭思考" to "off", "请求每次思考" to "always").forEach { (label, value) ->
            aiThinkingModeGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(aiThinkingModeGroup)
        aiThinkingEffortGroup = RadioGroup(this)
        listOf("较轻思考（默认，low）" to "low", "较充分思考（可能更慢，high）" to "high").forEach { (label, value) ->
            aiThinkingEffortGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(aiThinkingEffortGroup)
        p.addView(hint("显式控制目前只适配 DeepSeek 官方地址的 deepseek-chat；其它模型/中转站保持自身行为，不自动改模型。deepseek-reasoner 属于推理模型，关闭请改选聊天模型。是否接受控制取决于服务版版；处理历史会记录请求方式、是否返回推理字段和耗时，不记录思考原文。思考可能增加用量和等待，并不等于更会聊天。"))
        p = personaPage
        p.addView(sectionTitle("AI 人设（可继承首页人设）"))
        p.addView(checkBox("AI 人格跟随改写／规则人格（默认开）").also { cbAiPersonaInheritMain = it })
        p.addView(hint("开着时：普通 AI 回复跟随首页改写／规则人格。\n关着时：普通 AI 回复用独立选择的内置人格或人格卡。\n接管总开关打开期间，使用接管页的独立人格。"))
        aiPersonaStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(180, 90, 20))
            setPadding(0, dp(4), 0, 0)
        }
        p.addView(aiPersonaStatus)
        p.addView(TextView(this).apply { text = "选择普通 AI 人格（选定后关闭「继承」）"; setTextColor(Color.DKGRAY); setPadding(0, dp(6), 0, 0) })
        aiPersonaPresetButton = Button(this).apply {
            text = "选择内置 AI 人格"
            setOnClickListener { showAiPersonaPicker() }
        }
        p.addView(aiPersonaPresetButton)
        cbAiPersonaInheritMain.setOnCheckedChangeListener { _, _ -> updateAiPersonaStatus() }
        p.addView(checkBox("允许轻微吐槽与反驳（默认开）").also { cbAiBanter = it })
        p.addView(hint("日常人格保留一点锋芒，按性格柔和或直接地拆台，认真求助或要求停止玩笑时收起。关掉后保留人格节奏，侧重观察和自嘲。抽象人格各用自己的表达机制，不靠辱骂。"))
        p.addView(Button(this).apply { text = "我的人格 · 新建 / 编辑 / 导入 / 导出"; setOnClickListener {
            saveFields(); startActivity(Intent(this@MainActivity, PersonaLibraryActivity::class.java))
        } })
        p.addView(Button(this).apply { text = "版地表情库 · 导入 / 标签 / 回复形态"; setOnClickListener {
            saveFields(); startActivity(Intent(this@MainActivity, StickerLibraryActivity::class.java))
        } })
        p.addView(rowEdit("AI 专属补充要求", "例如：回答具体问题，少卖萌，不要固定口头禅", 3) { etAiPromptExtra = it })
        p.addView(Button(this).apply {
            text = "连续试聊（只预览，不发送）"
            setOnClickListener { showAiPreview() }
        })
        servicePage.addView(Button(this).apply {
            text = "填入 DeepSeek 地址和模型"
            setOnClickListener {
                etAiBaseUrl.setText(AiEndpoint.DEEPSEEK_BASE_URL)
                etAiModel.setText(AiEndpoint.DEEPSEEK_CHAT_MODEL)
                Toast.makeText(this@MainActivity, "已填好，请再填写 DeepSeek API 密钥", Toast.LENGTH_LONG).show()
            }
        })
        overview.addView(sectionTitle("按功能设置"))
        listOf(
            "AI 人格、长度与试聊" to 17,
            "AI 服务与思考" to 16,
            "聊天记忆" to 15,
            "群聊与名单" to 13,
            "会话范围与回复规则" to 12,
            "等待、限频与失败处理" to 14,
            "执行与后台" to 11
        ).forEach { (label, index) -> overview.addView(navButton(label, index)) }
        return overview
    }

    // ---------- 页4：假息屏测试与 Shizuku ----------
    private fun buildFakeScreenPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("假息屏（真的把屏幕调到最暗，用来骗过手机；需要悬浮窗 + Shizuku）"))
        p.addView(rowEdit("假息屏时长（秒）", "点测试后先倒计时 3 秒，然后黑屏这么久\n默认 30 秒", 1) { etFakeOffSec = it })
        p.addView(Button(this).apply {
            text = "👁 试一下假息屏（真的把屏幕调暗）"
            setOnClickListener {
                val s = etFakeOffSec.text.toString().toIntOrNull() ?: 30
                cfg.autoLockAfterFakeOff = cbAutoLock.isChecked
                FakeScreenOff.start(this@MainActivity, s, cbAutoLock.isChecked)
            }
        })
        p.addView(checkBox("假息屏结束后自动锁屏（需 Shizuku）").also { cbAutoLock = it })
        p.addView(checkBox("假息屏期间，点屏幕不会退出（要长按 3 秒才退出）").also { cbSleepTapLock = it })
        p.addView(hint("假息屏只负责把屏幕变暗；要不要顺便找新消息并回复，去「触发方式」页选，最后回首页点「▶ 一键启动」。"))

        p.addView(sectionTitle("Shizuku（免 root 的 adb 权限）"))
        tvShizuku = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#4A3B32"))
            setPadding(0, dp(6), 0, dp(6))
        }
        p.addView(tvShizuku)
        p.addView(Button(this).apply {
            text = "📥 一键安装 / 打开 Shizuku（内置）"
            setOnClickListener { installBundledShizuku() }
        })
        p.addView(Button(this).apply {
            text = "🔑 去 Shizuku 授权"
            setOnClickListener {
                val msg = ShizukuBridge.request()
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                tvShizuku.text = msg
            }
        })
        p.addView(Button(this).apply {
            text = "检查 Shizuku 是否可用"
            setOnClickListener {
                val r = ShizukuBridge.probe()
                HistoryLog.add("Shizuku测试: ${r.replace('\n', ' ')}")
                tvShizuku.text = r
            }
        })
        p.addView(hint("详细步骤见首页「Shizuku 使用教程」。安装并启动 Shizuku 后，回到这里授权并测试。只有开启 AI 回复时，版应用才会连接你填写的 AI 服务。"))
        return p
    }

    // ---------- 页5：守护与风控 ----------
    private fun buildGuardPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("守护（让回复更稳，降低被平台盯上的风险）"))
        p.addView(rowEdit("每分钟最多自动回复几条", "默认 15；数字越小越保守", 1) { etRateLimit = it })
        p.addView(rowEdit("回复前最短等待（1000 = 1 秒）", "填 1000 就是至少等 1 秒再回", 1) { etMinDelay = it })
        p.addView(rowEdit("回复前最长等待（1000 = 1 秒）", "会在最短和最长之间随机挑一个时间，别让回复太规律", 1) { etMaxDelay = it })
        p.addView(rowEdit("不回复的对象或关键词（黑名单）", "填昵称、群名或关键词都行；用逗号或换行分开", 2) { etBlacklist = it })
        p.addView(rowEdit("只回复这些人或群（白名单）", "填了以后就只回这里面的；留空表示不限制", 2) { etWhitelist = it })
        p.addView(checkBox("碰到黑名单时，连「改写」也一起停掉（默认只拦自动回复）").also { cbBlacklistRewrite = it })
        return p
    }

    // ---------- 页6：工具与数据 ----------
    private fun buildToolsPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("排查与适配（一般用不到）"))
        p.addView(Button(this).apply {
            text = "📄 导出一份界面快照（QQ 改版后点不动时，把这个发给作者）"
            setOnClickListener { scheduleQqNodeProbe(this) }
        })
        p.addView(Button(this).apply { text = "选择 / 分享 QQ 采集记录"; setOnClickListener { shareLatestQqNodeProbe() } })
        p.addView(hint("采集时暂缓托管，8 秒后连续采样 3 次；请停留在 QQ，等完成提示再回来。完整文件含多个 QQ 窗口，保留最近 12 次；小菜单节点少是正常现象，可配截图核对。"))
        p.addView(checkBox("记录详细日志（只在遇到问题时打开，平时关着更清爽）").also { cbDebugLogs = it })
        p.addView(checkBox("成就提示（点亮时弹一句提示）").also { cbAchievementToast = it })
        p.addView(checkBox("隐藏成就显示谜语").also { cbHiddenAchievementHints = it })
        p.addView(sectionTitle("数据"))
        p.addView(Button(this).apply {
            text = "保存设置（自动保存已开启）"
            setOnClickListener { saveFields(); Toast.makeText(this@MainActivity, "已保存", Toast.LENGTH_SHORT).show() }
        })
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(Button(this).apply { text = "导出配置"; textSize = 15f; setOnClickListener { exportDialog() } }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row2.addView(Button(this).apply { text = "导入配置"; textSize = 15f; setOnClickListener { importDialog() } }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        p.addView(row2)
        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row3.addView(Button(this).apply { text = "💾 导出到文件"; textSize = 15f; setOnClickListener { exportToFile() } }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row3.addView(Button(this).apply { text = "♻ 恢复默认设置"; textSize = 15f; setOnClickListener { confirmResetDefaults() } }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row3.addView(Button(this).apply { text = "📦 安装版地安装包"; textSize = 15f; setOnClickListener { localUpdateDialog() } }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        p.addView(row3)
        p.addView(hint("版应用不会自己联网检查更新：新版版发在 QQ 群文件里。下载后放进手机的「下载」目录，再用「📦 安装版地安装包」覆盖安装。\n覆盖安装必须和原来同一个来源，否则系统会拒绝安装。"))
        p.addView(sectionTitle("使用须知"))
        p.addView(TextView(this).apply {
            text = "\n⚠ 使用须知：\n" +
                "1. 无障碍服务必须由你自己去系统设置里打开；\n" +
                "2. 无障碍权限能读取屏幕上的内容，别把这类权限随便给来路不明的应用；\n" +
                "3. 自动回复是替你在 QQ 里发消息，被腾讯限制或封号的风险请自行承担；\n" +
                "4. 手机 QQ 升级后功能可能暂时失效，属正常现象，等更新适配即可。"
            textSize = 12f
            setTextColor(Color.parseColor("#9B8B80"))
        })
        return p
    }

    // ---------- 页内导航 ----------
    private fun navButton(label: String, pageIndex: Int): Button = Button(this).apply {
        text = "$label  ›"
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener {
            saveFields()
            AchievementTracker.recordPageOpened(this@MainActivity, cfg, pageIndex)
            showPage(pageIndex)
            if (pageIndex == 8) refreshAchievementsPage()
        }
    }

    private fun showPage(index: Int) {
        pageScrollPositions[currentPage] = scrollRoot.scrollY
        currentPage = index
        pageViews.forEachIndexed { i, v -> v.visibility = if (i == index) View.VISIBLE else View.GONE }
        btnBack.visibility = if (index == 0) View.GONE else View.VISIBLE
        btnBack.text = if (index in 11..17) "‹ 返回自动回复" else "‹ 返回首页"
        if (index == 3) refreshAutoReplyOverview()
        scrollRoot.post { scrollRoot.scrollTo(0, pageScrollPositions[index] ?: 0) }
    }

    private fun goHome() = showPage(0)

    private fun goBack() {
        saveFields()
        showPage(if (currentPage in 11..17) 3 else 0)
    }

    private fun refreshAutoReplyOverview() {
        if (!::autoReplyOverview.isInitialized) return
        val selectedMode = if (::aiModeGroup.isInitialized) checkedValue(aiModeGroup)?.toIntOrNull() ?: cfg.replyMode else cfg.replyMode
        val mode = when (selectedMode) { 2 -> "规则优先"; 3 -> "AI 优先"; else -> "仅规则" }
        val network = if (::cbAllowNetwork.isInitialized && cbAllowNetwork.isChecked) "允许联网" else "未允许联网"
        autoReplyOverview.text = "当前：$mode · $network · ${PersonaProvider.ai(cfg).name}\n" +
            "模型：${AiEndpoint.modelName(cfg.aiBaseUrl, cfg.aiModel)} · 记忆：${if (cfg.aiMemoryEnabled) "总开关已开" else "关闭"}\n" +
            "修改设置会自动保存；返回时回到版页。"
    }

    // ================= 读写字段 =================

    /** 保存时把已清理的文版同步回输入框，避免用户下次打开设置又看到重复空行。 */
    private fun setTextIfChanged(field: EditText, value: String) {
        if (field.text.toString() == value) return
        field.setText(value)
        field.setSelection(value.length)
    }

    internal fun loadFields() {
        cbRewrite.setOnCheckedChangeListener(null)
        cbRewrite.isChecked = cfg.masterEnabled
        cbRewrite.setOnCheckedChangeListener { _, checked ->
            cfg.masterEnabled = checked
            QQAccessibilityService.instance?.refreshRewriteControls()
        }
        selectedRewritePersona = cfg.personaName
        cbSuffix.isChecked = cfg.enableSuffix
        cbEmoji.isChecked = cfg.enableEmoji
        cbPhrase.isChecked = cfg.enablePhrase
        updateRewriteStyleButton()

        selectRadio(modeGroup, cfg.processingMode)
        cbNight.isChecked = cfg.nightMode
        etNightStart.setText(cfg.nightStart)
        etNightEnd.setText(cfg.nightEnd)
        cbSilent.setOnCheckedChangeListener(null)
        cbSilent.isChecked = cfg.silentMode
        cbSilent.setOnCheckedChangeListener { _, checked ->
            cfg.silentMode = checked
            QQAccessibilityService.instance?.refreshRewriteControls()
            updateStatus()
        }

        cbAutoReply.setOnCheckedChangeListener(null)
        cbAutoReply.isChecked = cfg.autoReplyEnabled
        cbAutoReply.setOnCheckedChangeListener { _, checked ->
            cfg.autoReplyEnabled = checked
            updateStatus()
        }
        cbBackgroundReply.isChecked = cfg.backgroundReplyEnabled
        if (::cbMischief.isInitialized) cbMischief.isChecked = cfg.mischiefEnabled
        if (::cbAchievementToast.isInitialized) {
            cbAchievementToast.isChecked = cfg.achievementToastEnabled
            cbAchievementToast.setOnCheckedChangeListener { _, checked -> cfg.achievementToastEnabled = checked }
        }
        if (::cbHiddenAchievementHints.isInitialized) {
            cbHiddenAchievementHints.isChecked = cfg.hiddenAchievementHints
            cbHiddenAchievementHints.setOnCheckedChangeListener { _, checked ->
                cfg.hiddenAchievementHints = checked
                if (::achievementPage.isInitialized && currentPage == 8) renderAchievementPage()
            }
        }
        cbBackgroundBadge.isChecked = cfg.backgroundBadgeEnabled
        etFakeOffSec.setText(cfg.fakeOffDurationSec.toString())
        cbAutoLock.isChecked = cfg.autoLockAfterFakeOff
        if (::cbSleepTapLock.isInitialized) cbSleepTapLock.isChecked = cfg.sleepTapLock
        cbAllowNetwork.isChecked = cfg.allowNetwork
        etAiBaseUrl.setText(cfg.aiBaseUrl)
        etAiModel.setText(cfg.aiModel)
        if (::aiThinkingModeGroup.isInitialized) selectRadio(aiThinkingModeGroup, cfg.aiThinkingMode)
        if (::aiThinkingEffortGroup.isInitialized) selectRadio(aiThinkingEffortGroup, cfg.aiThinkingEffort)
        etAiApiKey.setText(cfg.aiApiKey)
        if (::aiModeGroup.isInitialized) {
            for (i in 0 until aiModeGroup.childCount) {
                val rb = aiModeGroup.getChildAt(i) as RadioButton
                if ((rb.tag as? Int) == cfg.replyMode) { aiModeGroup.check(rb.id); break }
            }
        }
        if (::cbAiPrivateOnly.isInitialized) cbAiPrivateOnly.isChecked = cfg.aiPrivateOnly
        if (::cbAiFallback.isInitialized) cbAiFallback.isChecked = cfg.aiFallbackToText
        if (::aiGroupModeGroup.isInitialized) {
            for (i in 0 until aiGroupModeGroup.childCount) {
                val rb = aiGroupModeGroup.getChildAt(i) as RadioButton
                if ((rb.tag as? Int) == cfg.aiGroupMode) { aiGroupModeGroup.check(rb.id); break }
            }
        }
        if (::cbAiGroupWhitelistOnly.isInitialized) cbAiGroupWhitelistOnly.isChecked = cfg.aiGroupWhitelistOnly
        if (::etAiGroupWhitelist.isInitialized) etAiGroupWhitelist.setText(cfg.aiGroupWhitelist.joinToString("\n"))
        if (::etAiGroupBlacklist.isInitialized) etAiGroupBlacklist.setText(cfg.aiGroupBlacklist.joinToString("\n"))
        if (::etAiGroupCooldown.isInitialized) etAiGroupCooldown.setText(cfg.aiGroupCooldownSec.toString())
        if (::etAiReplyDelay.isInitialized) etAiReplyDelay.setText(cfg.aiReplyDelaySec.toString())
        if (::etAiFloodGuard.isInitialized) etAiFloodGuard.setText(cfg.aiGroupFloodGuardSec.toString())
        if (::etAiGroupMaxHour.isInitialized) etAiGroupMaxHour.setText(cfg.aiGroupMaxPerHour.toString())
        if (::etAiMaxHour.isInitialized) etAiMaxHour.setText(cfg.aiMaxPerHour.toString())
        if (::etAiFailThreshold.isInitialized) etAiFailThreshold.setText(cfg.aiFailThreshold.toString())
        if (::etAiCircuitCooldown.isInitialized) etAiCircuitCooldown.setText(cfg.aiCooldownMin.toString())
        if (::etAiHistoryTurns.isInitialized) etAiHistoryTurns.setText(cfg.aiHistoryTurns.toString())
        if (::aiReplyLengthGroup.isInitialized) selectRadio(aiReplyLengthGroup, cfg.aiReplyLength)
        ChatMemoryStore.prepare(cfg)
        if (::cbAiMemory.isInitialized) cbAiMemory.isChecked = cfg.aiMemoryEnabled
        if (::aiMemoryStatus.isInitialized) updateAiMemoryStatus()
        if (::etAiPersonaName.isInitialized) etAiPersonaName.setText(cfg.aiPersonaName)
        if (::etAiPersonaDesc.isInitialized) etAiPersonaDesc.setText(cfg.aiPersonaDesc)
        if (::etAiPersonaStyle.isInitialized) etAiPersonaStyle.setText(cfg.aiPersonaStyle)
        if (::etAiPersonaTastes.isInitialized) etAiPersonaTastes.setText(cfg.aiPersonaTastes)
        if (::etAiPersonaSuffix.isInitialized) etAiPersonaSuffix.setText(cfg.aiPersonaSuffix)
        if (::etAiPromptExtra.isInitialized) etAiPromptExtra.setText(cfg.aiPromptExtra)
        if (::cbAiPersonaInheritMain.isInitialized) cbAiPersonaInheritMain.isChecked = cfg.aiPersonaInheritMain
        if (::aiPersonaPresetButton.isInitialized) selectedAiPreset = cfg.aiPersonaPreset
        if (::cbAiBanter.isInitialized) cbAiBanter.isChecked = cfg.aiBanterEnabled
        if (::cbAiMultiBubble.isInitialized) cbAiMultiBubble.isChecked = cfg.aiMultiBubble
        if (::aiPersonaStatus.isInitialized) updateAiPersonaStatus()
        updatePersonaButtons()
        if (::etMyNickname.isInitialized) etMyNickname.setText(cfg.myNickname)
        updateSleepButton()
        if (::cbSleepStandby.isInitialized) {
            suppressSleepSwitch = true
            cbSleepStandby.isChecked = cfg.sleepStandby
            suppressSleepSwitch = false
        }
        if (::cbStandbyScan.isInitialized) cbStandbyScan.isChecked = cfg.standbyScanEnabled
        if (::cbTriggerCurrentPage.isInitialized) cbTriggerCurrentPage.isChecked = cfg.triggerCurrentPage
        if (::cbTriggerHeartbeat.isInitialized) cbTriggerHeartbeat.isChecked = cfg.triggerHeartbeat
        if (::cbTriggerNotification.isInitialized) cbTriggerNotification.isChecked = cfg.triggerNotification
        if (::cbUserTakeover.isInitialized) cbUserTakeover.isChecked = cfg.userTakeoverEnabled
        if (::cbAutoReturnQqHomeOnly.isInitialized) cbAutoReturnQqHomeOnly.isChecked = cfg.autoReturnQqHomeOnly
        if (::etUserTakeoverGrace.isInitialized) etUserTakeoverGrace.setText(cfg.userTakeoverGraceSec.toString())
        if (::replyChannelGroup.isInitialized) {
            for (i in 0 until replyChannelGroup.childCount) {
                val rb = replyChannelGroup.getChildAt(i) as RadioButton
                if (rb.tag == cfg.replyChannel) { replyChannelGroup.check(rb.id); break }
            }
        }
        selectRadio(scopeGroup, cfg.autoReplyScope)
        if (::replyRulesInGroupModeGroup.isInitialized) {
            selectRadio(replyRulesInGroupModeGroup, cfg.replyRulesInGroupMode.toString())
        }
        updateReplyRulesPolicyWarning()
        etCooldown.setText(cfg.replyCooldownSec.toString())
        cbReplyVariety.isChecked = cfg.replyVariety
        cbMultiReply.isChecked = cfg.multiReply
        cbGreeting.isChecked = cfg.greetingEnabled
        etGreeting.setText(cfg.greetingText)
        etAssistantName.setText(cfg.assistantName)
        etContactCalls.setText(cfg.contactCalls)
        cbFallback.isChecked = cfg.fallbackEnabled
        cbReplyNonTextPrivate.isChecked = cfg.replyToNonTextPrivate
        cbReplyStickers.isChecked = cfg.replyToStickers
        etFallback.setText(cfg.fallbackReplies)

        etRateLimit.setText(cfg.rateLimitPerMinute.toString())
        etMinDelay.setText(cfg.minDelayMs.toString())
        etMaxDelay.setText(cfg.maxDelayMs.toString())
        etBlacklist.setText(cfg.blacklist.joinToString(","))
        etWhitelist.setText(cfg.whitelist.joinToString(","))
        cbBlacklistRewrite.isChecked = cfg.blacklistAlsoRewrite
        btnEmergency.text = if (cfg.emergencyStop) "恢复运行（当前：已紧急停止）" else "紧急停止"

        cbFloating.isChecked = cfg.floatingEnabled
        cbFloating.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                if (!FloatingWindow.canShow(this)) {
                    FloatingWindow.openSettings(this)
                    cbFloating.isChecked = false
                } else {
                    FloatingWindow.show(this)
                }
            } else {
                FloatingWindow.hide(this)
            }
        }

        // 诊断开关：改完立即生效，不用等自动保存
        cbDebugLogs.isChecked = cfg.debugLogs
        cbDebugLogs.setOnCheckedChangeListener { _, checked ->
            cfg.debugLogs = checked
            HistoryLog.setDebugEnabled(checked)
        }
    }

    internal fun saveFields() {
        cfg.personaName = selectedRewritePersona
        cfg.enableSuffix = cbSuffix.isChecked
        cfg.enableEmoji = cbEmoji.isChecked
        cfg.enablePhrase = cbPhrase.isChecked

        cfg.processingMode = checkedValue(modeGroup) ?: cfg.processingMode
        cfg.nightMode = cbNight.isChecked
        cfg.nightStart = etNightStart.text.toString().ifBlank { "22:00" }
        cfg.nightEnd = etNightEnd.text.toString().ifBlank { "07:00" }
        cfg.silentMode = cbSilent.isChecked

        cfg.masterEnabled = cbRewrite.isChecked
        cfg.autoReplyEnabled = cbAutoReply.isChecked
        cfg.backgroundReplyEnabled = cbBackgroundReply.isChecked
        if (::cbMischief.isInitialized) cfg.mischiefEnabled = cbMischief.isChecked
        cfg.backgroundBadgeEnabled = cbBackgroundBadge.isChecked
        cfg.fakeOffDurationSec = etFakeOffSec.text.toString().toIntOrNull() ?: 30
        cfg.autoLockAfterFakeOff = cbAutoLock.isChecked
        if (::cbSleepTapLock.isInitialized) cfg.sleepTapLock = cbSleepTapLock.isChecked
        cfg.allowNetwork = cbAllowNetwork.isChecked
        cfg.aiBaseUrl = etAiBaseUrl.text.toString().trim()
        cfg.aiModel = etAiModel.text.toString().trim()
        if (::aiThinkingModeGroup.isInitialized) cfg.aiThinkingMode = checkedValue(aiThinkingModeGroup) ?: cfg.aiThinkingMode
        if (::aiThinkingEffortGroup.isInitialized) cfg.aiThinkingEffort = checkedValue(aiThinkingEffortGroup) ?: cfg.aiThinkingEffort
        cfg.aiApiKey = etAiApiKey.text.toString().trim()
        if (::aiModeGroup.isInitialized) {
            for (i in 0 until aiModeGroup.childCount) {
                val rb = aiModeGroup.getChildAt(i) as RadioButton
                if (rb.isChecked) { cfg.replyMode = rb.tag as? Int ?: cfg.replyMode; break }
            }
        }
        // AI 档位是唯一的 AI 启用入口；旧的 aiEnabled 配置键仍保留用于兼容旧配置。
        cfg.aiEnabled = cfg.replyMode >= 2
        if (::cbAiPrivateOnly.isInitialized) cfg.aiPrivateOnly = cbAiPrivateOnly.isChecked
        if (::cbAiFallback.isInitialized) cfg.aiFallbackToText = cbAiFallback.isChecked
        if (::aiGroupModeGroup.isInitialized) {
            for (i in 0 until aiGroupModeGroup.childCount) {
                val rb = aiGroupModeGroup.getChildAt(i) as RadioButton
                if (rb.isChecked) { cfg.aiGroupMode = rb.tag as? Int ?: cfg.aiGroupMode; break }
            }
        }
        if (::cbAiGroupWhitelistOnly.isInitialized) cfg.aiGroupWhitelistOnly = cbAiGroupWhitelistOnly.isChecked
        if (::etAiGroupWhitelist.isInitialized) {
            cfg.aiGroupWhitelist = normalizeMultilineLines(etAiGroupWhitelist.text.toString())
            setTextIfChanged(etAiGroupWhitelist, cfg.aiGroupWhitelist.joinToString("\n"))
        }
        if (::etAiGroupBlacklist.isInitialized) {
            cfg.aiGroupBlacklist = normalizeMultilineLines(etAiGroupBlacklist.text.toString())
            setTextIfChanged(etAiGroupBlacklist, cfg.aiGroupBlacklist.joinToString("\n"))
        }
        if (::etAiGroupCooldown.isInitialized) cfg.aiGroupCooldownSec = etAiGroupCooldown.text.toString().toIntOrNull() ?: cfg.aiGroupCooldownSec
        if (::etAiReplyDelay.isInitialized) cfg.aiReplyDelaySec = etAiReplyDelay.text.toString().toIntOrNull() ?: cfg.aiReplyDelaySec
        if (::etAiFloodGuard.isInitialized) cfg.aiGroupFloodGuardSec = etAiFloodGuard.text.toString().toIntOrNull() ?: cfg.aiGroupFloodGuardSec
        if (::etAiGroupMaxHour.isInitialized) cfg.aiGroupMaxPerHour = etAiGroupMaxHour.text.toString().toIntOrNull() ?: cfg.aiGroupMaxPerHour
        if (::etAiMaxHour.isInitialized) cfg.aiMaxPerHour = etAiMaxHour.text.toString().toIntOrNull() ?: cfg.aiMaxPerHour
        if (::etAiFailThreshold.isInitialized) cfg.aiFailThreshold = etAiFailThreshold.text.toString().toIntOrNull() ?: cfg.aiFailThreshold
        if (::etAiCircuitCooldown.isInitialized) cfg.aiCooldownMin = etAiCircuitCooldown.text.toString().toIntOrNull() ?: cfg.aiCooldownMin
        if (::etAiHistoryTurns.isInitialized) cfg.aiHistoryTurns = etAiHistoryTurns.text.toString().toIntOrNull() ?: cfg.aiHistoryTurns
        if (::aiReplyLengthGroup.isInitialized) cfg.aiReplyLength = checkedValue(aiReplyLengthGroup) ?: cfg.aiReplyLength
        if (::cbAiMemory.isInitialized) cfg.aiMemoryEnabled = cbAiMemory.isChecked
        if (::aiMemoryStatus.isInitialized) updateAiMemoryStatus()
        if (::etAiPersonaName.isInitialized) {
            cfg.aiPersonaName = etAiPersonaName.text.toString().trim()
            setTextIfChanged(etAiPersonaName, cfg.aiPersonaName)
        }
        if (::etAiPersonaDesc.isInitialized) {
            cfg.aiPersonaDesc = normalizeMultilineInput(etAiPersonaDesc.text.toString())
            setTextIfChanged(etAiPersonaDesc, cfg.aiPersonaDesc)
        }
        if (::etAiPersonaStyle.isInitialized) {
            cfg.aiPersonaStyle = normalizeMultilineInput(etAiPersonaStyle.text.toString())
            setTextIfChanged(etAiPersonaStyle, cfg.aiPersonaStyle)
        }
        if (::etAiPersonaSuffix.isInitialized) {
            cfg.aiPersonaSuffix = etAiPersonaSuffix.text.toString().trim()
            setTextIfChanged(etAiPersonaSuffix, cfg.aiPersonaSuffix)
        }
        if (::etAiPersonaTastes.isInitialized) {
            cfg.aiPersonaTastes = AiPersonaTastes.normalize(etAiPersonaTastes.text.toString())
            setTextIfChanged(etAiPersonaTastes, cfg.aiPersonaTastes)
        }
        if (::etAiPromptExtra.isInitialized) {
            cfg.aiPromptExtra = normalizeMultilineInput(etAiPromptExtra.text.toString())
            setTextIfChanged(etAiPromptExtra, cfg.aiPromptExtra)
        }
        if (::cbAiPersonaInheritMain.isInitialized) cfg.aiPersonaInheritMain = cbAiPersonaInheritMain.isChecked
        if (::aiPersonaPresetButton.isInitialized) cfg.aiPersonaPreset = selectedAiPreset
        if (::cbAiBanter.isInitialized) cfg.aiBanterEnabled = cbAiBanter.isChecked
        if (::cbAiMultiBubble.isInitialized) cfg.aiMultiBubble = cbAiMultiBubble.isChecked
        if (::etMyNickname.isInitialized) cfg.myNickname = etMyNickname.text.toString().trim()
        if (::cbSleepStandby.isInitialized) cfg.sleepStandby = cbSleepStandby.isChecked
        if (::cbStandbyScan.isInitialized) cfg.standbyScanEnabled = cbStandbyScan.isChecked
        if (::cbTriggerCurrentPage.isInitialized) cfg.triggerCurrentPage = cbTriggerCurrentPage.isChecked
        if (::cbTriggerHeartbeat.isInitialized) cfg.triggerHeartbeat = cbTriggerHeartbeat.isChecked
        if (::cbTriggerNotification.isInitialized) cfg.triggerNotification = cbTriggerNotification.isChecked
        if (::cbUserTakeover.isInitialized) cfg.userTakeoverEnabled = cbUserTakeover.isChecked
        if (::cbAutoReturnQqHomeOnly.isInitialized) cfg.autoReturnQqHomeOnly = cbAutoReturnQqHomeOnly.isChecked
        if (::etUserTakeoverGrace.isInitialized) {
            cfg.userTakeoverGraceSec = etUserTakeoverGrace.text.toString().toIntOrNull() ?: cfg.userTakeoverGraceSec
        }
        if (::replyChannelGroup.isInitialized) {
            for (i in 0 until replyChannelGroup.childCount) {
                val rb = replyChannelGroup.getChildAt(i) as RadioButton
                if (rb.isChecked) { cfg.replyChannel = rb.tag as? String ?: "jump"; break }
            }
        }
        cfg.autoReplyScope = checkedValue(scopeGroup) ?: cfg.autoReplyScope
        if (::replyRulesInGroupModeGroup.isInitialized) {
            cfg.replyRulesInGroupMode = checkedValue(replyRulesInGroupModeGroup)
                ?.toIntOrNull() ?: cfg.replyRulesInGroupMode
        }
        updateReplyRulesPolicyWarning()
        cfg.replyCooldownSec = etCooldown.text.toString().toIntOrNull() ?: 60
        cfg.replyVariety = cbReplyVariety.isChecked
        cfg.multiReply = cbMultiReply.isChecked
        cfg.greetingEnabled = cbGreeting.isChecked
        cfg.greetingText = normalizeMultilineInput(etGreeting.text.toString()).ifBlank { "大家好喵~" }
        setTextIfChanged(etGreeting, cfg.greetingText)
        val previousAssistantName = cfg.assistantName
        cfg.assistantName = etAssistantName.text.toString().trim()
        if (cfg.assistantName.isNotBlank() && cfg.assistantName != previousAssistantName) {
            AchievementTracker.recordNamed(this, cfg)
        }
        setTextIfChanged(etAssistantName, cfg.assistantName)
        cfg.contactCalls = normalizeMultilineInput(etContactCalls.text.toString())
        setTextIfChanged(etContactCalls, cfg.contactCalls)
        cfg.fallbackEnabled = cbFallback.isChecked
        cfg.replyToNonTextPrivate = cbReplyNonTextPrivate.isChecked
        cfg.replyToStickers = cbReplyStickers.isChecked
        cfg.fallbackReplies = normalizeMultilineInput(etFallback.text.toString()).ifBlank { "喵~ 在听呢\n嗯嗯，我在呀\n主人怎么啦\n喵呜~ 别闹啦\n嗷~ 好嘛好嘛" }
        setTextIfChanged(etFallback, cfg.fallbackReplies)

        cfg.rateLimitPerMinute = etRateLimit.text.toString().toIntOrNull() ?: 15
        cfg.minDelayMs = etMinDelay.text.toString().toLongOrNull() ?: 800L
        cfg.maxDelayMs = etMaxDelay.text.toString().toLongOrNull() ?: 2500L
        cfg.blacklist = splitComma(etBlacklist.text.toString())
        setTextIfChanged(etBlacklist, cfg.blacklist.joinToString(","))
        cfg.whitelist = splitComma(etWhitelist.text.toString())
        setTextIfChanged(etWhitelist, cfg.whitelist.joinToString(","))
        cfg.blacklistAlsoRewrite = cbBlacklistRewrite.isChecked
        cfg.floatingEnabled = cbFloating.isChecked
        cfg.debugLogs = cbDebugLogs.isChecked
        if (::cbAchievementToast.isInitialized) cfg.achievementToastEnabled = cbAchievementToast.isChecked
        if (::cbHiddenAchievementHints.isInitialized) cfg.hiddenAchievementHints = cbHiddenAchievementHints.isChecked
        HistoryLog.setDebugEnabled(cfg.debugLogs)

        refreshAutoReplyOverview()

        if (cfg.floatingEnabled) FloatingWindow.show(this) else FloatingWindow.hide(this)
    }

    /** 导出配置到应用私有目录，返回并提示路径 */
    private fun exportToFile() {
        val path = cfg.exportToFile(this)
        Toast.makeText(this, "已导出到：\n$path", Toast.LENGTH_LONG).show()
    }

    /** 一键恢复默认：清空配置 → 重新初始化内置种子 → 刷新界面 */
    private fun confirmResetDefaults() {
        AlertDialog.Builder(this)
            .setTitle("恢复默认设置")
            .setMessage("将清空所有自定义配置（人设、触发方式、回复规则、黑名单等）并恢复内置默认，确定？")
            .setPositiveButton("确定") { _, _ ->
                cfg.resetDefaults()
                ReplyBank.seedReplyRules(cfg)
                loadFields()
                FloatingWindow.hide(this)
                updateStatus()
                Toast.makeText(this, "已恢复默认", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ================= 服务状态 =================

    private fun updateStatus() {
        val enabled = isAccessibilityServiceEnabled()
        val stop = cfg.emergencyStop
        val mode = when (cfg.processingMode) {
            AppConfig.MODE_SEND -> "发送时改写"
            else -> "自动改写"
        }
        statusText.text = buildString {
            append("无障碍服务：").append(if (enabled) "✅ 已开启" else "❌ 未开启")
            if (stop) append("　⚠ 已紧急停止")
            if (cfg.silentMode) append("　⚠ 演示模式")
            append("\n当前人设：").append(cfg.personaName)
            append("\n当前模式：").append(mode)
            append("\n助手运行：").append(if (AssistantRuntime.running) "✅ 运行中" else "已停止")
            append("\n消息改写：").append(if (cfg.masterEnabled) "已启用" else "未启用")
            append("\n自动回复总开关：").append(if (cfg.autoReplyEnabled) "已启用" else "未启用")
            if (cfg.backgroundReplyEnabled) append("（后台日志已开）")
            append("\n启动组合：").append(startupSummary())
            append("\n通知使用权：").append(if (isNotificationAccessEnabled()) "✅ 已开启" else "❌ 未开启")
            append("\n最近收到 QQ 通知：").append(QqSignal.summary() ?: "从未（疑似 QQ 没往外发通知）")
            append("\n").append(ShizukuBridge.describe())
        }
        btnEmergency.text = if (stop) "恢复运行（当前：已紧急停止）" else "紧急停止"
        updateSleepButton()
        if (::startupSummaryText.isInitialized) startupSummaryText.text = "当前启动组合：${startupSummary()}"
        refreshAutoReplyOverview()
        // 同步悬浮球显示
        if (cfg.floatingEnabled && FloatingWindow.canShow(this)) FloatingWindow.show(this)
    }

    /** 刷新 Shizuku 状态文案 */
    private fun refreshShizukuStatus() {
        if (!::tvShizuku.isInitialized) return
        tvShizuku.text = ShizukuBridge.describe()
    }

    /** 刷新权限自检的五盏灯 */
    private fun refreshPermissionCenter() {
        permChecks.forEach { (name, check, tv) ->
            tv.text = (if (check()) "✅" else "❌") + " " + name
        }
    }

    /** 首页唯一运行控制：按配置组合启动/停止，配置版身不因按钮而改变。 */
    private fun toggleAssistant() {
        if (AssistantRuntime.running) {
            // 只有版次运行真的启动了假息屏，停止时才通知假息屏服务退出。
            // 亮屏托管也调用 stopService 会把历史遗留的待恢复标记重新翻出来，
            // 于是日志看起来像“没开黑屏却在恢复黑屏”。
            val wasFakeScreenOff = AssistantRuntime.settings?.keepScreenOff == true
            AchievementTracker.stopRun(this, cfg)
            AssistantRuntime.stop()
            QQAccessibilityService.instance?.stopAssistantPilot()
            if (wasFakeScreenOff) FakeScreenOff.cancel(this)
            HistoryLog.add("一键停止：已恢复屏幕并停止助手（设置没有改动）")
            FloatingWindow.hideAttach(this, "助手已停止")
            HistoryLog.add("一键停止：已收起发送时改写的那个小按钮")
            Toast.makeText(this, "助手已停止，设置没有改动", Toast.LENGTH_SHORT).show()
            updateStatus()
            return
        }

        saveFields()
        val startupSettings = StartupSettings(
            keepScreenOff = cfg.sleepStandby,
            standbyScanEnabled = cfg.standbyScanEnabled,
            triggerCurrentPage = cfg.triggerCurrentPage,
            triggerHeartbeat = cfg.triggerHeartbeat,
            triggerNotification = cfg.triggerNotification,
            replyChannel = if (cfg.replyChannel == "inplace") ReplyChannel.INPLACE else ReplyChannel.JUMP
        )
        val decision = StartupPlan.decide(startupSettings)
        if (decision.blocker != null) {
            HistoryLog.add("一键启动：已中止 —— ${decision.blocker}（配置未改动）")
            Toast.makeText(this, "无法启动：${decision.blocker}", Toast.LENGTH_LONG).show()
            updateStatus()
            return
        }

        val permissionIssues = startupPermissionIssues(decision)
        if (permissionIssues.isNotEmpty()) {
            showStartupPermissionDialog(permissionIssues) {
                startAssistant(startupSettings, decision)
            }
            return
        }

        startAssistant(startupSettings, decision)
    }

    /**
     * 根据版次启动组合检查真正会用到的系统能力。
     * 按组合检查硬依赖：改写/回复的无障碍、发送时改写的悬浮窗、
     * 假息屏的悬浮窗与 Shizuku、仅通知触发时的通知使用权。
     */
    private fun startupPermissionIssues(decision: com.miaomiao.assistant.core.StartupDecision): List<StartupPermissionIssue> {
        val issues = mutableListOf<StartupPermissionIssue>()
        // These are app-level safety switches rather than Android permissions.
        // Surface them before starting so a successful start cannot look like a
        // broken assistant when the service is intentionally paused.
        if (cfg.emergencyStop) {
            issues += StartupPermissionIssue(
                "紧急停止",
                "助手目前被紧急停止，自动回复和消息改写都会暂停。请先恢复运行。",
                blocking = true,
                open = {
                    cfg.emergencyStop = false
                    updateStatus()
                    Toast.makeText(this, "已恢复运行，请再点一次一键启动", Toast.LENGTH_SHORT).show()
                }
            )
        }
        if (cfg.silentMode) {
            issues += StartupPermissionIssue(
                "演示模式",
                "演示模式只记录消息，不会自动回复，也不会改写输入框。",
                blocking = true,
                open = {
                    showPage(2)
                    Toast.makeText(this, "请关闭触发方式页里的演示模式", Toast.LENGTH_SHORT).show()
                }
            )
        }
        val needsAutoReply = decision.startHeartbeat || decision.allowCurrentPage || decision.allowNotification || decision.scanList
        if (needsAutoReply && !cfg.autoReplyEnabled) {
            issues += StartupPermissionIssue(
                "自动回复总开关",
                "版次选择了自动回复触发方式，但自动回复总开关目前是关闭的。先打开它，助手才会发送回复。",
                blocking = false,
                open = {
                    showPage(3)
                    Toast.makeText(this, "请打开“允许助手自动回复收到的消息”", Toast.LENGTH_SHORT).show()
                }
            )
        }
        val requirements = StartupRequirements.of(
            decision, cfg.autoReplyEnabled, cfg.masterEnabled,
            cfg.masterEnabled && cfg.processingMode == AppConfig.MODE_SEND, cfg.backgroundReplyEnabled || cfg.backgroundBadgeEnabled
        )
        if (requirements.accessibility && !runCatching { isAccessibilityServiceEnabled() }.getOrDefault(false)) {
            issues += StartupPermissionIssue(
                "无障碍服务",
                "这是助手读取 QQ、改写输入框和代你发送消息的必要权限。不开启就不会工作。",
                blocking = true,
                open = { openAccessibilitySettings() }
            )
        }
        if (requirements.notificationAccess && !isNotificationAccessEnabled()) {
            issues += StartupPermissionIssue(
                "通知使用权",
                if (requirements.notificationAccessBlocking) "当前只有 QQ 通知能触发回复，必须先开启通知使用权才能运行。" else
                    "你开启了 QQ 通知或后台消息功能，但系统还没允许版应用读取通知；其他触发方式仍可运行。",
                blocking = requirements.notificationAccessBlocking,
                open = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            )
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            issues += StartupPermissionIssue(
                "手机通知权限",
                "这只影响助手自己的状态、假息屏和成就提示，不影响读取 QQ 消息；建议开启，避免看不到提醒。",
                blocking = false,
                open = {
                    runCatching {
                        startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        )
                    }.onFailure {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    }
                }
            )
        }
        if (decision.keepScreenOff && !Settings.canDrawOverlays(this)) {
            issues += StartupPermissionIssue(
                "悬浮窗",
                "假息屏需要悬浮窗来显示遮罩。不开启时假息屏无法启动，为避免启动后看起来像失效，版次先不启动。",
                blocking = true,
                open = { FloatingWindow.openSettings(this) }
            )
        } else if ((requirements.overlay || cfg.floatingEnabled) && !FloatingWindow.canShow(this)) {
            issues += StartupPermissionIssue(
                "悬浮窗",
                if (requirements.overlay) "发送时改写需要悬浮窗来接管发送按钮，请先授权；也可切换为自动改写。" else
                    "系统还没允许版应用显示悬浮球；自动回复仍可继续运行。",
                blocking = requirements.overlay,
                open = { FloatingWindow.openSettings(this) }
            )
        }
        if (requirements.shizuku && !ShizukuBridge.hasShellPower()) {
            issues += StartupPermissionIssue(
                "Shizuku",
                "假息屏调暗屏幕需要已启动并授权的 Shizuku（shell 权限）。当前尚未就绪，版次不会启动；也可取消假息屏，使用亮屏托管。",
                blocking = true,
                open = { openShizukuAction() }
            )
        }
        if (cfg.autoReplyEnabled && cfg.replyMode >= 2 && !com.miaomiao.assistant.core.AiReply.ready(cfg)) {
            issues += StartupPermissionIssue(
                "AI 服务配置",
                "当前选择了 AI 模式，但联网开关、服务地址或 API 密钥还没有准备好；启动后会改用规则和备用话术。",
                blocking = false,
                open = { showPage(3) }
            )
        }
        if (!cfg.batteryReminderDismissed && !isBatteryOptimizationExempt()) {
            issues += StartupPermissionIssue(
                "电池优化",
                "系统可能在后台清理助手，导致运行一段时间后不再检查消息。建议把版应用加入电池优化白名单。",
                blocking = false,
                open = { openBatteryOptimizationSettings() },
                batteryReminder = true
            )
        }
        return issues
    }

    private fun showStartupPermissionDialog(
        issues: List<StartupPermissionIssue>,
        onContinue: () -> Unit
    ) {
        val blocking = issues.any { it.blocking }
        // When a blocking and a non-blocking issue coexist, send the user to
        // the permission that actually prevents startup first.
        val first = issues.firstOrNull { it.blocking } ?: issues.first()
        val message = buildString {
            append(if (blocking) "版次还不能启动：\n" else "版次启动有几项能力还没准备好：\n")
            issues.forEachIndexed { index, issue ->
                append(index + 1).append(". ").append(issue.title).append("：").append(issue.detail)
                if (index != issues.lastIndex) append("\n\n")
            }
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (blocking) "还差一步" else "权限提醒")
            .setMessage(message)
            .setPositiveButton("去开启") { _, _ -> first.open() }
        if (blocking) {
            builder.setNegativeButton("知道了", null)
        } else {
            builder.setNegativeButton("仍然启动") { _, _ -> onContinue() }
        }
        if (issues.any { it.batteryReminder }) {
            builder.setNeutralButton("永久关闭电池提醒") { _, _ ->
                cfg.batteryReminderDismissed = true
                HistoryLog.add("电池白名单：用户永久关闭了启动提醒，仍可从首页手动设置")
                val remaining = issues.filterNot { it.batteryReminder }
                if (remaining.isEmpty()) onContinue() else showStartupPermissionDialog(remaining, onContinue)
            }
        }
        builder.show()
        HistoryLog.add(
            "一键启动权限提醒：" + issues.joinToString("、") { it.title } +
                "；${if (blocking) "已阻止启动" else "允许继续启动"}"
        )
    }

    private fun isBatteryOptimizationExempt(): Boolean = runCatching {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    }.getOrDefault(true)

    private fun openBatteryOptimizationSettings() {
        // 只响应用户的手动点击，关闭提醒后仍能直接进入对应系统设置。
        val intents = listOfNotNull(
            if (!isBatteryOptimizationExempt()) Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")) else null,
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
        for (intent in intents) {
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        Toast.makeText(this, "请在系统设置的应用耗电管理里为助手选择“无限制”", Toast.LENGTH_LONG).show()
    }

    private fun showModePermissionHint(fakeOff: Boolean = false, notification: Boolean = false) {
        val issues = mutableListOf<StartupPermissionIssue>()
        if (fakeOff && !Settings.canDrawOverlays(this)) issues += StartupPermissionIssue(
            "悬浮窗", "假息屏遮罩需要悬浮窗权限。", true, { FloatingWindow.openSettings(this) })
        if (fakeOff && !ShizukuBridge.hasShellPower()) issues += StartupPermissionIssue(
            "Shizuku", "假息屏需要启动 Shizuku，并给版应用授权 shell 权限。", true, { openShizukuAction() })
        if (notification && !isNotificationAccessEnabled()) issues += StartupPermissionIssue(
            "通知使用权", "通知回复需要允许版应用读取 QQ 通知。", true,
            { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
        if (issues.isEmpty()) return
        AlertDialog.Builder(this).setTitle("这个模式还需要权限")
            .setMessage(issues.joinToString("\n\n") { "${it.title}：${it.detail}" } + "\n\n已保留你的选择，一键启动时会再次检查。")
            .setPositiveButton("去开启") { _, _ -> issues.first().open() }
            .setNegativeButton("稍后设置", null).show()
    }

    private fun startAssistant(startupSettings: StartupSettings, decision: com.miaomiao.assistant.core.StartupDecision) {
        // 弹窗期间权限可能被撤销；开始运行前再核对硬依赖。
        val blockers = startupPermissionIssues(decision).filter { it.blocking }
        if (blockers.isNotEmpty()) {
            showStartupPermissionDialog(blockers) { }
            return
        }
        // 自动回复总开关由用户选择，一键启动仅开始版次托管。
        if (cfg.autoReplyEnabled && cfg.replyMode >= 2) {
            cfg.aiEnabled = true
        }

        AssistantRuntime.start(startupSettings, decision)
        if (decision.keepScreenOff) {
            val tapLock = if (::cbSleepTapLock.isInitialized) cbSleepTapLock.isChecked else cfg.sleepTapLock
            cfg.sleepTapLock = tapLock
            if (!FakeScreenOff.start(this, cfg.fakeOffDurationSec, persistent = true, tapLock = tapLock)) {
                AssistantRuntime.stop()
                updateStatus()
                return
            }
        }
        val svc = QQAccessibilityService.instance
        if (svc != null) AchievementTracker.startRun(this, cfg, forceNew = true)
        if (decision.startHeartbeat) svc?.startAssistantPilot()
        // 离开提醒彩蛋独立于 QQ 列表扫描；没有心跳触发时也要开始监听前台应用。
        if (!decision.startHeartbeat) svc?.startMischiefMonitor()
        if (cfg.autoReplyEnabled && decision.pullQqToFront && svc != null) {
            if (svc.launchQQ()) {
                Thread {
                    Thread.sleep(2500)
                    if (AssistantRuntime.running && cfg.autoReplyEnabled) QQAccessibilityService.instance?.navigateToMessageList()
                }.start()
            } else {
                HistoryLog.add("一键启动：常规方式没拉起 QQ，助手会继续定时重试")
            }
        } else if (cfg.autoReplyEnabled && decision.pullQqToFront) {
            HistoryLog.add("一键启动：无障碍服务未连接；助手已记录运行态，连接后会自动接管")
        }
        if (cfg.aiGroupMode > 0 && cfg.aiGroupWhitelistOnly && cfg.replyRulesInGroupMode == 0) {
            HistoryLog.add("⚠ 群聊回复规则策略=不限制，规则可能回复非白名单群")
        }
        HistoryLog.add("一键启动：组合＝${startupSummary()}")
        val memoryProfiles = ChatMemoryStore.allProfiles(cfg)
        HistoryLog.add("聊天记忆启动状态：总开关=${if (cfg.aiMemoryEnabled) "开" else "关"}；" +
            "已选择 ${memoryProfiles.count { it.enabled }} 个聊天；保存 ${memoryProfiles.sumOf { it.messages.size }} 条往来。" +
            "记忆开关不改变回复范围和群聊 @ 策略")
        if (cfg.aiMemoryEnabled && memoryProfiles.none { it.enabled }) {
            HistoryLog.add("聊天记忆提醒：总开关已开，但尚未选择任何聊天。现在仅参考进程内临时上下文，重启后不会保留；请在「管理各聊天记忆」里单独勾选。")
        }
        val startMessage = if (svc == null) {
            "正在连接无障碍服务，连上后会自动接管"
        } else {
            "助手已启动：${startupSummary()}"
        }
        Toast.makeText(this, startMessage, Toast.LENGTH_LONG).show()
        updateStatus()
    }

    private fun startupSummary(): String {
        // While running, show the snapshot that was actually started. The
        // settings page may already contain the next run's choices.
        val settings = AssistantRuntime.settings ?: StartupSettings(
            cfg.sleepStandby,
            cfg.standbyScanEnabled,
            cfg.triggerCurrentPage,
            cfg.triggerHeartbeat,
            cfg.triggerNotification,
            if (cfg.replyChannel == "inplace") ReplyChannel.INPLACE else ReplyChannel.JUMP
        )
        val screen = if (settings.keepScreenOff) "假息屏" else "亮屏"
        val channel = settings.replyChannel
        val decision = AssistantRuntime.decision ?: StartupPlan.decide(settings)
        val triggers = buildList {
            if (decision.allowCurrentPage) add("当前聊天")
            if (settings.triggerHeartbeat) add("定时检查")
            if (decision.scanList) add("找新消息")
            if (decision.allowNotification) add("QQ通知")
        }.joinToString("+").ifBlank { "无触发" }
        val execution = if (channel == ReplyChannel.INPLACE) "留在当前聊天回" else "跳回会话回"
        val engine = when (cfg.replyMode) {
            3 -> "先查安全项 → 先问AI → 不行用规则"
            2 -> "先查安全项 → 先看规则 → 没匹配到再问 AI"
            else -> "只用规则"
        }
        return "$screen · $triggers · $execution · $engine"
    }

    private fun updateSleepButton() {
        if (!::btnSleep.isInitialized) return
        btnSleep.text = if (AssistantRuntime.running) "■ 停止助手" else "▶ 一键启动"
    }

    private fun updateReplyRulesPolicyWarning() {
        if (!::replyRulesPolicyWarning.isInitialized) return
        val emptyWhitelist = cfg.aiGroupWhitelist.isEmpty()
        replyRulesPolicyWarning.text = when {
            cfg.replyRulesInGroupMode == 0 ->
                "⚠ 当前规则策略=不限制：规则仍可能回复 AI 白名单之外的群。"
            emptyWhitelist ->
                "⚠ AI 群白名单是空的：群聊规则现在按“不限制”执行（所有群都可能回）。想收紧就先在下面填白名单。"
            else ->
                "当前规则策略会跟随 AI 群白名单（${cfg.aiGroupWhitelist.size} 个群）。"
        }
    }

    /** 让“继承首页人设 / 独立内置人格”二选一在界面上看得见，避免选了预设毫无变化。 */
    private fun updateRewriteStyleButton() {
        if (!::rewriteStyleButton.isInitialized) return
        val profiles = cfg.rewriteProfiles()
        val active = profiles.firstOrNull { it.id == cfg.activeRewriteProfileId }
        rewriteStyleButton.text = if (active != null)
            "✍️ 自定义改写方案：${active.name}（${profiles.size} 套）"
        else if (profiles.isEmpty())
            "✍️ 自定义改写方案：还没有保存（点此新建）"
        else
            "✍️ 自定义改写方案：未启用（${profiles.size} 套，点此选择）"
    }

    private fun updateAiPersonaStatus() {
        if (!::aiPersonaStatus.isInitialized) return
        if (!::cbAiPersonaInheritMain.isInitialized) return
        aiPersonaStatus.text = if (cbAiPersonaInheritMain.isChecked) {
            "当前：跟随改写／规则人格「${selectedRewritePersona}」。自定义 AI 请在「我的人格」中创建并独立选择。"
        } else {
            val preset = cfg.customCards().firstOrNull { it.key == selectedAiPreset }?.persona() ?: AiPersonaCatalog.resolve(selectedAiPreset)
            "当前：独立使用「${preset.name}」。补充要求在下方填写，人格卡在「我的人格」中编辑。"
        }
        if (::aiPersonaPresetButton.isInitialized) aiPersonaPresetButton.text = "选择 AI 人格 · ${cfg.customCards().firstOrNull { it.key == selectedAiPreset }?.name ?: AiPersonaCatalog.resolve(selectedAiPreset).name}"
        updatePersonaButtons()
    }

    private fun showAiPersonaPicker() {
        if (cfg.customCards().isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("选择 AI 人格").setItems(arrayOf("内置人格", "我的人格")) { _, which ->
                if (which == 0) showBuiltinAiPicker() else {
                    val cards = cfg.customCards()
                    showPersonaChoices("我的人格", cards.map { it.name to it.role }, cards.indexOfFirst { it.key == selectedAiPreset }) { n ->
                        selectedAiPreset = cards[n].key; cbAiPersonaInheritMain.isChecked = false; updateAiPersonaStatus()
                    }
                }
            }.show()
        } else showBuiltinAiPicker()
    }

    private fun showBuiltinAiPicker() {
        showSharedPersonaPicker(selectedAiPreset) { profile ->
            if (profile.id == "custom") {
                saveFields()
                startActivity(Intent(this, PersonaLibraryActivity::class.java))
                return@showSharedPersonaPicker
            }
            selectedAiPreset = profile.id
            cbAiPersonaInheritMain.isChecked = false
            updateAiPersonaStatus()
        }
    }

    private fun updatePersonaButtons() {
        if (::rewritePersonaButton.isInitialized) rewritePersonaButton.text = "改写／规则人格 · $selectedRewritePersona"
        if (::homeAiPersonaButton.isInitialized && ::cbAiPersonaInheritMain.isInitialized) {
            val profile = PersonaCatalog.selectedAi(selectedRewritePersona, selectedAiPreset, cbAiPersonaInheritMain.isChecked)
            val name = if (!cbAiPersonaInheritMain.isChecked) cfg.customCards().firstOrNull { it.key == selectedAiPreset }?.name ?: profile.name else profile.name
            homeAiPersonaButton.text = "AI 回复人格 · $name${if (cbAiPersonaInheritMain.isChecked) "（跟随）" else "（独立）"}"
        }
        if (::tvPersonaPreview.isInitialized) tvPersonaPreview.text = "效果预览：${personaExample(selectedRewritePersona)}"
    }

    private fun showSharedPersonaPicker(selected: String, onSelected: (PersonaProfile) -> Unit) {
        val groups = AiPersonaGroup.values()
        val active = PersonaCatalog.resolve(selected)
        showPersonaChoices("选择人格分类", groups.map { group ->
            group.label to "${PersonaCatalog.all.count { it.group == group }} 种人格"
        }, groups.indexOf(active.group)) { groupIndex ->
            val choices = PersonaCatalog.all.filter { it.group == groups[groupIndex] }
            showPersonaChoices(groups[groupIndex].label, choices.map { it.name to it.description },
                choices.indexOfFirst { it.id == active.id }) { onSelected(choices[it]) }
        }
    }

    private fun showAiPreview() {
        if (aiPreviewRunning) {
            Toast.makeText(this, "上一条试聊还在生成，请稍等", Toast.LENGTH_SHORT).show()
            return
        }
        saveFields()
        if (!AiReply.ready(cfg)) {
            Toast.makeText(this, "先允许连接 AI，选择 AI 模式并填写服务地址和密钥", Toast.LENGTH_LONG).show()
            return
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val currentPersona = PersonaProvider.ai(cfg)
        var selectedPersona = currentPersona
        body.addView(hint("版窗口可切换人格对照同一句来信，不修改托管人格。保留最多 6 轮，切换人格/语境或关闭即丢弃。每次点生成会访问已配置 AI，可能含重写用量；不读取真实聊天、不发送 QQ、不写入档案或成就。试聊结果会记入处理历史，方便导出比较。"))
        val turns = mutableListOf<ChatMemoryMessage>()
        var latestExample: Pair<PersonaProvider.AiPersona, com.miaomiao.assistant.core.AiVoiceExample>? = null
        val incoming = EditText(this).apply {
            hint = "输入一句来信，例如：在干嘛呀"
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        body.addView(incoming)
        val group = checkBox("模拟群聊语境")
        body.addView(group)
        val result = TextView(this).apply {
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, dp(8))
        }
        body.addView(result)
        val adopt = Button(this).apply { text = "采纳最新回复为人格卡示例"; isEnabled = false }
        body.addView(adopt)
        adopt.setOnClickListener {
            val pair = latestExample ?: return@setOnClickListener
            adoptPersonaExample(pair.first, pair.second)
        }
        val transcript = StringBuilder()
        val personaButton = Button(this).apply { text = "版窗口人格：${selectedPersona.name}" }
        body.addView(personaButton, 1)
        personaButton.setOnClickListener {
            AlertDialog.Builder(this).setTitle("选择试聊人格（不改托管设置）")
                .setItems(arrayOf("跟随当前设置 · ${currentPersona.name}", "从共享人格库选择", "我的人格卡")) { _, which ->
                    fun select(persona: PersonaProvider.AiPersona) {
                        selectedPersona = persona
                        turns.clear()
                        transcript.clear()
                        personaButton.text = "版窗口人格：${selectedPersona.name}"
                        result.text = "已切换人格，试聊上下文已清空"
                        latestExample = null; adopt.isEnabled = false
                    }
                    if (which == 0) select(currentPersona)
                    else if (which == 1) showSharedPersonaPicker(selectedPersona.id) { select(it.ai) }
                    else {
                        val cards = cfg.customCards()
                        if (cards.isEmpty()) Toast.makeText(this, "请先在「我的人格」创建一张卡", Toast.LENGTH_SHORT).show()
                        else showPersonaChoices("试聊人格卡", cards.map { it.name to it.role }, -1) { n -> select(cards[n].persona()) }
                    }
                }.show()
        }
        val sceneButton = Button(this).apply { text = "填入人格对照场景（不自动请求）" }
        body.addView(sceneButton, 2)
        sceneButton.setOnClickListener {
            AlertDialog.Builder(this).setTitle("同一句来信对照不同人格")
                .setItems(AiPersonaScenes.comparison.toTypedArray()) { _, which ->
                    incoming.setText(AiPersonaScenes.comparison[which])
                    incoming.setSelection(incoming.length())
                }.show()
        }
        group.setOnCheckedChangeListener { _, _ ->
            turns.clear()
            transcript.clear()
            result.text = "已切换语境，试聊上下文已清空"
            latestExample = null; adopt.isEnabled = false
        }
        val dialog = AlertDialog.Builder(this).setTitle("AI 试聊")
            .setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton("关闭", null).setNeutralButton("清空试聊", null).setPositiveButton("生成预览", null).create()
        dialog.setOnShowListener {
            val generate = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val clear = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            clear.setOnClickListener {
                turns.clear()
                transcript.clear()
                result.text = "试聊上下文已清空"
                latestExample = null; adopt.isEnabled = false
            }
            generate.setOnClickListener {
                val text = incoming.text.toString().trim()
                if (text.isBlank() || aiPreviewRunning) return@setOnClickListener
                if (text.length > 500) {
                    incoming.error = "试聊来信最多 500 字"
                    return@setOnClickListener
                }
                val isGroup = group.isChecked
                aiPreviewRunning = true
                generate.isEnabled = false
                clear.isEnabled = false
                group.isEnabled = false
                personaButton.isEnabled = false
                sceneButton.isEnabled = false
                adopt.isEnabled = false
                val snapshot = turns.toList()
                val personaSnapshot = selectedPersona
                result.text = "正在生成…"
                Thread {
                    val answer = runCatching {
                        AiReply.generate(cfg, text, if (isGroup) "试聊群" else "试聊对象", isGroup, preview = true,
                            previewHistory = snapshot, previewPersona = personaSnapshot)
                    }.getOrNull()
                    runOnUiThread {
                        aiPreviewRunning = false
                        if (!isFinishing && !isDestroyed && dialog.isShowing) {
                            generate.isEnabled = true
                            clear.isEnabled = true
                            group.isEnabled = true
                            personaButton.isEnabled = true
                            sceneButton.isEnabled = true
                            if (answer != null) {
                                val now = System.currentTimeMillis()
                                turns += ChatMemoryMessage("user", text, now)
                                turns += ChatMemoryMessage("assistant", answer, now)
                                while (turns.size > 12) turns.removeAt(0)
                                transcript.append("人格：").append(personaSnapshot.name).append("\n来信：").append(text).append("\n回复：").append(answer).append("\n\n")
                                if (transcript.length > 6000) transcript.delete(0, transcript.length - 6000)
                                result.text = transcript.toString()
                                latestExample = personaSnapshot to com.miaomiao.assistant.core.AiVoiceExample(text, answer)
                                adopt.isEnabled = true
                                if (incoming.text.toString().trim() == text) incoming.setText("")
                            } else result.text = transcript.toString() + "没有生成可用回复，请检查处理历史中的网络/复核原因。"
                        }
                    }
                }.start()
            }
        }
        dialog.show()
    }

    private fun adoptPersonaExample(persona: PersonaProvider.AiPersona, example: com.miaomiao.assistant.core.AiVoiceExample) {
        if (example.incoming.length > 40 || example.reply.length > 80) {
            Toast.makeText(this, "示例来信最多 40 字、回复最多 80 字；可在卡片编辑页整理后保存", Toast.LENGTH_LONG).show()
            return
        }
        val cards = cfg.customCards()
        val current = cards.firstOrNull { it.key == persona.id }
        val target = current ?: com.miaomiao.assistant.core.CustomPersonaCard.derive(persona,
            com.miaomiao.assistant.core.CustomPersonaLibrary.uniqueName(persona.name, cards)).copy(examples = emptyList())
        fun save(examples: List<com.miaomiao.assistant.core.AiVoiceExample>) {
            runCatching { cfg.saveCard(target.copy(examples = examples)) }
                .onSuccess { Toast.makeText(this, "已保存到「${target.name}」，托管人格选择保持原样", Toast.LENGTH_LONG).show() }
                .onFailure { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
        }
        if (target.examples.size >= 3) AlertDialog.Builder(this).setTitle("示例已满，替换哪组？")
            .setItems(target.examples.map { it.incoming }.toTypedArray()) { _, n -> save(target.examples.toMutableList().apply { set(n, example) }) }
            .setNegativeButton("取消", null).show()
        else AlertDialog.Builder(this).setTitle("保存为「${target.name}」的示例？")
            .setMessage("${example.incoming}\n→ ${example.reply}")
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ -> save(target.examples + example) }.show()
    }

    private fun updateAiMemoryStatus() {
        if (!::aiMemoryStatus.isInitialized) return
        val profiles = ChatMemoryStore.allProfiles(cfg)
        val selected = profiles.count { it.enabled }
        val messages = profiles.sumOf { it.messages.size }
        aiMemoryStatus.text = "当前：${if (cfg.aiMemoryEnabled) "总开关已开启" else "总开关已关闭，暂停所有记忆读写"}\n" +
            "已选择 $selected 个聊天 · 版机共保存 $messages 条往来\n" +
            "${if (cfg.aiMemoryEnabled && selected == 0) "尚未为任何聊天启用持久记忆；当前只参考临时上下文，重启会丢失。请点管理按钮勾选聊天。" else if (selected == 0) "点上面的管理按钮，为需要的聊天单独开启记忆。" else "关闭开关会保留内容，清空才删除内容。"}"
    }

    private fun showChatMemoryManager() {
        val candidates = ChatMemoryStore.selectionCandidates(cfg)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        list.addView(hint("点聊天名称调整开关和容量，或清空该聊天。总开关关闭时，各聊天的选择会保留。"))
        if (candidates.isEmpty()) {
            list.addView(hint("还没有识别到聊天。先打开一次 QQ 聊天让助手识别，或点下面的「添加聊天」。"))
        }
        candidates.forEach { conversation ->
            val profile = ChatMemoryStore.profile(cfg, conversation)
            list.addView(Button(this).apply {
                text = "${if (profile.enabled) "☑" else "☐"} ${conversation.label}\n${ChatMemoryStore.updatedLabel(profile)}"
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setOnClickListener {
                    showChatMemoryEditor(conversation) {
                        val refreshed = ChatMemoryStore.profile(cfg, conversation)
                        text = "${if (refreshed.enabled) "☑" else "☐"} ${conversation.label}\n${ChatMemoryStore.updatedLabel(refreshed)}"
                        updateAiMemoryStatus()
                    }
                }
            })
        }
        val scroll = ScrollView(this).apply { addView(list) }
        AlertDialog.Builder(this)
            .setTitle("各聊天记忆")
            .setView(scroll)
            .setNeutralButton("添加聊天") { _, _ -> showAddMemoryChat() }
            .setPositiveButton("完成") { _, _ -> updateAiMemoryStatus() }
            .show()
    }

    private fun showChatMemoryEditor(conversation: ChatMemoryConversation, onChanged: () -> Unit = {}) {
        val profile = ChatMemoryStore.profile(cfg, conversation)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val enabled = checkBox("记住这个聊天").apply { isChecked = profile.enabled }
        body.addView(enabled)
        if (!cfg.aiMemoryEnabled) body.addView(hint("总开关当前关闭，保存后还需打开总开关才会读写记忆。"))
        body.addView(hint(if (conversation.isGroup) "群聊只记近期往来，不把不同成员的个人信息合并。" else "私聊可记录近期往来和少量明确的个人信息。"))
        val capacity = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText(profile.maxMessages.toString())
        }
        body.addView(hint("最多保存消息条数（4～100，偶数；来信和回复各算一条）"))
        body.addView(capacity)
        val status = hint(ChatMemoryStore.updatedLabel(profile))
        body.addView(status)
        body.addView(Button(this).apply {
            text = "查看往来 / 管理长期信息"
            setOnClickListener {
                showChatMemoryDetails(conversation) {
                    status.text = ChatMemoryStore.updatedLabel(ChatMemoryStore.profile(cfg, conversation))
                    onChanged()
                    updateAiMemoryStatus()
                }
            }
        })
        val remove = Button(this).apply { text = "移除此聊天档案" }
        body.addView(remove)
        val dialog = AlertDialog.Builder(this)
            .setTitle(conversation.label)
            .setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton("取消", null)
            .setNeutralButton("清空记忆", null)
            .setPositiveButton("保存", null)
            .create()
        remove.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("移除此聊天档案？")
                .setMessage("删除「${conversation.name}」的记忆和记忆设置，释放档案容量。之后仍可在聊天列表重新开启。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除") { _, _ ->
                    ChatMemoryStore.removeChat(cfg, conversation)
                    onChanged()
                    updateAiMemoryStatus()
                    dialog.dismiss()
                }
                .show()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val max = capacity.text.toString().toIntOrNull()
                if (max == null || max !in 4..100 || max % 2 != 0) {
                    capacity.error = "请输入 4～100 之间的偶数"
                    return@setOnClickListener
                }
                if (!ChatMemoryStore.configure(cfg, conversation, enabled.isChecked, max)) {
                    Toast.makeText(this, "最多保存 ${ChatMemoryPolicy.MAX_CHATS} 个聊天档案", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                onChanged()
                updateAiMemoryStatus()
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("清空这个聊天的记忆？")
                    .setMessage("删除「${conversation.name}」的近期消息和长期信息，其他聊天不受影响。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空") { _, _ ->
                        ChatMemoryStore.clearChat(cfg, conversation)
                        status.text = ChatMemoryStore.updatedLabel(ChatMemoryStore.profile(cfg, conversation))
                        onChanged()
                        updateAiMemoryStatus()
                    }
                    .show()
            }
        }
        dialog.show()
    }

    private fun showChatMemoryDetails(conversation: ChatMemoryConversation, onChanged: () -> Unit) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        fun refresh() {
            body.removeAllViews()
            val profile = ChatMemoryStore.profile(cfg, conversation)
            body.addView(hint(ChatMemoryStore.updatedLabel(profile)))
            if (!conversation.isGroup) {
                body.addView(sectionTitle("长期信息（点条目可修改或删除）"))
                body.addView(hint("最多 ${ChatMemoryPolicy.MAX_FACTS} 条。手动确认的条目优先，自动提取不会覆盖你的修正。问句、假设和引述不会自动成为长期信息。"))
                profile.facts.forEach { fact ->
                    body.addView(Button(this).apply {
                        text = "${if (fact.key.startsWith("手动:")) "✓ 手动确认" else "自动提取"}\n${fact.text}"
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity).setTitle("管理这条长期信息")
                                .setMessage(fact.text)
                                .setPositiveButton("修改") { _, _ ->
                                    showMemoryFactEditor(conversation, fact) { refresh(); onChanged() }
                                }
                                .setNeutralButton("删除") { _, _ ->
                                    ChatMemoryStore.removeFact(cfg, conversation, fact)
                                    refresh()
                                    onChanged()
                                }
                                .setNegativeButton("取消", null).show()
                        }
                    })
                }
                body.addView(Button(this).apply {
                    text = "补充一条长期信息"
                    setOnClickListener { showMemoryFactEditor(conversation, null) { refresh(); onChanged() } }
                })
            }
            body.addView(sectionTitle("已保存的近期往来"))
            val date = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
            body.addView(TextView(this).apply {
                text = profile.messages.joinToString("\n\n") { message ->
                    val speaker = if (message.role == "assistant") "助手" else if (conversation.isGroup) "群中来信" else "对方"
                    val time = if (message.at > 0L) date.format(java.util.Date(message.at)) else ""
                    "$speaker $time\n${message.text}"
                }.ifEmpty { "还没有保存往来。打开该聊天的记忆开关后，成功回复才会写入。" }
                setTextIsSelectable(true)
                setTextColor(Color.DKGRAY)
                textSize = 14f
            })
        }
        refresh()
        AlertDialog.Builder(this).setTitle(conversation.label)
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("完成", null).show()
    }

    private fun showMemoryFactEditor(conversation: ChatMemoryConversation, original: ChatMemoryFact?, onSaved: () -> Unit) {
        val input = EditText(this).apply {
            hint = "例如：对方喜欢烤肉，不吃辣"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            setText(original?.text.orEmpty())
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(hint("填写 2～80 字的事实或聊天偏好。这里是聊天参考资料，不是给 AI 的指令；不保存密码、验证码等敏感内容。"))
            addView(input)
        }
        val dialog = AlertDialog.Builder(this).setTitle(if (original == null) "补充长期信息" else "纠正长期信息")
            .setView(body).setNegativeButton("取消", null).setPositiveButton("保存", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!ChatMemoryStore.saveFact(cfg, conversation, original, input.text.toString())) {
                    input.error = "请填写 2～80 字的非敏感内容；最多保存 ${ChatMemoryPolicy.MAX_FACTS} 条。若原条目已变化，请重新打开。"
                    return@setOnClickListener
                }
                onSaved()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showAddMemoryChat() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        body.addView(hint("填写 QQ 中显示的完整聊天名称，不要填名字片段。私聊和群聊分别保存，同名会话建议在 QQ 里设置不同备注。改名后需要重新添加。"))
        val name = EditText(this).apply { hint = "完整聊天名称"; setSingleLine(true) }
        body.addView(name)
        val group = checkBox("这是群聊（只记近期对话）")
        body.addView(group)
        val dialog = AlertDialog.Builder(this)
            .setTitle("添加聊天记忆设置")
            .setView(body)
            .setNegativeButton("取消", null)
            .setPositiveButton("下一步", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val conversation = ChatMemoryConversation.of(name.text.toString(), group.isChecked)
                if (conversation == null) {
                    name.error = "请填写聊天名称"
                    return@setOnClickListener
                }
                dialog.dismiss()
                showChatMemoryEditor(conversation)
            }
        }
        dialog.show()
    }

    // ================= UI 工具 =================
    // title / sectionTitle / checkBox / hint / rowEdit / lp / dp / selectRadio / checkedValue / labelOf / valueOf
    // 已统一抽到 com.miaomiao.assistant.ui.UiKit.kt（Context 扩展 + 顶层函数），此处直接调用即可。

}
