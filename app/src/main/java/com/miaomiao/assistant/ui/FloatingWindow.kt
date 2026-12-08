package com.miaomiao.assistant.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.miaomiao.assistant.MainActivity
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.TextProcessor
import com.miaomiao.assistant.core.PersonaCatalog
import com.miaomiao.assistant.core.AiPersonaGroup
import com.miaomiao.assistant.core.AchievementTracker
import com.miaomiao.assistant.service.QQAccessibilityService
import com.miaomiao.assistant.util.HistoryLog

/**
 * 悬浮球 = 功能中枢（两种球，可并存）：
 *
 * 1) 人设快捷球（勾选「显示悬浮球」后常驻，任何模式都显示，切到 QQ 也不消失）：
 *    - 点一下：展开可拖动、边框可调节尺寸的控制面板；有后台消息提醒时点一下=跳回会话
 *    - 按住上边框移动，拖动下/右边框调整尺寸；缩小到阈值后自动收回成球
 *
 * 2) 透明吸附球（「发送时改写」模式自动开启）：完全透明，贴在 QQ 发送按钮上，
 *    点发送位置 = 喵化发送（先改写、再发送），输入框为空时自动隐藏不挡"+"。
 *
 * 所有窗口都使用 applicationContext，保证切到其它 App 时悬浮球不消失。
 */
object FloatingWindow {

    /**
     * 单指边框手势：内容区交给按钮，顶部边框移动，右/下边框调整真实窗口尺寸。
     * 窗口尺寸而不是 View scale 会随手势更新，这样缩小后不会留下透明挡触摸区。
     */
    private class EdgePanel(context: Context, private val edgePx: Int) : FrameLayout(context) {
        companion object {
            const val NONE = 0
            const val MOVE = 1
            const val BOTTOM = 2
            const val RIGHT = 3
            const val CORNER = 4
            const val LEFT = 5
            const val BOTTOM_LEFT = 6
        }

        var onMove: ((dx: Int, dy: Int) -> Unit)? = null
        var onResize: ((mode: Int, dx: Int, dy: Int, startW: Int, startH: Int) -> Boolean)? = null
        var onDismiss: (() -> Unit)? = null
        var onStart: ((mode: Int) -> Unit)? = null

