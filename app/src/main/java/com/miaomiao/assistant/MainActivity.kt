package com.miaomiao.assistant

import com.miaomiao.assistant.core.BasicAssistantTutorial

import com.miaomiao.assistant.ui.AppTheme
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
import com.miaomiao.assistant.config.ModeLists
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
import com.miaomiao.assistant.core.GroupReplyPolicy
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
import com.miaomiao.assistant.ui.BasicSettingsPage
import com.miaomiao.assistant.ui.infoText
import com.miaomiao.assistant.ui.SettingsPageStyle
import com.miaomiao.assistant.ui.HomeDashboard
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
    private val localUpdateInstaller = LocalUpdateInstaller(this)

    internal lateinit var cfg: AppConfig

    private lateinit var statusText: TextView
    private lateinit var startupSummaryText: TextView
    private lateinit var aiUsageCard: com.miaomiao.assistant.ui.AiUsagePanel.Card
    private lateinit var statusDetailsText: TextView
    private lateinit var tvPersonaPreview: TextView

    private lateinit var rewritePersonaButton: Button
    private lateinit var homeAiPersonaButton: Button
    private var selectedRewritePersona = "猫娘"
    private lateinit var rewriteStyleButton: Button
    // COMMON-BEGIN: ui.tsundere-field
    private lateinit var aiBanterGroup: RadioGroup
    private lateinit var cbAiTsundere: CheckBox
    private lateinit var tsundereHint: TextView
    private lateinit var aiBigfishVoiceGroup: RadioGroup
    private lateinit var bigfishVoiceBox: LinearLayout
    // COMMON-END: ui.tsundere-field
    // COMMON-BEGIN: ui.budget-warning-field
    private var refreshAiBudgetWarning: () -> Unit = {}
    private lateinit var aiBudgetWarningHost: LinearLayout
    // COMMON-END: ui.budget-warning-field
    private lateinit var cbRewrite: CheckBox
    private lateinit var cbSuffix: CheckBox
    private lateinit var cbEmoji: CheckBox
    private lateinit var cbPhrase: CheckBox

    private lateinit var modeGroup: RadioGroup
    private lateinit var cbNight: CheckBox
    private lateinit var etNightStart: EditText
    private lateinit var etNightEnd: EditText
    private lateinit var cbSilent: CheckBox

    private lateinit var cbAutoReply: CheckBox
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
    // COMMON-BEGIN: ui.group-fields
    private lateinit var aiGroupParticipationGroup: RadioGroup
    private lateinit var cbGroupFollow: CheckBox
    private lateinit var cbGroupInterject: CheckBox
    private lateinit var etGroupAliases: EditText
    private lateinit var etGroupIgnoredSenders: EditText
    private lateinit var etGroupBusySpeakers: EditText
    private lateinit var etGroupBusyMessages: EditText
    private lateinit var etGroupBusyWindow: EditText
    // COMMON-END: ui.group-fields
    private lateinit var aiGroupModeGroup: RadioGroup
    private lateinit var cbAiPrivateOnly: CheckBox
    private lateinit var cbAiFallback: CheckBox
    private lateinit var cbAiGroupWhitelistOnly: CheckBox
    private val listFields = mutableMapOf<Pair<Boolean, Int>, Pair<CheckBox, CheckBox>>()

    private fun listRow(group: Boolean, mode: Int, label: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val white = checkBox("白名单").apply { contentDescription = "$label 遵循白名单" }
        val black = checkBox("黑名单").apply { contentDescription = "$label 遵循黑名单" }
        addView(TextView(context).apply { text = label }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(white)
        addView(black)
        listFields[group to mode] = white to black
    }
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
    private var selectedAiPreset = "bigfish"
    private var aiPreviewRunning = false
    private lateinit var aiPersonaStatus: TextView
    private lateinit var etMyNickname: EditText
    private lateinit var tvShizuku: TextView

    /** 权限自检：名字 + 判断函数 + 显示结果的 TextView（onResume 刷新） */
    private val permChecks = mutableListOf<Triple<String, () -> Boolean, TextView>>()
    private lateinit var scopeGroup: RadioGroup
    private lateinit var etCooldown: EditText
    private lateinit var cbReplyVariety: CheckBox
    private lateinit var cbMultiReply: CheckBox
    private lateinit var cbFallback: CheckBox
    private lateinit var cbReplyNonTextPrivate: CheckBox
    private lateinit var cbReplyStickers: CheckBox
    private lateinit var etFallback: EditText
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
    private lateinit var basicSettingsControls: BasicSettingsPage.Controls
    private lateinit var cbMischief: CheckBox
    private lateinit var cbAchievementToast: CheckBox
    private lateinit var cbHiddenAchievementHints: CheckBox

    /** 0 首页，1..10 功能，11..17 回复详情，19 基础设置。保留原页面编号。 */
    private lateinit var pageHost: LinearLayout
    private lateinit var btnBack: Button
    private lateinit var scrollRoot: ScrollView
    private val pageViews = LinkedHashMap<Int, View>()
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
        com.miaomiao.assistant.ui.AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        localUpdateInstaller.restore(savedInstanceState)
        HistoryLog.init(this)
        com.miaomiao.assistant.service.SessionRecovery.init(this)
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
        savedInstanceState?.let { state ->
            val page = state.getInt("ui_page", 0)
            if (page in 0..BasicSettingsPage.PAGE_INDEX) showPage(page)
            scrollRoot.post { scrollRoot.scrollTo(0, state.getInt("ui_scroll", 0)) }
        }
        if (savedInstanceState == null) when (intent.getStringExtra("open_page")) {
            "about" -> { showPage(9); pendingLauncherEntry = true }
            "settings" -> showPage(1)
            "achievements" -> showPage(8)
        }
        pendingShortcutToggle = savedInstanceState == null && intent.getStringExtra("open_action") == "toggle"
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_ai_usage",false)) {
            intent.removeExtra("open_ai_usage")
            com.miaomiao.assistant.ui.AiUsagePanel.show(this,cfg, { if (::aiUsageCard.isInitialized) aiUsageCard.refresh() }, { showPage(16) })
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
        if (intent.getBooleanExtra("open_ai_usage",false)) {
            intent.removeExtra("open_ai_usage")
            statusText.post { com.miaomiao.assistant.ui.AiUsagePanel.show(this,cfg, { if (::aiUsageCard.isInitialized) aiUsageCard.refresh() }, { showPage(16) }) }
        }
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        localUpdateInstaller.handleResult(requestCode, resultCode, data)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        localUpdateInstaller.save(outState)
        outState.putInt("ui_page", currentPage)
        outState.putInt("ui_scroll", scrollRoot.scrollY)
        super.onSaveInstanceState(outState)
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
        // 子设置先返回所属设置页，再返回首页。
        if (currentPage != 0) {
            goBack()
        } else {
            super.onBackPressed()
        }
    }

    // ================= 界面构建 =================

    private fun buildUi() {
    // COMMON-BEGIN: ui.budget-warning-host
        aiBudgetWarningHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            visibility = View.GONE
        }
    // COMMON-END: ui.budget-warning-host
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
        SettingsPageStyle.controls(btnBack)
        root.addView(btnBack, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })

        pageHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(pageHost)

        fun addPage(index: Int, v: View) {
            if (pageViews.isNotEmpty() && v is LinearLayout) SettingsPageStyle.page(v)
            v.visibility = View.GONE
            pageHost.addView(v)
            check(pageViews.put(index, v) == null) { "Duplicate page index: $index" }
        }
        addPage(0, buildHomePage())
        addPage(1, buildPersonaPage())
        addPage(2, buildTriggerPage())
        addPage(3, buildAutoReplyPage())
        addPage(4, buildFakeScreenPage())
        addPage(5, buildGuardPage())
        addPage(6, buildToolsPage())
        addPage(7, buildSupportPage())
        addPage(8, buildAchievementPage())
        addPage(9, buildAboutPage())
        addPage(10, buildTutorialPage())
        for (index in 11..17) addPage(index, requireNotNull(replyDetailPages[index]))
        addPage(BasicSettingsPage.PAGE_INDEX, buildBasicSettingsPage())

        scrollRoot = ScrollView(this).apply { addView(root) }
    // COMMON-BEGIN: ui.budget-warning-layout
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(aiBudgetWarningHost, LinearLayout.LayoutParams(-1, -2))
            addView(scrollRoot, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(screen)
    // COMMON-END: ui.budget-warning-layout

        showPage(0)
        loadFields()
        updateStatus()
    }

    // ---------- 首页仪表盘 ----------
    private fun buildHomePage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dashboard = HomeDashboard(this)
        p.addView(dashboard.header())
        val overview = dashboard.statusCard()
        statusText = overview.status
        startupSummaryText = overview.summary
        statusDetailsText = overview.details
        btnSleep = dashboard.button("▶ 一键启动", primary = true) { toggleAssistant() }
        overview.view.addView(btnSleep, overview.view.indexOfChild(startupSummaryText) + 1)
        updateSleepButton()
    // COMMON-BEGIN: ui.mode-shortcut
        overview.view.addView(dashboard.button("切换回复方式（配置保留）") {
            val modes = intArrayOf(4, 1, 5)
            AlertDialog.Builder(this).setTitle("当前：${com.miaomiao.assistant.core.ReplyModePolicy.label(cfg.replyMode)}")
                .setItems(arrayOf("AI 自动回复", "规则+改写", "全部关闭")) { _, index ->
                    saveFields()
                    com.miaomiao.assistant.ui.ReplyModeControls.switchTo(this, modes[index])
                    loadFields()
                    updateStatus()
                }.show()
        })
        overview.view.addView(dashboard.button("群聊回复检查与设置") {
            saveFields()
            showPage(13)
        })
    // COMMON-END: ui.mode-shortcut
        overview.view.addView(dashboard.note("自动回复期间，你可以自由操作手机屏幕喵；静置几秒本应用就会自动接管喵，也就可以做到AI回一句你回一句喵，傻傻的群友分不清你是真AI还是假AI喵。"))
        p.addView(overview.view)
        aiUsageCard = com.miaomiao.assistant.ui.AiUsagePanel.card(this,cfg) { showPage(16) }
        p.addView(aiUsageCard.view)

        val gettingStarted = dashboard.card()
        gettingStarted.addView(dashboard.actionRow(
            dashboard.button("① 开启无障碍") { openAccessibilitySettings() },
            dashboard.button("📖 新手指南") { tutorialDialog() }
        ))
        p.addView(gettingStarted)

        val permissions = dashboard.card("权限检查（必须开无障碍喵）")
        fun addPerm(name: String, check: () -> Boolean, actionLabel: String, action: () -> Unit) {
            val (row, status) = dashboard.permissionRow(name, actionLabel, action)
            permissions.addView(row)
            permChecks.add(Triple(name, check, status))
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
        permissions.addView(dashboard.button("🪄 Shizuku 使用教程") {
            startActivity(Intent(this@MainActivity, ShizukuGuideActivity::class.java))
        })
        permissions.addView(dashboard.note("🛡 将本应用加入电池白名单，并在最近任务里锁定，可减少无障碍或通知服务被系统清理的情况。"))
        p.addView(permissions)

        val controls = dashboard.card("快捷开关")
        btnEmergency = dashboard.button("紧急停止") {
            cfg.emergencyStop = !cfg.emergencyStop
            QQAccessibilityService.instance?.refreshRewriteControls()
            updateStatus()
            Toast.makeText(this@MainActivity, if (cfg.emergencyStop) "已紧急停止" else "已恢复", Toast.LENGTH_SHORT).show()
        }
        controls.addView(btnEmergency)
        controls.addView(dashboard.actionRow(
            dashboard.button("🔍 一键检查") { diagnoseDialog() },
            dashboard.button("📜 处理历史") { historyDialog() }
        ))
        p.addView(controls)

        val features = dashboard.card("功能设置喵").apply {
            (getChildAt(0) as? TextView)?.gravity = Gravity.CENTER
        }
        features.addView(dashboard.button("‹  🐾 AI 对话喵  ›") {
            saveFields()
            startActivity(Intent(this@MainActivity, DirectChatActivity::class.java))
        })
        features.addView(homeNavButton("🐱 人设与改写喵", 1))
        features.addView(homeNavButton("⚙️ 触发方式喵", 2))
        features.addView(homeNavButton("💬 自动回复喵", 3))
        features.addView(homeNavButton("📖 使用教程喵", 10))
        features.addView(homeNavButton("🏆 成就墙喵", 8))
        features.addView(homeNavButton("🎁 赞赏与支持喵", 7))
        features.addView(homeNavButton("⚙️ 基础设置喵", BasicSettingsPage.PAGE_INDEX))
        p.addView(features)
        return p
    }

    // COMMON-BEGIN: ui.basic-settings
    private fun buildBasicSettingsPage(): View {
        basicSettingsControls = BasicSettingsPage.build(this)
        basicSettingsControls.view.apply {
            addView(homeNavButton("🧰 工具与数据喵", 6))
            addView(HomeDashboard(this@MainActivity).card("休息、声音与宠物喵").apply {
                addView(homeNavButton("🌙 假息屏与 Shizuku 喵", 4))
                addView(homeNavButton("🛡 防打扰喵", 5))
                addView(com.miaomiao.assistant.ui.DisturbanceAudioCard.build(this@MainActivity))
                addView(HomeDashboard(this@MainActivity).button("🐋 大肥鱼宠物 · 启动与设置") {
                    saveFields()
                    startActivity(Intent(this@MainActivity, com.miaomiao.assistant.pet.PetActivity::class.java))
                })
                addView(hint("宠物独立运行，支持点击、拖动、睡觉和动作点播；来源与形象授权见宠物设置。"))
            })
        }
        cbFloating = basicSettingsControls.floating
        cbMischief = basicSettingsControls.mischief
        cbAchievementToast = basicSettingsControls.achievementToast
        cbHiddenAchievementHints = basicSettingsControls.hiddenHints
        cbDebugLogs = basicSettingsControls.debugLogs
        return basicSettingsControls.view
    }

    // COMMON-END: ui.basic-settings
    private fun buildAchievementPage(): View {
        achievementPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        renderAchievementPage()
        return achievementPage
    }

    private fun buildAboutPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(title("老大不要卸载我喵 🐾"))
        p.addView(hint("卸载后，本机保存的设置和成就记录也会一起清除。"))
        p.addView(Button(this).apply {
            text = "💾 先导出设置备份"
            isAllCaps = false
            setOnClickListener { exportToFile() }
        })
        p.addView(sectionTitle("隐私与联网"))
        p.addView(hint("除非你主动启用 AI 并填写服务地址，本应用不会联网发送消息内容；成就只保存在本机。"))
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
        p.addView(hint("老大不要卸载我喵 🐾（卸载后本地设置会一起清掉）"))
        return p
    }

    private fun buildTutorialPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle(BasicAssistantTutorial.TITLE))
        p.addView(infoText(BasicAssistantTutorial.INTRO))
        p.addView(hint(BasicAssistantTutorial.PAGE_HINT))
        BasicAssistantTutorial.sections.forEach { section ->
            p.addView(sectionTitle(section.title))
            p.addView(infoText(section.body))
        }
        p.addView(Button(this).apply {
            text = "返回首页喵"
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
        val individualStats = AchievementTracker.individualStats(cfg)
        val inputs = AchievementInputs(
            customKaomojiCount = cfg.customEmojis.size,
            replyRulesCount = AchievementCatalog.customReplyRuleCount(cfg.replyRules),
            whitelistGroups = cfg.aiGroupWhitelist.size,
            aiConfigured = com.miaomiao.assistant.core.AiReply.ready(cfg),
            permissionsReady = achievementPermissionsReady()
        )
        achievementPage.addView(sectionTitle("🏆 成就墙喵"))
        achievementPage.addView(infoText("已点亮 ${unlocked.size} / ${AchievementCatalog.TOTAL_COUNT}　隐藏成就 ${unlocked.keys.count { id -> AchievementCatalog.all.firstOrNull { it.id == id }?.hidden == true }} / ${AchievementCatalog.HIDDEN_COUNT}"))
        if (unlocked.size >= AchievementCatalog.TOTAL_COUNT) {
            achievementPage.addView(infoText("全部点亮，这面墙是你的了喵 🏮"))
        }

        AchievementGroup.values().forEach { group ->
            achievementPage.addView(sectionTitle(group.title))
            AchievementCatalog.all.filter { it.group == group }.forEach { achievement ->
                val earnedAt = unlocked[achievement.id]
                val progress = AchievementCatalog.progress(achievement.id, individualStats[achievement.id] ?: stats, inputs, unlocked.size)
                achievementPage.addView(achievementRow(achievement, earnedAt, progress))
            }
        }
        achievementPage.addView(hint("成就只记在这台手机上，不联网、不排名，也不会解锁任何特权。"))
        achievementPage.addView(Button(this).apply {
            text = "重置成就记录"
            isAllCaps = false
            setOnClickListener { confirmResetAchievements() }
        })
        SettingsPageStyle.page(achievementPage)
    }

    private fun achievementRow(
        achievement: Achievement,
        earnedAt: Long?,
        progress: AchievementProgress
    ): LinearLayout {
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
            val current = progress.current.coerceAtMost(progress.target)
            "🔒 ${achievement.name}\n${achievement.condition}\n$current/${progress.target}"
        }
        val description = TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(AppTheme.color(if (earned) "#4A3B32" else "#7D716B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(AppTheme.color(if (earned) "#FFFFE8C2" else "#FFF1ECE8"))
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
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(description, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(this@MainActivity).apply {
                text = "重置"
                isAllCaps = false
                setOnClickListener { confirmResetAchievement(achievement) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
        }
    }

    private fun confirmResetAchievement(achievement: Achievement) {
        val displayName = if (achievement.hidden && achievement.id !in AchievementTracker.unlocked(cfg))
            "隐藏成就" else achievement.name
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
            .setTitle("重置「$displayName」？")
            .setMessage("只重置这一条的点亮记录和单独进度，其他成就及累计总统计保留。权限、名单等取决于当前条件的成就，条件仍满足时会再次点亮。")
            .setPositiveButton("重置") { _, _ ->
                val reset = AchievementTracker.reset(cfg, achievement.id)
                renderAchievementPage()
                Toast.makeText(this, if (reset) "这条成就已重置" else "成就数据无法读取，未修改记录", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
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
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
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
    // COMMON-BEGIN: ui.support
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
        p.addView(com.miaomiao.assistant.ui.UiAnnotations.content(TextView(this).apply {
            autoLinkMask = android.text.util.Linkify.WEB_URLS
            text = getString(R.string.support_open_source_note)
            textSize = 15f
            setTextColor(AppTheme.color("#4A3B32"))
            setLinkTextColor(AppTheme.color("#A9472A"))
            setLineSpacing(dp(5).toFloat(), 1f)
            setPadding(0, dp(8), 0, dp(8))
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
        }))
        p.addView(TextView(this).apply {
            text = "🐱 真的投喂了 ¥10 以上的巨额喵？那你加群随便来骚扰作者喵 会回复你的喵"
            setTextColor(AppTheme.color("#4A3B32"))
            setPadding(0, dp(4), 0, dp(4))
        })
        p.addView(hint("核心功能永久免费，赞赏只是投喂，不影响任何功能。本应用不销售、不出售授权、不以宠物功能收费；赞赏不换取任何宠物相关权益。"))
        p.addView(com.miaomiao.assistant.ui.AuthorStorySection.build(this))
        p.addView(HomeDashboard(this).versionFooter())
        return p
    }

    // COMMON-END: ui.support
    // ---------- 页1：人设与改写 ----------
    private fun buildPersonaPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("人格与消息改写喵"))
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
        p.addView(hint("两个槽位共用人格库喵。改写人格管手动改写和规则，AI 人格管生成喵；也能让 AI 跟随改写喵。没内置词表的人格，用自定义方案补喵。"))
        tvPersonaPreview = infoText("效果预览：${personaExample(cfg.personaName)}")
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
        p.addView(hint("替换规则、句末语气词、颜文字和小剧场都收进「自定义改写方案」。可以存多套，随时切换喵。"))
        p.addView(Button(this).apply {
            text = "🧪 测试改写"
            setOnClickListener { testDialog() }
        })
        return p
    }

    // ---------- 页2：触发方式 ----------
    private fun buildTriggerPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("触发方式喵"))
        modeGroup = RadioGroup(this)
        listOf(
            "自动改写" to AppConfig.MODE_PUNCTUATION,
            "发送时改写" to AppConfig.MODE_SEND
        ).forEach { (label, value) ->
            modeGroup.addView(RadioButton(this).apply {
                text = label
                tag = value
                id = View.generateViewId()
                if (value == AppConfig.MODE_SEND) setOnClickListener {
                    if (com.miaomiao.assistant.core.ReplyModePolicy.allowsSendRewrite(cfg.replyMode) &&
                        !FloatingWindow.canShow(this@MainActivity)) {
                        FloatingWindow.openSettings(this@MainActivity)
                    }
                }
            })
        }
        p.addView(modeGroup)
        p.addView(hint(
            "· 自动改写：打完字停一下，输入框自动变成当前人设，直接点发送喵。\n" +
                "· 发送时改写：照常打字，点发送那一下才替换，需要悬浮窗喵。"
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
        autoReplyOverview = infoText("")
        p.addView(autoReplyOverview)
        fun detail(index: Int, name: String, description: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title(name))
            addView(hint(description))
            replyDetailPages[index] = this
        }
        val executionPage = detail(11, "执行与后台喵", "回复如何送出、后台消息记录与可选彩蛋。触发方式在首页的「触发方式」中设置。")
        val rulesPage = detail(12, "会话范围与回复规则喵", "规则决定说什么；范围限制决定哪些聊天可以回复。AI 的群聊方式与名单另见「群聊与名单」。")
        val groupsPage = detail(13, "群聊与名单喵", "把 AI 和规则的群聊策略放在一起：先选择群聊方式，再配置名单和 @ 识别。")
        val ratePage = detail(14, "等待、限频与失败处理喵", "集中管理等待时间、次数限制、失败后暂停和备用话术开关。")
        val memoryPage = detail(15, "聊天记忆喵", "临时上下文与跨重启记忆；按聊天选择是否保存。")
        val servicePage = detail(16, "AI 服务与思考喵", "填写服务、模型和密钥；选择是否请求思考。不会自动更换你填写的模型。")
        val personaPage = detail(17, "AI 人格、长度与试聊喵", "选择继承或独立人格，调整表达长度，在试聊窗口里比较效果。")
        p = executionPage
        p.addView(sectionTitle("执行方式"))
        replyChannelGroup = RadioGroup(this)
        listOf("留在当前聊天里回复" to "inplace", "帮你在 QQ 里跳到那个会话再回复" to "jump").forEach { (label, value) ->
            replyChannelGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(replyChannelGroup)
        p.addView(hint("你正开着某个聊天时，只能在那个聊天里回；后台扫到的未读会话和 QQ 通知来的消息，助手会自己跳到对应会话去回。"))
        p.addView(checkBox("有新消息时在悬浮球上提示（QQ 不在前面时球上会亮「回」，点一下跳回那个会话）").also { cbBackgroundBadge = it })
        p.addView(hint("处理历史默认记录收到和发出的消息；需要排查页面、规则或 AI 问题时，在基础设置开启「记录详细日志」。"))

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
        p.addView(com.miaomiao.assistant.ui.UiAnnotations.label(TextView(this).apply {
            text = "群聊中的回复规则策略"
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(8), 0, 0)
        }))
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
        p.addView(hint("跟随名单时，规则与备用话术遵守群黑名单和独立的规则白名单开关。选「不限制」仍受当前回复模式的通用名单约束。"))
        ratePage.addView(sectionTitle("回复间隔"))
        ratePage.addView(rowEdit("同一会话两次回复的间隔（秒）", "默认 3 秒；同一批未读合并处理，新来信继续检查", 1) { etCooldown = it })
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
    // COMMON-BEGIN: ui.reply-modes
        aiModeGroup = RadioGroup(this)
        listOf("AI 自动回复（只用 AI，失败不回落）" to 4, "规则+改写（不联网）" to 1, "全部关闭（保留配置）" to 5,
            "兼容：仅规则（原模式 0）" to 0, "兼容：规则优先" to 2, "兼容：AI 优先，失败用规则" to 3).forEach { (label, value) ->
            aiModeGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        val advancedModes = (0 until aiModeGroup.childCount).map { aiModeGroup.getChildAt(it) }.filter { (it.tag as? Int) in listOf(0, 2, 3) }
        advancedModes.forEach { it.visibility = if (cfg.replyMode in 0..3 && cfg.replyMode != 1) View.VISIBLE else View.GONE }
        p.addView(aiModeGroup)
        p.addView(sectionTitle("各模式遵循的通用名单"))
        p.addView(hint("名单内容在安全设置中共用。取消勾选只对该模式生效，可能扩大回复范围；群聊另有群名单。"))
        val legacyRows = mutableListOf<View>()
        for (mode in ModeLists.replyModes) {
            val label = if (mode == 0) "仅规则（兼容）" else com.miaomiao.assistant.core.ReplyModePolicy.label(mode)
            val row = listRow(false, mode, label)
            advancedModes.firstOrNull { it.tag == mode }?.let { row.visibility = it.visibility; legacyRows.add(row) }
            p.addView(row)
        }
        p.addView(Button(this).apply {
            text = "高级：显示／隐藏旧回复模式"
            setOnClickListener { (advancedModes + legacyRows).forEach { it.visibility = if (it.visibility == View.VISIBLE) View.GONE else View.VISIBLE } }
        })
        aiModeGroup.setOnCheckedChangeListener { _, _ ->
            refreshAutoReplyOverview()
            refreshModeFields()
        }
        cbAllowNetwork.setOnCheckedChangeListener { _, _ -> refreshAutoReplyOverview() }
        p.addView(hint("AI 自动回复只用 AI：规则和备用话术都不参与发送；请求失败、预算不足或服务不可用时本条不回。规则+改写不联网；全部关闭暂停自动回复与消息改写，原配置保留。旧模式可在高级选项中继续使用。\n不管选哪个模式，回复前都会先检查安全项：敏感词、该模式勾选的名单、回复范围、间隔和次数上限。\n规则优先：先看有没有匹配上的回复规则，没有才问 AI。\nAI 优先：先问 AI，AI 用不了或请求失败时，改用匹配上的回复规则。\n回复规则决定「说什么」，安全项决定「能不能回」，两者各管各的。"))
    // COMMON-END: ui.reply-modes
        groupsPage.addView(checkBox("会话类型未知时暂缓 AI（默认开；已确认群聊按下方设置）").also { cbAiPrivateOnly = it })
        p = groupsPage
    // COMMON-BEGIN: ui.group-mode
        p.addView(sectionTitle("AI 群聊（默认不参与）"))
        aiGroupModeGroup = RadioGroup(this)
        listOf("关闭 AI 群聊" to 0, "只回复 @ 我的消息" to 1, "自由陪聊（按下方名单和参与策略）" to 2,
            "无限制：所有群普通文字都可回复（不要求 @）" to GroupReplyPolicy.UNRESTRICTED).forEach { (label, value) ->
            aiGroupModeGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(aiGroupModeGroup)
        aiGroupModeGroup.setOnCheckedChangeListener { _, _ ->
            val unrestricted = (aiGroupModeGroup.findViewById<RadioButton>(aiGroupModeGroup.checkedRadioButtonId)?.tag as? Int) == GroupReplyPolicy.UNRESTRICTED
            if (unrestricted && ::cbAiPrivateOnly.isInitialized) cbAiPrivateOnly.isChecked = false
        }
        p.addView(hint("无限制只放开参与策略，默认不要求群白名单。所选名单、回复范围、费用预算和发送限频仍生效。"))
    // COMMON-END: ui.group-mode
    // COMMON-BEGIN: ui.group-participation
        p.addView(sectionTitle("群聊参与策略"))
        aiGroupParticipationGroup = RadioGroup(this)
        listOf("保守：只回 @ 和明确点名" to 0, "标准：优先 @，可跟队形、偶尔插话（默认）" to 1,
            "积极：普通消息也接话" to 2).forEach { (label, value) ->
            aiGroupParticipationGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        p.addView(aiGroupParticipationGroup)
        p.addView(hint("@ 定位提示：请在本页下方「自己的 QQ 昵称」填写本账号完整 QQ 昵称；群名片不同可用原生定位确认。不填昵称且原生入口不可用时，短预览或媒体 @ 可能无法定位；不会猜测并回复其他人的消息。"))
        p.addView(sectionTitle("群里怎么叫我（可选，最多三条，每行一个）"))
        etGroupAliases = EditText(this).apply { hint = "例：肥鱼鱼\n小鲸鱼"; minLines = 2; maxLines = 3 }
        p.addView(etGroupAliases)
        p.addView(hint("至少两个字；也会识别当前人格自带称呼。只保存在本机，不随配置或人格卡导出。只回复 @ 模式仍必须有真实 @。"))
        p.addView(sectionTitle("忽略这些群机器人／成员（每行一个完整昵称）"))
        etGroupIgnoredSenders = EditText(this).apply { hint = "填写机器人实际显示的昵称"; minLines = 2; maxLines = 4 }
        p.addView(etGroupIgnoredSenders)
        p.addView(hint("完整昵称匹配，最多 50 个；同名成员也会被忽略。所有群聊方式、规则和备用话术均生效，含 @。只保存在本机；无法识别发言人时仍按正文过滤签到回执、训练指令和互动卡片。会发普通文本或数字的机器人，请填写实际完整昵称，避免回复其非固定消息；不能仅凭说话口吻可靠识别。"))
        p.addView(hint("建议关闭 QQ 群里的「元宝总结／AI 总结」：它会在聊天里插播总结卡片并 @ 成员，容易被当成新来信，也可能把真正的 @ 顶上去。关闭入口一般在群设置 → 群机器人／AI 总结（不同 QQ 版本名称略有差异）；关不掉时，把它的显示昵称加到上面的忽略名单。"))
        p.addView(checkBox("允许跟队形：至少两人、三次复制同一句话").also { cbGroupFollow = it })
        p.addView(checkBox("允许偶尔插话：名单群热聊时参与一句").also { cbGroupInterject = it })
        p.addView(sectionTitle("忙群判断（达到人数和条数才自动加 @）"))
        p.addView(rowEdit("忙群最少发言人数", "默认 3；2–20 人，1–2 人的安静群直接说，不加 @", 1) { etGroupBusySpeakers = it })
        p.addView(rowEdit("忙群最少来信条数", "默认 6；2–60 条，统计窗口内的普通来信", 1) { etGroupBusyMessages = it })
        p.addView(rowEdit("活跃统计窗口（秒）", "默认 120；10–120 秒", 1) { etGroupBusyWindow = it })
        p.addView(hint("群活跃度按最近窗口内左侧可见的普通来信统计；仅本轮明确点名、并且人数和条数同时达到时才自动加 @，1–2 人的安静群直接说。只读统计，不额外请求 AI。"))
        p.addView(hint("AI 的「自然分条回复」设置对群聊和私聊都生效（插话仍固定一条短句）。群聊优先处理已定位的 @ 原气泡，普通消息以当前最新来信为准，不保证逐条回复所有未读。跟队形在「自由陪聊」和「无限制」方式下生效（自由陪聊策略为保守时不跟）；偶尔插话仅在「自由陪聊」方式下生效。"))
        p.addView(hint("先定位 @ 原消息，需要时先用 QQ 原生入口定位屏外 @，再最多上翻六屏／十秒；找不到会短暂保留再试一次，不拿旧预览冒充正文。只回 @ 模式仍严格只回 @。标准策略不再见未读就答；队形只复制不超过 80 字的原文，支持换行，不跟纯数字、+1、单表情，三分钟最多一次，同文十分钟不重复。同一已确认成员两分钟内呼叫后的‘怎么不理人’可承接：距上次回复至少 30 秒，同句五分钟只回一次，仍受防刷屏和小时上限限制。插话只在启用群名单限制时生效，热聊概率 15%，距上次插话至少 90 秒、距上次 AI 至少 60 秒，同时遵守更长的自设间隔，独立每小时两次。群聊 AI 和私聊一样遵循自然分条设置；规则和固定备用话术不占群 AI 次数，仍受全局发送限制。"))
        p.addView(hint("请填写下方自己的 QQ 昵称。留空时，只有 QQ 列表 @ 标记或原生定位确认过的单一昵称，才能在本次挂机的同一群内继续识别；不会把 @ 其他成员当作叫你。人格名、自称和大肥鱼别名可作普通点名，不绕过只回 @ 模式。"))
    // COMMON-END: ui.group-participation
        p.addView(sectionTitle("各群聊方式遵循的群名单"))
        for (mode in ModeLists.groupModes) p.addView(listRow(true, mode, GroupReplyPolicy.modeLabel(mode).substringBefore('（')))
        p.addView(hint("勾选群白名单但名单为空时，不回复任何群。两项同时勾选时，黑名单优先。取消黑名单可能让 AI 回复已屏蔽的群。"))
        p.addView(checkBox("规则和备用话术跟随名单时也限制群白名单").also { cbAiGroupWhitelistOnly = it })
        p.addView(rowEdit("群白名单（每行一个群名）", "仅对勾选白名单的方式生效", 3) { etAiGroupWhitelist = it })
        p.addView(rowEdit("群黑名单（每行一个群名）", "勾选黑名单的方式不回复这些群", 3) { etAiGroupBlacklist = it })
        p.addView(rowEdit("自己的 QQ 昵称", "用来判断群里有没有人 @ 你", 1) { etMyNickname = it })
        p = ratePage
        p.addView(rowEdit("同群 AI 回复的基础间隔（秒）", "默认 3；与下方防刷屏间隔同时生效，实际取较长值", 1) { etAiGroupCooldown = it })
        p.addView(rowEdit("AI 回复前至少等几秒", "默认 0；生成完成后尽快发送，0=不额外等待", 1) { etAiReplyDelay = it })
        p.addView(rowEdit("AI 在同一个群里，两次回复至少间隔（秒）", "默认 3；与同群基础间隔同时生效，0=不限制", 1) { etAiFloodGuard = it })
        p.addView(sectionTitle("每小时次数上限"))
        p.addView(rowEdit("每个群每小时最多用几次 AI", "默认 1000，0=不限", 1) { etAiGroupMaxHour = it })
        p.addView(rowEdit("所有会话加起来，每小时最多用几次 AI", "默认 2000，0=不限", 1) { etAiMaxHour = it })
        p.addView(sectionTitle("失败后处理"))
        ratePage.addView(checkBox("AI 失败、又没匹配到规则时，发一句固定的备用话（默认关）").also { cbAiFallback = it })
        p.addView(rowEdit("AI 连续失败几次后先停用", "默认 3", 1) { etAiFailThreshold = it })
        p.addView(rowEdit("失败后停用多久（秒）", "默认 5 秒后自动恢复；上方连续失败次数决定何时暂停", 1) { etAiCircuitCooldown = it })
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
    // COMMON-BEGIN: ui.ai-bubbles
        p.addView(checkBox("AI 自然分条回复（默认开）").also { cbAiMultiBubble = it })
        p.addView(Button(this).apply {
            fun refreshLabel() { text = "单轮最多回复：${cfg.aiMaxBubbles} 条（默认7条）" }
            refreshLabel()
            setOnClickListener {
                com.miaomiao.assistant.ui.SettingsDialogBuilder(this@MainActivity)
                    .setTitle("单轮最多回复气泡数")
                    .setSingleChoiceItems((2..7).map { "$it 条" }.toTypedArray(), cfg.aiMaxBubbles - 2) { dialog, index ->
                        cfg.aiMaxBubbles = index + 2
                        refreshLabel()
                        dialog.dismiss()
                    }.setNegativeButton("取消", null).show()
            }
        })
        p.addView(hint("私聊按实际来信数自然分条，最多受上方设置限制。群聊普通短回应一条就停。多人热聊时减少连续发言，需要解释或步骤时安静群最多三条、忙群最多两条，仍受设置上限限制。忙群按群聊页设置的人数、条数和观察时长判断。内容不足时不凑数，链接、引用和代码不硬拆。关闭后只回一条。每条仍占发送限额。切会话、改人格或用户接手会停止续发，已发部分不重发。"))
    // COMMON-END: ui.ai-bubbles
        p.addView(hint("字数只作参考，不凑字数、不截断。私聊参考近期表达节奏，群聊参考当前页面节奏；随机近六成选极短，约八成选极短或少量。整活人格短闲聊参考私聊 40／群聊 25 字以内，超长时复核；解释、文案和具体求助优先答完整。人格卡优先遵循自己的机制。"))
        p = memoryPage
        p.addView(sectionTitle("聊天记忆（本地，可选）"))
        p.addView(checkBox("启用聊天记忆总开关").also { cbAiMemory = it })
        p.addView(hint("新群默认开启，每个群可单独关闭或清空；私聊需手动选择。新群默认保存 300 条，新选私聊默认 1000 条，已有档案的开关和容量保持原值。私聊只保存助手已回复的往来，并整理明确的个人事实、学习、项目和计划；群聊只保存助手实际回复过的近期对话，不建立成员个人档案。未知类型、敏感消息、演示模式和紧急停止不会写入。\n记忆保存在本机；回复时相关上下文会发送给你配置的 AI 服务，配置导出不含聊天正文。"))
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
                com.miaomiao.assistant.ui.SettingsDialogBuilder(this@MainActivity)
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
    // COMMON-BEGIN: ui.service
        p = servicePage
        p.addView(Button(this).apply { text = "AI 用量与每日金额上限"; setOnClickListener {
            saveFields()
            com.miaomiao.assistant.ui.AiUsagePanel.show(this@MainActivity,cfg, { refreshAiBudgetWarning(); if (::aiUsageCard.isInitialized) aiUsageCard.refresh() }, { showPage(16) })
        } })
        p.addView(hint("直接按人民币元设置每日上限。自动回复、审稿、试聊及独立对话统一计入；0 表示不限额。"))
        p.addView(rowEdit("服务地址", "DeepSeek: https://api.deepseek.com；其它厂商填官方地址或完整兼容接口前缀", 1) { etAiBaseUrl = it })
        p.addView(rowEdit("模型名称", "DeepSeek 填 deepseek-flash；OpenAI 填 gpt-4o-mini；其它照服务商文档抄", 1) { etAiModel = it })
        p.addView(rowEdit("API 密钥", "从服务商后台获取；DeepSeek 和 OpenAI 都必填", 1) { etAiApiKey = it; it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        refreshAiBudgetWarning = com.miaomiao.assistant.ui.AiUsagePanel.bindBudgetWarning(this,aiBudgetWarningHost,cfg,etAiBaseUrl,etAiModel) {
            if (::aiUsageCard.isInitialized) aiUsageCard.refresh()
        }
        p.addView(sectionTitle("支持哪些模型喵"))
        p.addView(infoText(com.miaomiao.assistant.ui.AiServiceHelp.MODELS))
        p.addView(hint("模型名照服务商文档抄，别自己编。不认识的模型本鱼照样发请求，但提示词和参数未必合它口味喵。"))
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
        p.addView(hint("思考开关按当前厂商及模型能力提供；未适配的模型跟随服务默认行为。思考会增加用量和等待喵。"))
        com.miaomiao.assistant.ui.AiServiceHelp.bind(p, etAiBaseUrl, etAiModel, aiThinkingModeGroup, aiThinkingEffortGroup)
        com.miaomiao.assistant.ui.AiConnectionTest.add(this,p,cfg,
            preview = { com.miaomiao.assistant.core.AiConnectionProbe.Settings(etAiBaseUrl.text.toString().trim(),etAiApiKey.text.toString(),
                AiEndpoint.modelName(etAiBaseUrl.text.toString(),etAiModel.text.toString())) },
            networkAllowed = { cbAllowNetwork.isChecked }) {
            saveFields()
            com.miaomiao.assistant.core.AiConnectionProbe.Settings(cfg.aiBaseUrl,cfg.aiApiKey,AiEndpoint.modelName(cfg.aiBaseUrl,cfg.aiModel))
        }
    // COMMON-END: ui.service
        p = personaPage
        p.addView(sectionTitle("AI 人设（可继承首页人设）"))
        p.addView(checkBox("AI 人格跟随改写／规则人格（默认关）").also { cbAiPersonaInheritMain = it })
        p.addView(hint("默认关闭继承，AI 独立使用蓝色大肥鱼喵。开启后才跟随改写／规则人格；固定备用话术使用你填写的文字，不使用 AI 人格。"))
        p.addView(checkBox("被问到是否为 AI 时如实承认（默认开）").apply {
            isChecked = cfg.aiIdentityDisclosureEnabled
            setOnCheckedChangeListener { _, checked -> cfg.aiIdentityDisclosureEnabled = checked }
        })
        p.addView(hint("开启后，所有内置和自定义人格都会用当前口吻说明自己是 AI／自动回复，不会主动强调。关闭后移除此身份提示，由所选人格自然回应；不会要求模型谎称自己是真人。"))
        aiPersonaStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(180, 90, 20))
            setPadding(0, dp(4), 0, 0)
        }
        p.addView(aiPersonaStatus)
        p.addView(com.miaomiao.assistant.ui.UiAnnotations.label(TextView(this).apply { text = "选择普通 AI 人格（选定后关闭「继承」）"; setTextColor(Color.DKGRAY); setPadding(0, dp(6), 0, 0) }))
        aiPersonaPresetButton = Button(this).apply {
            text = "选择内置 AI 人格"
            setOnClickListener { showAiPersonaPicker() }
        }
        p.addView(aiPersonaPresetButton)
        cbAiPersonaInheritMain.setOnCheckedChangeListener { _, checked ->
            cfg.aiPersonaInheritMain = checked
            updateAiPersonaStatus()
        }
        p.addView(sectionTitle("吐槽与反驳档位"))
        aiBanterGroup = RadioGroup(this)
        listOf(
            "关闭 · 不拆台，轻松接话" to -1,
            "轻微 · 被冒犯才拆一句，平时顺着聊" to 0,
            "中等 · 被冒犯必顶，否认+拆漏洞（推荐）" to 1,
            "大量 · 两连击并追击，普通闲聊也抬杠" to 2
        ).forEach { (label, level) ->
            aiBanterGroup.addView(RadioButton(this).apply {
                text = label
                tag = level
                id = View.generateViewId()
            })
        }
        p.addView(aiBanterGroup)
        p.addView(hint("档位是可数的反击动作，不是语气：轻微被冒犯才拆一句；中等必须否认标签再拆一个具体漏洞；大量要否认+拆漏洞+冷收尾，必要时追击一次。认真求助、明确叫停或对方示弱时收火，收火不等于认错。"))
    // COMMON-BEGIN: ui.ai-profile-sync
        p.addView(sectionTitle("正式版 / 测试版 AI 配置对齐"))
        p.addView(hint("只同步人格、思考方式、模型和群聊表达设置，不改 API 密钥、名单、记忆和额度（密钥仍需各自填写）。两个版本都装时：先在一边复制，再在另一边粘贴对齐。"))
        val aiProfileSyncRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        aiProfileSyncRow.addView(Button(this).apply {
            text = "复制 AI 表达配置"; textSize = 15f
            setOnClickListener { com.miaomiao.assistant.ui.AiProfileAlignmentDialogs.copy(this@MainActivity) }
        }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        aiProfileSyncRow.addView(Button(this).apply {
            text = "粘贴对齐 AI 配置"; textSize = 15f
            setOnClickListener { com.miaomiao.assistant.ui.AiProfileAlignmentDialogs.paste(this@MainActivity) }
        }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        p.addView(aiProfileSyncRow)
    // COMMON-END: ui.ai-profile-sync
    // COMMON-BEGIN: ui.tsundere
        cbAiTsundere = checkBox("傲娇模式 · 只对蓝色大肥鱼生效（默认关）")
        tsundereHint = hint("开了以后先嘴硬再找补：被说关心就否认，吃醋骂狐狸鱼，收尾哼一声；结巴一轮最多两处，不会每句都结巴。叠加在吐槽档位上，审稿保留傲娇表达，不再强求脏话与动作数。")
        p.addView(cbAiTsundere)
        p.addView(tsundereHint)
    // COMMON-END: ui.tsundere
    // COMMON-BEGIN: ui.bigfish-voice
        bigfishVoiceBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bigfishVoiceBox.addView(sectionTitle("蓝色大肥鱼的说话方式（仅该人格）"))
        aiBigfishVoiceGroup = RadioGroup(this)
        listOf(
            "更有人味 · 像群里随口说话，短句直给" to com.miaomiao.assistant.core.AiPersonaCatalog.VOICE_HUMAN,
            "更有鱼味（默认）· 保留原版的本鱼、Token 口吻" to com.miaomiao.assistant.core.AiPersonaCatalog.VOICE_FISH
        ).forEach { (label, value) ->
            aiBigfishVoiceGroup.addView(RadioButton(this).apply { text = label; tag = value; id = View.generateViewId() })
        }
        bigfishVoiceBox.addView(aiBigfishVoiceGroup)
        bigfishVoiceBox.addView(hint("只影响内置蓝色大肥鱼：人味更口语、少金句；鱼味保留本鱼、Token 和傲娇。其他内置人格与自定义人格不受影响。"))
        p.addView(bigfishVoiceBox)
        aiBigfishVoiceGroup.setOnCheckedChangeListener { _, checkedId ->
            (aiBigfishVoiceGroup.findViewById<RadioButton>(checkedId)?.tag as? String)?.let { cfg.aiBigfishVoice = it }
        }
    // COMMON-END: ui.bigfish-voice
        p.addView(Button(this).apply { text = "我的人格 · 新建 / 编辑喵"; setOnClickListener {
            saveFields(); startActivity(Intent(this@MainActivity, PersonaLibraryActivity::class.java))
        } })
        p.addView(sectionTitle("补充要求与试聊"))
        p.addView(rowEdit("AI 专属补充要求", "例如：回答具体问题，少卖萌，不要固定口头禅", 3) { etAiPromptExtra = it })
        p.addView(Button(this).apply {
            text = "连续试聊（只预览，不发送）"
            setOnClickListener { showAiPreview() }
        })
        servicePage.addView(Button(this).apply {
            text = "填入 DeepSeek 地址和模型"
            setOnClickListener {
                etAiBaseUrl.setText(AiEndpoint.DEEPSEEK_BASE_URL)
                etAiModel.setText(AiEndpoint.DEEPSEEK_DEFAULT_MODEL)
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
            setTextColor(AppTheme.color("#4A3B32"))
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
        p.addView(hint("详细步骤见首页「Shizuku 使用教程」。安装并启动 Shizuku 后，回到这里授权并测试。只有开启 AI 回复时，本应用才会连接你填写的 AI 服务。"))
        return p
    }

    // ---------- 页5：守护与风控 ----------
    private fun buildGuardPage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(sectionTitle("守护（让回复更稳，降低被平台盯上的风险）"))
        p.addView(rowEdit("每分钟最多自动回复几条", "默认 120；仍遵守同会话间隔和每小时上限", 1) { etRateLimit = it })
        p.addView(rowEdit("回复前最短等待（毫秒）", "默认 100 毫秒，1000 毫秒 = 1 秒", 1) { etMinDelay = it })
        p.addView(rowEdit("回复前最长等待（毫秒）", "默认 300 毫秒；在最短与最长之间随机等待", 1) { etMaxDelay = it })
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
        row3.addView(Button(this).apply { text = "📦 安装本地安装包"; textSize = 15f; setOnClickListener { localUpdateInstaller.open() } }, lp(LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        p.addView(row3)
        p.addView(hint("新版本发在 QQ 群文件里。下载后点击「📦 安装本地安装包」，在系统文件选择器里选中 APK 并确认安装。\n覆盖安装要求包名相同、签名兼容，且版本代码不低于当前版本。"))
        p.addView(sectionTitle("使用须知"))
        p.addView(TextView(this).apply {
            text = "\n⚠ 使用须知：\n" +
                "1. 无障碍服务必须由你自己去系统设置里打开；\n" +
                "2. 无障碍权限能读取屏幕上的内容，别把这类权限随便给来路不明的应用；\n" +
                "3. 自动回复是替你在 QQ 里发消息，被腾讯限制或封号的风险请自行承担；\n" +
                "4. 手机 QQ 升级后功能可能暂时失效，属正常现象，等更新适配即可。"
            textSize = 12f
            setTextColor(AppTheme.color("#9B8B80"))
        })
        return p
    }

    // ---------- 页内导航 ----------
    private fun homeNavButton(label: String, pageIndex: Int): Button = navButton(label, pageIndex).apply {
        text = "‹  $label  ›"
        gravity = Gravity.CENTER
    }

    private fun navButton(label: String, pageIndex: Int): Button = HomeDashboard(this).button("$label  ›") {
        saveFields()
        AchievementTracker.recordPageOpened(this@MainActivity, cfg, pageIndex)
        showPage(pageIndex)
        if (pageIndex == 8) refreshAchievementsPage()
    }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }

    private fun showPage(index: Int) {
        pageScrollPositions[currentPage] = scrollRoot.scrollY
        currentPage = index
        pageViews.forEach { (page, view) -> view.visibility = if (page == index) View.VISIBLE else View.GONE }
        btnBack.visibility = if (index == 0) View.GONE else View.VISIBLE
        btnBack.text = when (index) {
            in 4..6 -> "‹ 返回基础设置"
            in 11..17 -> "‹ 返回自动回复"
            else -> "‹ 返回首页"
        }
        if (index == 3) refreshAutoReplyOverview()
    // COMMON-BEGIN: ui.budget-warning-refresh
        aiBudgetWarningHost.visibility = if (index == 16) View.VISIBLE else View.GONE
        if (index == 16) refreshAiBudgetWarning()
    // COMMON-END: ui.budget-warning-refresh
        scrollRoot.post { scrollRoot.scrollTo(0, pageScrollPositions[index] ?: 0) }
    }

    private fun goHome() = showPage(0)

    private fun goBack() {
        saveFields()
        showPage(when (currentPage) {
            in 4..6 -> BasicSettingsPage.PAGE_INDEX
            in 11..17 -> 3
            else -> 0
        })
    }

    // COMMON-BEGIN: ui.mode-fields
    private fun refreshModeFields() {
        val mode = if (::aiModeGroup.isInitialized) (aiModeGroup.findViewById<RadioButton>(aiModeGroup.checkedRadioButtonId)?.tag as? Int) ?: cfg.replyMode else cfg.replyMode
        val enabled = com.miaomiao.assistant.core.ReplyModePolicy.allowsSendRewrite(mode)
        if (::modeGroup.isInitialized) for (i in 0 until modeGroup.childCount) {
            val radio = modeGroup.getChildAt(i) as? RadioButton ?: continue
            if (radio.tag == AppConfig.MODE_SEND) {
                radio.isEnabled = enabled
                radio.text = if (enabled) "发送时改写" else "发送时改写（当前模式停用，切回规则+改写后恢复）"
            }
        }
        if (::cbAiFallback.isInitialized) cbAiFallback.isEnabled = mode in 2..3
        if (::cbFallback.isInitialized) cbFallback.isEnabled = com.miaomiao.assistant.core.ReplyModePolicy.allowsLocalReply(mode)
    }
    // COMMON-END: ui.mode-fields

    private fun refreshAutoReplyOverview() {
        if (!::autoReplyOverview.isInitialized) return
        val selectedMode = if (::aiModeGroup.isInitialized) (aiModeGroup.findViewById<RadioButton>(aiModeGroup.checkedRadioButtonId)?.tag as? Int) ?: cfg.replyMode else cfg.replyMode
    // COMMON-BEGIN: ui.mode-summary
        val mode = com.miaomiao.assistant.core.ReplyModePolicy.label(selectedMode)
    // COMMON-END: ui.mode-summary
        val network = if (::cbAllowNetwork.isInitialized && cbAllowNetwork.isChecked) "允许联网" else "未允许联网"
        autoReplyOverview.text = "当前：$mode · $network · ${PersonaProvider.ai(cfg).name}\n" +
            "模型：${AiEndpoint.modelName(cfg.aiBaseUrl, cfg.aiModel)} · 记忆：${if (cfg.aiMemoryEnabled) "总开关已开" else "关闭"}\n" +
            groupReplyStatus() + "\n修改设置会自动保存；返回时回到本页。"
    }

    // ================= 读写字段 =================

    /** 保存时把已清理的文本同步回输入框，避免用户下次打开设置又看到重复空行。 */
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
        listFields.forEach { (id, boxes) ->
            val lists = cfg.modeLists(id.first, id.second)
            boxes.first.isChecked = lists.white
            boxes.second.isChecked = lists.black
        }
        if (::etAiGroupWhitelist.isInitialized) etAiGroupWhitelist.setText(cfg.aiGroupWhitelist.joinToString("\n"))
        if (::etAiGroupBlacklist.isInitialized) etAiGroupBlacklist.setText(cfg.aiGroupBlacklist.joinToString("\n"))
    // COMMON-BEGIN: ui.group-load
        if (::aiGroupParticipationGroup.isInitialized) {
            for (i in 0 until aiGroupParticipationGroup.childCount) {
                val rb = aiGroupParticipationGroup.getChildAt(i) as RadioButton
                if (rb.tag == cfg.aiGroupParticipation) aiGroupParticipationGroup.check(rb.id)
            }
            cbGroupFollow.isChecked = cfg.aiGroupFollowEnabled
            cbGroupInterject.isChecked = cfg.aiGroupInterjectEnabled
            etGroupAliases.setText(cfg.aiGroupAliases.joinToString("\n"))
            etGroupIgnoredSenders.setText(cfg.groupIgnoredSenders.joinToString("\n"))
            etGroupBusySpeakers.setText(cfg.aiGroupBusySpeakers.toString())
            etGroupBusyMessages.setText(cfg.aiGroupBusyMessages.toString())
            etGroupBusyWindow.setText(cfg.aiGroupBusyWindowSec.toString())
        }
    // COMMON-END: ui.group-load
        if (::etAiGroupCooldown.isInitialized) etAiGroupCooldown.setText(cfg.aiGroupCooldownSec.toString())
        if (::etAiReplyDelay.isInitialized) etAiReplyDelay.setText(cfg.aiReplyDelaySec.toString())
        if (::etAiFloodGuard.isInitialized) etAiFloodGuard.setText(cfg.aiGroupFloodGuardSec.toString())
        if (::etAiGroupMaxHour.isInitialized) etAiGroupMaxHour.setText(cfg.aiGroupMaxPerHour.toString())
        if (::etAiMaxHour.isInitialized) etAiMaxHour.setText(cfg.aiMaxPerHour.toString())
        if (::etAiFailThreshold.isInitialized) etAiFailThreshold.setText(cfg.aiFailThreshold.toString())
        if (::etAiCircuitCooldown.isInitialized) etAiCircuitCooldown.setText(cfg.aiCooldownSec.toString())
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
        if (::aiBanterGroup.isInitialized) {
            for (i in 0 until aiBanterGroup.childCount) {
                val rb = aiBanterGroup.getChildAt(i) as RadioButton
                if (rb.tag == cfg.aiBanterLevel) { aiBanterGroup.check(rb.id); break }
            }
        }
        if (::cbAiMultiBubble.isInitialized) cbAiMultiBubble.isChecked = cfg.aiMultiBubble
    // COMMON-BEGIN: ui.tsundere-load
        if (::cbAiTsundere.isInitialized) cbAiTsundere.isChecked = cfg.aiTsundere
    // COMMON-END: ui.tsundere-load
    // COMMON-BEGIN: ui.bigfish-voice-load
        if (::aiBigfishVoiceGroup.isInitialized) {
            for (i in 0 until aiBigfishVoiceGroup.childCount) {
                val rb = aiBigfishVoiceGroup.getChildAt(i) as RadioButton
                if ((rb.tag as? String) == cfg.aiBigfishVoice) { aiBigfishVoiceGroup.check(rb.id); break }
            }
        }
    // COMMON-END: ui.bigfish-voice-load
        if (::aiPersonaStatus.isInitialized) updateAiPersonaStatus()
        updatePersonaButtons()
        refreshTsundereVisibility()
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
        BasicSettingsPage.load(basicSettingsControls, cfg)
        listOf(rewritePersonaButton, homeAiPersonaButton, rewriteStyleButton).forEach {
            com.miaomiao.assistant.ui.UiAnnotations.content(it)
        }
        if (::aiPersonaPresetButton.isInitialized) com.miaomiao.assistant.ui.UiAnnotations.content(aiPersonaPresetButton)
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
    // COMMON-BEGIN: ui.mode-enabled
        cfg.aiEnabled = com.miaomiao.assistant.core.ReplyModePolicy.usesAi(cfg.replyMode)
    // COMMON-END: ui.mode-enabled
        if (::cbAiPrivateOnly.isInitialized) cfg.aiPrivateOnly = cbAiPrivateOnly.isChecked
        if (::cbAiFallback.isInitialized) cfg.aiFallbackToText = cbAiFallback.isChecked
        if (::aiGroupModeGroup.isInitialized) {
            for (i in 0 until aiGroupModeGroup.childCount) {
                val rb = aiGroupModeGroup.getChildAt(i) as RadioButton
                if (rb.isChecked) { cfg.aiGroupMode = rb.tag as? Int ?: cfg.aiGroupMode; break }
            }
        }
        if (::cbAiGroupWhitelistOnly.isInitialized) cfg.aiGroupWhitelistOnly = cbAiGroupWhitelistOnly.isChecked
        listFields.forEach { (id, boxes) ->
            cfg.saveModeLists(ModeLists.key(id.first, id.second), ModeLists(boxes.first.isChecked, boxes.second.isChecked))
        }
        if (::etAiGroupWhitelist.isInitialized) {
            cfg.aiGroupWhitelist = normalizeMultilineLines(etAiGroupWhitelist.text.toString())
            setTextIfChanged(etAiGroupWhitelist, cfg.aiGroupWhitelist.joinToString("\n"))
        }
        if (::etAiGroupBlacklist.isInitialized) {
            cfg.aiGroupBlacklist = normalizeMultilineLines(etAiGroupBlacklist.text.toString())
            setTextIfChanged(etAiGroupBlacklist, cfg.aiGroupBlacklist.joinToString("\n"))
        }
    // COMMON-BEGIN: ui.group-save
        if (::aiGroupParticipationGroup.isInitialized) {
            for (i in 0 until aiGroupParticipationGroup.childCount) {
                val rb = aiGroupParticipationGroup.getChildAt(i) as RadioButton
                if (rb.isChecked) cfg.aiGroupParticipation = rb.tag as Int
            }
            cfg.aiGroupFollowEnabled = cbGroupFollow.isChecked
            cfg.aiGroupInterjectEnabled = cbGroupInterject.isChecked
            cfg.aiGroupAliases = com.miaomiao.assistant.core.GroupParticipationPolicy.aliases(etGroupAliases.text.toString())
            cfg.groupIgnoredSenders = com.miaomiao.assistant.core.GroupAutomationPolicy.names(etGroupIgnoredSenders.text.toString())
            if (::etGroupBusySpeakers.isInitialized) {
                cfg.aiGroupBusySpeakers = etGroupBusySpeakers.text.toString().toIntOrNull() ?: cfg.aiGroupBusySpeakers
                setTextIfChanged(etGroupBusySpeakers, cfg.aiGroupBusySpeakers.toString())
            }
            if (::etGroupBusyMessages.isInitialized) {
                cfg.aiGroupBusyMessages = etGroupBusyMessages.text.toString().toIntOrNull() ?: cfg.aiGroupBusyMessages
                setTextIfChanged(etGroupBusyMessages, cfg.aiGroupBusyMessages.toString())
            }
            if (::etGroupBusyWindow.isInitialized) {
                cfg.aiGroupBusyWindowSec = etGroupBusyWindow.text.toString().toIntOrNull() ?: cfg.aiGroupBusyWindowSec
                setTextIfChanged(etGroupBusyWindow, cfg.aiGroupBusyWindowSec.toString())
            }
        }
    // COMMON-END: ui.group-save
        if (::etAiGroupCooldown.isInitialized) cfg.aiGroupCooldownSec = etAiGroupCooldown.text.toString().toIntOrNull() ?: cfg.aiGroupCooldownSec
        if (::etAiReplyDelay.isInitialized) cfg.aiReplyDelaySec = etAiReplyDelay.text.toString().toIntOrNull() ?: cfg.aiReplyDelaySec
        if (::etAiFloodGuard.isInitialized) cfg.aiGroupFloodGuardSec = etAiFloodGuard.text.toString().toIntOrNull() ?: cfg.aiGroupFloodGuardSec
        if (::etAiGroupMaxHour.isInitialized) cfg.aiGroupMaxPerHour = etAiGroupMaxHour.text.toString().toIntOrNull() ?: cfg.aiGroupMaxPerHour
        if (::etAiMaxHour.isInitialized) cfg.aiMaxPerHour = etAiMaxHour.text.toString().toIntOrNull() ?: cfg.aiMaxPerHour
        if (::etAiFailThreshold.isInitialized) cfg.aiFailThreshold = etAiFailThreshold.text.toString().toIntOrNull() ?: cfg.aiFailThreshold
        if (::etAiCircuitCooldown.isInitialized) cfg.aiCooldownSec = etAiCircuitCooldown.text.toString().toIntOrNull() ?: cfg.aiCooldownSec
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
        if (::aiBanterGroup.isInitialized) {
            for (i in 0 until aiBanterGroup.childCount) {
                val rb = aiBanterGroup.getChildAt(i) as RadioButton
                if (rb.isChecked) { cfg.aiBanterLevel = rb.tag as? Int ?: cfg.aiBanterLevel; break }
            }
        }
        if (::cbAiMultiBubble.isInitialized) cfg.aiMultiBubble = cbAiMultiBubble.isChecked
    // COMMON-BEGIN: ui.tsundere-save
        if (::cbAiTsundere.isInitialized) cfg.aiTsundere = cbAiTsundere.isChecked
    // COMMON-END: ui.tsundere-save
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
        cfg.replyCooldownSec = etCooldown.text.toString().toIntOrNull() ?: cfg.replyCooldownSec
        cfg.replyVariety = cbReplyVariety.isChecked
        cfg.multiReply = cbMultiReply.isChecked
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

        cfg.rateLimitPerMinute = etRateLimit.text.toString().toIntOrNull() ?: cfg.rateLimitPerMinute
        cfg.minDelayMs = etMinDelay.text.toString().toLongOrNull() ?: cfg.minDelayMs
        cfg.maxDelayMs = etMaxDelay.text.toString().toLongOrNull() ?: cfg.maxDelayMs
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
        refreshModeFields()
        QQAccessibilityService.instance?.refreshRewriteControls()
        FloatingWindow.refreshPersonaText(this)

        if (cfg.floatingEnabled) FloatingWindow.show(this) else FloatingWindow.hide(this)
    }

    /** 通过系统分享把备份交给用户保存，避免只显示无法访问的私有路径。 */
    private fun exportToFile() {
        runCatching {
            saveFields()
            val file = File(cfg.exportToFile(this))
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("配置备份", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "保存或分享配置备份"))
        }.onFailure {
            Toast.makeText(this, "导出失败：${it.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
        }
    }

    /** 一键恢复默认：清空配置 → 重新初始化内置种子 → 刷新界面 */
    private fun confirmResetDefaults() {
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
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
            append(when {
                stop -> "⏸ 已紧急停止"
                cfg.silentMode -> "演示模式"
                AssistantRuntime.running -> "● 助手运行中"
                else -> "○ 助手已停止"
            })
            append("\n人设：").append(cfg.personaName).append(" · ").append(mode)
            append("\n消息改写 ").append(if (cfg.masterEnabled) "开启" else "关闭")
            append("  ·  自动回复 ").append(if (cfg.autoReplyEnabled) "开启" else "关闭")
        }
        if (::aiUsageCard.isInitialized) aiUsageCard.refresh()
        statusDetailsText.text = buildString {
            append("无障碍服务：").append(if (enabled) "✅ 已开启" else "❌ 未开启")
            append("\n通知使用权：").append(if (isNotificationAccessEnabled()) "✅ 已开启" else "❌ 未开启")
            append("\n最近收到 QQ 通知：").append(QqSignal.summary() ?: "尚未收到")
            append("\nAI 账本：").append(if (!com.miaomiao.assistant.core.usage.AiBudgetPolicy.ledgerHealthy(cfg)) "异常，AI 已暂停"
                else if (AiReply.automaticReplyBlockReason(cfg) != null) "正常，AI 受金额限制已暂停"
                else "正常")
            AiReply.runStatus.snapshot(System.currentTimeMillis())?.let { append("\n").append(it.summary()) }
    // COMMON-BEGIN: ui.group-status-line
            append("\n").append(groupReplyStatus())
    // COMMON-END: ui.group-status-line
            append("\n处理历史：").append(if (cfg.debugLogs) "详细排查日志" else "消息收发记录")
            append("\n").append(ShizukuBridge.describe())
        }
        btnEmergency.text = if (stop) "恢复运行（当前：已紧急停止）" else "紧急停止"
        updateSleepButton()
        if (::startupSummaryText.isInitialized) startupSummaryText.text = "启动方式：${startupSummary()}"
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

    /** 首页唯一运行控制：按配置组合启动/停止，配置本身不因按钮而改变。 */
    private fun toggleAssistant() {
        if (AssistantRuntime.running) {
            // 只有本次运行真的启动了假息屏，停止时才通知假息屏服务退出。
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
     * 根据本次启动组合检查真正会用到的系统能力。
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
                "本次选择了自动回复触发方式，但自动回复总开关目前是关闭的。先打开它，助手才会发送回复。",
                blocking = false,
                open = {
                    showPage(3)
                    Toast.makeText(this, "请打开“允许助手自动回复收到的消息”", Toast.LENGTH_SHORT).show()
                }
            )
        }
    // COMMON-BEGIN: ui.nickname-startup
        if (needsAutoReply && cfg.autoReplyEnabled) {
            com.miaomiao.assistant.core.GroupReplyReadiness.warning(
                cfg.replyMode, AppConfig.normalizeAutoReplyScope(cfg.autoReplyScope), AiReply.ready(cfg),
                cfg.aiGroupMode, cfg.groupLists.white, cfg.aiGroupWhitelist, cfg.aiGroupParticipation
            )?.let { warning ->
                issues += StartupPermissionIssue("AI 回复范围", warning, blocking = false,
                    open = { showPage(if (AiReply.ready(cfg)) 13 else 3) })
            }
        }
        if (needsAutoReply && cfg.autoReplyEnabled && com.miaomiao.assistant.core.ReplyModePolicy.usesAi(cfg.replyMode) && cfg.aiGroupMode != 0 && cfg.myNickname.isBlank()) {
            issues += StartupPermissionIssue(
                "本账号 QQ 昵称未填写",
                "群聊 @ 定位需要本账号完整 QQ 昵称；未填写会降低识别率，尤其是只有昵称或媒体的预览。请在「自动回复 → 群聊与名单」填写「自己的 QQ 昵称」，有群名片时同时核对实际显示名。",
                blocking = false,
                open = { showPage(13); etMyNickname.requestFocus() }
            )
        }
    // COMMON-END: ui.nickname-startup
    // COMMON-BEGIN: ui.mode-permissions
        val requirements = StartupRequirements.of(
            decision, cfg.autoReplyEnabled, cfg.masterEnabled && com.miaomiao.assistant.core.ReplyModePolicy.allowsRewrite(cfg.replyMode),
            cfg.masterEnabled && com.miaomiao.assistant.core.ReplyModePolicy.allowsSendRewrite(cfg.replyMode) && cfg.processingMode == AppConfig.MODE_SEND, cfg.backgroundBadgeEnabled
        )
    // COMMON-END: ui.mode-permissions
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
                    "你开启了 QQ 通知或后台消息功能，但系统还没允许本应用读取通知；其他触发方式仍可运行。",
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
                "假息屏需要悬浮窗来显示遮罩。不开启时假息屏无法启动，为避免启动后看起来像失效，本次先不启动。",
                blocking = true,
                open = { FloatingWindow.openSettings(this) }
            )
        } else if ((requirements.overlay || cfg.floatingEnabled) && !FloatingWindow.canShow(this)) {
            issues += StartupPermissionIssue(
                "悬浮窗",
                if (requirements.overlay) "发送时改写需要悬浮窗来接管发送按钮，请先授权；也可切换为自动改写。" else
                    "系统还没允许本应用显示悬浮球；自动回复仍可继续运行。",
                blocking = requirements.overlay,
                open = { FloatingWindow.openSettings(this) }
            )
        }
        if (requirements.shizuku && !ShizukuBridge.hasShellPower()) {
            issues += StartupPermissionIssue(
                "Shizuku",
                "假息屏调暗屏幕需要已启动并授权的 Shizuku（shell 权限）。当前尚未就绪，本次不会启动；也可取消假息屏，使用亮屏托管。",
                blocking = true,
                open = { openShizukuAction() }
            )
        }
        if (cfg.autoReplyEnabled && com.miaomiao.assistant.core.ReplyModePolicy.usesAi(cfg.replyMode) && !com.miaomiao.assistant.core.AiReply.ready(cfg)) {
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
                "系统可能在后台清理助手，导致运行一段时间后不再检查消息。建议把本应用加入电池优化白名单。",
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
            append(if (blocking) "本次还不能启动：\n" else "本次启动有几项能力还没准备好：\n")
            issues.forEachIndexed { index, issue ->
                append(index + 1).append(". ").append(issue.title).append("：").append(issue.detail)
                if (index != issues.lastIndex) append("\n\n")
            }
        }
        val builder = com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
            .setTitle(if (blocking) "还差一步" else "启动检查")
            .setMessage(message)
            .setPositiveButton("查看设置") { _, _ -> first.open() }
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
            "Shizuku", "假息屏需要启动 Shizuku，并给本应用授权 shell 权限。", true, { openShizukuAction() })
        if (notification && !isNotificationAccessEnabled()) issues += StartupPermissionIssue(
            "通知使用权", "通知回复需要允许本应用读取 QQ 通知。", true,
            { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
        if (issues.isEmpty()) return
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("这个模式还需要权限")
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
        // 自动回复总开关由用户选择，一键启动仅开始本次托管。
        if (cfg.autoReplyEnabled && com.miaomiao.assistant.core.ReplyModePolicy.usesAi(cfg.replyMode)) {
            cfg.aiEnabled = true
        }

        AssistantRuntime.start(startupSettings, decision)
        if (!com.miaomiao.assistant.service.SessionRecovery.arm(this)) {
            AssistantRuntime.stop(); updateStatus(); return
        }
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
            if (!svc.launchQQForAssistantStartup()) {
                HistoryLog.add("一键启动：常规方式没拉起 QQ，助手会继续定时重试")
            }
        } else if (cfg.autoReplyEnabled && decision.pullQqToFront) {
            HistoryLog.add("一键启动：无障碍服务未连接；助手已记录运行态，连接后会自动接管")
        }
    // COMMON-BEGIN: ui.group-startup
        if (cfg.aiGroupMode > 0 && cfg.groupLists.white && cfg.replyRulesInGroupMode == 0) {
            HistoryLog.add("⚠ 群聊回复规则策略=不限制，规则可能回复非白名单群")
        }
        HistoryLog.add("一键启动：组合＝${startupSummary()}")
        val replyPersona = PersonaProvider.reply(cfg)
        HistoryLog.add("AI 启动状态：自然分条=${if (cfg.aiMultiBubble) "开" else "关"}；可调用=${if (AiReply.ready(cfg)) "是" else "否"}；人格=${replyPersona.name}；" +
            "思考=${cfg.aiThinkingMode}/${cfg.aiThinkingEffort}；模型=${cfg.aiModel}；服务=${cfg.aiBaseUrl}；" +
            "吐槽档位=${com.miaomiao.assistant.core.BanterPolicy.label(cfg.aiBanterLevel)}(${cfg.aiBanterLevel})；" +
            "继承改写人格=${if (cfg.aiPersonaInheritMain) "开" else "关"}；AI 群聊=${GroupReplyPolicy.modeLabel(cfg.aiGroupMode)}；" +
            "通用白/黑=${cfg.replyLists.white}/${cfg.replyLists.black}；群白/黑=${cfg.groupLists.white}/${cfg.groupLists.black}；群规则策略=${cfg.replyRulesInGroupMode}")
        HistoryLog.add(groupReplyStatus())
    // COMMON-END: ui.group-startup
        val memoryProfiles = ChatMemoryStore.allProfiles(cfg)
        HistoryLog.add("聊天记忆启动状态：总开关=${if (cfg.aiMemoryEnabled) "开" else "关"}；" +
            "已选择 ${memoryProfiles.count { it.enabled && it.conversation.isGroup }} 个群聊、${memoryProfiles.count { it.enabled && !it.conversation.isGroup }} 个私聊；保存 ${memoryProfiles.sumOf { it.messages.size }} 条往来。" +
            "记忆开关不改变回复范围和群聊 @ 策略")
        if (cfg.aiMemoryEnabled && memoryProfiles.none { it.enabled }) {
            HistoryLog.add("聊天记忆提醒：尚无已启用档案；遇到新群时默认建立本地记忆，已有关闭或移除设置保留；私聊请在「管理各聊天记忆」里手动勾选。")
        }
        val startMessage = if (svc == null) {
            "正在连接无障碍服务，连上后会自动接管"
        } else {
            "助手已启动：${startupSummary()}"
        }
        Toast.makeText(this, startMessage, Toast.LENGTH_LONG).show()
        updateStatus()
    }

    // COMMON-BEGIN: ui.group-status
    private fun groupReplyStatus(): String =
        if (!com.miaomiao.assistant.core.ReplyModePolicy.usesAi(cfg.replyMode))
            "当前${com.miaomiao.assistant.core.ReplyModePolicy.label(cfg.replyMode)}，未启用 AI 回复"
        else if (AppConfig.normalizeAutoReplyScope(cfg.autoReplyScope) == AppConfig.SCOPE_PRIVATE)
            "当前回复范围仅私聊，群聊不参与（永不跳过名单除外）"
        else com.miaomiao.assistant.core.GroupReplyReadiness.summary(
            cfg.aiGroupMode, cfg.groupLists.white, cfg.aiGroupWhitelist)
    // COMMON-END: ui.group-status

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
            4 -> "只用 AI（失败不回落规则）"
            5 -> "全部关闭（配置保留）"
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
            emptyWhitelist && cfg.aiGroupWhitelistOnly ->
                "AI 群白名单为空：开启名单限制后，群聊规则和备用话术都不回复任何群。"
            !cfg.aiGroupWhitelistOnly ->
                "AI 群名单限制未开启：规则与备用话术仍遵守黑名单和所选 @ 策略。"
            else ->
                "规则和备用话术会跟随 AI 群白名单（${cfg.aiGroupWhitelist.size} 个群）。"
        }
    }

    /** 让“继承首页人设 / 独立内置人格”二选一在界面上看得见，避免选了预设毫无变化。 */
    private fun updateRewriteStyleButton() {
        if (!::rewriteStyleButton.isInitialized) return
        val profiles = cfg.rewriteProfiles()
        val active = profiles.firstOrNull { it.id == cfg.activeRewriteProfileId }
        rewriteStyleButton.text = if (active != null)
            "✍️ 自定义改写方案：${active.name}（${profiles.size} 套）喵"
        else if (profiles.isEmpty())
            "✍️ 自定义改写方案：还没存（点我新建）喵"
        else
            "✍️ 自定义改写方案：未启用（${profiles.size} 套，点我选）喵"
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
        refreshTsundereVisibility()
    }

    // COMMON-BEGIN: ui.tsundere-visibility
    /** 傲娇模式只属于内置蓝色大肥鱼；继承别的人格或自己建卡时整行隐藏。 */
    private fun refreshTsundereVisibility() {
        if (!::cbAiTsundere.isInitialized) return
        val visible = !cbAiPersonaInheritMain.isChecked && selectedAiPreset == "bigfish"
        val flag = if (visible) View.VISIBLE else View.GONE
        cbAiTsundere.visibility = flag
        if (::tsundereHint.isInitialized) tsundereHint.visibility = flag
        if (::bigfishVoiceBox.isInitialized) bigfishVoiceBox.visibility = flag
    }

    // COMMON-END: ui.tsundere-visibility
    private fun showAiPersonaPicker() {
        if (cfg.customCards().isNotEmpty()) {
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("选择 AI 人格").setItems(arrayOf("内置人格", "我的人格")) { _, which ->
                if (which == 0) showBuiltinAiPicker() else {
                    val cards = cfg.customCards()
                    showPersonaChoices("我的人格", cards.map { it.name to it.role }, cards.indexOfFirst { it.key == selectedAiPreset }) { n ->
                        selectedAiPreset = cards[n].key; cfg.selectAiPersona(selectedAiPreset); cbAiPersonaInheritMain.isChecked = false; updateAiPersonaStatus()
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
            cfg.selectAiPersona(selectedAiPreset)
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
        body.addView(hint("本窗口可切换人格对照同一句来信，不修改托管人格。保留最多 6 轮，切换人格/语境或关闭即丢弃。每次点生成会访问已配置 AI，可能含重写用量；不读取真实聊天、不发送 QQ、不写入档案或成就。试聊结果会记入处理历史，方便导出比较。"))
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
        val personaButton = com.miaomiao.assistant.ui.UiAnnotations.content(Button(this).apply { text = "本窗口人格：${selectedPersona.name}" })
        body.addView(personaButton, 1)
        personaButton.setOnClickListener {
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this).annotatedTitle("选择试聊人格（不改托管设置）")
                .setItems(arrayOf("跟随当前设置 · ${currentPersona.name}", "从共享人格库选择", "我的人格卡")) { _, which ->
                    fun select(persona: PersonaProvider.AiPersona) {
                        selectedPersona = persona
                        turns.clear()
                        transcript.clear()
                        personaButton.text = "本窗口人格：${selectedPersona.name}"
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
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("同一句来信对照不同人格")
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
        val dialog = com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("AI 试聊")
            .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(body) }))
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
        if (target.examples.size >= 3) com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("示例已满，替换哪组？")
            .setItems(target.examples.map { it.incoming }.toTypedArray()) { _, n -> save(target.examples.toMutableList().apply { set(n, example) }) }
            .setNegativeButton("取消", null).show()
        else com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle("保存为「${target.name}」的示例？")
            .setMessage("${example.incoming}\n→ ${example.reply}")
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ -> save(target.examples + example) }.show()
    }

    private fun updateAiMemoryStatus() {
        if (!::aiMemoryStatus.isInitialized) return
        val profiles = ChatMemoryStore.allProfiles(cfg)
        val selected = profiles.count { it.enabled }
        val messages = profiles.sumOf { it.messages.size }
        aiMemoryStatus.text = "当前：${if (cfg.aiMemoryEnabled) "总开关已开启" else "总开关已关闭，暂停所有记忆读写"}\n" +
            "已选择 $selected 个聊天 · 本机共保存 $messages 条往来\n" +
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
            list.addView(infoText("还没有识别到聊天。先打开一次 QQ 聊天让助手识别，或点下面的「添加聊天」。"))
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
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
            .setTitle("各聊天记忆")
            .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(scroll))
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
        if (!cfg.aiMemoryEnabled) body.addView(infoText("总开关当前关闭，保存后还需打开总开关才会读写记忆。"))
        body.addView(hint(if (conversation.isGroup) "群聊只记近期往来，不把不同成员的个人信息合并。" else "私聊会整理明确的称呼、偏好、学习、项目和计划；回复时按话题检索，手动确认优先。"))
        val capacity = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText(profile.maxMessages.toString())
        }
        body.addView(com.miaomiao.assistant.ui.UiAnnotations.label(infoText("最多保存消息条数（4～1000，偶数；来信和回复各算一条）")))
        body.addView(capacity)
        body.addView(Button(this).apply {
            val limit = ChatMemoryPolicy.defaultCapacity(conversation.isGroup)
            text = "设为默认 $limit 条"
            setOnClickListener { capacity.setText(limit.toString()) }
        })
        body.addView(hint(if (conversation.isGroup) "群聊每次最多参考 30 条往来。" else
            "最多保存 1000 条往来和 128 条长期信息。优先最近 20 轮，按话题补充旧对话。每次最多发送 64 条历史消息（合计 8000 字符）和 12 条长期信息给配置的 AI 服务。"))
        val status = infoText(ChatMemoryStore.updatedLabel(profile))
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
        val dialog = com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
            .setTitle(conversation.label)
            .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(body) }))
            .setNegativeButton("取消", null)
            .setNeutralButton("清空记忆", null)
            .setPositiveButton("保存", null)
            .create()
        remove.setOnClickListener {
            com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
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
                if (max == null || max !in 4..ChatMemoryPolicy.MAX_MESSAGES || max % 2 != 0) {
                    capacity.error = "请输入 4～1000 之间的偶数"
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
                com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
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
            body.addView(infoText(ChatMemoryStore.updatedLabel(profile)))
            if (!conversation.isGroup) {
                body.addView(sectionTitle("长期信息（点条目可修改或删除）"))
                body.addView(hint("最多 ${ChatMemoryPolicy.MAX_FACTS} 条。手动确认的条目优先，自动提取不会覆盖你的修正。问句、假设和引述不会自动成为长期信息。"))
                profile.facts.forEach { fact ->
                    body.addView(Button(this).apply {
                        text = "${if (fact.key.startsWith("手动:")) "✓ 手动确认" else "自动提取"}\n${fact.text}"
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setOnClickListener {
                            com.miaomiao.assistant.ui.SettingsDialogBuilder(this@MainActivity).setTitle("管理这条长期信息")
                                .setMessage(fact.text + "\n\n记录时间：" + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(fact.at)) + "\n来源：" + fact.source.ifBlank { "旧版记录，未保留原话" })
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
        com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle(conversation.label)
            .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(ScrollView(this).apply { addView(body) }))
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
            addView(hint("填写 2～160 字的事实或聊天偏好。这里是聊天参考资料，不是给 AI 的指令；不保存密码、验证码等敏感内容。"))
            addView(input)
        }
        val dialog = com.miaomiao.assistant.ui.SettingsDialogBuilder(this).setTitle(if (original == null) "补充长期信息" else "纠正长期信息")
            .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(body)).setNegativeButton("取消", null).setPositiveButton("保存", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!ChatMemoryStore.saveFact(cfg, conversation, original, input.text.toString())) {
                    input.error = "请填写 2～160 字的非敏感内容；最多保存 ${ChatMemoryPolicy.MAX_FACTS} 条。若原条目已变化，请重新打开。"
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
        val dialog = com.miaomiao.assistant.ui.SettingsDialogBuilder(this)
            .setTitle("添加聊天记忆设置")
            .setView(com.miaomiao.assistant.ui.SettingsPageStyle.dialogContent(body))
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
