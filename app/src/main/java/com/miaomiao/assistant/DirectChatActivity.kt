package com.miaomiao.assistant

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.view.MotionEvent
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import java.io.File
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.drawerlayout.widget.DrawerLayout
import androidx.core.view.GravityCompat
import com.miaomiao.assistant.chat.*
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.PersonaProvider
import com.miaomiao.assistant.ui.*

/** Native chat layout: history drawer, open transcript and a two-row composer. */
class DirectChatActivity : Activity(), ThemeScopeOwner {
    override val chatAppearance: Boolean get() = true
    private lateinit var controller: DirectChatController
    private lateinit var cfg: AppConfig
    private lateinit var drawer: DrawerLayout
    private lateinit var heading: TextView
    private lateinit var status: TextView
    private lateinit var search: Button
    private lateinit var attachmentPanel: LinearLayout
    private lateinit var attachmentStrip: LinearLayout
    private lateinit var selectionBar: LinearLayout
    private val selectedConversations = linkedSetOf<String>()
    private var selecting = false
    private var pendingCamera = ""
    private var draftAttachmentKey = ""
    private lateinit var thinking: Button
    private lateinit var holdToTalk: Button
    private lateinit var voiceStatus: TextView
    private var voiceMode = false
    private var voiceRecorder: DirectVoiceRecorder? = null
    private var cancelRecording = false
    private var transcribing = false
    private var voiceStartedAt = 0L
    private var voiceResultUntil = 0L
    private val voiceUiHandler = Handler(Looper.getMainLooper())
    private val voiceTicker = object : Runnable {
        override fun run() {
            if (voiceRecorder != null && ::voiceStatus.isInitialized) {
                renderVoiceFeedback()
                voiceUiHandler.postDelayed(this, 500L)
            }
        }
    }
    private var recognitionToken = 0
    private var speechApi: DirectSpeechApi? = null
    private lateinit var history: ImageButton
    private lateinit var newChat: ImageButton
    private lateinit var more: ImageButton
    private lateinit var send: ImageButton
    private lateinit var input: EditText
    private lateinit var scroll: ScrollView
    private lateinit var transcript: LinearLayout
    private lateinit var welcome: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var historySearch: EditText
    private var shownId = ""
    private var showingDraft = false
    private var exportBody = ""
    private val rows = linkedMapOf<String, MessageRow>()
    private fun themeColor(value: String) = AppTheme.color(this, value)
    private val canvas get() = themeColor("#FFFBF7")
    private val ink get() = themeColor("#4A3B32")
    private val muted get() = themeColor("#77695F")
    private val accent get() = themeColor("#A9472A")
    private data class MessageRow(val view: LinearLayout, val body: TextView, val label: TextView,
                                  val reason: TextView, val reasonButton: Button, val actions: LinearLayout,
                                  val retry: ImageButton, val attachments: LinearLayout, val sources: DirectSourcePill,
                                  val like: ImageButton, val dislike: ImageButton, var renderedText: String = "", var renderedStatus: String = "")

    override fun onCreate(savedInstanceState: Bundle?) {
        com.miaomiao.assistant.ui.AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        cfg = AppConfig(this)
        controller = lastNonConfigurationInstance as? DirectChatController ?: DirectChatController(applicationContext)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = canvas
        window.navigationBarColor = if (android.os.Build.VERSION.SDK_INT >= 26) canvas else ink
        // System bar contrast is configured by AppTheme.
        pendingCamera = savedInstanceState?.getString("camera").orEmpty()
        build()
        render()
    }

    override fun onStart() { super.onStart(); controller.listener = { render() }; render() }
    override fun onStop() {
        controller.listener = null; controller.checkpoint()
        voiceUiHandler.removeCallbacks(voiceTicker)
        cancelVoice(false); recognitionToken++; speechApi?.cancel(); speechApi = null; transcribing = false
        super.onStop()
    }
    override fun onRetainNonConfigurationInstance(): Any = controller
    override fun onDestroy() {
        controller.listener = null
        if (!isChangingConfigurations) controller.stop()
        super.onDestroy()
    }