        private var mode = NONE
        private var downRawX = 0f
        private var downRawY = 0f
        private var startW = 0
        private var startH = 0
        private var overDismiss = false

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startW = width
                    startH = height
                    mode = when {
                        event.y < edgePx && event.x < width - edgePx * 2 -> MOVE
                        event.y > height - edgePx && event.x < edgePx -> BOTTOM_LEFT
                        event.y > height - edgePx && event.x > width - edgePx -> CORNER
                        event.y > height - edgePx -> BOTTOM
                        event.x < edgePx && event.y >= edgePx -> LEFT
                        event.x > width - edgePx && event.y >= edgePx -> RIGHT
                        else -> NONE
                    }
                    if (mode != NONE) {
                        onStart?.invoke(mode)
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    return super.dispatchTouchEvent(event)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (mode == NONE) return super.dispatchTouchEvent(event)
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (mode == MOVE) onMove?.invoke(dx, dy)
                    else {
                        val wasOverDismiss = overDismiss
                        overDismiss = onResize?.invoke(mode, dx, dy, startW, startH) == true
                        if (overDismiss && !wasOverDismiss) performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    }
                    alpha = if (overDismiss) 0.55f else 1f
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mode == NONE) return super.dispatchTouchEvent(event)
                    if (event.actionMasked == MotionEvent.ACTION_UP && overDismiss) onDismiss?.invoke()
                    overDismiss = false
                    alpha = 1f
                    mode = NONE
                    return true
                }
            }
            return super.dispatchTouchEvent(event)
        }
    }

    /** 先按完整内容测量，再把整列等比例放进真实窗口，缩小后也不会裁掉按钮。 */
    private class PanelContentLayout(context: Context, private val contentWidth: Int) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val content = getChildAt(0)
            content.measure(
                View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            setMeasuredDimension(
                View.resolveSize(content.measuredWidth, widthMeasureSpec),
                View.resolveSize(content.measuredHeight, heightMeasureSpec)
            )
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val content = getChildAt(0)
            val scale = minOf(
                width.toFloat() / content.measuredWidth.coerceAtLeast(1),
                height.toFloat() / content.measuredHeight.coerceAtLeast(1)
            )
            content.pivotX = 0f
            content.pivotY = 0f
            content.scaleX = scale
            content.scaleY = scale
            content.layout(0, 0, content.measuredWidth, content.measuredHeight)
            content.translationX = (width - content.measuredWidth * scale) / 2f
            content.translationY = (height - content.measuredHeight * scale) / 2f
        }
    }

    // 人设快捷球直径（dp）：圆形悬浮球与二级球统一尺寸基准
    private const val BALL_SIZE_DP = 52

    // 人设快捷球（可见）
    private var hubView: TextView? = null
    private var hubParams: WindowManager.LayoutParams? = null
    private var panelView: EdgePanel? = null
    private var panelParams: WindowManager.LayoutParams? = null
    /** Last dimensions above the dismiss threshold; used when a shrink gesture hides the panel. */
    private var lastStablePanelWidth = 0
    private var lastStablePanelHeight = 0
    // 透明吸附球（发送时改写模式）
    private var attachView: TextView? = null
    private var attachParams: WindowManager.LayoutParams? = null

    private var dragDx = 0f
    private var dragDy = 0f
    private var dragged = false

    private val handler = Handler(Looper.getMainLooper())
    private val singleTapRunnable = Runnable { QQAccessibilityService.instance?.miaohuaSend() }

    // 吸附球上次定位校验日志的 key，用于位置没变时不重复刷日志
    private var lastAttachLogKey = ""
    // 悬浮窗权限缺失时只提示一次，权限恢复后重新允许提示。
    private var overlayPermissionWarningLogged = false

    // 兼容旧调用方的面板状态名；实际使用单个可调整尺寸面板。
    private var ringVisible = false
    private var personaCategory = AiPersonaGroup.NATURAL

    private const val PANEL_WIDTH_DP = 320
    private const val PANEL_OPEN_MIN_WIDTH_DP = 180
    private const val PANEL_OPEN_MIN_HEIGHT_DP = 150
    private const val PANEL_DISMISS_WIDTH_DP = 160
    private const val PANEL_DISMISS_HEIGHT_DP = 120
    private const val PANEL_EDGE_DP = 18

    // 后台消息提醒(D)：QQ 不在前台时来消息，球上亮"回"，点球跳回对应会话
    private var pendingOpen: PendingIntent? = null
    private var pendingTitle: String? = null
    private var pendingCount = 0

    fun isShowing(): Boolean = hubView != null || attachView != null
    fun isAttachShowing(): Boolean = attachView != null

    /** 是否已获得悬浮窗权限（API 23+ 需要运行时授权） */
    fun canShow(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    /** 跳到系统悬浮窗授权页 */
    fun openSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + context.packageName)
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    // ================= 人设快捷球 =================

    /** 显示/更新人设快捷球（可拖动，显示人设简称）。已显示则只刷新文字。 */
    @SuppressLint("ClickableViewAccessibility")
    fun show(context: Context) {
        val appCtx = context.applicationContext
        if (hubView != null) {
            refreshBadge(appCtx)
            return
        }
        if (!canShow(appCtx)) {
            logOverlayPermissionMissing()
            return
        }
        overlayPermissionWarningLogged = false
        val tv = makeHubBall(appCtx)
        val lp = WindowManager.LayoutParams(
            dp(appCtx, BALL_SIZE_DP),
            dp(appCtx, BALL_SIZE_DP),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(appCtx, 16)
            y = dp(appCtx, 120)
        }
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm.addView(tv, lp)
        hubView = tv
        hubParams = lp
        refreshBadge(appCtx)
    }

    /** 人设被切换后刷新球上文字 */
    fun refreshPersonaText(context: Context) {
        refreshBadge(context.applicationContext)
    }

    /** 一键急停/恢复：切换紧急停止，收掉吸附球/二级环，同步球上文字 */
    fun toggleEmergencyStop(context: Context) {
        val c = AppConfig(context)
        c.emergencyStop = !c.emergencyStop
        if (c.emergencyStop) hubView?.text = "停" else refreshBadge(context)
        if (c.emergencyStop) {
            hideAttach(context, "紧急停止")
            hidePersonaRing(context)
        }
        HistoryLog.add(if (c.emergencyStop) "已紧急停止" else "已恢复运行")
        Toast.makeText(context, if (c.emergencyStop) "已紧急停止（再点一下恢复）" else "已恢复运行", Toast.LENGTH_SHORT).show()
    }

    /** 后台消息提醒(D)：记录待跳转的会话，球上亮"回"（由通知监听调用） */
    fun markBackgroundMessage(context: Context, title: String, openIntent: PendingIntent?) {
        pendingTitle = title.take(12)
        pendingOpen = openIntent
        pendingCount++
        refreshBadge(context)
        HistoryLog.add("悬浮球提醒：新消息[$title]（点球跳回）")
    }

    /** 刷新球上文字/颜色：有未读提醒显示"回"并变红，否则恢复人设简称 */
    private fun refreshBadge(context: Context) {
        val tv = hubView ?: return
        if (AppConfig(context.applicationContext).emergencyStop) {
            tv.text = "停"
            setRoundColor(tv, "#CCD32F2F")
        } else if (pendingOpen != null) {
            tv.text = if (pendingCount > 1) "回$pendingCount" else "回"
            setRoundColor(tv, "#CCD32F2F")
        } else {
            val mode = AppConfig(context.applicationContext).replyMode
            tv.text = when (mode) { 4 -> "AI"; 5 -> "停"; 1 -> "改"; else -> personaShort(context.applicationContext) }
            setRoundColor(tv, "#CC4A3B32")
        }
    }

    /** 自动回复结果回显：球上短暂显示 ✓(绿)=已回 / ✗(红)=失败，2 秒后恢复原样 */
    fun showReplyResult(context: Context, success: Boolean) {
        val tv = hubView ?: return
        tv.text = if (success) "✓" else "✗"
        setRoundColor(tv, if (success) "#CC2E7D32" else "#CCD32F2F")
        handler.postDelayed({ refreshBadge(context.applicationContext) }, 2000L)
    }

    /** 点球时若存在未读提醒则跳回会话并返回 true，否则返回 false（继续展开菜单） */
    private fun consumePendingMessage(context: Context): Boolean {
        val pi = pendingOpen ?: return false
        val t = pendingTitle ?: ""
        pendingOpen = null
        pendingTitle = null
        pendingCount = 0
        refreshBadge(context)
        runCatching { pi.send(context, 0, null) }
        HistoryLog.add("已点悬浮球跳到聊天：$t")
        return true
    }

    // ================= 透明吸附球 =================

    /** 吸附到 QQ 发送按钮（发送时改写模式）。sendRect = 上报的发送按钮坐标。 */
    @SuppressLint("ClickableViewAccessibility")
    fun attachSend(context: Context, sendRect: Rect) {
        val appCtx = context.applicationContext
        if (!canShow(appCtx)) {
            logOverlayPermissionMissing()
            return
        }
        overlayPermissionWarningLogged = false
        if (sendRect.width() <= 0 || sendRect.height() <= 0) return
        // 覆盖球尺寸紧贴发送按钮走（随窗口大小自动缩放）；不设大兜底，否则小窗 152x88 的按钮会被最小尺寸撑大、上下溢出而“看起来偏上”。
        // 仅保留 16dp 极小兜底，防止极端塌缩到不可点。
        val floor = dp(appCtx, 16)
        val ballW = sendRect.width().coerceAtLeast(floor)
        val ballH = sendRect.height().coerceAtLeast(floor)
        // FLAG_LAYOUT_IN_SCREEN 让 overlay 的 x/y 与 getBoundsInScreen 同一坐标系：
        // 全屏/分屏/小窗/自由拖动一致，不再需要上移状态栏高度
        val px = sendRect.centerX() - ballW / 2
        val py = sendRect.centerY() - ballH / 2
        logAttach(sendRect, px, py, ballW, ballH)

        if (attachView != null) {
            attachParams?.let { lp ->
                lp.x = px
                lp.y = py
                lp.width = ballW
                lp.height = ballH
                val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                runCatching { wm.updateViewLayout(attachView!!, lp) }
            }
            return
        }
        val tv = makeAttachBall(appCtx)
        val lp = WindowManager.LayoutParams(
            ballW,
            ballH,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = px
            this.y = py
        }
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm.addView(tv, lp)
        attachView = tv
        attachParams = lp
        HistoryLog.add("发送时改写的那个小按钮：已显示")
    }

    private fun logOverlayPermissionMissing() {
        if (overlayPermissionWarningLogged) return
        overlayPermissionWarningLogged = true
        HistoryLog.add("悬浮窗权限未开启：悬浮球和发送时改写按钮暂时无法显示")
    }

    /** 隐藏透明吸附球（发送时改写模式：输入框为空/离开 QQ 时调用） */
    fun hideAttach(context: Context, reason: String = "自动收起") {
        val wasShowing = attachView != null
        attachView?.let {
            val wm = context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            runCatching { wm.removeView(it) }
        }
        attachView = null
        attachParams = null
        if (wasShowing) HistoryLog.add("发送时改写的那个小按钮：已隐藏（$reason）")
    }

    /** 定位校验日志闭环：位置/偏移变化时记录一次，方便核对覆盖球到底盖在哪个坐标 */
    private fun logAttach(sendRect: Rect, px: Int, py: Int, w: Int, h: Int) {
        val key = "${sendRect.left},${sendRect.top},${sendRect.width()}x${sendRect.height()}|$px,$py,${w}x$h"
        if (key == lastAttachLogKey) return
        lastAttachLogKey = key
        HistoryLog.debug(
            "发送按钮定位校验：发送原始=(${sendRect.left},${sendRect.top},${sendRect.width()}x${sendRect.height()}) → 覆盖球=($px,$py,${w}x$h)"
        )
    }

    // ================= 内部 =================

    /** 人设快捷球：可拖动，点一下展开二级菜单（长按不再急停，避免和拖动冲突） */
    @SuppressLint("ClickableViewAccessibility")
    private fun makeHubBall(context: Context): TextView =
        TextView(context).apply {
            tag = "hub_ball"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setRoundColor(this, "#CC4A3B32")
            elevation = dp(context, 8).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                foreground = RippleDrawable(ColorStateList.valueOf(Color.argb(90, 255, 255, 255)), null, null)
            }
            setOnClickListener {
                if (dragged) {
                    dragged = false
                    return@setOnClickListener
                }
                runCatching { AchievementTracker.recordFloatingTap(context, AppConfig(context.applicationContext)) }
                // 有后台消息提醒时：点球 = 跳回对应会话，不展开二级菜单
                if (consumePendingMessage(context)) return@setOnClickListener
                togglePersonaRing(context)
            }
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        dragged = false
                        hidePersonaRing(context)
                        dragDx = event.rawX - (hubParams?.x ?: 0)
                        dragDy = event.rawY - (hubParams?.y ?: 0)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val lp = hubParams ?: return@setOnTouchListener false
                        val bounds = screenBounds(context, lp.width, lp.height)
                        val dx = event.rawX - lp.x - dragDx
                        val dy = event.rawY - lp.y - dragDy
                        if (Math.abs(dx) > dp(context, 10) || Math.abs(dy) > dp(context, 10)) {
                            dragged = true
                        }
                        lp.x = (event.rawX - dragDx).toInt().coerceIn(bounds[0], bounds[1])
                        lp.y = (event.rawY - dragDy).toInt().coerceIn(bounds[2], bounds[3])
                        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                        runCatching { wm.updateViewLayout(this, lp) }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragged) snapToEdge(context)
                        else performClick()
                    }
                    MotionEvent.ACTION_CANCEL -> Unit
                }
                true
            }
        }

    /** 吸附球：不可拖动、点击=立即喵化发送；始终透明，不向用户暴露定位覆盖层。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun makeAttachBall(context: Context): TextView =
        TextView(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
            }
            // The accessibility service may report the ball's touch before the click
            // callback runs. Arm self-action protection on DOWN so this deliberate tap
            // is not mistaken for the user taking over and hiding the ball mid-click.
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    QQAccessibilityService.instance?.markSelfAction()
                }
                false
            }
            setOnClickListener {
                if (dragged) {
                    dragged = false
                    return@setOnClickListener
                }
                singleTapRunnable.run()
            }
        }

    /** 展开/收起可拖动、可调整真实窗口尺寸的控制面板。 */
    fun togglePersonaRing(context: Context) {
        if (ringVisible) {
            hidePersonaRing(context)
            return
        }
        val appCtx = context.applicationContext
        val cfg = AppConfig(appCtx)
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = appCtx.resources.displayMetrics
        val margin = dp(appCtx, 10)
        val topInset = sendBallUpOffset(appCtx) + margin
        val minWidth = dp(appCtx, PANEL_OPEN_MIN_WIDTH_DP)
        val minHeight = dp(appCtx, PANEL_OPEN_MIN_HEIGHT_DP)
        val maxWidth = (dm.widthPixels - margin * 2).coerceAtLeast(minWidth)
        val maxHeight = (dm.heightPixels - topInset - margin).coerceAtLeast(minHeight)
        val width = (cfg.floatingPanelWidth.takeIf { it > 0 } ?: dp(appCtx, PANEL_WIDTH_DP))
            .coerceIn(minWidth, maxWidth)

        val panel = EdgePanel(appCtx, dp(appCtx, PANEL_EDGE_DP))
        panel.setPadding(dp(appCtx, 14), dp(appCtx, 12), dp(appCtx, 14), dp(appCtx, 12))
        panel.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(appCtx, 22).toFloat()
            setColor(Color.argb(244, 255, 249, 244))
            setStroke(dp(appCtx, 1), Color.argb(90, 74, 59, 50))
        }

        val column = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
        }
        val header = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(appCtx).apply {
            text = "QQ喵喵助手"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(74, 59, 50))
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(appCtx, 42), 1f))
        val shrink = TextView(appCtx).apply {
            text = "−"
            contentDescription = "缩小控制面板"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(74, 59, 50))
            setOnClickListener { resizePanel(appCtx, -dp(appCtx, 28), -dp(appCtx, 28), maxWidth, maxHeight) }
        }
        header.addView(shrink, LinearLayout.LayoutParams(dp(appCtx, 38), dp(appCtx, 42)))
        val enlarge = TextView(appCtx).apply {
            text = "+"
            contentDescription = "放大控制面板"
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(74, 59, 50))
            setOnClickListener { resizePanel(appCtx, dp(appCtx, 28), dp(appCtx, 28), maxWidth, maxHeight) }
        }
        header.addView(enlarge, LinearLayout.LayoutParams(dp(appCtx, 38), dp(appCtx, 42)))
        val close = TextView(appCtx).apply {
            text = "×"
            contentDescription = "关闭控制面板"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(74, 59, 50))
            setPadding(dp(appCtx, 10), 0, dp(appCtx, 4), 0)
            setOnClickListener { hidePersonaRing(appCtx) }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(appCtx, 40), dp(appCtx, 42)))
        column.addView(header)

        val content = LinearLayout(appCtx).apply { orientation = LinearLayout.VERTICAL }
        content.addView(TextView(appCtx).apply {
            val ai = PersonaCatalog.selectedAi(cfg.personaName, cfg.aiPersonaPreset, cfg.aiPersonaInheritMain)
            text = "改写／规则：${cfg.personaName}　AI：${ai.name}${if (cfg.aiPersonaInheritMain) "（跟随）" else "（独立）"}\n上边框移动，下边框缩放全部内容"
            textSize = 12f
            setTextColor(Color.rgb(118, 102, 92))
            setPadding(0, 0, 0, dp(appCtx, 8))
        })

        for (mode in listOf(4, 1, 5)) content.addView(Button(appCtx).apply {
            text = (if (cfg.replyMode == mode) "✓ " else "") + com.miaomiao.assistant.core.ReplyModePolicy.label(mode)
            isAllCaps = false
            setOnClickListener {
                ReplyModeControls.switchTo(appCtx, mode)
                hidePersonaRing(appCtx)
                Toast.makeText(appCtx, "已切换：${com.miaomiao.assistant.core.ReplyModePolicy.label(mode)}", Toast.LENGTH_SHORT).show()
            }
        })
        val emergency = Button(appCtx).apply {
            isAllCaps = false
            text = if (cfg.emergencyStop) "▶ 继续运行" else "■ 紧急停止"
            setTextColor(Color.WHITE)
            setRoundedButtonColor(this, if (cfg.emergencyStop) "#4CAF50" else "#D32F2F")
            setOnClickListener { toggleEmergencyStop(appCtx); hidePersonaRing(appCtx) }
        }
        content.addView(emergency, LinearLayout.LayoutParams(-1, dp(appCtx, 44)))
        content.addView(TextView(appCtx).apply {
            text = "选择改写／规则人格"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(74, 59, 50))
            setPadding(0, dp(appCtx, 10), 0, dp(appCtx, 4))
        })
        content.addView(Button(appCtx).apply {
            isAllCaps = false
            text = "分类：${personaCategory.label}（点击切换）"
            setOnClickListener {
                val groups = AiPersonaGroup.values()
                personaCategory = groups[(personaCategory.ordinal + 1) % groups.size]
                hidePersonaRing(appCtx)
                togglePersonaRing(appCtx)
            }
        })
        val personaGrid = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
        }
        PersonaCatalog.all.filter { it.group == personaCategory }.map { it.rewrite }.chunked(4).forEach { personas ->
            val row = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            personas.forEach { persona ->
                val button = Button(appCtx).apply {
                    isAllCaps = false
                    text = persona.short
                    textSize = 12f
                    setPadding(0, 0, 0, 0)
                    setRoundedButtonColor(this, if (persona.name == cfg.personaName) "#FF8A65" else "#FFF1EA")
                    setTextColor(if (persona.name == cfg.personaName) Color.WHITE else Color.rgb(74, 59, 50))
                    setOnClickListener { selectPersona(appCtx, persona.name); hidePersonaRing(appCtx) }
                }
                row.addView(button, LinearLayout.LayoutParams(0, dp(appCtx, 42), 1f).apply {
                    marginStart = dp(appCtx, 2)
                    marginEnd = dp(appCtx, 2)
                })
            }
            repeat(4 - personas.size) {
                row.addView(TextView(appCtx), LinearLayout.LayoutParams(0, dp(appCtx, 42), 1f))
            }
            personaGrid.addView(row)
        }
        content.addView(personaGrid)
        val test = Button(appCtx).apply {
            isAllCaps = false
            text = "🧪 测试回复改写"
            setRoundedButtonColor(this, "#5C8DB8")
            setTextColor(Color.WHITE)
            setOnClickListener {
                hidePersonaRing(appCtx)
                appCtx.startActivity(Intent(appCtx, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(MainActivity.EXTRA_OPEN_TEST, true)
                })
            }
        }
        content.addView(test, LinearLayout.LayoutParams(-1, dp(appCtx, 44)))
        content.addView(TextView(appCtx).apply {
            text = "拖动下边框或点 − / + 缩放；缩到边界松手可收起"
            textSize = 11f
            setTextColor(Color.rgb(145, 128, 116))
            gravity = Gravity.CENTER
            setPadding(0, dp(appCtx, 4), 0, 0)
        })
        column.addView(content, LinearLayout.LayoutParams(-1, -2))
        val contentWidth = dp(appCtx, PANEL_WIDTH_DP) - panel.paddingLeft - panel.paddingRight
        val scaledContent = PanelContentLayout(appCtx, contentWidth)
        scaledContent.addView(column, FrameLayout.LayoutParams(contentWidth, -2))
        panel.addView(scaledContent, FrameLayout.LayoutParams(-1, -1))

        column.measure(
            View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val defaultHeight = (column.measuredHeight *
            (width - panel.paddingLeft - panel.paddingRight).toFloat() / contentWidth).toInt() +
            panel.paddingTop + panel.paddingBottom
        val height = (cfg.floatingPanelHeight.takeIf { it > 0 } ?: defaultHeight)
            .coerceIn(minHeight, maxHeight)
        lastStablePanelWidth = width
        lastStablePanelHeight = height
        val hubSize = dp(appCtx, BALL_SIZE_DP)
        val anchorX = (hubParams?.x ?: 0) + hubSize / 2
        val anchorY = (hubParams?.y ?: 0) + hubSize / 2
        val maxX = (dm.widthPixels - width - margin).coerceAtLeast(margin)
        val maxY = (dm.heightPixels - height - margin).coerceAtLeast(topInset)
        val savedX = cfg.floatingPanelX
        val savedY = cfg.floatingPanelY
        val x = (if (savedX >= 0) savedX else anchorX - width / 2).coerceIn(margin, maxX)
        val y = (if (savedY >= 0) savedY else anchorY - height / 2).coerceIn(topInset, maxY)

        val lp = WindowManager.LayoutParams(
            width, height, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
        var gestureStartX = x
        var gestureStartY = y
        panel.onMove = { dx, dy ->
            panelParams?.let { current ->
                val bounds = screenBounds(appCtx, current.width, current.height)
                current.x = (gestureStartX + dx).coerceIn(bounds[0], bounds[1])
                current.y = (gestureStartY + dy).coerceIn(bounds[2], bounds[3])
                runCatching { wm.updateViewLayout(panel, current) }
            }
        }
        panel.onResize = { mode, dx, dy, startW, startH ->
            val current = panelParams
            if (current == null) {
                false
            } else {
                val resizeMinW = dp(appCtx, PANEL_DISMISS_WIDTH_DP - 12)
                val resizeMinH = dp(appCtx, PANEL_DISMISS_HEIGHT_DP - 12)
                val bottomScale = ((startH + dy).toFloat() / startH.coerceAtLeast(1)).coerceIn(
                    maxOf(resizeMinW.toFloat() / startW, resizeMinH.toFloat() / startH),
                    minOf(maxWidth.toFloat() / startW, maxHeight.toFloat() / startH)
                )
                val newW = when (mode) {
                    EdgePanel.BOTTOM -> (startW * bottomScale).toInt().coerceAtLeast(resizeMinW)
                    EdgePanel.RIGHT, EdgePanel.CORNER -> (startW + dx).coerceAtLeast(resizeMinW)
                    EdgePanel.LEFT, EdgePanel.BOTTOM_LEFT -> (startW - dx).coerceAtLeast(resizeMinW)
                    else -> startW
                }.coerceAtMost(maxWidth)
                val newH = when (mode) {
                    EdgePanel.BOTTOM -> (startH * bottomScale).toInt().coerceAtLeast(resizeMinH)
                    EdgePanel.CORNER, EdgePanel.BOTTOM_LEFT -> (startH + dy).coerceAtLeast(resizeMinH)
                    else -> startH
                }.coerceAtMost(maxHeight)
                current.width = newW
                current.height = newH
                if (mode == EdgePanel.LEFT || mode == EdgePanel.BOTTOM_LEFT) {
                    current.x = (gestureStartX + dx).coerceAtMost(gestureStartX + startW - resizeMinW)
                }
                if (newW > dp(appCtx, PANEL_DISMISS_WIDTH_DP)) lastStablePanelWidth = newW
                if (newH > dp(appCtx, PANEL_DISMISS_HEIGHT_DP)) lastStablePanelHeight = newH
                val bounds = screenBounds(appCtx, newW, newH)
                current.x = current.x.coerceIn(bounds[0], bounds[1])
                current.y = current.y.coerceIn(bounds[2], bounds[3])
                runCatching { wm.updateViewLayout(panel, current) }
                newW <= dp(appCtx, PANEL_DISMISS_WIDTH_DP) || newH <= dp(appCtx, PANEL_DISMISS_HEIGHT_DP)
            }
        }
        panel.onDismiss = { hidePersonaRing(appCtx) }
        panel.onStart = {
            gestureStartX = panelParams?.x ?: x
            gestureStartY = panelParams?.y ?: y
        }
        runCatching { wm.addView(panel, lp) }.onFailure { return }
        panelView = panel
        panelParams = lp
        ringVisible = true
    }

    /** 收起控制面板。保留旧方法名，避免通知和急停路径改变行为。 */
    fun hidePersonaRing(context: Context) {
        val appCtx = context.applicationContext
        panelParams?.let { lp ->
            val cfg = AppConfig(appCtx)
            cfg.floatingPanelX = lp.x
            cfg.floatingPanelY = lp.y
            cfg.floatingPanelWidth = if (lp.width <= dp(appCtx, PANEL_DISMISS_WIDTH_DP)) {
                lastStablePanelWidth.coerceAtLeast(dp(appCtx, PANEL_OPEN_MIN_WIDTH_DP))
            } else lp.width
            cfg.floatingPanelHeight = if (lp.height <= dp(appCtx, PANEL_DISMISS_HEIGHT_DP)) {
                lastStablePanelHeight.coerceAtLeast(dp(appCtx, PANEL_OPEN_MIN_HEIGHT_DP))
            } else lp.height
        }
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        panelView?.let { runCatching { wm.removeView(it) } }
        panelView = null
        panelParams = null
        ringVisible = false
    }

    /** 通过标题栏按钮调整真实面板尺寸，中心点尽量保持不动。 */
    private fun resizePanel(context: Context, dw: Int, dh: Int, maxWidth: Int, maxHeight: Int) {
        val panel = panelView ?: return
        val lp = panelParams ?: return
        val minW = dp(context, PANEL_OPEN_MIN_WIDTH_DP)
        val minH = dp(context, PANEL_OPEN_MIN_HEIGHT_DP)
        val oldW = lp.width
        val oldH = lp.height
        val newW = (oldW + dw).coerceIn(minW, maxWidth)
        val newH = (oldH + dh).coerceIn(minH, maxHeight)
        lp.x -= (newW - oldW) / 2
        lp.y -= (newH - oldH) / 2
        lp.width = newW
        lp.height = newH
        val bounds = screenBounds(context, newW, newH)
        lp.x = lp.x.coerceIn(bounds[0], bounds[1])
        lp.y = lp.y.coerceIn(bounds[2], bounds[3])
        lastStablePanelWidth = newW
        lastStablePanelHeight = newH
        runCatching { (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(panel, lp) }
    }

    /** 选中一个人设：写配置 + 更新球上文字 + 提示 */
    private fun selectPersona(context: Context, name: String) {
        val cfg = AppConfig(context)
        if (cfg.personaName == name) return
        cfg.personaName = name
        refreshBadge(context)
        Toast.makeText(context, "人设切换：$name", Toast.LENGTH_SHORT).show()
    }

    private fun shortOf(context: Context, name: String): String =
        TextProcessor.builtinPersonas().firstOrNull { it.name == name }?.short ?: "喵"

    private fun personaShort(context: Context): String =
        shortOf(context, AppConfig(context).personaName)

    /** 实测：QQ 上报的发送按钮坐标比实际位置低约一个"状态栏高度"，按设备自适应 */
    private fun sendBallUpOffset(context: Context, fullscreen: Boolean = true): Int {
        // 分屏/悬浮窗下 QQ 不上报「低一个状态栏」的坐标偏移，无需上移
        if (!fullscreen) return 0
        val res = context.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else 100
    }

    /** 把 TextView 设为圆形纯色底（悬浮球 / 二级球统一切圆） */
    private fun setRoundColor(v: TextView, colorHex: String) {
        v.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (v.tag == "hub_ball" && colorHex == "#CC4A3B32") {
                colors = intArrayOf(AppTheme.color("#FFFFB74D"), AppTheme.color(colorHex), AppTheme.color("#FF6D4C41"))
                orientation = GradientDrawable.Orientation.TL_BR
                setStroke(dp(v.context, 2), Color.argb(220, 255, 255, 255))
            } else setColor(AppTheme.color(colorHex))
        }
    }

    private fun setRoundedButtonColor(v: TextView, colorHex: String) {
        v.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(v.context, 14).toFloat()
            setColor(AppTheme.color(colorHex))
        }
    }

    /** 悬浮球可拖动范围 [minX, maxX, minY, maxY]：夹在屏幕内，顶部避开状态栏 */
    private fun screenBounds(context: Context, width: Int, height: Int): IntArray {
        val dm = context.resources.displayMetrics
        val topInset = sendBallUpOffset(context)
        val maxX = (dm.widthPixels - width).coerceAtLeast(0)
        val maxY = (dm.heightPixels - height).coerceAtLeast(topInset)
        return intArrayOf(0, maxX, topInset, maxY)
    }

    /** 松手后带一点点回弹地贴到最近的左/右边缘（撞墙弹一下再吸附） */
    private fun snapToEdge(context: Context) {
        val lp = hubParams ?: return
        val view = hubView ?: return
        val appCtx = context.applicationContext
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = screenBounds(appCtx, lp.width, lp.height)
        val dm = appCtx.resources.displayMetrics
        val targetX = if (lp.x + lp.width / 2 < dm.widthPixels / 2) bounds[0] else bounds[1]
        lp.y = lp.y.coerceIn(bounds[2], bounds[3])
        wm.updateViewLayout(view, lp)
        val startX = lp.x
        ValueAnimator.ofInt(startX, targetX).apply {
            duration = 320
            interpolator = OvershootInterpolator(1.2f)
            addUpdateListener { a ->
                lp.x = a.animatedValue as Int
                runCatching { wm.updateViewLayout(view, lp) }
            }
        }.start()
    }

    fun hide(context: Context) {
        hidePersonaRing(context)
        val appCtx = context.applicationContext
        hubView?.let {
            val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            runCatching { wm.removeView(it) }
        }
        hubView = null
        hubParams = null
        hideAttach(appCtx, "关闭悬浮窗")
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density + 0.5f).toInt()
}