    private fun build() {
        drawer = DrawerLayout(this).apply {
            setBackgroundColor(canvas)
            setScrimColor(Color.TRANSPARENT)
            setDrawerTitle(GravityCompat.START, "对话记录")
        }
        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvas)
            isFocusableInTouchMode = true
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        history = iconButton(DirectChatIcon.Kind.MENU, "打开对话记录") { showHistory() }
        top.addView(history, LinearLayout.LayoutParams(dp(48), dp(48)))
        heading = text("", 16f).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
        }
        top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        newChat = iconButton(DirectChatIcon.Kind.NEW_CHAT, "开启新对话") {
            if (DirectChatPolicy.isNewConversation(controller.active)) toast("已在新会话中喵")
            else if (controller.create()) { hideKeyboard(); drawer.closeDrawers() }
        }
        top.addView(newChat, LinearLayout.LayoutParams(dp(48), dp(48)))
        main.addView(top, LinearLayout.LayoutParams(-1, dp(56)))
        status = text("", 12f).apply {
            setTextColor(accent); setPadding(dp(22), dp(4), dp(22), dp(6))
            setOnClickListener { if (!controller.busy) serviceSettings() }
        }
        main.addView(status)
        val conversationArea = FrameLayout(this)
        transcript = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(14), dp(22), dp(20))
        }
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; clipToPadding = false
            addView(transcript, FrameLayout.LayoutParams(-1, -2))
        }
        conversationArea.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        welcome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(24), 0, dp(24), dp(16))
            addView(ImageView(this@DirectChatActivity).apply {
                setImageDrawable(DirectChatIcon(DirectChatIcon.Kind.PAW, accent))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { bottomMargin = dp(22) })
            addView(text("嗨！今天想聊些什么？", 21f).apply {
                gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            })
        }
        conversationArea.addView(welcome, FrameLayout.LayoutParams(-1, -1))
        main.addView(conversationArea, LinearLayout.LayoutParams(-1, 0, 1f))

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = surface("#FFFFFF", 28).apply { setStroke(dp(1), themeColor("#EADDD2")) }
            elevation = dp(5).toFloat()
        }
        input = EditText(this).apply {
            hint = "发消息"; textSize = 16f; setTextColor(ink); setHintTextColor(themeColor("#B8AAA0"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 1; maxLines = 5; minimumHeight = dp(52); gravity = Gravity.TOP
            filters = arrayOf(InputFilter.LengthFilter(DirectChatPolicy.MAX_INPUT))
            setPadding(dp(8), dp(10), dp(8), dp(12)); background = null
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!showingDraft) controller.draft(s.toString())
                    if (::send.isInitialized) renderSend()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        attachmentStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        composer.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(attachmentStrip)
        }, LinearLayout.LayoutParams(-1, -2))
        composer.addView(input, LinearLayout.LayoutParams(-1, -2))
        holdToTalk = action("按住说话转文字", {}).apply {
            visibility = View.GONE; background = null; minimumHeight = dp(52)
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { cancelRecording = false; startVoice(); true }
                    MotionEvent.ACTION_MOVE -> {
                        cancelRecording = event.y < -dp(28)
                        if (voiceRecorder != null) text = if (cancelRecording) "松开取消" else "松开转文字，上滑取消"
                        if (voiceRecorder != null) renderVoiceFeedback()
                        true
                    }
                    MotionEvent.ACTION_UP -> { view.performClick(); if (cancelRecording) cancelVoice() else finishVoice(); true }
                    MotionEvent.ACTION_CANCEL -> { cancelVoice(); true }
                    else -> false
                }
            }
        }
        composer.addView(holdToTalk, LinearLayout.LayoutParams(-1, -2))
        voiceStatus = text("", 12f).apply {
            gravity = Gravity.CENTER
            setTextColor(accent)
            setPadding(dp(8), 0, dp(8), dp(4))
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        composer.addView(voiceStatus, LinearLayout.LayoutParams(-1, -2))
        val tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val chips = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        thinking = chip("深度思考", DirectChatIcon.Kind.THINK) {
            controller.thinking(if (thinking.isSelected) "off" else "always")
        }.apply { setOnLongClickListener { if (!controller.busy) chooseThinking(); true } }
        search = chip("智能搜索", DirectChatIcon.Kind.SEARCH) { controller.search(!controller.active.search) }
        chips.addView(thinking, LinearLayout.LayoutParams(-2, dp(38)))
        chips.addView(search, LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(6) })
        tools.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chips)
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        more = iconButton(DirectChatIcon.Kind.PLUS, "拍照、相册和文件") { toggleAttachments() }
        tools.addView(more, LinearLayout.LayoutParams(dp(42), dp(44)).apply { marginStart = dp(4) })
        send = iconButton(DirectChatIcon.Kind.SEND, "发送消息") { submit() }
        tools.addView(send, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(4) })
        composer.addView(tools, LinearLayout.LayoutParams(-1, dp(44)))
        main.addView(composer, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = dp(12); marginEnd = dp(12); topMargin = dp(8); bottomMargin = dp(6)
        })
        attachmentPanel = buildAttachmentPanel()
        main.addView(attachmentPanel, LinearLayout.LayoutParams(-1, -2))
        main.addView(text("内容由 AI 生成，仅供参考", 10f).apply {
            gravity = Gravity.CENTER; setTextColor(themeColor("#B8AAA0"))
            setPadding(0, dp(3), 0, dp(7))
        })
        drawer.addView(main, DrawerLayout.LayoutParams(-1, -1))
        val panel = buildHistoryPanel()
        val drawerWidth = minOf((resources.displayMetrics.widthPixels * 0.80f).toInt(), dp(360))
        drawer.addView(panel, DrawerLayout.LayoutParams(drawerWidth, -1, Gravity.START))
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                main.translationX = drawerWidth * slideOffset
                main.background = surface("#FFFBF7", if (slideOffset > 0f) 28 else 0)
                main.clipToOutline = slideOffset > 0f
            }
        })
        setContentView(drawer)
    }

    private fun setDraft(value: String) {
        if (input.text.toString() == value) return
        showingDraft = true; input.setText(value); input.setSelection(input.length()); showingDraft = false
    }

    private fun renderSend() {
        val hasContent = input.text.isNotBlank() || controller.active.draftAttachments.isNotEmpty()
        send.isEnabled = !controller.importing && !transcribing && voiceRecorder == null
        val kind = when {
            controller.busy -> DirectChatIcon.Kind.STOP
            voiceMode -> DirectChatIcon.Kind.KEYBOARD
            hasContent -> DirectChatIcon.Kind.SEND
            else -> DirectChatIcon.Kind.VOICE
        }
        send.contentDescription = when (kind) {
            DirectChatIcon.Kind.STOP -> "停止生成"
            DirectChatIcon.Kind.KEYBOARD -> "切换至文字输入"
            DirectChatIcon.Kind.SEND -> "发送消息"
            else -> "切换至语音转文字"
        }
        val filled = controller.busy || hasContent
        send.setImageDrawable(DirectChatIcon(kind, if (filled) Color.WHITE else ink))
        send.background = surface(if (filled) "#A9472A" else "#FFFFFF", 20)
        input.visibility = if (voiceMode) View.GONE else View.VISIBLE
        holdToTalk.visibility = if (voiceMode) View.VISIBLE else View.GONE
    }

    private fun submit() {
        if (controller.busy) { controller.stop(); return }
        if (voiceMode) {
            voiceMode = false; renderSend(); input.requestFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            return
        }
        if (input.text.isBlank() && controller.active.draftAttachments.isEmpty()) {
            voiceMode = true; hideKeyboard(); attachmentPanel.visibility = View.GONE; updateAttachmentIcon(); renderSend()
            return
        }
        val problem = controller.send(input.text.toString())
        if (problem != null) toast(problem) else {
            setDraft(""); attachmentPanel.visibility = View.GONE; updateAttachmentIcon()
        }
    }

    private fun render() {
        val conversation = controller.active
        val switched = shownId != conversation.id
        val nearBottom = scroll.getChildAt(0).height - scroll.scrollY - scroll.height < dp(110)
        heading.text = if (conversation.messages.isEmpty() && conversation.title == "新对话") "" else conversation.title
        search.isEnabled = !controller.busy && !controller.importing
        styleChip(search, conversation.search, DirectChatIcon.Kind.SEARCH)
        search.contentDescription = if (conversation.search) "关闭智能搜索" else "开启智能搜索"
        val thinkingSupported = com.miaomiao.assistant.core.AiRequestPolicy.supportsThinking(cfg.aiBaseUrl, DirectChatConnection(this).settings(cfg).model)
        thinking.isEnabled = !controller.busy && !controller.importing && thinkingSupported
        val thinkingEnabled = when (conversation.thinking) {
            "always" -> true
            "off" -> false
            else -> cfg.aiThinkingMode != "off"
        }
        styleChip(thinking, thinkingSupported && thinkingEnabled, DirectChatIcon.Kind.THINK)
        thinking.contentDescription = if (!thinkingSupported) "此模型未适配思考开关，跟随服务默认行为" else when (conversation.thinking) {
            "always" -> "深度思考已开启，点按关闭，长按更多设置"
            "off" -> "深度思考已关闭，点按开启，长按更多设置"
            else -> "深度思考跟随 AI 服务设置，点按切换，长按更多设置"
        }
        val inputBusy = transcribing || voiceRecorder != null
        history.isEnabled = !controller.busy && !controller.importing && !inputBusy; newChat.isEnabled = history.isEnabled; more.isEnabled = history.isEnabled
        thinking.isEnabled = thinking.isEnabled && !inputBusy; search.isEnabled = search.isEnabled && !inputBusy
        drawer.setDrawerLockMode(if (controller.busy || controller.importing || inputBusy) DrawerLayout.LOCK_MODE_LOCKED_CLOSED else DrawerLayout.LOCK_MODE_UNLOCKED)
        val problem = controller.notice ?: controller.readyProblem()
        status.text = problem ?: controller.progress
        status.visibility = if (status.text.isBlank()) View.GONE else View.VISIBLE
        if (switched) {
            shownId = conversation.id; rows.clear(); transcript.removeAllViews(); setDraft(conversation.draft)
        }
        renderSend()
        renderVoiceFeedback()
        renderDraftAttachments()
        welcome.visibility = if (conversation.messages.isEmpty()) View.VISIBLE else View.GONE
        scroll.visibility = if (conversation.messages.isEmpty()) View.GONE else View.VISIBLE
        val ids = conversation.messages.map { it.id }.toSet()
        rows.keys.filter { it !in ids }.toList().forEach { rows.remove(it)?.let { row -> transcript.removeView(row.view) } }
        val lastAnswer = conversation.messages.lastOrNull { it.role == "assistant" }?.id
        conversation.messages.forEach { message ->
            val row = rows.getOrPut(message.id) { createMessage(message).also { transcript.addView(it.view) } }
            val displayed = message.text.ifBlank {
                if (message.status == "generating") (if (message.reasoning.isNotBlank()) "正在思考…" else "正在回复…") else "未生成回答"
            }
            if (row.renderedText != displayed || row.renderedStatus != message.status) {
                row.body.text = if (message.status == "generating" || message.role == "user") displayed else DirectChatMarkdown.render(displayed)
                row.renderedText = displayed; row.renderedStatus = message.status
            }
            val error = message.role == "assistant" && message.status in setOf("stopped", "error")
            row.label.text = if (error) message.label else ""
            row.label.visibility = if (error) View.VISIBLE else View.GONE
            if (row.reason.text.toString() != message.reasoning) row.reason.text = message.reasoning
            row.reasonButton.visibility = if (message.reasoning.isBlank()) View.GONE else View.VISIBLE
            row.actions.visibility = if (message.role == "assistant" && message.status != "generating") View.VISIBLE else View.GONE
            row.retry.visibility = if (message.id == lastAnswer) View.VISIBLE else View.GONE
            row.retry.isEnabled = !controller.busy
            row.like.setImageDrawable(DirectChatIcon(DirectChatIcon.Kind.LIKE, if (message.feedback == 1) accent else muted))
            row.dislike.setImageDrawable(DirectChatIcon(DirectChatIcon.Kind.DISLIKE, if (message.feedback == -1) accent else muted))
            row.like.isSelected = message.feedback == 1; row.dislike.isSelected = message.feedback == -1
            if (row.attachments.tag != message.attachments.map { it.id }) {
                row.attachments.removeAllViews()
                message.attachments.forEach { attachment -> row.attachments.addView(attachmentView(attachment, false)) }
                row.attachments.tag = message.attachments.map { it.id }
            }
            row.sources.bind(message.sources)
        }
        if (drawer.isDrawerOpen(GravityCompat.START)) refreshHistory()
        if (switched || nearBottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun createMessage(message: DirectMessage): MessageRow {
        val own = message.role == "user"
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(if (own) dp(16) else 0, if (own) dp(12) else dp(6), if (own) dp(16) else 0, if (own) dp(12) else dp(2))
            if (own) background = surface("#FFE8D7", 18)
            layoutParams = LinearLayout.LayoutParams(if (own) -2 else -1, -2).apply {
                bottomMargin = dp(24)
                if (own) { gravity = Gravity.END; marginStart = dp(44) }
            }
        }
        val label = text("", 12f).apply { setTextColor(muted); setPadding(0, 0, 0, dp(8)); visibility = View.GONE }
        box.addView(label)
        val reason = text("", 14f).apply {
            visibility = View.GONE; setTextColor(muted); setTextIsSelectable(true); setPadding(dp(12), dp(8), dp(8), dp(14))
            background = surface("#F7EFE8", 10); setLineSpacing(dp(4).toFloat(), 1f)
        }
        val reasonButton = action("思考过程  ▾", {}).apply {
            visibility = View.GONE; setTextColor(muted); background = null; gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        reasonButton.setOnClickListener {
            val opening = reason.visibility != View.VISIBLE
            reason.visibility = if (opening) View.VISIBLE else View.GONE
            reasonButton.text = if (opening) "思考过程  ▴" else "思考过程  ▾"
        }
        box.addView(reasonButton); box.addView(reason)
        val attached = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(attached)
        val body = text("", 16f).apply { setTextIsSelectable(true); setLineSpacing(dp(6).toFloat(), 1f) }
        body.setOnLongClickListener { messageMenu(message.id); true }
        box.addView(body)
        val sourcesButton = DirectSourcePill(this) {
            showSources(controller.active.messages.firstOrNull { it.id == message.id }?.sources.orEmpty())
        }.apply { visibility = View.GONE }
        box.addView(sourcesButton)
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(iconButton(DirectChatIcon.Kind.COPY, "复制回答") {
            copy(controller.active.messages.firstOrNull { it.id == message.id }?.text.orEmpty())
        }, LinearLayout.LayoutParams(dp(40), dp(44)))
        val like = iconButton(DirectChatIcon.Kind.LIKE, "赞，记录在本机") { controller.feedback(message.id, 1) }
        val dislike = iconButton(DirectChatIcon.Kind.DISLIKE, "不赞，记录在本机") { controller.feedback(message.id, -1) }
        actions.addView(like, LinearLayout.LayoutParams(dp(40), dp(44)))
        actions.addView(dislike, LinearLayout.LayoutParams(dp(40), dp(44)))
        actions.addView(iconButton(DirectChatIcon.Kind.SHARE, "分享回答") {
            share(controller.active.messages.firstOrNull { it.id == message.id }?.text.orEmpty())
        }, LinearLayout.LayoutParams(dp(40), dp(44)))
        actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val retry = iconButton(DirectChatIcon.Kind.RETRY, "重新生成最后一条回答") {
            confirm("重新生成？", "会替换最后一条回答，并再次调用 AI 服务。") { controller.retry()?.let(::toast) }
        }
        actions.addView(retry, LinearLayout.LayoutParams(dp(40), dp(44)))
        box.addView(actions, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        return MessageRow(box, body, label, reason, reasonButton, actions, retry, attached, sourcesButton, like, dislike)
    }

    private fun visibleConversations(): List<DirectConversation> {
        val query = historySearch.text.toString().trim()
        return DirectChatPolicy.ordered(controller.conversations).filter { conversation ->
            conversation.title.contains(query, true) || conversation.messages.any { it.text.contains(query, true) || it.attachments.any { a -> a.name.contains(query, true) } }
        }
    }

    private fun historyMenu(anchor: View, conversation: DirectConversation) {
        if (controller.busy || controller.importing) return
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = surface("#FFFFFF", 18) }
        val popup = PopupWindow(panel, dp(212), -2, true).apply {
            setBackgroundDrawable(surface("#FFFFFF", 18)); elevation = dp(10).toFloat(); isOutsideTouchable = true
        }
        fun item(label: String, kind: DirectChatIcon.Kind, destructive: Boolean = false, run: () -> Unit) {
            val color = if (destructive) Color.parseColor("#C44F4F") else ink
            panel.addView(TextView(this).apply {
                text = label; textSize = 16f; gravity = Gravity.CENTER_VERTICAL; setTextColor(color)
                setPadding(dp(18), dp(12), dp(18), dp(12)); minimumHeight = dp(52); compoundDrawablePadding = dp(18)
                setCompoundDrawables(DirectChatIcon(kind, color).apply { setBounds(0, 0, dp(22), dp(22)) }, null, null, null)
                setOnClickListener { popup.dismiss(); run() }
            }, LinearLayout.LayoutParams(-1, -2))
            if (!destructive) panel.addView(View(this).apply { setBackgroundColor(themeColor("#EFE7E0")) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        item("重命名", DirectChatIcon.Kind.EDIT) { rename(conversation.id) }
        item(if (conversation.pinned) "取消置顶" else "置顶", DirectChatIcon.Kind.PIN) { controller.pin(conversation.id); refreshHistory() }
        item("多选", DirectChatIcon.Kind.MULTI) { selecting = true; selectedConversations.add(conversation.id); refreshHistory() }
        item("删除", DirectChatIcon.Kind.DELETE, true) {
            confirm("删除「" + conversation.title + "」？", "本机对话和不再使用的附件将被删除。") { controller.deleteMany(setOf(conversation.id)); refreshHistory() }
        }
        val location = IntArray(2); anchor.getLocationOnScreen(location)
        val x = (resources.displayMetrics.widthPixels * 0.18f).toInt()
        val y = (location[1] + dp(34)).coerceIn(dp(68), maxOf(dp(68), resources.displayMetrics.heightPixels - dp(270)))
        popup.showAtLocation(drawer, Gravity.TOP or Gravity.START, x, y)
    }

    private fun chatSettings() {
        startActivityForResult(Intent(this, DirectChatSettingsActivity::class.java).putExtra("conversation", controller.activeId), 65)
    }

    private fun toggleAttachments() {
        val opening = attachmentPanel.visibility != View.VISIBLE
        if (opening) { hideKeyboard(); rebuildRecentImages() }
        attachmentPanel.visibility = if (opening) View.VISIBLE else View.GONE
        updateAttachmentIcon()
    }
    private fun updateAttachmentIcon() {
        more.setImageDrawable(DirectChatIcon(if (attachmentPanel.visibility == View.VISIBLE) DirectChatIcon.Kind.CLOSE else DirectChatIcon.Kind.PLUS, ink))
        more.contentDescription = if (attachmentPanel.visibility == View.VISIBLE) "收起附件面板" else "拍照、相册和文件"
    }

    private fun buildAttachmentPanel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; visibility = View.GONE
        setPadding(dp(16), dp(12), dp(16), dp(10))
        val recent = LinearLayout(this@DirectChatActivity).apply { orientation = LinearLayout.HORIZONTAL }
        addView(HorizontalScrollView(this@DirectChatActivity).apply { isHorizontalScrollBarEnabled = false; addView(recent) })
        val row = LinearLayout(this@DirectChatActivity)
        fun tile(label: String, icon: DirectChatIcon.Kind, run: () -> Unit) {
            row.addView(LinearLayout(this@DirectChatActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = surface("#F4EEE8", 20)
                contentDescription = label; isClickable = true
                addView(ImageView(this@DirectChatActivity).apply { setImageDrawable(DirectChatIcon(icon, ink)) }, LinearLayout.LayoutParams(dp(28), dp(28)))
                addView(text(label, 15f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
                setOnClickListener { run() }
            }, LinearLayout.LayoutParams(0, dp(100), 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        }
        tile("拍照", DirectChatIcon.Kind.CAMERA) { capturePhoto() }
        tile("相册", DirectChatIcon.Kind.IMAGE) { chooseAttachment(true) }
        tile("文件", DirectChatIcon.Kind.FILE) { chooseAttachment(false) }
        addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        addView(hint("选择后点发送才上传；每条最多 9 个附件，每个最多 32 MB。"))
    }

    private fun rebuildRecentImages() {
        val recent = (attachmentPanel.getChildAt(0) as HorizontalScrollView).getChildAt(0) as LinearLayout
        recent.removeAllViews()
        controller.attachmentFiles.recentImages().forEach { attachment ->
            recent.addView(attachmentView(attachment, false).apply {
                setOnClickListener { controller.addRecent(attachment) }
                contentDescription = "添加最近使用的图片"
            }, LinearLayout.LayoutParams(dp(88), dp(88)).apply { marginEnd = dp(8) })
        }
        recent.addView(action("＋\n更多图片") { chooseAttachment(true) }, LinearLayout.LayoutParams(dp(88), dp(88)))
    }

    private fun chooseAttachment(image: Boolean) {
        if (controller.busy || controller.importing) return
        val remaining = DirectChatPolicy.MAX_ATTACHMENTS - controller.active.draftAttachments.size
        if (remaining <= 0) { toast("每条最多 9 个附件"); return }
        val intent = if (image && android.os.Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).apply {
            type = "image/*"
            if (remaining > 1) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, remaining)
        } else Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = if (image) "image/*" else "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, remaining > 1)
        }
        runCatching { startActivityForResult(intent, if (image) 62 else 63) }.onFailure { toast("无法打开选择器，请检查系统相册或文件管理器") }
    }

    private fun capturePhoto() {
        if (controller.busy || controller.importing) return
        if (controller.active.draftAttachments.size >= 9) { toast("每条最多 9 个附件"); return }
        val file = controller.attachmentFiles.cameraFile()
        val uri = FileProvider.getUriForFile(this, packageName + ".fileprovider", file)
        pendingCamera = file.absolutePath
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri); clipData = ClipData.newRawUri("拍照", uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivityForResult(intent, 64) }.onFailure { pendingCamera = ""; file.delete(); toast("无法打开相机") }
    }

    private fun renderDraftAttachments() {
        val key = controller.active.id + controller.active.draftAttachments.joinToString { it.id }
        if (key == draftAttachmentKey) return
        draftAttachmentKey = key
        attachmentStrip.removeAllViews()
        controller.active.draftAttachments.forEach { attachment -> attachmentStrip.addView(attachmentView(attachment, true),
            LinearLayout.LayoutParams(dp(104), dp(94)).apply { marginEnd = dp(8); bottomMargin = dp(8) }) }
        (attachmentStrip.parent as View).visibility = if (controller.active.draftAttachments.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun attachmentView(attachment: DirectAttachment, removable: Boolean): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)); background = surface("#F7EFE8", 12)
        if (attachment.image) {
            addView(ImageView(this@DirectChatActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = attachment.name
                runCatching { setImageBitmap(BitmapFactory.decodeFile(controller.attachmentFiles.file(attachment).path, BitmapFactory.Options().apply { inSampleSize = 8 })) }
            }, LinearLayout.LayoutParams(-1, dp(52)))
        } else addView(text("▤  " + attachment.name, 12f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, dp(44)))
        if (removable) addView(text("移除 ×", 11f).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(4)); setOnClickListener { controller.removeAttachment(attachment.id) }
        }) else addView(text(attachment.name, 11f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        setOnClickListener {
            runCatching {
                val uri = FileProvider.getUriForFile(this@DirectChatActivity, packageName + ".fileprovider", controller.attachmentFiles.file(attachment))
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, attachment.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure { toast("无法预览该附件，可从文件管理器打开原文件") }
        }
    }

    private fun showSources(sources: List<DirectSource>) {
        DirectSourceSheet.show(this, sources)
    }

    private fun messageMenu(id: String) {
        val message = controller.active.messages.firstOrNull { it.id == id } ?: return
        val user = message.role == "user"
        val labels = if (user) arrayOf("复制", "编辑并重新发送", "分享", "选择文本") else arrayOf("复制", "分享", "重新生成最后一条回答", "选择文本")
        SettingsDialogBuilder(this).setItems(labels) { _, which ->
            when {
                which == 3 -> {
                    val selectable = text(message.text, 16f).apply { setTextIsSelectable(true); setPadding(dp(18), dp(12), dp(18), dp(12)) }
                    SettingsDialogBuilder(this).setTitle("选择文本").setView(ScrollView(this).apply { addView(selectable) }).setNegativeButton("关闭", null).show()
                }
                which == 0 -> copy(message.text)
                user && which == 1 -> {
                    if (controller.busy || controller.importing) { toast("请先结束当前操作"); return@setItems }
                    val field = EditText(this).apply { setText(message.text); minLines = 3; filters = arrayOf(InputFilter.LengthFilter(8000)) }
                    SettingsDialogBuilder(this).setTitle("编辑消息").setMessage("发送后会替换本条及其后的回答。")
                        .setView(field).setNegativeButton("取消", null).setPositiveButton("重新发送") { _, _ -> controller.edit(id, field.text.toString())?.let(::toast) }.show()
                }
                (!user && which == 1) || (user && which == 2) -> share(message.text)
                else -> controller.retry()?.let(::toast)
            }
        }.show()
    }
    private fun share(value: String) {
        runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, value) }, "分享回答")) }
            .onFailure { toast("没有可用的分享应用") }
    }

    private fun voiceSettings(): DirectChatClient.Settings? {
        controller.readyProblem()?.let { toast(it); return null }
        if (!AiEndpoint.isDeepSeek(cfg.aiBaseUrl)) { toast("语音转文字需要官方 DeepSeek 服务"); return null }
        return DirectChatConnection(this).settings(cfg)
    }

    private fun startVoice() {
        if (controller.busy || controller.importing || transcribing || voiceRecorder != null) return
        if (voiceSettings() == null) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 270)
            return
        }
        val file = File(cacheDir, "voice-" + java.util.UUID.randomUUID() + ".wav")
        try {
            voiceRecorder = DirectVoiceRecorder(file).also { it.start() }
            voiceStartedAt = System.currentTimeMillis(); voiceResultUntil = 0L
            holdToTalk.text = "松开转文字，上滑取消"
            voiceUiHandler.removeCallbacks(voiceTicker); voiceUiHandler.post(voiceTicker); render()
        } catch (_: Exception) {
            voiceRecorder?.cancel(); voiceRecorder = null; file.delete()
            toast("无法打开麦克风，请检查录音权限和其他应用占用")
        }
    }

    private fun cancelVoice(refresh: Boolean = true) {
        voiceRecorder?.cancel(); voiceRecorder = null
        voiceUiHandler.removeCallbacks(voiceTicker); voiceStartedAt = 0L; voiceResultUntil = 0L
        if (::holdToTalk.isInitialized) holdToTalk.text = "按住说话转文字"
        if (refresh && ::send.isInitialized) render()
    }

    private fun finishVoice() {
        val recorder = voiceRecorder ?: return
        val settings = voiceSettings() ?: run { cancelVoice(); return }
        voiceRecorder = null; transcribing = true; voiceUiHandler.removeCallbacks(voiceTicker)
        voiceStartedAt = 0L; voiceResultUntil = 0L; holdToTalk.text = "正在转文字…"; render()
        val token = ++recognitionToken
        val chat = controller.activeId
        val api = DirectSpeechApi(budget = {
            com.miaomiao.assistant.core.usage.AiBudgetPolicy.session(cfg,com.miaomiao.assistant.core.usage.AiUsageKind.DIRECT_CHAT,
                settings.base,settings.model,"",0,true)
        }); speechApi = api
        Thread({
            var file: File? = null
            try {
                file = recorder.finish()
                val result = api.transcribe(settings, file) { cfg.allowNetwork }
                runOnUiThread {
                    if (token != recognitionToken || controller.activeId != chat) return@runOnUiThread
                    transcribing = false; speechApi = null; voiceMode = false; holdToTalk.text = "按住说话转文字"
                    val value = (input.text.toString().trim() + " " + result).trim().take(DirectChatPolicy.MAX_INPUT)
                    setDraft(value); controller.draft(value); controller.checkpoint()
                    showVoiceResult("识别完成，可编辑后发送"); render(); input.requestFocus()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (token != recognitionToken) return@runOnUiThread
                    transcribing = false; speechApi = null; holdToTalk.text = "按住说话转文字"
                    showVoiceResult("识别失败，请重试")
                    toast(if (e is IllegalArgumentException || e is IllegalStateException) e.message.orEmpty().take(100) else "语音转文字失败，请检查网络后重试")
                    render()
                }
            } finally { file?.delete(); if (file == null) recorder.cancel() }
        }, "miaomiao-chat-asr").start()
    }

    private fun showVoiceResult(message: String) {
        voiceResultUntil = System.currentTimeMillis() + 2_500L
        if (::voiceStatus.isInitialized) voiceStatus.text = message
        voiceUiHandler.postDelayed({
            if (System.currentTimeMillis() >= voiceResultUntil && ::voiceStatus.isInitialized) renderVoiceFeedback()
        }, 2_550L)
    }

    private fun renderVoiceFeedback() {
        if (!::voiceStatus.isInitialized) return
        val recorder = voiceRecorder
        when {
            recorder != null -> {
                val elapsed = ((System.currentTimeMillis() - voiceStartedAt).coerceAtLeast(0L) / 1000L)
                voiceStatus.text = if (cancelRecording) "● 正在录音  %02d:%02d\n松开取消录音".format(elapsed / 60L, elapsed % 60L)
                    else "● 正在录音  %02d:%02d\n松开后自动转文字 · 上滑取消".format(elapsed / 60L, elapsed % 60L)
                voiceStatus.visibility = View.VISIBLE
            }
            transcribing -> {
                voiceStatus.text = "正在上传并识别…"
                voiceStatus.visibility = View.VISIBLE
            }
            System.currentTimeMillis() < voiceResultUntil -> voiceStatus.visibility = View.VISIBLE
            else -> voiceStatus.visibility = View.GONE
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 270) toast(if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
            "已授权，请按住说话转文字" else "未获得麦克风权限，仍可使用文字输入")
    }

    private fun iconButton(kind: DirectChatIcon.Kind, description: String, action: () -> Unit) = ImageButton(this).apply {
        setImageDrawable(DirectChatIcon(kind, ink)); scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = description; setPadding(dp(12), dp(12), dp(12), dp(12))
        background = RippleDrawable(ColorStateList.valueOf(themeColor("#224A3B32")), surface("#00FFFFFF", 24), null)
        setOnClickListener { action() }
    }

    private fun chip(label: String, kind: DirectChatIcon.Kind, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f; minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER; includeFontPadding = false
        setPadding(dp(10), dp(4), dp(10), dp(4)); compoundDrawablePadding = dp(5)
        setOnClickListener { action() }; styleChip(this, false, kind)
    }

    private fun styleChip(button: Button, selected: Boolean, kind: DirectChatIcon.Kind) {
        val color = if (selected) accent else muted
        button.setTextColor(color)
        button.backgroundTintList = null
        button.background = surface(if (selected) "#FFF1E7" else "#FFFFFF", 19).apply {
            setStroke(dp(1), themeColor(if (selected) "#E8C5B2" else "#EADDD2"))
        }
        button.setCompoundDrawables(DirectChatIcon(kind, color).apply { setBounds(0, 0, dp(16), dp(16)) }, null, null, null)
        button.isSelected = selected
    }

    private fun showPersonaInfo() {
        SettingsDialogBuilder(this).setTitle("对话人格")
            .setMessage("当前人格：" + PersonaProvider.ai(cfg).name + "。短按输入框内的人格按钮可开启或关闭。")
            .setNegativeButton("关闭", null)
            .setPositiveButton("管理人格") { _, _ -> startActivity(Intent(this, PersonaLibraryActivity::class.java)) }.show()
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
    }

    private fun menu() {
        SettingsDialogBuilder(this).setTitle("对话选项")
            .setItems(arrayOf("重新生成最后一条回答", "AI 服务设置", "管理现有人格", "重命名对话", "导出当前对话 TXT", "删除当前对话")) { _, which ->
                when (which) {
                    0 -> confirm("重新生成？", "会替换最后一条回答，并再次调用 AI 服务。") { controller.retry()?.let(::toast) }
                    1 -> serviceSettings()
                    2 -> startActivity(Intent(this, PersonaLibraryActivity::class.java))
                    3 -> rename()
                    4 -> {
                        exportBody = controller.exportText()
                        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"
                            putExtra(Intent.EXTRA_TITLE, controller.active.title.replace(Regex("[\\/:*?\"<>|]"), "_") + ".txt")
                        }, 61)
                    }
                    5 -> confirm("删除当前对话？", "本机记录将被删除，无法撤销。") { controller.delete() }
                }
            }.show()
    }

    private fun showHistory() {
        if (controller.busy || controller.importing || transcribing || voiceRecorder != null) return
        hideKeyboard()
        refreshHistory()
        drawer.openDrawer(GravityCompat.START)
    }

    private fun buildHistoryPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvas)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        historySearch = EditText(this).apply {
            hint = "搜索对话内容…"; isSingleLine = true; textSize = 15f
            setTextColor(ink); setHintTextColor(muted)
            setPadding(dp(18), 0, dp(16), 0); background = surface("#F4EEE8", 24)
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refreshHistory() }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        panel.addView(historySearch, LinearLayout.LayoutParams(-1, dp(48)))
        selectionBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            addView(action("全选") {
                val visible = visibleConversations().map { it.id }
                if (selectedConversations.containsAll(visible)) selectedConversations.removeAll(visible.toSet()) else selectedConversations.addAll(visible)
                refreshHistory()
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(action("删除") {
                val ids = selectedConversations.toSet()
                if (ids.isNotEmpty()) confirm("删除选中的 " + ids.size + " 个对话？", "本机记录及不再使用的附件将被删除，无法撤销。") {
                    controller.deleteMany(ids); selecting = false; selectedConversations.clear(); refreshHistory()
                }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(action("取消") { selecting = false; selectedConversations.clear(); refreshHistory() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        panel.addView(selectionBar)
        historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(16)) }
        panel.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(historyList) },
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        val footer = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        footer.addView(iconButton(DirectChatIcon.Kind.BACK, "返回助手主页") { onBackPressedFromDrawer() }, LinearLayout.LayoutParams(dp(44), dp(48)))
        footer.addView(text("QQ喵喵助手", 15f).apply { typeface = Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        footer.addView(iconButton(DirectChatIcon.Kind.SETTINGS, "AI 服务设置") {
            drawer.closeDrawers(); chatSettings()
        }, LinearLayout.LayoutParams(dp(44), dp(48)))
        panel.addView(footer, LinearLayout.LayoutParams(-1, dp(56)))
        return panel
    }

    private fun refreshHistory() {
        if (!::historyList.isInitialized) return
        historyList.removeAllViews()
        val query = historySearch.text.toString().trim()
        selectionBar.visibility = if (selecting) View.VISIBLE else View.GONE
        val matches = visibleConversations()
        val midnight = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val today = midnight.timeInMillis
        midnight.add(java.util.Calendar.DAY_OF_YEAR, -1)
        val yesterday = midnight.timeInMillis
        midnight.add(java.util.Calendar.DAY_OF_YEAR, -6)
        val week = midnight.timeInMillis
        var lastGroup = ""
        matches.forEach { conversation ->
            val group = if (conversation.pinned) "置顶" else when {
                conversation.updatedAt >= today -> "今天"
                conversation.updatedAt >= yesterday -> "昨天"
                conversation.updatedAt >= week -> "7 天内"
                else -> "更早"
            }
            if (group != lastGroup && query.isEmpty()) {
                historyList.addView(text(group, 12f).apply {
                    setTextColor(muted); setPadding(dp(12), dp(18), dp(12), dp(6))
                })
                lastGroup = group
            }
            historyList.addView(TextView(this).apply {
                text = (if (selecting) (if (conversation.id in selectedConversations) "☑  " else "☐  ") else "") + conversation.title
                textSize = 16f; setTextColor(ink)
                gravity = Gravity.CENTER_VERTICAL; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(12), dp(14), dp(12), dp(14)); minHeight = dp(50)
                val selected = if (selecting) conversation.id in selectedConversations else conversation.id == controller.activeId
                background = surface(if (selected) "#FFE8D7" else "#FFFBF7", 12)
                isSelected = selected; isEnabled = !controller.busy
                setOnClickListener {
                    if (selecting) {
                        if (!selectedConversations.add(conversation.id)) selectedConversations.remove(conversation.id)
                        refreshHistory()
                    } else { controller.select(conversation.id); drawer.closeDrawers(); hideKeyboard() }
                }
                setOnLongClickListener {
                    historyMenu(this, conversation); true
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        if (matches.isEmpty()) historyList.addView(text("没有找到对话", 14f).apply { setPadding(dp(12), dp(24), 0, 0) })
    }

    private fun onBackPressedFromDrawer() {
        drawer.closeDrawers()
        finish()
    }

    private fun chooseThinking() {
        SettingsDialogBuilder(this).setTitle("思考设置")
            .setSingleChoiceItems(arrayOf("跟随现有 AI 服务设置", "关闭思考（需模型支持）", "开启深度思考（需模型支持）"),
                listOf("follow", "off", "always").indexOf(controller.active.thinking)) { dialog, index ->
                controller.thinking(listOf("follow", "off", "always")[index]); dialog.dismiss()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun rename(id: String = controller.activeId) {
        val item = controller.conversations.firstOrNull { it.id == id } ?: return
        val field = EditText(this).apply { setText(item.title); isSingleLine = true; filters = arrayOf(InputFilter.LengthFilter(48)) }
        SettingsDialogBuilder(this).setTitle("重命名对话").setView(field).setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ -> controller.rename(field.text.toString(), id) }.show()
    }

    private fun serviceSettings() = chatSettings()

    override fun onResume() {
        super.onResume()
        if (::controller.isInitialized && ::heading.isInitialized) { controller.reloadSettings(); render() }
    }
    override fun onBackPressed() {
        if (voiceRecorder != null) { cancelVoice(); return }
        if (transcribing) {
            recognitionToken++; speechApi?.cancel(); speechApi = null; transcribing = false
            holdToTalk.text = "按住说话转文字"; render(); return
        }
        if (voiceMode) { voiceMode = false; renderSend(); return }
        if (drawer.isDrawerOpen(GravityCompat.START)) {
            if (selecting) { selecting = false; selectedConversations.clear(); refreshHistory() } else drawer.closeDrawers()
            return
        }
        if (attachmentPanel.visibility == View.VISIBLE) { attachmentPanel.visibility = View.GONE; updateAttachmentIcon(); return }
        if (controller.busy) confirm("停止并返回？", "已收到的内容会保留，下次可重新生成。") { controller.stop(); finish() }
        else finish()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("camera", pendingCamera)
        super.onSaveInstanceState(outState)
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 65 && resultCode == RESULT_OK && data?.getBooleanExtra("conversation_options", false) == true) menu()
        if (requestCode in setOf(62, 63) && resultCode == RESULT_OK) {
            val uris = mutableListOf<Uri>()
            data?.clipData?.let { clip -> for (i in 0 until clip.itemCount) uris += clip.getItemAt(i).uri }
            data?.data?.let { uris += it }
            controller.importAttachments(uris.distinct())
            attachmentPanel.visibility = View.GONE; updateAttachmentIcon()
        }
        if (requestCode == 64) {
            val file = pendingCamera.takeIf { it.isNotBlank() }?.let(::File)
            if (resultCode == RESULT_OK && file?.exists() == true && file.length() > 0) {
                controller.importAttachments(listOf(FileProvider.getUriForFile(this, packageName + ".fileprovider", file)))
            } else file?.delete()
            pendingCamera = ""
        }
        if (requestCode == 61 && resultCode == RESULT_OK && data?.data != null) {
            try {
                // The selected conversation is persisted while the document picker is open.
                // Do not put a long transcript into Android's instance-state Binder parcel.
                val body = exportBody.ifBlank { controller.exportText() }
                contentResolver.openOutputStream(data.data!!)?.use { it.write(body.toByteArray(Charsets.UTF_8)) } ?: error("无输出流")
                toast("对话已导出")
            } catch (_: Exception) { toast("导出失败，请重试") }
        }
        if (requestCode == 61) exportBody = ""
    }

    private fun action(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f; minWidth = 0; minimumWidth = 0
        minimumHeight = dp(46); setTextColor(themeColor("#A9472A"))
        setPadding(dp(12), dp(8), dp(12), dp(8)); backgroundTintList = null; background = surface("#FFF1E7", 12)
        setOnClickListener { action() }
    }
    private fun text(value: String, size: Float) = TextView(this).apply { text = value; textSize = size; setTextColor(ink) }
    private fun surface(color: String, radius: Int) = GradientDrawable().apply { setColor(themeColor(color)); cornerRadius = dp(radius).toFloat() }
    private fun confirm(title: String, message: String, action: () -> Unit) {
        SettingsDialogBuilder(this).setTitle(title).setMessage(message).setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> action() }.show()
    }
    private fun copy(value: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("对话", value))
        toast("已复制")
    }
    private fun toast(value: String) { Toast.makeText(this, value, Toast.LENGTH_LONG).show() }
}
