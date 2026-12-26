package com.miaomiao.assistant.config

import android.content.Context
import android.content.SharedPreferences
import com.miaomiao.assistant.core.ChatTypeMemoryPolicy
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.ChatMemoryStore
import com.miaomiao.assistant.core.AiPersonaCatalog
import com.miaomiao.assistant.core.AiPersonaTastes
import com.miaomiao.assistant.core.PersonaCatalog
import com.miaomiao.assistant.core.CustomPersonaCard
import com.miaomiao.assistant.core.CustomPersonaLibrary
import com.miaomiao.assistant.core.RewriteProfile
import com.miaomiao.assistant.core.RewriteProfileLibrary
import com.miaomiao.assistant.util.HistoryLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全部配置的读写入口。规则类数据（自定义词典、回复规则等）用 JSON 序列化存进 SharedPreferences。
 * 每个 setter 立即持久化（apply），服务端和设置页共享同一个存储。
 */
class AppConfig private constructor(context: Context, private val sp: SharedPreferences) {
    constructor(context: Context) : this(context,
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    init {
        ReplyTimingSettings.migrate(sp)
        if (!sp.getBoolean("ai_flash_default_v1", false)) {
            val base = sp.getString(KEY_AI_BASE_URL, "").orEmpty()
            val previous = sp.getString(KEY_AI_MODEL, "").orEmpty()
            val migrated = AiEndpoint.migrateLegacyDefault(base, previous)
            sp.edit().apply {
                if (migrated != previous) putString(KEY_AI_MODEL, migrated)
                putBoolean("ai_flash_default_v1", true)
            }.apply()
        }
    }

    val applicationContext: Context = context.applicationContext

    companion object {
        const val PREFS_NAME = "miaomiao_config"

        const val KEY_MASTER_ENABLED = "master_enabled"
        const val KEY_PERSONA = "persona"
        const val KEY_ENABLE_SUFFIX = "enable_suffix"
        const val KEY_ENABLE_EMOJI = "enable_emoji"
        const val KEY_ENABLE_PHRASE = "enable_phrase"
        const val KEY_CUSTOM_SUFFIXES = "custom_suffixes"
        const val KEY_CUSTOM_EMOJIS = "custom_emojis"
        const val KEY_CUSTOM_PHRASES = "custom_phrases"
        const val KEY_CUSTOM_RULES = "custom_rules"
        const val KEY_REWRITE_PROFILES = "rewrite_profiles"
        const val KEY_ACTIVE_REWRITE_PROFILE = "rewrite_active_profile"
        const val KEY_PROCESSING_MODE = "processing_mode"
        const val KEY_NIGHT_MODE = "night_mode"
        const val KEY_NIGHT_START = "night_start"
        const val KEY_NIGHT_END = "night_end"
        const val KEY_SILENT_MODE = "silent_mode"
        const val KEY_AUTOREPLY_ENABLED = "autoreply_enabled"
        const val KEY_AUTOREPLY_MODE = "autoreply_mode"
        const val KEY_BACKGROUND_BADGE = "background_badge"
        const val KEY_FAKE_OFF_SECONDS = "fake_off_seconds"
        const val KEY_AUTO_LOCK_AFTER_FAKE_OFF = "auto_lock_after_fake_off"
        const val KEY_AUTOREPLY_SCOPE = "autoreply_scope"
        /** 手动指定"这是群聊"的会话名列表（一行一个，取名字片段匹配）；用户填了就以它为准，最优先 */
        const val KEY_MANUAL_GROUPS = "manual_groups"
        /** 手动指定"这是私聊"的会话名列表 */
        const val KEY_MANUAL_PRIVATES = "manual_privates"
        /** 自动记住的会话类型（JSON：名字 → 是否群聊），下次开机直接用，不必重新判定 */
        const val KEY_CHAT_MEMORY = "chat_type_memory"
        const val KEY_CHAT_MEMORY_EVIDENCE = "chat_type_memory_evidence"
        const val KEY_CHAT_MEMORY_AT = "chat_type_memory_at"
        /** 会话类型记忆的判定器版本；升级判据时可安全清理旧的群聊记忆。 */
        const val KEY_CHAT_MEMORY_VERSION = "chat_type_memory_version"

        /** 白名单：永不跳过的会话（见 `neverSkip` 的注释） */
        const val KEY_NEVER_SKIP = "chat_never_skip"
        /** 记住"哪种点击方式能点开会话"（实测策略 0 常常点不开，要试到策略 1）；
         *  存下来是为了重启后不必再从策略 0 白试一轮（每轮白试 ≈ 2 秒 + 一次无效点击） */
        const val KEY_PREFERRED_CLICK = "preferred_click_strategy"
        const val KEY_REPLY_RULES = "reply_rules"
        /** 群聊中命中回复规则时是否跟随 AI 群白名单/@ 策略：0 不限制，1 白名单，2 白名单且 @。 */
        const val KEY_REPLY_RULES_IN_GROUP_MODE = "reply_rules_in_group_mode"
        const val KEY_REPLY_RULES_SEEDED = "reply_rules_seeded"
        const val KEY_BUILTIN_BANK_VERSION = "builtin_bank_version"
        const val KEY_REPLY_COOLDOWN = "reply_cooldown_sec"
        const val KEY_REPLY_VARIETY = "reply_variety"
        const val KEY_MULTI_REPLY = "multi_reply"
        const val KEY_FALLBACK_ENABLED = "fallback_enabled"
        const val KEY_FALLBACK_REPLIES = "fallback_replies"
        /** 私聊列表预览只有图片/表情时是否也进入会话并用兜底话术回复，默认关闭。 */
        const val KEY_REPLY_NON_TEXT_PRIVATE = "reply_to_non_text_private"
        const val KEY_ASSISTANT_NAME = "assistant_name"
        const val KEY_CONTACT_CALLS = "contact_calls"
        const val KEY_RATE_LIMIT = "rate_limit_per_minute"
        const val KEY_MIN_DELAY = "min_delay_ms"
        const val KEY_MAX_DELAY = "max_delay_ms"
        const val KEY_BLACKLIST = "blacklist"
        const val KEY_BLACKLIST_ALSO_REWRITE = "blacklist_also_rewrite"
        const val KEY_WHITELIST = "whitelist"
        const val KEY_FLOATING_ENABLED = "floating_enabled"
        const val KEY_EMERGENCY_STOP = "emergency_stop"
        const val KEY_TUTORIAL_SEEN = "tutorial_seen"
        /** 本机的可选电池提醒偏好，不随分享配置导入导出。 */
        const val KEY_BATTERY_REMINDER_DISMISSED = "battery_reminder_dismissed"
        const val KEY_RISK_CONSENT = "risk_consent"
        const val KEY_ALLOW_NETWORK = "allow_network"

        // AI 回复（实验）：OpenAI 兼容端点
        const val KEY_AI_ENABLED = "ai_enabled"
        const val KEY_AI_BASE_URL = "ai_base_url"
        const val KEY_AI_API_KEY = "ai_api_key"
        const val KEY_AI_MODEL = "ai_model"
        const val KEY_AI_THINKING_MODE = "ai_thinking_mode"
        const val KEY_AI_THINKING_EFFORT = "ai_thinking_effort"
        const val KEY_SLEEP_STANDBY = "sleep_standby"
        const val KEY_STANDBY_SCAN_ENABLED = "standby_scan_enabled"
        const val KEY_TRIGGER_CURRENT_PAGE = "trigger_current_page"
        const val KEY_TRIGGER_HEARTBEAT = "trigger_heartbeat"
        const val KEY_TRIGGER_NOTIFICATION = "trigger_notification"
        const val KEY_REPLY_CHANNEL = "reply_channel"
        const val KEY_REPLY_MODE = "reply_mode"
        const val KEY_AI_PRIVATE_ONLY = "ai_private_only"
        const val KEY_AI_GROUP_MODE = "ai_group_mode"
        const val KEY_AI_GROUP_WHITELIST = "ai_group_whitelist"
        const val KEY_AI_GROUP_BLACKLIST = "ai_group_blacklist"
        const val KEY_AI_GROUP_WHITELIST_ONLY = "ai_group_whitelist_only"
        const val KEY_AI_GROUP_COOLDOWN_SEC = "ai_group_cooldown_sec"
        const val KEY_AI_REPLY_DELAY_SEC = "ai_reply_delay_sec"
        const val KEY_AI_GROUP_FLOOD_GUARD_SEC = "ai_group_flood_guard_sec"
        const val KEY_AI_GROUP_MAX_PER_HOUR = "ai_group_max_per_hour"
        const val KEY_AI_FAIL_THRESHOLD = "ai_fail_threshold"
        const val KEY_AI_COOLDOWN_MIN = "ai_cooldown_min" // 仅兼容旧配置导入
        const val KEY_AI_COOLDOWN_SEC = "ai_cooldown_sec"
        const val KEY_AI_FALLBACK_TO_TEXT = "ai_fallback_to_text"
        const val KEY_AI_HISTORY_TURNS = "ai_history_turns"
        const val KEY_AI_REPLY_LENGTH = "ai_reply_length"
        const val KEY_AI_MEMORY_ENABLED = "ai_memory_enabled"
        const val KEY_AI_MEMORY_CHAT = "ai_memory_chat"
        const val KEY_AI_MEMORY_OWNER = "ai_memory_owner"
        const val KEY_AI_MEMORY_JSON = "ai_memory_json"
        const val KEY_AI_MEMORY_UPDATED_AT = "ai_memory_updated_at"
        /** 最近识别到的私聊名称，仅用于设置页的选择器；不保存聊天正文。 */
        const val KEY_AI_MEMORY_KNOWN_CHATS = "ai_memory_known_chats"
        /** 每个聊天独立的记忆档案（键为 ReplyIdentity.normalizeChat 后的会话名）。 */
        const val KEY_AI_MEMORY_PROFILES = "ai_memory_profiles"
        const val KEY_AI_MEMORY_MIGRATED = "ai_memory_migrated_v3"
        const val KEY_AI_MEMORY_KNOWN_CONVERSATIONS = "ai_memory_known_conversations"
        const val KEY_AI_MAX_PER_HOUR = "ai_max_per_hour"
        const val KEY_AI_PERSONA_NAME = "ai_persona_name"
        const val KEY_AI_PERSONA_DESC = "ai_persona_desc"
        const val KEY_AI_PERSONA_STYLE = "ai_persona_style"
        const val KEY_AI_PERSONA_TASTES = "ai_persona_tastes"
        const val KEY_AI_PERSONA_SUFFIX = "ai_persona_suffix"
        const val KEY_AI_PROMPT_EXTRA = "ai_prompt_extra"
    // COMMON-BEGIN: config.bigfish-voice-key
        const val KEY_AI_BIGFISH_VOICE = "ai_bigfish_voice"
    // COMMON-END: config.bigfish-voice-key
        /** AI 人格是否继承改写／规则人格；默认关闭。 */
        const val KEY_AI_PERSONA_INHERIT_MAIN = "ai_persona_inherit_main"
        /** 普通 AI 的独立人格名称／ID；关闭继承时使用，兼容人格卡。 */
        const val KEY_AI_PERSONA_PRESET = "ai_persona_preset"
        const val KEY_AI_BANTER = "ai_banter_enabled"
        const val KEY_AI_BANTER_LEVEL = "ai_banter_level"
        // 主动总开关和动作默认关闭；当前仅模拟评估，执行器等待真机节点。
        const val KEY_PROACTIVE_ENABLED = "proactive_enabled"
        const val KEY_PROACTIVE_POST_ENABLED = "proactive_post_enabled"
        const val KEY_PROACTIVE_FORWARD_ENABLED = "proactive_forward_enabled"
        const val KEY_PROACTIVE_QUOTE_TODAY = "proactive_quote_today"
        const val KEY_PROACTIVE_COUNTDOWN = "proactive_countdown"
        const val KEY_PROACTIVE_TIME_WINDOW = "proactive_time_window"
        const val KEY_PROACTIVE_START_HOUR = "proactive_start_hour"
        const val KEY_PROACTIVE_END_HOUR = "proactive_end_hour"
        const val KEY_PROACTIVE_POST_INTERVAL_MIN = "proactive_post_interval_min"
        const val KEY_PROACTIVE_FORWARD_INTERVAL_MIN = "proactive_forward_interval_min"
        const val KEY_PROACTIVE_ALLOW_PRIVATE_FORWARD = "proactive_allow_private_forward"
        const val KEY_PROACTIVE_SENSITIVE_GUARD = "proactive_sensitive_guard"
        const val KEY_PROACTIVE_TARGET_GUARD = "proactive_target_guard"
        const val KEY_MY_NICKNAME = "my_nickname"

        /** 息屏挂机：点屏锁定开关 */
        const val KEY_SLEEP_TAP_LOCK = "sleep_tap_lock"
        /** 亮屏托管时，用户触摸/点击后优先接管手机 */
        const val KEY_USER_TAKEOVER_ENABLED = "user_takeover_enabled"
        const val KEY_USER_TAKEOVER_GRACE_SEC = "user_takeover_grace_sec"
        /** 托管时只在桌面前台尝试自动切回 QQ */
        const val KEY_AUTO_RETURN_QQ_HOME_ONLY = "auto_return_qq_home_only"

        // 诊断与排查
        const val KEY_SHOW_UI_ANNOTATIONS = "show_ui_annotations"
        const val KEY_DEBUG_LOGS = "debug_logs"
        const val KEY_MISCHIEF_ENABLED = "mischief_enabled"
        const val KEY_GAME_LAUNCH_HINT_ENABLED = "game_launch_hint_enabled"
        const val KEY_ACHIEVEMENT_DATA = "achievement_data"
        const val KEY_ACHIEVEMENT_TOAST = "achievement_toast_enabled"
        const val KEY_HIDDEN_ACHIEVEMENT_HINTS = "hidden_achievement_hints"

        // 悬浮控制面板的最后尺寸与位置（像素，按设备保存，不参与功能判定）
        const val KEY_PANEL_X = "floating_panel_x"
        const val KEY_PANEL_Y = "floating_panel_y"
        const val KEY_PANEL_W = "floating_panel_w"
        const val KEY_PANEL_H = "floating_panel_h"

        // 假息屏自我恢复：压黑前把原亮度/模式落盘，进程被杀也能在下次亮屏时恢复
        const val KEY_FAKE_OFF_ORIG_BRIGHTNESS = "fake_off_orig_brightness"
        const val KEY_FAKE_OFF_ORIG_MODE = "fake_off_orig_mode"
        const val KEY_FAKE_OFF_NEEDS_RESTORE = "fake_off_needs_restore"
        const val KEY_FAKE_OFF_NEEDS_RESTORE_AT = "fake_off_needs_restore_at"
        const val KEY_FAKE_OFF_RESTORE_NOTICE_AT = "fake_off_restore_notice_at"

        const val MODE_SEND = "send"
        const val MODE_PUNCTUATION = "punctuation"

        const val SCOPE_ALL = "all"
        const val SCOPE_PRIVATE = "private"
        const val SCOPE_GROUP = "group"

        /** 回复范围的历史 UI 文案。旧版本曾把文案本身写进配置，读取时必须兼容并迁移。 */
        fun normalizeAutoReplyScope(raw: String?): String = when (raw?.trim()) {
            SCOPE_PRIVATE, "只回复私聊", "仅私聊（实验）" -> SCOPE_PRIVATE
            SCOPE_GROUP, "只回复群聊", "仅群聊（实验）" -> SCOPE_GROUP
            SCOPE_ALL, "私聊和群聊都回复", "全部消息（推荐）" -> SCOPE_ALL
            else -> SCOPE_ALL
        }

        fun isKnownAutoReplyScope(raw: String?): Boolean = when (raw?.trim()) {
            SCOPE_ALL, SCOPE_PRIVATE, SCOPE_GROUP,
            "私聊和群聊都回复", "只回复私聊", "只回复群聊",
            "全部消息（推荐）", "仅私聊（实验）", "仅群聊（实验）" -> true
            else -> false
        }

        /** 旧版自动回复模式常量：仅为导入旧配置保留，运行时由触发/执行两轴决定。 */
        const val AUTO_MODE_FOREGROUND = "foreground" // 仅当前聊天页（稳妥）
        const val AUTO_MODE_QQ_NAV = "qq_nav"         // QQ 内自动跳转回复

        private const val MAX_AUTO_BACKUPS = 5

        /** 会话类型记忆的容量上限（超出按最早记住的淘汰） */
        private const val CHAT_MEMORY_MAX = 200
    }

    // ---------- 总开关 ----------
    var masterEnabled: Boolean
        get() = sp.getBoolean(KEY_MASTER_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_MASTER_ENABLED, v).apply()

    // ---------- 人设 ----------
    var personaName: String
        get() = PersonaCatalog.find(sp.getString(KEY_PERSONA, "猫娘").orEmpty())?.name ?: "猫娘"
        set(v) = sp.edit().putString(KEY_PERSONA, PersonaCatalog.find(v)?.name ?: "猫娘").apply()

    var enableSuffix: Boolean
        get() = sp.getBoolean(KEY_ENABLE_SUFFIX, true)
        set(v) = sp.edit().putBoolean(KEY_ENABLE_SUFFIX, v).apply()

    var enableEmoji: Boolean
        get() = sp.getBoolean(KEY_ENABLE_EMOJI, true)
        set(v) = sp.edit().putBoolean(KEY_ENABLE_EMOJI, v).apply()

    /** 句末随机追加小剧场文案（约一半概率） */
    var enablePhrase: Boolean
        get() = sp.getBoolean(KEY_ENABLE_PHRASE, true)
        set(v) = sp.edit().putBoolean(KEY_ENABLE_PHRASE, v).apply()

    var customSuffixes: List<String>
        get() = stringList(sp.getString(KEY_CUSTOM_SUFFIXES, null))
        set(v) = sp.edit().putString(KEY_CUSTOM_SUFFIXES, toStringArray(v)).apply()

    var customEmojis: List<String>
        get() = stringList(sp.getString(KEY_CUSTOM_EMOJIS, null))
        set(v) = sp.edit().putString(KEY_CUSTOM_EMOJIS, toStringArray(v)).apply()

    var customPhrases: List<String>
        get() = stringList(sp.getString(KEY_CUSTOM_PHRASES, null))
        set(v) = sp.edit().putString(KEY_CUSTOM_PHRASES, toStringArray(v)).apply()

    var customRules: List<ReplacementRule>
        get() {
            val raw = sp.getString(KEY_CUSTOM_RULES, null) ?: return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { ReplacementRule.fromJson(arr.getJSONObject(it)) }
            }.getOrDefault(emptyList())
        }
        set(v) {
            val arr = JSONArray()
            v.forEach { arr.put(it.toJson()) }
            sp.edit().putString(KEY_CUSTOM_RULES, arr.toString()).apply()
        }

    // ---------- 触发 ----------
    var processingMode: String
        get() = sp.getString(KEY_PROCESSING_MODE, MODE_SEND)!!
        set(v) = sp.edit().putString(KEY_PROCESSING_MODE, v).apply()

    var nightMode: Boolean
        get() = sp.getBoolean(KEY_NIGHT_MODE, false)
        set(v) = sp.edit().putBoolean(KEY_NIGHT_MODE, v).apply()

    var nightStart: String
        get() = sp.getString(KEY_NIGHT_START, "22:00")!!
        set(v) = sp.edit().putString(KEY_NIGHT_START, v).apply()

    var nightEnd: String
        get() = sp.getString(KEY_NIGHT_END, "07:00")!!
        set(v) = sp.edit().putString(KEY_NIGHT_END, v).apply()

    var silentMode: Boolean
        get() = sp.getBoolean(KEY_SILENT_MODE, false)
        set(v) = sp.edit().putBoolean(KEY_SILENT_MODE, v).apply()

    // ---------- 自动回复 ----------
    var autoReplyEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTOREPLY_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_AUTOREPLY_ENABLED, v).apply()

    /** 旧版自动回复模式：仅为旧配置兼容保留，当前 UI 不再读写它。 */
    var autoReplyMode: String
        get() = sp.getString(KEY_AUTOREPLY_MODE, AUTO_MODE_FOREGROUND) ?: AUTO_MODE_FOREGROUND
        set(v) = sp.edit().putString(KEY_AUTOREPLY_MODE, v).apply()

    /** 后台悬浮球提醒(D)：QQ 不在前台时收到消息，球上亮"回"，点球跳到对应会话 */
    var backgroundBadgeEnabled: Boolean
        get() = sp.getBoolean(KEY_BACKGROUND_BADGE, true)
        set(v) = sp.edit().putBoolean(KEY_BACKGROUND_BADGE, v).apply()

    /** 假息屏黑屏时长(秒) */
    var fakeOffDurationSec: Int
        get() = sp.getInt(KEY_FAKE_OFF_SECONDS, 30)
        set(v) = sp.edit().putInt(KEY_FAKE_OFF_SECONDS, v).apply()

    /** 假息屏结束后自动锁屏（需 Shizuku；结束后发一次电源键锁屏） */
    var autoLockAfterFakeOff: Boolean
        get() = sp.getBoolean(KEY_AUTO_LOCK_AFTER_FAKE_OFF, false)
        set(v) = sp.edit().putBoolean(KEY_AUTO_LOCK_AFTER_FAKE_OFF, v).apply()

    /** 是否已把内置回复语料种子写进 replyRules（首次启动自动做一次） */
    var replyRulesSeeded: Boolean
        get() = sp.getBoolean(KEY_REPLY_RULES_SEEDED, false)
        set(v) = sp.edit().putBoolean(KEY_REPLY_RULES_SEEDED, v).apply()

    var builtinBankVersion: Int
        get() = sp.getInt(KEY_BUILTIN_BANK_VERSION, 0)
        set(v) = sp.edit().putInt(KEY_BUILTIN_BANK_VERSION, v).apply()

    /** all=全部消息 / private=私聊(实验) / group=群聊(实验) */
    val rawAutoReplyScope: String
        get() = sp.getString(KEY_AUTOREPLY_SCOPE, SCOPE_ALL) ?: SCOPE_ALL

    var autoReplyScope: String
        get() = normalizeAutoReplyScope(rawAutoReplyScope)
        set(v) = sp.edit().putString(KEY_AUTOREPLY_SCOPE, normalizeAutoReplyScope(v)).apply()

    /** 手动指定"这是群聊"的会话名（一行一个）。用户填了就以它为准，优先于一切自动判定 */
    var manualGroups: List<String>
        get() = stringList(sp.getString(KEY_MANUAL_GROUPS, null)).map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString(KEY_MANUAL_GROUPS, toStringArray(v)).apply()

    /** 手动指定"这是私聊"的会话名（一行一个）。优先于一切自动判定 */
    var manualPrivates: List<String>
        get() = stringList(sp.getString(KEY_MANUAL_PRIVATES, null)).map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString(KEY_MANUAL_PRIVATES, toStringArray(v)).apply()

    /**
     * **永不跳过的会话（"白名单"）**。写进这里的会话名，无论当前是「仅私聊 / 仅群聊」模式、
     * 无论自动判定和记忆说它是什么类型，挂机都不会跳过它 —— 优先级高于一切。
     *
     * 和上面那个 `whitelist`（"只回复名单内的聊天对象"）是两回事，别混：
     * 那个是**收窄范围**（非空时其他会话一律不回），这个是**免跳过**（只是不让类型判据把它挡掉）。
     *
     * 为什么需要它：跳过判据（群成员数 / 自动记忆 / 启发式）**总有判错的时候**，
     * 而"判错=沉默"是最难受的失败方式（用户完全收不到回复、也不知道为什么）。
     * 用户的原话："我们可以手动加入白名单然后永远不跳过"。所以留这个后门：
     * 一旦发现某个会话该回却总被跳过，加进这里就行，不用去猜判据哪里错了。
     */
    var neverSkip: List<String>
        get() = stringList(sp.getString(KEY_NEVER_SKIP, null)).map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString(KEY_NEVER_SKIP, toStringArray(v)).apply()

    fun addToNeverSkip(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        if (neverSkip.any { it == n }) return
        neverSkip = neverSkip + n
    }

    fun removeFromNeverSkip(name: String) {
        neverSkip = neverSkip.filterNot { it == name }
    }

    /**
     * 自动记住的会话类型：会话名 → 是否群聊。
     *
     * 为什么要记：① 判定要扫标题栏、算成员数，每进一次会话都要做一遍，慢；
     * ② QQ 的界面元素会变（列表复用时 desc 里没有未读数等），同一个会话偶尔会判出不同结果。
     * 记忆必须有近期页面证据才可预筛；旧记忆、正文前缀和过期证据需要进页复核。
     * 手动名单优先级仍然高于这个记忆。
     */
    var chatTypeMemory: Map<String, Boolean>
        get() {
            val raw = sp.getString(KEY_CHAT_MEMORY, null) ?: return emptyMap()
            return runCatching {
                val o = JSONObject(raw)
                o.keys().asSequence().associateWith { o.optBoolean(it) }
            }.getOrDefault(emptyMap())
        }
        set(v) {
            val o = JSONObject()
            v.forEach { (k, isGroup) -> o.put(k, isGroup) }
            sp.edit().putString(KEY_CHAT_MEMORY, o.toString()).apply()
        }

    /** 自动类型记忆的证据来源；旧版本没有该字段的条目一律视为待复核。 */
    var chatTypeMemoryEvidence: Map<String, String>
        get() {
            val raw = sp.getString(KEY_CHAT_MEMORY_EVIDENCE, null) ?: return emptyMap()
            return runCatching {
                val o = JSONObject(raw)
                o.keys().asSequence().associateWith { k -> o.optString(k, "") }
                    .filterValues { it.isNotBlank() }
            }.getOrDefault(emptyMap())
        }
        set(v) {
            val o = JSONObject()
            v.forEach { (k, evidence) -> if (evidence.isNotBlank()) o.put(k, evidence) }
            sp.edit().putString(KEY_CHAT_MEMORY_EVIDENCE, o.toString()).apply()
        }

    var chatTypeMemoryVersion: Int
        get() = sp.getInt(KEY_CHAT_MEMORY_VERSION, 0)
        set(v) = sp.edit().putInt(KEY_CHAT_MEMORY_VERSION, v).apply()

    var chatTypeMemoryAt: Map<String, Long>
        get() {
            val raw = sp.getString(KEY_CHAT_MEMORY_AT, null) ?: return emptyMap()
            return runCatching {
                val o = JSONObject(raw)
                o.keys().asSequence().associateWith { k -> o.optLong(k, 0L) }
                    .filterValues { it > 0L }
            }.getOrDefault(emptyMap())
        }
        set(v) {
            sp.edit().putString(KEY_CHAT_MEMORY_AT, JSONObject(v).toString()).apply()
        }

    /** 记住一个会话的类型（容量上限保护：FIFO 淘汰最早的，避免无限增长） */
    fun rememberChatType(name: String, isGroup: Boolean, evidence: String = "page", at: Long = System.currentTimeMillis()) {
        if (name.isBlank()) return
        val cur = chatTypeMemory
        val evidenceKey = evidence.trim().ifBlank { "page" }
        val evidenceMap = chatTypeMemoryEvidence
        val times = chatTypeMemoryAt
        if (cur[name] == isGroup && evidenceMap[name] == evidenceKey &&
            times[name]?.let { at >= it && at - it < 24 * 60 * 60_000L } == true) return
        val next = LinkedHashMap(cur)
        next[name] = isGroup
        val nextEvidence = LinkedHashMap(evidenceMap)
        nextEvidence[name] = evidenceKey
        val nextTimes = LinkedHashMap(times)
        nextTimes[name] = at
        while (next.size > CHAT_MEMORY_MAX) {
            val first = next.keys.first()
            next.remove(first)
            nextEvidence.remove(first)
            nextTimes.remove(first)
        }
        sp.edit()
            .putString(KEY_CHAT_MEMORY, JSONObject().apply {
                next.forEach { (key, value) -> put(key, value) }
            }.toString())
            .putString(KEY_CHAT_MEMORY_EVIDENCE, JSONObject(nextEvidence.filterKeys { it in next.keys }).toString())
            .putString(KEY_CHAT_MEMORY_AT, JSONObject(nextTimes.filterKeys { it in next.keys }).toString())
            .apply()
    }

    /** 记住的点击策略编号；-1 = 还没学到，从策略 0 开始试 */
    var preferredClickStrategy: Int
        get() = sp.getInt(KEY_PREFERRED_CLICK, -1)
        set(v) = sp.edit().putInt(KEY_PREFERRED_CLICK, v).apply()

    /** 按名字查记忆：null = 没记过 */
    fun chatTypeOf(name: String): Boolean? {
        val mem = chatTypeMemory
        val key = ChatTypeMemoryPolicy.lookupKey(name, mem.keys) ?: return null
        if (chatTypeMemoryEvidence[key] == "user") {
            if (manualPrivates.any { it.isNotBlank() && name.contains(it) }) return false
            if (manualGroups.any { it.isNotBlank() && name.contains(it) }) return true
            return null
        }
        return ChatTypeMemoryPolicy.verdict(
            mem.getValue(key), chatTypeMemoryEvidence[key], chatTypeMemoryAt[key], System.currentTimeMillis()
        )
    }

    var replyRules: List<ReplyRule>
        get() {
            val raw = sp.getString(KEY_REPLY_RULES, null) ?: return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { ReplyRule.fromJson(arr.getJSONObject(it)) }
            }.getOrDefault(emptyList())
        }
        set(v) {
            val arr = JSONArray()
            v.forEach { arr.put(it.toJson()) }
            sp.edit().putString(KEY_REPLY_RULES, arr.toString()).apply()
        }

    var replyCooldownSec: Int
        get() = sp.getInt(KEY_REPLY_COOLDOWN, ReplyTimingSettings.REPLY_COOLDOWN_SEC)
        set(v) = sp.edit().putInt(KEY_REPLY_COOLDOWN, v).apply()



    /** 回复随机性：自动回复时随机追加语气词/颜文字尾巴（同一句见面语也能回出不同花样） */
    var replyVariety: Boolean
        get() = sp.getBoolean(KEY_REPLY_VARIETY, true)
        set(v) = sp.edit().putBoolean(KEY_REPLY_VARIETY, v).apply()

    /** 偶尔多回一条：命中后约 1/3 概率再补一条（更像真人；默认关，避免刷屏） */
    var multiReply: Boolean
        get() = sp.getBoolean(KEY_MULTI_REPLY, false)
        set(v) = sp.edit().putBoolean(KEY_MULTI_REPLY, v).apply()

    /** 未命中规则时随机兜底回一句（默认关，避免乱回） */
    var fallbackEnabled: Boolean
        get() = sp.getBoolean(KEY_FALLBACK_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_FALLBACK_ENABLED, v).apply()

    /** 兜底话术池：按行分隔，随机挑一句回 */
    var fallbackReplies: String
        get() = com.miaomiao.assistant.core.FallbackReplyText.normalizeConfigured(
            sp.getString(KEY_FALLBACK_REPLIES, com.miaomiao.assistant.core.FallbackReplyText.DEFAULT).orEmpty())
        set(v) = sp.edit().putString(KEY_FALLBACK_REPLIES, v).apply()

    /** 私聊收到图片/表情时是否允许用兜底话术回复；默认关闭，避免误回未知会话。 */
    var replyToNonTextPrivate: Boolean
        get() = sp.getBoolean(KEY_REPLY_NON_TEXT_PRIVATE, false)
        set(v) = sp.edit().putBoolean(KEY_REPLY_NON_TEXT_PRIVATE, v).apply()

    /** 回复模板中的 {self}/{我} 个性化名字；空值使用默认「我」。 */
    var assistantName: String
        get() = sp.getString(KEY_ASSISTANT_NAME, "") ?: ""
        set(v) = sp.edit().putString(KEY_ASSISTANT_NAME, v.trim()).apply()

    /** 联系人专属称呼映射，按行填写「聊天名=称呼」。 */
    var contactCalls: String
        get() = sp.getString(KEY_CONTACT_CALLS, "") ?: ""
        set(v) = sp.edit().putString(KEY_CONTACT_CALLS, v).apply()

    // ---------- 守护 ----------
    var rateLimitPerMinute: Int
        get() = sp.getInt(KEY_RATE_LIMIT, ReplyTimingSettings.RATE_PER_MINUTE)
        set(v) = sp.edit().putInt(KEY_RATE_LIMIT, v).apply()

    var minDelayMs: Long
        get() = sp.getLong(KEY_MIN_DELAY, ReplyTimingSettings.MIN_DELAY_MS)
        set(v) = sp.edit().putLong(KEY_MIN_DELAY, v).apply()

    var maxDelayMs: Long
        get() = sp.getLong(KEY_MAX_DELAY, ReplyTimingSettings.MAX_DELAY_MS)
        set(v) = sp.edit().putLong(KEY_MAX_DELAY, v).apply()

    var blacklist: List<String>
        get() = stringList(sp.getString(KEY_BLACKLIST, null))
        set(v) = sp.edit().putString(KEY_BLACKLIST, toStringArray(v)).apply()

    /** 白名单：为空=不限；非空=只自动回复名单内的聊天对象（防误回） */
    fun modeLists(group: Boolean, mode: Int): ModeLists {
        val key = ModeLists.key(group, mode)
        val defaults = ModeLists.defaults(group, mode, aiGroupWhitelistOnly)
        return ModeLists(sp.getBoolean("${key}_white", defaults.white), sp.getBoolean("${key}_black", true))
    }

    fun saveModeLists(key: String, lists: ModeLists) {
        require(key in ModeLists.keys)
        sp.edit().putBoolean("${key}_white", lists.white).putBoolean("${key}_black", lists.black).apply()
    }

    val replyLists get() = modeLists(false, replyMode)
    val groupLists get() = modeLists(true, aiGroupMode)
    val activeGroupBlacklist get() = if (groupLists.black) aiGroupBlacklist else emptyList()

    var whitelist: List<String>
        get() = stringList(sp.getString(KEY_WHITELIST, null))
        set(v) = sp.edit().putString(KEY_WHITELIST, toStringArray(v)).apply()

    /** 黑名单命中的文本，是否连「改写」一起静默（默认只拦自动回复） */
    var blacklistAlsoRewrite: Boolean
        get() = sp.getBoolean(KEY_BLACKLIST_ALSO_REWRITE, false)
        set(v) = sp.edit().putBoolean(KEY_BLACKLIST_ALSO_REWRITE, v).apply()

    // ---------- 悬浮球 / 急停 ----------
    var floatingEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_FLOATING_ENABLED, v).apply()

    /** 离开应用后的提醒彩蛋（包含跳回 QQ；锁屏需要 Shizuku），默认关闭。 */
    var mischiefEnabled: Boolean
        get() = sp.getBoolean(KEY_MISCHIEF_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_MISCHIEF_ENABLED, v).apply()

    /** 助手运行期间的游戏启动提示，独立于彩蛋，默认开启。 */
    var gameLaunchHintEnabled: Boolean
        get() = sp.getBoolean(KEY_GAME_LAUNCH_HINT_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_GAME_LAUNCH_HINT_ENABLED, v).apply()

    var achievementDataJson: String
        get() = sp.getString(KEY_ACHIEVEMENT_DATA, "{\"stats\":{},\"unlocked\":{}}")
            ?: "{\"stats\":{},\"unlocked\":{}}"
        set(v) = sp.edit().putString(KEY_ACHIEVEMENT_DATA, v).apply()

    var achievementToastEnabled: Boolean
        get() = sp.getBoolean(KEY_ACHIEVEMENT_TOAST, true)
        set(v) = sp.edit().putBoolean(KEY_ACHIEVEMENT_TOAST, v).apply()

    var hiddenAchievementHints: Boolean
        get() = sp.getBoolean(KEY_HIDDEN_ACHIEVEMENT_HINTS, true)
        set(v) = sp.edit().putBoolean(KEY_HIDDEN_ACHIEVEMENT_HINTS, v).apply()

    var emergencyStop: Boolean
        get() = sp.getBoolean(KEY_EMERGENCY_STOP, false)
        set(v) = sp.edit().putBoolean(KEY_EMERGENCY_STOP, v).apply()

    /** 是否已看过首次启动的新手指南 */
    var tutorialSeen: Boolean
        get() = sp.getBoolean(KEY_TUTORIAL_SEEN, false)
        set(v) = sp.edit().putBoolean(KEY_TUTORIAL_SEEN, v).apply()

    var batteryReminderDismissed: Boolean
        get() = sp.getBoolean(KEY_BATTERY_REMINDER_DISMISSED, false)
        set(v) = sp.edit().putBoolean(KEY_BATTERY_REMINDER_DISMISSED, v).apply()

    /** 是否已同意首次启动的风险告知 */
    var riskConsentAccepted: Boolean
        get() = sp.getBoolean(KEY_RISK_CONSENT, false)
        set(v) = sp.edit().putBoolean(KEY_RISK_CONSENT, v).apply()

    /** 是否允许联网（AI/LLM 云回复等可选功能；默认关，用户可自行开启） */
    var allowNetwork: Boolean
        get() = sp.getBoolean(KEY_ALLOW_NETWORK, false)
        set(v) = sp.edit().putBoolean(KEY_ALLOW_NETWORK, v).apply()

    // ---- AI 回复（实验）----
    var aiEnabled: Boolean
        get() = sp.getBoolean(KEY_AI_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_AI_ENABLED, v).apply()
    var aiBaseUrl: String
        get() = sp.getString(KEY_AI_BASE_URL, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_BASE_URL, v).apply()
    /** Daily cap in CNY; zero keeps existing installations unlimited until explicitly configured. */
    var aiBudgetYuan: String
        get() = sp.getString("ai_budget_yuan", "0") ?: "0"
        set(v) { require(com.miaomiao.assistant.core.usage.AiPriceTable.yuanMicros(v) != null); check(sp.edit().putString("ai_budget_yuan", v.trim()).commit()) }
    var aiPriceTableJson: String
        get() = sp.getString("ai_price_table", "{}") ?: "{}"
        set(v) { val entries = com.miaomiao.assistant.core.StructuredJson.obj(v)
            require(entries.size <= 100)
            entries.forEach { (key, value) ->
                require(key.length <= 1000)
                val entry = value as Map<*, *>
                com.miaomiao.assistant.core.usage.AiPriceTable.Price(entry["hit"] as String, entry["miss"] as String, entry["output"] as String)
            }
            check(sp.edit().putString("ai_price_table", v).commit()) }
    val aiUsageBase: String get() = aiBaseUrl
    val aiUsageModel: String get() = AiEndpoint.modelName(aiBaseUrl, aiModel)

    var aiApiKey: String
        get() = sp.getString(KEY_AI_API_KEY, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_API_KEY, v).apply()
    var aiModel: String
        get() = sp.getString(KEY_AI_MODEL, null) ?: AiEndpoint.defaultModel(aiBaseUrl)
        set(v) = sp.edit().putString(KEY_AI_MODEL, v).apply()
    /** 默认不改变已有模型行为；原生 DeepSeek chat 支持显式按需/开/关，其它服务不猜协议。 */
    var aiThinkingMode: String
        get() = sp.getString(KEY_AI_THINKING_MODE, "follow")?.takeIf { it in setOf("off", "auto", "always") } ?: "follow"
        set(v) = sp.edit().putString(KEY_AI_THINKING_MODE, v.takeIf { it in setOf("off", "auto", "always") } ?: "follow").apply()
    var aiThinkingEffort: String
        get() = if (sp.getString(KEY_AI_THINKING_EFFORT, "low") == "high") "high" else "low"
        set(v) = sp.edit().putString(KEY_AI_THINKING_EFFORT, if (v == "high") "high" else "low").apply()

    /** Independent standby screen and list-scan switches. Old installs keep
     * their previous behavior until the new switch is explicitly changed. */
    var standbyScanEnabled: Boolean
        get() = sp.getBoolean(KEY_STANDBY_SCAN_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_STANDBY_SCAN_ENABLED, v).apply()
    var triggerCurrentPage: Boolean
        get() = sp.getBoolean(KEY_TRIGGER_CURRENT_PAGE, true)
        set(v) = sp.edit().putBoolean(KEY_TRIGGER_CURRENT_PAGE, v).apply()
    var triggerHeartbeat: Boolean
        get() = sp.getBoolean(KEY_TRIGGER_HEARTBEAT, true)
        set(v) = sp.edit().putBoolean(KEY_TRIGGER_HEARTBEAT, v).apply()
    var triggerNotification: Boolean
        get() = sp.getBoolean(KEY_TRIGGER_NOTIFICATION, false)
        set(v) = sp.edit().putBoolean(KEY_TRIGGER_NOTIFICATION, v).apply()
    var replyChannel: String
        get() = sp.getString(KEY_REPLY_CHANNEL, "jump") ?: "jump"
        set(v) = sp.edit().putString(KEY_REPLY_CHANNEL, v).apply()
    // COMMON-BEGIN: config.reply-mode
    var replyMode: Int
        get() = sp.getInt(KEY_REPLY_MODE, if (aiEnabled) 2 else 0)
        set(v) {
            val mode = v.coerceIn(0, 5)
            sp.edit().putInt(KEY_REPLY_MODE, mode)
                .putBoolean(KEY_AI_ENABLED, com.miaomiao.assistant.core.ReplyModePolicy.usesAi(mode)).apply()
        }
    // COMMON-END: config.reply-mode
    var aiPrivateOnly: Boolean
        get() = sp.getBoolean(KEY_AI_PRIVATE_ONLY, true)
        set(v) = sp.edit().putBoolean(KEY_AI_PRIVATE_ONLY, v).apply()
    // COMMON-BEGIN: config.meme
    var aiMemeEnabled: Boolean
        get() = sp.getBoolean("ai_meme_enabled", true)
        set(v) = sp.edit().putBoolean("ai_meme_enabled", v).apply()
    var aiMemeMax: Int
        get() = sp.getInt("ai_meme_max", 2).coerceIn(1, 3)
        set(v) = sp.edit().putInt("ai_meme_max", v.coerceIn(1, 3)).apply()
    var aiMemeScope: String
        get() = if (sp.getString("ai_meme_scope", "all") == "all") "all" else "general"
        set(v) = sp.edit().putString("ai_meme_scope", if (v == "all") "all" else "general").apply()
    // COMMON-END: config.meme
    // COMMON-BEGIN: config.group-participation
    /** Local QQ group display names; excluded from exports like local aliases. */
    var groupIgnoredSenders: List<String>
        get() = com.miaomiao.assistant.core.GroupAutomationPolicy.names(sp.getString("group_ignored_senders", "").orEmpty())
        set(v) = sp.edit().putString("group_ignored_senders", com.miaomiao.assistant.core.GroupAutomationPolicy.names(v.joinToString("\n")).joinToString("\n")).apply()
    /** Local account aliases; deliberately excluded from configuration/card exports. */
    var aiGroupAliases: List<String>
        get() = com.miaomiao.assistant.core.GroupParticipationPolicy.aliases(sp.getString("ai_group_aliases", "").orEmpty())
        set(v) = sp.edit().putString("ai_group_aliases", com.miaomiao.assistant.core.GroupParticipationPolicy.aliases(v.joinToString("\n")).joinToString("\n")).apply()
    /** 0 conservative / 1 standard / 2 active; explicit @-only/off modes still take precedence. */
    var aiGroupParticipation: Int
        get() = sp.getInt("ai_group_participation", 1).coerceIn(0, 2)
        set(v) = sp.edit().putInt("ai_group_participation", v.coerceIn(0, 2)).apply()
    var aiGroupFollowEnabled: Boolean
        get() = sp.getBoolean("ai_group_follow_enabled", true)
        set(v) = sp.edit().putBoolean("ai_group_follow_enabled", v).apply()
    var aiGroupInterjectEnabled: Boolean
        get() = sp.getBoolean("ai_group_interject_enabled", true)
        set(v) = sp.edit().putBoolean("ai_group_interject_enabled", v).apply()
    var aiGroupBusySpeakers: Int
        get() = sp.getInt("ai_group_busy_speakers", 3).coerceIn(2, 20)
        set(v) = sp.edit().putInt("ai_group_busy_speakers", v.coerceIn(2, 20)).apply()
    var aiGroupBusyMessages: Int
        get() = sp.getInt("ai_group_busy_messages", 6).coerceIn(2, 60)
        set(v) = sp.edit().putInt("ai_group_busy_messages", v.coerceIn(2, 60)).apply()
    var aiGroupBusyWindowSec: Int
        get() = sp.getInt("ai_group_busy_window_sec", 120).coerceIn(10, 120)
        set(v) = sp.edit().putInt("ai_group_busy_window_sec", v.coerceIn(10, 120)).apply()
    // COMMON-END: config.group-participation
    // COMMON-BEGIN: config.group-mode
    var aiGroupMode: Int
        get() = sp.getInt(KEY_AI_GROUP_MODE, 0).coerceIn(0, 3)
        set(v) = sp.edit().putInt(KEY_AI_GROUP_MODE, v.coerceIn(0, 3)).apply()
    // COMMON-END: config.group-mode
    var aiGroupWhitelist: List<String>
        get() = stringList(sp.getString(KEY_AI_GROUP_WHITELIST, null))
        set(v) = sp.edit().putString(KEY_AI_GROUP_WHITELIST, toStringArray(v)).apply()
    var aiGroupBlacklist: List<String>
        get() = stringList(sp.getString(KEY_AI_GROUP_BLACKLIST, null))
        set(v) = sp.edit().putString(KEY_AI_GROUP_BLACKLIST, toStringArray(v)).apply()
    var aiGroupWhitelistOnly: Boolean
        get() = sp.getBoolean(KEY_AI_GROUP_WHITELIST_ONLY, true)
        set(v) = sp.edit().putBoolean(KEY_AI_GROUP_WHITELIST_ONLY, v).apply()
    var aiGroupCooldownSec: Int
        get() = sp.getInt(KEY_AI_GROUP_COOLDOWN_SEC, ReplyTimingSettings.GROUP_COOLDOWN_SEC)
        set(v) = sp.edit().putInt(KEY_AI_GROUP_COOLDOWN_SEC, v.coerceAtLeast(0)).apply()
    var aiReplyDelaySec: Int
        get() = sp.getInt(KEY_AI_REPLY_DELAY_SEC, ReplyTimingSettings.AI_REPLY_DELAY_SEC)
        set(v) = sp.edit().putInt(KEY_AI_REPLY_DELAY_SEC, v.coerceAtLeast(0)).apply()
    var aiGroupFloodGuardSec: Int
        get() = sp.getInt(KEY_AI_GROUP_FLOOD_GUARD_SEC, ReplyTimingSettings.GROUP_FLOOD_GUARD_SEC)
        set(v) = sp.edit().putInt(KEY_AI_GROUP_FLOOD_GUARD_SEC, v.coerceAtLeast(0)).apply()
    var aiGroupMaxPerHour: Int
        get() = sp.getInt(KEY_AI_GROUP_MAX_PER_HOUR, ReplyTimingSettings.GROUP_MAX_PER_HOUR)
        set(v) = sp.edit().putInt(KEY_AI_GROUP_MAX_PER_HOUR, v.coerceAtLeast(0)).apply()
    var aiFailThreshold: Int
        get() = sp.getInt(KEY_AI_FAIL_THRESHOLD, 3)
        set(v) = sp.edit().putInt(KEY_AI_FAIL_THRESHOLD, v.coerceAtLeast(1)).apply()
    var aiCooldownSec: Int
        get() = sp.getInt(KEY_AI_COOLDOWN_SEC, ReplyTimingSettings.AI_FAILURE_PAUSE_SEC)
        set(v) = sp.edit().putInt(KEY_AI_COOLDOWN_SEC, v.coerceAtLeast(1)).apply()
    var aiFallbackToText: Boolean
        get() = sp.getBoolean(KEY_AI_FALLBACK_TO_TEXT, true)
        set(v) = sp.edit().putBoolean(KEY_AI_FALLBACK_TO_TEXT, v).apply()
    var aiHistoryTurns: Int
        get() = sp.getInt(KEY_AI_HISTORY_TURNS, 3)
        set(v) = sp.edit().putInt(KEY_AI_HISTORY_TURNS, v.coerceIn(0, 10)).apply()
    /** AI 回复长度：tiny / short / medium / long / random。 */
    var aiReplyLength: String
        get() = when (sp.getString(KEY_AI_REPLY_LENGTH, "short")) {
            "tiny", "medium", "long", "random" -> sp.getString(KEY_AI_REPLY_LENGTH, "short")!!
            else -> "short"
        }
        set(v) = sp.edit().putString(
            KEY_AI_REPLY_LENGTH,
            when (v.trim().lowercase(Locale.ROOT)) {
                "tiny", "medium", "long", "random" -> v.trim().lowercase(Locale.ROOT)
                else -> "short"
            }
        ).apply()
    // COMMON-BEGIN: config.memory-defaults
    /** 默认开启；已有明确开关保持原值，新群自动建档，私聊单独选择。 */
    var aiMemoryEnabled: Boolean
        get() = sp.getBoolean(KEY_AI_MEMORY_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_AI_MEMORY_ENABLED, v).apply()
    /** Explicitly removed profiles must not be recreated by discovery. */
    var aiMemoryAutoExcluded: List<String>
        get() = stringList(sp.getString("ai_memory_auto_excluded", null)).distinct()
        set(v) = sp.edit().putString("ai_memory_auto_excluded", toStringArray(v.distinct())).apply()
    /** 群聊临时记忆与成员兴趣永久记忆（JSON，按群隔离）。 */
    var aiGroupTempMemoryJson: String
        get() = sp.getString("ai_group_temp_memory", "{}") ?: "{}"
        set(v) = sp.edit().putString("ai_group_temp_memory", v).apply()
    var aiGroupMemberMemoryJson: String
        get() = sp.getString("ai_group_member_memory", "{}") ?: "{}"
        set(v) = sp.edit().putString("ai_group_member_memory", v).apply()
    // COMMON-END: config.memory-defaults
    /** 第一版单聊天选择，只用于迁移旧配置。 */
    var aiMemoryChat: String
        get() = sp.getString(KEY_AI_MEMORY_CHAT, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_MEMORY_CHAT, v.trim()).apply()
    /** 旧版正文所属聊天，仅供迁移核对归属。 */
    var aiMemoryOwner: String
        get() = sp.getString(KEY_AI_MEMORY_OWNER, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_MEMORY_OWNER, v.trim()).apply()
    /** 旧版单聊天 JSON，在迁移完成后移除正文。 */
    var aiMemoryJson: String
        get() = sp.getString(KEY_AI_MEMORY_JSON, "[]") ?: "[]"
        set(v) = sp.edit().putString(KEY_AI_MEMORY_JSON, v).apply()
    var aiMemoryUpdatedAt: Long
        get() = sp.getLong(KEY_AI_MEMORY_UPDATED_AT, 0L)
        set(v) = sp.edit().putLong(KEY_AI_MEMORY_UPDATED_AT, v).apply()
    /**
     * 最近在本机识别过的私聊名称。这里只是选择器候选，不是聊天正文；容量很小，
     * 方便用户不用手抄长昵称，也不会因为候选列表无限增长占用配置空间。
     */
    var aiMemoryKnownChats: List<String>
        get() = stringList(sp.getString(KEY_AI_MEMORY_KNOWN_CHATS, null))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .takeLast(50)
        set(v) {
            val normalized = v.map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .takeLast(50)
            sp.edit().putString(KEY_AI_MEMORY_KNOWN_CHATS, toStringArray(normalized)).apply()
        }

    /** 按类型与完整会话标题保存独立档案；分享备份仅导出开关和容量。 */
    var aiMemoryProfilesJson: String
        get() = sp.getString(KEY_AI_MEMORY_PROFILES, "{}") ?: "{}"
        set(v) = sp.edit().putString(KEY_AI_MEMORY_PROFILES, v).apply()

    val aiMemoryMigrated: Boolean
        get() = sp.getBoolean(KEY_AI_MEMORY_MIGRATED, false)

    var aiMemoryKnownConversationsJson: String
        get() = sp.getString(KEY_AI_MEMORY_KNOWN_CONVERSATIONS, "[]") ?: "[]"
        set(v) = sp.edit().putString(KEY_AI_MEMORY_KNOWN_CONVERSATIONS, v).apply()

    /** 档案、迁移标记和旧正文清除一并提交，防止清空后又从旧字段复活。 */
    fun completeAiMemoryMigration(profiles: String) {
        sp.edit()
            .putString(KEY_AI_MEMORY_PROFILES, profiles)
            .putBoolean(KEY_AI_MEMORY_MIGRATED, true)
            .remove(KEY_AI_MEMORY_OWNER)
            .remove(KEY_AI_MEMORY_JSON)
            .remove(KEY_AI_MEMORY_UPDATED_AT)
            .apply()
    }
    var aiMaxPerHour: Int
        get() = sp.getInt(KEY_AI_MAX_PER_HOUR, ReplyTimingSettings.MAX_PER_HOUR)
        set(v) = sp.edit().putInt(KEY_AI_MAX_PER_HOUR, v.coerceAtLeast(0)).apply()
    var aiPersonaName: String
        get() = sp.getString(KEY_AI_PERSONA_NAME, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_PERSONA_NAME, v).apply()
    var aiPersonaDesc: String
        get() = sp.getString(KEY_AI_PERSONA_DESC, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_PERSONA_DESC, v).apply()
    var aiPersonaStyle: String
        get() = sp.getString(KEY_AI_PERSONA_STYLE, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_PERSONA_STYLE, v).apply()
    var aiPersonaSuffix: String
        get() = sp.getString(KEY_AI_PERSONA_SUFFIX, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_PERSONA_SUFFIX, v).apply()
    var aiPersonaTastes: String
        get() = AiPersonaTastes.normalize(sp.getString(KEY_AI_PERSONA_TASTES, "").orEmpty())
        set(v) = sp.edit().putString(KEY_AI_PERSONA_TASTES, AiPersonaTastes.normalize(v)).apply()
    /** Direct identity questions are answered transparently across built-in and custom AI personas. */
    var aiIdentityDisclosureEnabled: Boolean
        get() = sp.getBoolean("ai_identity_disclosure_enabled", true)
        set(v) = sp.edit().putBoolean("ai_identity_disclosure_enabled", v).apply()
    var aiPromptExtra: String
        get() = sp.getString(KEY_AI_PROMPT_EXTRA, "") ?: ""
        set(v) = sp.edit().putString(KEY_AI_PROMPT_EXTRA, v).apply()
    /**
     * 蓝色大肥鱼专属的说话方式：human=更有人味，fish=更有鱼味（沿用原默认）。
     * 只影响内置 bigfish，其他内置人格与自定义人格不读这个值。
     */
    // COMMON-BEGIN: config.bigfish-voice
    var aiBigfishVoice: String
        get() = AiPersonaSettings.bigfishVoice(sp)
        set(v) = sp.edit().putString(KEY_AI_BIGFISH_VOICE, if (v == "human") "human" else "fish").apply()
    // COMMON-END: config.bigfish-voice
    var aiPersonaInheritMain: Boolean
        get() = AiPersonaSettings.inheritMain(sp)
        set(v) = sp.edit().putBoolean(KEY_AI_PERSONA_INHERIT_MAIN, v).apply()
    /** -1 关闭，0 轻微，1 中等（推荐，怼天怼地），2 大量。档位与开关分离，轻微不再等于关闭。 */
    var aiBanterLevel: Int
        get() {
            val stored = sp.getInt(KEY_AI_BANTER_LEVEL, Int.MIN_VALUE)
            if (stored == Int.MIN_VALUE) return if (sp.getBoolean(KEY_AI_BANTER, true)) 1 else -1
            // 旧版本里 false 与 level=0 等价；无法区分“选轻微”和“关闭”，统一按关闭处理，让用户重选一次。
            if (!sp.getBoolean(KEY_AI_BANTER, stored >= 0)) return -1
            return stored.coerceIn(-1, 2)
        }
        set(v) {
            val level = v.coerceIn(-1, 2)
            sp.edit().putInt(KEY_AI_BANTER_LEVEL, level).putBoolean(KEY_AI_BANTER, level >= 0).apply()
        }

    var aiBanterEnabled: Boolean
        get() = aiBanterLevel >= 0
        set(v) { aiBanterLevel = if (v) maxOf(0, aiBanterLevel) else -1 }

    // COMMON-BEGIN: config.tsundere
    /** 傲娇模式：只对内置蓝色大肥鱼生效，叠加在吐槽档位上；其它人格看不到这项。 */
    var aiTsundere: Boolean
        get() = sp.getBoolean("ai_tsundere", false)
        set(v) = sp.edit().putBoolean("ai_tsundere", v).apply()

    // COMMON-END: config.tsundere
    // ---------- AI 主动行为 ----------
    var aiMultiBubble: Boolean
        // The old opt-in sentence splitter is replaced by default-on count variation.
        // A separate key lets existing installations adopt it once; later user choices persist.
        get() = sp.getBoolean("ai_bubble_variation_v2", true)
        set(v) = sp.edit().putBoolean("ai_bubble_variation_v2", v).putBoolean("ai_multi_bubble", v).apply()
    var aiMaxBubbles: Int
        get() = com.miaomiao.assistant.core.AiBubblePolicy.normalizeLimit(sp.getInt("ai_max_bubbles", 7))
        set(v) = sp.edit().putInt("ai_max_bubbles", com.miaomiao.assistant.core.AiBubblePolicy.normalizeLimit(v)).apply()
    internal val proactiveQueueJson: String get() = sp.getString("proactive_queue_json", "").orEmpty()
    internal fun storeProactiveQueue(value: String): Boolean = sp.edit().putString("proactive_queue_json", value).commit()
    internal val proactiveDispatchJson: String get() = sp.getString("proactive_dispatch_json", "").orEmpty()
    internal fun storeProactiveDispatch(value: String): Boolean = sp.edit().putString("proactive_dispatch_json", value).commit()
    var proactiveDraftEnabled: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_draft_enabled", sp.getBoolean("proactive_draft_enabled", false))
        set(v) = sp.edit().putBoolean("proactive_draft_enabled", com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_draft_enabled", v)).apply()
    var proactiveAutoExecute: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_auto_execute", sp.getBoolean("proactive_auto_execute", false))
        set(v) = sp.edit().putBoolean("proactive_auto_execute", com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_auto_execute", v)).apply()
    var proactiveFavoriteEnabled: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_favorite_enabled", sp.getBoolean("proactive_favorite_enabled", false))
        set(v) = sp.edit().putBoolean("proactive_favorite_enabled", com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_favorite_enabled", v)).apply()
    internal val favoriteDispatchJson: String get() = sp.getString("favorite_dispatch_json", "").orEmpty()
    internal fun storeFavoriteDispatch(value: String): Boolean = sp.edit().putString("favorite_dispatch_json", value).commit()
    var proactiveEnabled: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_ENABLED, sp.getBoolean(KEY_PROACTIVE_ENABLED, false))
        set(v) = sp.edit().putBoolean(KEY_PROACTIVE_ENABLED, com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_ENABLED, v)).apply()
    var proactivePostEnabled: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_POST_ENABLED, sp.getBoolean(KEY_PROACTIVE_POST_ENABLED, false))
        set(v) = sp.edit().putBoolean(KEY_PROACTIVE_POST_ENABLED, com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_POST_ENABLED, v)).apply()
    var proactiveForwardEnabled: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_FORWARD_ENABLED, sp.getBoolean(KEY_PROACTIVE_FORWARD_ENABLED, false))
        set(v) = sp.edit().putBoolean(KEY_PROACTIVE_FORWARD_ENABLED, com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_FORWARD_ENABLED, v)).apply()
    var proactiveQuoteToday: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_QUOTE_TODAY, sp.getBoolean(KEY_PROACTIVE_QUOTE_TODAY, false))
        set(v) = sp.edit().putBoolean(KEY_PROACTIVE_QUOTE_TODAY, com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting(KEY_PROACTIVE_QUOTE_TODAY, v)).apply()
    // Basic：接管参数不读取旧配置，也不重新写回；许可关闭，保护开启，时段/间隔固定保守默认。
    // 保护开关不能用 booleanSetting()，否则会把敏感内容/目标保护也一并关掉。
    var proactiveCountdown: Boolean
        get() = true
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactiveTimeWindow: Boolean
        get() = true
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactiveStartHour: Int
        get() = 8
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactiveEndHour: Int
        get() = 23
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactivePostIntervalMin: Int
        get() = 20
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactiveForwardIntervalMin: Int
        get() = 10
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactiveAllowPrivateForward: Boolean
        get() = false
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactiveSensitiveGuard: Boolean
        get() = true
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var proactiveTargetGuard: Boolean
        get() = true
        set(@Suppress("UNUSED_PARAMETER") v) = Unit
    var aiPersonaPreset: String
        get() {
            val stored = AiPersonaSettings.preset(sp)
            if (stored.startsWith("custom:") && customCards().any { it.key == stored }) return stored
            val preset = AiPersonaCatalog.resolve(stored)
            if (stored != preset.id) {
                sp.edit().putString(KEY_AI_PERSONA_PRESET, preset.id).apply()
                if (AiPersonaCatalog.find(stored) == null) HistoryLog.add("AI 人格预设已失效，已回退到「${preset.name}」")
            }
            return preset.id
        }
        set(v) = sp.edit().putString(KEY_AI_PERSONA_PRESET, validAiPersonaPreset(v)).apply()

    private fun validAiPersonaPreset(value: String): String {
        val key = value.trim()
        if (key.startsWith("custom:") && customCards().any { it.key == key }) return key
        val preset = AiPersonaCatalog.resolve(key)
        if (AiPersonaCatalog.find(key) == null) HistoryLog.add("AI 人格预设已失效，已回退到「${preset.name}」")
        return preset.id
    }

    /** 选择即保存，使用一次提交同时更新人格与继承，服务不会读到中间状态。 */
    fun selectAiPersona(value: String) {
        AiPersonaSettings.selectIndependent(sp, validAiPersonaPreset(value))
    }

    var proactivePersona: String
        get() = sp.getString("proactive_persona", "bigfish").orEmpty().let { key ->
            if (AiPersonaCatalog.find(key) != null || customCards().any { it.key == key }) key else "bigfish"
        }
        set(v) = sp.edit().putString("proactive_persona", v).apply()
    var proactiveIdleTrigger: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_idle_trigger", sp.getBoolean("proactive_idle_trigger", false))
        set(v) = sp.edit().putBoolean("proactive_idle_trigger", com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_idle_trigger", v)).apply()
    var proactiveTimerTrigger: Boolean
        get() = com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_timer_trigger", sp.getBoolean("proactive_timer_trigger", false))
        set(v) = sp.edit().putBoolean("proactive_timer_trigger", com.miaomiao.assistant.core.BasicEditionPolicy.booleanSetting("proactive_timer_trigger", v)).apply()
    var replyToStickers: Boolean
        get() = sp.getBoolean("reply_to_stickers", true)
        set(v) = sp.edit().putBoolean("reply_to_stickers", v).apply()
    var stickerEnabled: Boolean
        get() = false
        // Preserve the old config key for imports; the unfinished library is disabled in Basic.
        set(@Suppress("UNUSED_PARAMETER") v) = sp.edit().putBoolean("sticker_enabled", false).apply()
    var stickerPrivateForm: Int
        get() = sp.getInt("sticker_private_form", 0).coerceIn(0, 2)
        set(v) = sp.edit().putInt("sticker_private_form", v.coerceIn(0, 2)).apply()
    var stickerGroupForm: Int
        get() = sp.getInt("sticker_group_form", 2).coerceIn(0, 2)
        set(v) = sp.edit().putInt("sticker_group_form", v.coerceIn(0, 2)).apply()
    var stickerOverrides: String
        get() = sp.getString("sticker_overrides", "{}").orEmpty()
        set(v) = sp.edit().putString("sticker_overrides", v).apply()
    fun stickerForm(chat: String, isGroup: Boolean): Int {
        val key = "${if (isGroup) "group" else "private"}:$chat"
        return ((runCatching { com.miaomiao.assistant.core.StructuredJson.obj(stickerOverrides)[key] }.getOrNull() as? Number)?.toInt()
            ?: if (isGroup) stickerGroupForm else stickerPrivateForm).coerceIn(0, 2)
    }
    var customCardsJson: String
        get() = sp.getString("ai_custom_cards", "[]").orEmpty()
        set(v) { CustomPersonaLibrary.decode(v); sp.edit().putString("ai_custom_cards", v).apply() }
    fun customCards(): List<CustomPersonaCard> = runCatching { CustomPersonaLibrary.decode(customCardsJson) }.getOrDefault(emptyList())
    fun saveCard(card: CustomPersonaCard) { customCardsJson = CustomPersonaLibrary.encode(CustomPersonaLibrary.save(customCards(), card)) }

    /** 多套自定义改写方案；旧版散落的 custom_* 字段仍保留，首次由编辑器迁入方案。 */
    var rewriteProfilesJson: String
        get() = sp.getString(KEY_REWRITE_PROFILES, "[]").orEmpty()
        set(v) {
            RewriteProfileLibrary.decode(v)
            sp.edit().putString(KEY_REWRITE_PROFILES, v).apply()
        }
    fun rewriteProfiles(): List<RewriteProfile> =
        runCatching { RewriteProfileLibrary.decode(rewriteProfilesJson) }.getOrDefault(emptyList())
    fun saveRewriteProfile(profile: RewriteProfile) {
        rewriteProfilesJson = RewriteProfileLibrary.encode(RewriteProfileLibrary.save(rewriteProfiles(), profile))
    }
    fun deleteRewriteProfile(id: String) {
        rewriteProfilesJson = RewriteProfileLibrary.encode(rewriteProfiles().filterNot { it.id == id })
        if (activeRewriteProfileId == id) activeRewriteProfileId = ""
    }
    var activeRewriteProfileId: String
        get() {
            val stored = sp.getString(KEY_ACTIVE_REWRITE_PROFILE, "").orEmpty()
            return if (rewriteProfiles().any { it.id == stored }) stored else ""
        }
        set(v) = sp.edit().putString(KEY_ACTIVE_REWRITE_PROFILE, v.trim()).apply()
    fun migrateLegacyPersona() {
        if (sp.getBoolean("ai_cards_migrated", false)) return
        if (listOf(aiPersonaName, aiPersonaDesc, aiPersonaStyle, aiPersonaSuffix, aiPersonaTastes).any { it.isNotBlank() }) {
            if (customCards().size >= CustomPersonaLibrary.MAX_CARDS) {
                HistoryLog.add("旧人格尚未迁移：人格卡已满；旧字段已保留，请先腾出一个位置")
                return
            }
            val base = PersonaCatalog.selectedAi(personaName, aiPersonaPreset, aiPersonaInheritMain).ai
            val name = aiPersonaName.take(12).takeIf { it.any(Char::isLetterOrDigit) } ?: "我的人格"
            val card = CustomPersonaCard.derive(base, CustomPersonaLibrary.uniqueName(name, customCards())).copy(
                role = aiPersonaDesc.take(40).ifBlank { base.description.take(40) },
                mechanism = aiPersonaStyle.take(200).ifBlank { base.voice.mechanism.take(200) },
                suffix = aiPersonaSuffix.ifBlank { base.suffix }.take(80),
                tastes = com.miaomiao.assistant.core.AiPersonaTastes.normalize(aiPersonaTastes.ifBlank { base.tastes.joinToString("\n") }))
            saveCard(card)
            aiPersonaPreset = card.key
            aiPersonaInheritMain = false
            HistoryLog.add("自定义人格已迁移为人格卡（1 张）；旧字段保留备查")
        }
        sp.edit().putBoolean("ai_cards_migrated", true).apply()
    }
    var myNickname: String
        get() = sp.getString(KEY_MY_NICKNAME, "") ?: ""
        set(v) = sp.edit().putString(KEY_MY_NICKNAME, v.trim()).apply()

    /** 息屏挂机：持续压黑 + 持续自动回复（点「息屏挂机」进入，手动退出） */
    var sleepStandby: Boolean
        get() = sp.getBoolean(KEY_SLEEP_STANDBY, false)
        set(v) = sp.edit().putBoolean(KEY_SLEEP_STANDBY, v).apply()

    /**
     * 息屏挂机：点一下屏幕只锁定（黑屏遮罩吃掉所有触摸，不会误退出挂机），
     * 必须长按 3 秒才解除退出。默认开。
     */
    var sleepTapLock: Boolean
        get() = sp.getBoolean(KEY_SLEEP_TAP_LOCK, true)
        set(v) = sp.edit().putBoolean(KEY_SLEEP_TAP_LOCK, v).apply()

    /** 亮屏托管时用户操作手机优先；默认开启。 */
    var userTakeoverEnabled: Boolean
        get() = sp.getBoolean(KEY_USER_TAKEOVER_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_USER_TAKEOVER_ENABLED, v).apply()

    /** 用户停止操作后恢复托管的秒数；0 表示关闭。 */
    var userTakeoverGraceSec: Int
        get() = sp.getInt(KEY_USER_TAKEOVER_GRACE_SEC, 3)
        set(v) = sp.edit().putInt(KEY_USER_TAKEOVER_GRACE_SEC, v.coerceIn(0, 60)).apply()

    /** 用户打开其他应用时不抢前台；仅停留在桌面时自动拉回 QQ，默认开启。 */
    var autoReturnQqHomeOnly: Boolean
        get() = sp.getBoolean(KEY_AUTO_RETURN_QQ_HOME_ONLY, true)
        set(v) = sp.edit().putBoolean(KEY_AUTO_RETURN_QQ_HOME_ONLY, v).apply()

    /** 诊断日志：吸附球定位、跳过原因等非关键调试信息是否写入历史（默认关，保持历史干净） */
    /** Optional help only; operational state and editable content are always visible. */
    var showUiAnnotations: Boolean
        get() = sp.getBoolean(KEY_SHOW_UI_ANNOTATIONS, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_UI_ANNOTATIONS, v).apply()

    var debugLogs: Boolean
        get() = sp.getBoolean(KEY_DEBUG_LOGS, false)
        set(v) = sp.edit().putBoolean(KEY_DEBUG_LOGS, v).apply()

    var floatingPanelX: Int
        get() = sp.getInt(KEY_PANEL_X, -1)
        set(v) = sp.edit().putInt(KEY_PANEL_X, v).apply()

    var floatingPanelY: Int
        get() = sp.getInt(KEY_PANEL_Y, -1)
        set(v) = sp.edit().putInt(KEY_PANEL_Y, v).apply()

    var floatingPanelWidth: Int
        get() = sp.getInt(KEY_PANEL_W, -1)
        set(v) = sp.edit().putInt(KEY_PANEL_W, v).apply()

    var floatingPanelHeight: Int
        get() = sp.getInt(KEY_PANEL_H, -1)
        set(v) = sp.edit().putInt(KEY_PANEL_H, v).apply()

    // ---- 假息屏自我恢复状态（运行时落盘，非用户配置） ----
    var fakeOffOrigBrightness: String
        get() = sp.getString(KEY_FAKE_OFF_ORIG_BRIGHTNESS, "") ?: ""
        set(v) = sp.edit().putString(KEY_FAKE_OFF_ORIG_BRIGHTNESS, v).apply()
    var fakeOffOrigMode: String
        get() = sp.getString(KEY_FAKE_OFF_ORIG_MODE, "") ?: ""
        set(v) = sp.edit().putString(KEY_FAKE_OFF_ORIG_MODE, v).apply()
    var fakeOffNeedsRestore: Boolean
        get() = sp.getBoolean(KEY_FAKE_OFF_NEEDS_RESTORE, false)
        set(v) = sp.edit().putBoolean(KEY_FAKE_OFF_NEEDS_RESTORE, v).apply()
    /** 上次进入待恢复状态的时间，用于区分历史残留和刚刚退出。 */
    var fakeOffNeedsRestoreAt: Long
        get() = sp.getLong(KEY_FAKE_OFF_NEEDS_RESTORE_AT, 0L)
        set(v) = sp.edit().putLong(KEY_FAKE_OFF_NEEDS_RESTORE_AT, v).apply()
    /** 自恢复失败提示的时间戳，避免 Shizuku 未就绪时每次启动都刷同一条日志。 */
    var fakeOffRestoreNoticeAt: Long
        get() = sp.getLong(KEY_FAKE_OFF_RESTORE_NOTICE_AT, 0L)
        set(v) = sp.edit().putLong(KEY_FAKE_OFF_RESTORE_NOTICE_AT, v).apply()

    // ---------- 序列化辅助 ----------
    private fun stringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    /**
     * 群聊规则策略。默认跟随 AI 群白名单；0 仍可手动恢复旧行为。
     * 开启 AI 群名单限制且名单为空时，跟随模式下的规则和备用话术也不回复群聊，
     * 关闭名单限制或选择“不限制”可独立运行规则。
     */
    var replyRulesInGroupMode: Int
        get() = sp.getInt(KEY_REPLY_RULES_IN_GROUP_MODE, 1).coerceIn(0, 2)
        set(v) = sp.edit().putInt(KEY_REPLY_RULES_IN_GROUP_MODE, v.coerceIn(0, 2)).apply()

    private fun toStringArray(list: List<String>): String {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        return arr.toString()
    }

    /** 导出全部配置为 JSON 文本（用于备份/分享） */
    fun exportJson(): String = JSONObject().apply {
        put("ai_custom_cards", JSONArray(customCardsJson))
        put("rewrite_profiles", JSONArray(rewriteProfilesJson))
        put("rewrite_active_profile", activeRewriteProfileId)
        put("ai_multi_bubble", aiMultiBubble)
        put("ai_max_bubbles", aiMaxBubbles)
        put("proactive_draft_enabled", proactiveDraftEnabled)
        put("proactive_auto_execute", proactiveAutoExecute)
        put("proactive_favorite_enabled", proactiveFavoriteEnabled)
        put("proactive_persona", proactivePersona)
        put("proactive_idle_trigger", proactiveIdleTrigger)
        put("proactive_timer_trigger", proactiveTimerTrigger)
        put("reply_to_stickers", replyToStickers)
        put("sticker_enabled", stickerEnabled)
        put("sticker_private_form", stickerPrivateForm)
        put("sticker_group_form", stickerGroupForm)
        put("sticker_overrides", JSONObject(stickerOverrides))
        put(KEY_MASTER_ENABLED, masterEnabled)
        put(KEY_PERSONA, personaName)
        put(KEY_ENABLE_SUFFIX, enableSuffix)
        put(KEY_ENABLE_EMOJI, enableEmoji)
        put(KEY_CUSTOM_SUFFIXES, JSONArray(customSuffixes))
        put(KEY_CUSTOM_EMOJIS, JSONArray(customEmojis))
        put(KEY_CUSTOM_PHRASES, JSONArray(customPhrases))
        put(KEY_CUSTOM_RULES, JSONArray(customRules.map { it.toJson() }))
        put(KEY_PROCESSING_MODE, processingMode)
        put(KEY_NIGHT_MODE, nightMode)
        put(KEY_NIGHT_START, nightStart)
        put(KEY_NIGHT_END, nightEnd)
        put(KEY_SILENT_MODE, silentMode)
        put(KEY_AUTOREPLY_ENABLED, autoReplyEnabled)
        put(KEY_AUTOREPLY_MODE, autoReplyMode)
        put(KEY_BACKGROUND_BADGE, backgroundBadgeEnabled)
        put(KEY_FAKE_OFF_SECONDS, fakeOffDurationSec)
        put(KEY_AUTOREPLY_SCOPE, autoReplyScope)
        put(KEY_MANUAL_GROUPS, JSONArray(manualGroups))
        put(KEY_MANUAL_PRIVATES, JSONArray(manualPrivates))
        put(KEY_CHAT_MEMORY, JSONObject(chatTypeMemory))
        put(KEY_CHAT_MEMORY_EVIDENCE, JSONObject(chatTypeMemoryEvidence))
        put(KEY_CHAT_MEMORY_AT, JSONObject(chatTypeMemoryAt))
        put(KEY_CHAT_MEMORY_VERSION, chatTypeMemoryVersion)
        put(KEY_NEVER_SKIP, JSONArray(neverSkip))
        put(KEY_PREFERRED_CLICK, preferredClickStrategy)
        put(KEY_REPLY_RULES, JSONArray(replyRules.map { it.toJson() }))
        put(KEY_REPLY_COOLDOWN, replyCooldownSec)
        put(KEY_REPLY_VARIETY, replyVariety)
        put(KEY_MULTI_REPLY, multiReply)
        put(KEY_FALLBACK_ENABLED, fallbackEnabled)
        put(KEY_FALLBACK_REPLIES, fallbackReplies)
        put(KEY_REPLY_NON_TEXT_PRIVATE, replyToNonTextPrivate)
        put(KEY_ASSISTANT_NAME, assistantName)
        put(KEY_CONTACT_CALLS, contactCalls)
        put(KEY_RATE_LIMIT, rateLimitPerMinute)
        put(KEY_MIN_DELAY, minDelayMs)
        put(KEY_MAX_DELAY, maxDelayMs)
        put(KEY_BLACKLIST, JSONArray(blacklist))
        put(KEY_BLACKLIST_ALSO_REWRITE, blacklistAlsoRewrite)
        put(KEY_WHITELIST, JSONArray(whitelist))
        for (key in ModeLists.keys) for (suffix in listOf("_white", "_black")) {
            if (sp.contains(key + suffix)) put(key + suffix, sp.getBoolean(key + suffix, true))
        }
        put(KEY_NEVER_SKIP, JSONArray(neverSkip))
        put(KEY_FLOATING_ENABLED, floatingEnabled)
        put(KEY_EMERGENCY_STOP, emergencyStop)
        put(KEY_ENABLE_PHRASE, enablePhrase)
        put(KEY_AUTO_LOCK_AFTER_FAKE_OFF, autoLockAfterFakeOff)
        put(KEY_SLEEP_TAP_LOCK, sleepTapLock)
        put(KEY_USER_TAKEOVER_ENABLED, userTakeoverEnabled)
        put(KEY_USER_TAKEOVER_GRACE_SEC, userTakeoverGraceSec)
        put(KEY_AUTO_RETURN_QQ_HOME_ONLY, autoReturnQqHomeOnly)
        put(KEY_ALLOW_NETWORK, allowNetwork)
        put(KEY_AI_ENABLED, aiEnabled)
        put(KEY_AI_BASE_URL, aiBaseUrl)
        put("ai_budget_yuan", aiBudgetYuan)
        put("ai_price_table", JSONObject(aiPriceTableJson))
        put(KEY_AI_MODEL, aiModel)
        put(KEY_AI_THINKING_MODE, aiThinkingMode)
        put(KEY_AI_THINKING_EFFORT, aiThinkingEffort)
        put(KEY_SLEEP_STANDBY, sleepStandby)
        put(KEY_STANDBY_SCAN_ENABLED, standbyScanEnabled)
        put(KEY_TRIGGER_CURRENT_PAGE, triggerCurrentPage)
        put(KEY_TRIGGER_HEARTBEAT, triggerHeartbeat)
        put(KEY_TRIGGER_NOTIFICATION, triggerNotification)
        put(KEY_REPLY_CHANNEL, replyChannel)
        put(KEY_REPLY_MODE, replyMode)
        put(KEY_REPLY_RULES_IN_GROUP_MODE, replyRulesInGroupMode)
        put(KEY_AI_PRIVATE_ONLY, aiPrivateOnly)
    // COMMON-BEGIN: config.group-export
        put("ai_group_participation", aiGroupParticipation)
        put("ai_group_follow_enabled", aiGroupFollowEnabled)
        put("ai_group_interject_enabled", aiGroupInterjectEnabled)
        put("ai_group_busy_speakers", aiGroupBusySpeakers)
        put("ai_group_busy_messages", aiGroupBusyMessages)
        put("ai_group_busy_window_sec", aiGroupBusyWindowSec)
    // COMMON-END: config.group-export
        put(KEY_AI_GROUP_MODE, aiGroupMode)
        put(KEY_AI_GROUP_WHITELIST, JSONArray(aiGroupWhitelist))
        put(KEY_AI_GROUP_BLACKLIST, JSONArray(aiGroupBlacklist))
        put(KEY_AI_GROUP_WHITELIST_ONLY, aiGroupWhitelistOnly)
        put(KEY_AI_GROUP_COOLDOWN_SEC, aiGroupCooldownSec)
        put(KEY_AI_REPLY_DELAY_SEC, aiReplyDelaySec)
        put(KEY_AI_GROUP_FLOOD_GUARD_SEC, aiGroupFloodGuardSec)
        put(KEY_AI_GROUP_MAX_PER_HOUR, aiGroupMaxPerHour)
        put(KEY_AI_FAIL_THRESHOLD, aiFailThreshold)
        put(KEY_AI_COOLDOWN_SEC, aiCooldownSec)
        put(KEY_AI_FALLBACK_TO_TEXT, aiFallbackToText)
        put(KEY_AI_HISTORY_TURNS, aiHistoryTurns)
        put(KEY_AI_REPLY_LENGTH, aiReplyLength)
        put(KEY_AI_MEMORY_ENABLED, aiMemoryEnabled)
        put("ai_memory_auto_excluded", JSONArray(aiMemoryAutoExcluded))
        put(KEY_AI_MEMORY_CHAT, aiMemoryChat)
        // 聊天正文属于隐私数据，配置备份只带选择器候选，不把正文复制到可分享的 JSON。
        put(KEY_AI_MEMORY_KNOWN_CHATS, JSONArray(aiMemoryKnownChats))
        put(KEY_AI_MEMORY_PROFILES, ChatMemoryStore.exportSettings(this@AppConfig))
        put(KEY_AI_MAX_PER_HOUR, aiMaxPerHour)
        put(KEY_AI_PERSONA_NAME, aiPersonaName)
        put(KEY_AI_PERSONA_DESC, aiPersonaDesc)
        put(KEY_AI_PERSONA_STYLE, aiPersonaStyle)
        put(KEY_AI_PERSONA_TASTES, aiPersonaTastes)
        put(KEY_AI_PERSONA_SUFFIX, aiPersonaSuffix)
        put(KEY_AI_PROMPT_EXTRA, aiPromptExtra)
    // COMMON-BEGIN: config.bigfish-voice-export
        put(KEY_AI_BIGFISH_VOICE, aiBigfishVoice)
    // COMMON-END: config.bigfish-voice-export
        put(KEY_AI_PERSONA_INHERIT_MAIN, aiPersonaInheritMain)
        put(KEY_AI_PERSONA_PRESET, aiPersonaPreset)
    // COMMON-BEGIN: config.persona-export
        put(KEY_AI_BANTER, aiBanterEnabled)
        put(KEY_AI_BANTER_LEVEL, aiBanterLevel)
        put("ai_tsundere", aiTsundere)
    // COMMON-END: config.persona-export
        put(KEY_PROACTIVE_ENABLED, proactiveEnabled)
        put(KEY_PROACTIVE_POST_ENABLED, proactivePostEnabled)
        put(KEY_PROACTIVE_FORWARD_ENABLED, proactiveForwardEnabled)
        put(KEY_PROACTIVE_QUOTE_TODAY, proactiveQuoteToday)
        put(KEY_PROACTIVE_COUNTDOWN, proactiveCountdown)
        put(KEY_PROACTIVE_TIME_WINDOW, proactiveTimeWindow)
        put(KEY_PROACTIVE_START_HOUR, proactiveStartHour)
        put(KEY_PROACTIVE_END_HOUR, proactiveEndHour)
        put(KEY_PROACTIVE_POST_INTERVAL_MIN, proactivePostIntervalMin)
        put(KEY_PROACTIVE_FORWARD_INTERVAL_MIN, proactiveForwardIntervalMin)
        put(KEY_PROACTIVE_ALLOW_PRIVATE_FORWARD, proactiveAllowPrivateForward)
        put(KEY_PROACTIVE_SENSITIVE_GUARD, proactiveSensitiveGuard)
        put(KEY_PROACTIVE_TARGET_GUARD, proactiveTargetGuard)
        put(KEY_MY_NICKNAME, myNickname)
        put(KEY_SHOW_UI_ANNOTATIONS, showUiAnnotations)
        put(KEY_DEBUG_LOGS, debugLogs)
        put(KEY_MISCHIEF_ENABLED, mischiefEnabled)
        put(KEY_GAME_LAUNCH_HINT_ENABLED, gameLaunchHintEnabled)
        put(KEY_ACHIEVEMENT_DATA, JSONObject(achievementDataJson))
        put(KEY_ACHIEVEMENT_TOAST, achievementToastEnabled)
        put(KEY_HIDDEN_ACHIEVEMENT_HINTS, hiddenAchievementHints)
        put(KEY_PANEL_X, floatingPanelX)
    // COMMON-BEGIN: config.meme-export
        put("ai_meme_enabled", aiMemeEnabled)
        put("ai_meme_max", aiMemeMax)
        put("ai_meme_scope", aiMemeScope)
    // COMMON-END: config.meme-export
        put(KEY_PANEL_Y, floatingPanelY)
        put(KEY_PANEL_W, floatingPanelWidth)
        put(KEY_PANEL_H, floatingPanelHeight)
    }.apply {
        keys().asSequence().filter(com.miaomiao.assistant.core.BasicEditionPolicy::forbiddenKey).toList().forEach { remove(it) }
    }.toString(2)

    /** 先在缓冲中完整解析并迁移，成功后一次提交；失败不改动本机设置。 */
    fun importJson(json: String): Boolean = BufferedPreferences.transaction(sp) { buffer ->
        AppConfig(applicationContext, buffer).importIntoBuffer(json)
        BasicEditionMigration.sanitize(buffer)
    }

    private fun importIntoBuffer(json: String) {
        val o = JSONObject(json)
        if (o.has("ai_budget_yuan")) aiBudgetYuan = o.getString("ai_budget_yuan")
        o.optJSONObject("ai_price_table")?.let { aiPriceTableJson = it.toString() }
        val cards = o.optJSONArray("ai_custom_cards")?.toString()
        if (cards != null) customCardsJson = cards
        val profiles = o.optJSONArray("rewrite_profiles")?.toString()
        if (profiles != null) rewriteProfilesJson = profiles
        if (o.has(KEY_ACTIVE_REWRITE_PROFILE)) activeRewriteProfileId = o.optString(KEY_ACTIVE_REWRITE_PROFILE, "")
    // COMMON-BEGIN: config.meme-import
        aiMemeEnabled = o.optBoolean("ai_meme_enabled", aiMemeEnabled)
        aiMemeMax = o.optInt("ai_meme_max", aiMemeMax)
        aiMemeScope = o.optString("ai_meme_scope", aiMemeScope)
    // COMMON-END: config.meme-import
        val additions = o
        aiMultiBubble = additions.optBoolean("ai_multi_bubble", aiMultiBubble)
        aiMaxBubbles = additions.optInt("ai_max_bubbles", aiMaxBubbles)
        proactiveDraftEnabled = additions.optBoolean("proactive_draft_enabled", proactiveDraftEnabled)
        proactiveAutoExecute = additions.optBoolean("proactive_auto_execute", proactiveAutoExecute)
        proactiveFavoriteEnabled = additions.optBoolean("proactive_favorite_enabled", proactiveFavoriteEnabled)
        proactivePersona = additions.optString("proactive_persona", proactivePersona)
        proactiveIdleTrigger = additions.optBoolean("proactive_idle_trigger", proactiveIdleTrigger)
        proactiveTimerTrigger = additions.optBoolean("proactive_timer_trigger", proactiveTimerTrigger)
        replyToStickers = additions.optBoolean("reply_to_stickers", replyToStickers)
        stickerEnabled = additions.optBoolean("sticker_enabled", stickerEnabled)
        stickerPrivateForm = additions.optInt("sticker_private_form", stickerPrivateForm)
        stickerGroupForm = additions.optInt("sticker_group_form", stickerGroupForm)
        additions.optJSONObject("sticker_overrides")?.let { stickerOverrides = it.toString() }
        ChatMemoryStore.prepare(this)
        masterEnabled = o.optBoolean(KEY_MASTER_ENABLED, masterEnabled)
        personaName = o.optString(KEY_PERSONA, personaName)
        enableSuffix = o.optBoolean(KEY_ENABLE_SUFFIX, enableSuffix)
        enableEmoji = o.optBoolean(KEY_ENABLE_EMOJI, enableEmoji)
        customSuffixes = jsonToStringList(o.optJSONArray(KEY_CUSTOM_SUFFIXES))
        customEmojis = jsonToStringList(o.optJSONArray(KEY_CUSTOM_EMOJIS))
        customPhrases = jsonToStringList(o.optJSONArray(KEY_CUSTOM_PHRASES))
        customRules = jsonToRules(o.optJSONArray(KEY_CUSTOM_RULES))
        processingMode = o.optString(KEY_PROCESSING_MODE, processingMode)
        nightMode = o.optBoolean(KEY_NIGHT_MODE, nightMode)
        nightStart = o.optString(KEY_NIGHT_START, nightStart)
        nightEnd = o.optString(KEY_NIGHT_END, nightEnd)
        silentMode = o.optBoolean(KEY_SILENT_MODE, silentMode)
        autoReplyEnabled = o.optBoolean(KEY_AUTOREPLY_ENABLED, autoReplyEnabled)
        autoReplyMode = o.optString(KEY_AUTOREPLY_MODE, autoReplyMode)
        backgroundBadgeEnabled = o.optBoolean(KEY_BACKGROUND_BADGE, backgroundBadgeEnabled)
        fakeOffDurationSec = o.optInt(KEY_FAKE_OFF_SECONDS, fakeOffDurationSec)
        autoReplyScope = o.optString(KEY_AUTOREPLY_SCOPE, autoReplyScope)
        o.optJSONArray(KEY_MANUAL_GROUPS)?.let { manualGroups = jsonToStringList(it) }
        o.optJSONArray(KEY_MANUAL_PRIVATES)?.let { manualPrivates = jsonToStringList(it) }
        o.optJSONArray(KEY_NEVER_SKIP)?.let { neverSkip = jsonToStringList(it) }
        o.optJSONObject(KEY_CHAT_MEMORY)?.let { m ->
            chatTypeMemory = m.keys().asSequence().associateWith { k -> m.optBoolean(k) }
            // An older backup must not inherit evidence from a different local memory.
            chatTypeMemoryEvidence = emptyMap()
            chatTypeMemoryAt = emptyMap()
        }
        o.optJSONObject(KEY_CHAT_MEMORY_EVIDENCE)?.let { m ->
            chatTypeMemoryEvidence = m.keys().asSequence().associateWith { k -> m.optString(k, "") }
        }
        o.optJSONObject(KEY_CHAT_MEMORY_AT)?.let { m ->
            chatTypeMemoryAt = m.keys().asSequence().associateWith { k -> m.optLong(k, 0L) }
        }
        chatTypeMemoryVersion = o.optInt(KEY_CHAT_MEMORY_VERSION, 0)
        preferredClickStrategy = o.optInt(KEY_PREFERRED_CLICK, preferredClickStrategy)
        replyRules = jsonToReplyRules(o.optJSONArray(KEY_REPLY_RULES))
        replyRulesSeeded = true // 导入即视为已完成初始化，避免再被内置种子覆盖
        replyCooldownSec = o.optInt(KEY_REPLY_COOLDOWN, replyCooldownSec)
        replyVariety = o.optBoolean(KEY_REPLY_VARIETY, replyVariety)
        multiReply = o.optBoolean(KEY_MULTI_REPLY, multiReply)
        fallbackEnabled = o.optBoolean(KEY_FALLBACK_ENABLED, fallbackEnabled)
        fallbackReplies = o.optString(KEY_FALLBACK_REPLIES, fallbackReplies)
        replyToNonTextPrivate = o.optBoolean(KEY_REPLY_NON_TEXT_PRIVATE, replyToNonTextPrivate)
        assistantName = o.optString(KEY_ASSISTANT_NAME, assistantName)
        contactCalls = o.optString(KEY_CONTACT_CALLS, contactCalls)
        rateLimitPerMinute = o.optInt(KEY_RATE_LIMIT, rateLimitPerMinute)
        minDelayMs = o.optLong(KEY_MIN_DELAY, minDelayMs)
        maxDelayMs = o.optLong(KEY_MAX_DELAY, maxDelayMs)
        blacklist = jsonToStringList(o.optJSONArray(KEY_BLACKLIST))
        blacklistAlsoRewrite = o.optBoolean(KEY_BLACKLIST_ALSO_REWRITE, blacklistAlsoRewrite)
        whitelist = jsonToStringList(o.optJSONArray(KEY_WHITELIST))
        floatingEnabled = o.optBoolean(KEY_FLOATING_ENABLED, floatingEnabled)
        emergencyStop = o.optBoolean(KEY_EMERGENCY_STOP, emergencyStop)
        enablePhrase = o.optBoolean(KEY_ENABLE_PHRASE, enablePhrase)
        autoLockAfterFakeOff = o.optBoolean(KEY_AUTO_LOCK_AFTER_FAKE_OFF, autoLockAfterFakeOff)
        sleepTapLock = o.optBoolean(KEY_SLEEP_TAP_LOCK, sleepTapLock)
        userTakeoverEnabled = o.optBoolean(KEY_USER_TAKEOVER_ENABLED, userTakeoverEnabled)
        userTakeoverGraceSec = o.optInt(KEY_USER_TAKEOVER_GRACE_SEC, userTakeoverGraceSec)
        autoReturnQqHomeOnly = o.optBoolean(KEY_AUTO_RETURN_QQ_HOME_ONLY, autoReturnQqHomeOnly)
        allowNetwork = o.optBoolean(KEY_ALLOW_NETWORK, allowNetwork)
        aiEnabled = o.optBoolean(KEY_AI_ENABLED, aiEnabled)
        aiBaseUrl = o.optString(KEY_AI_BASE_URL, aiBaseUrl)
        // API keys are device secrets. They are intentionally neither exported
        // nor imported; the existing local key stays untouched on restore.
        aiModel = AiEndpoint.migrateLegacyDefault(aiBaseUrl, o.optString(KEY_AI_MODEL, aiModel))
        aiThinkingMode = o.optString(KEY_AI_THINKING_MODE, aiThinkingMode)
        aiThinkingEffort = o.optString(KEY_AI_THINKING_EFFORT, aiThinkingEffort)
        sleepStandby = o.optBoolean(KEY_SLEEP_STANDBY, sleepStandby)
        standbyScanEnabled = o.optBoolean(KEY_STANDBY_SCAN_ENABLED, standbyScanEnabled)
        triggerCurrentPage = o.optBoolean(KEY_TRIGGER_CURRENT_PAGE, triggerCurrentPage)
        triggerHeartbeat = o.optBoolean(KEY_TRIGGER_HEARTBEAT, triggerHeartbeat)
        triggerNotification = o.optBoolean(KEY_TRIGGER_NOTIFICATION, triggerNotification)
        replyChannel = o.optString(KEY_REPLY_CHANNEL, replyChannel)
        replyMode = o.optInt(KEY_REPLY_MODE, replyMode)
        replyRulesInGroupMode = o.optInt(KEY_REPLY_RULES_IN_GROUP_MODE, replyRulesInGroupMode)
        aiPrivateOnly = o.optBoolean(KEY_AI_PRIVATE_ONLY, aiPrivateOnly)
    // COMMON-BEGIN: config.group-import
        aiGroupParticipation = o.optInt("ai_group_participation", aiGroupParticipation)
        aiGroupFollowEnabled = o.optBoolean("ai_group_follow_enabled", aiGroupFollowEnabled)
        aiGroupInterjectEnabled = o.optBoolean("ai_group_interject_enabled", aiGroupInterjectEnabled)
        aiGroupBusySpeakers = o.optInt("ai_group_busy_speakers", aiGroupBusySpeakers)
        aiGroupBusyMessages = o.optInt("ai_group_busy_messages", aiGroupBusyMessages)
        aiGroupBusyWindowSec = o.optInt("ai_group_busy_window_sec", aiGroupBusyWindowSec)
    // COMMON-END: config.group-import
        aiGroupMode = o.optInt(KEY_AI_GROUP_MODE, aiGroupMode)
        o.optJSONArray(KEY_AI_GROUP_WHITELIST)?.let { aiGroupWhitelist = jsonToStringList(it) }
        o.optJSONArray(KEY_AI_GROUP_BLACKLIST)?.let { aiGroupBlacklist = jsonToStringList(it) }
        aiGroupWhitelistOnly = o.optBoolean(KEY_AI_GROUP_WHITELIST_ONLY, aiGroupWhitelistOnly)
        // Older backups must not inherit an opt-out left on the receiving device.
        val listEditor = sp.edit()
        for (key in ModeLists.keys) for (suffix in listOf("_white", "_black")) {
            val flag = key + suffix
            val value = o.opt(flag) as? Boolean
            if (value == null) listEditor.remove(flag) else listEditor.putBoolean(flag, value)
        }
        listEditor.apply()
        aiGroupCooldownSec = o.optInt(KEY_AI_GROUP_COOLDOWN_SEC, aiGroupCooldownSec)
        aiReplyDelaySec = o.optInt(KEY_AI_REPLY_DELAY_SEC, aiReplyDelaySec)
        aiGroupFloodGuardSec = o.optInt(KEY_AI_GROUP_FLOOD_GUARD_SEC, aiGroupFloodGuardSec)
        aiGroupMaxPerHour = o.optInt(KEY_AI_GROUP_MAX_PER_HOUR, aiGroupMaxPerHour)
        aiFailThreshold = o.optInt(KEY_AI_FAIL_THRESHOLD, aiFailThreshold)
        aiCooldownSec = when {
            o.has(KEY_AI_COOLDOWN_SEC) -> o.optInt(KEY_AI_COOLDOWN_SEC, aiCooldownSec)
            o.has(KEY_AI_COOLDOWN_MIN) -> ReplyTimingSettings.legacyMinutesToSeconds(o.optInt(KEY_AI_COOLDOWN_MIN, 15))
            else -> aiCooldownSec
        }
        aiFallbackToText = o.optBoolean(KEY_AI_FALLBACK_TO_TEXT, aiFallbackToText)
        aiHistoryTurns = o.optInt(KEY_AI_HISTORY_TURNS, aiHistoryTurns)
        aiReplyLength = o.optString(KEY_AI_REPLY_LENGTH, aiReplyLength)
        aiMemoryEnabled = o.optBoolean(KEY_AI_MEMORY_ENABLED, aiMemoryEnabled)
        if (o.has("ai_memory_auto_excluded")) {
            val excluded = o.optJSONArray("ai_memory_auto_excluded")
            if (excluded != null) aiMemoryAutoExcluded = (0 until excluded.length()).mapNotNull {
                excluded.optString(it).takeIf { key -> key.startsWith("group:") || key.startsWith("private:") }
            }
        }
        aiMemoryChat = o.optString(KEY_AI_MEMORY_CHAT, aiMemoryChat)
        o.optJSONArray(KEY_AI_MEMORY_KNOWN_CHATS)?.let { aiMemoryKnownChats = jsonToStringList(it) }
        val importedMemory = o.optJSONObject(KEY_AI_MEMORY_PROFILES)
        if (importedMemory != null) {
            ChatMemoryStore.importSettings(this, importedMemory)
        } else if (o.has(KEY_AI_MEMORY_CHAT) && aiMemoryChat.isNotBlank()) {
            // 旧备份只含单个私聊名称；仅创建其开关，不导入任何正文。
            ChatMemoryStore.importSettings(this, JSONObject().put(aiMemoryChat, JSONObject()
                .put("enabled", true).put("maxMessages", 20)))
        }
        aiMaxPerHour = o.optInt(KEY_AI_MAX_PER_HOUR, aiMaxPerHour)
        aiPersonaName = o.optString(KEY_AI_PERSONA_NAME, aiPersonaName)
        aiPersonaDesc = o.optString(KEY_AI_PERSONA_DESC, aiPersonaDesc)
        aiPersonaStyle = o.optString(KEY_AI_PERSONA_STYLE, aiPersonaStyle)
        aiPersonaTastes = o.optString(KEY_AI_PERSONA_TASTES, aiPersonaTastes)
        aiPersonaSuffix = o.optString(KEY_AI_PERSONA_SUFFIX, aiPersonaSuffix)
        aiPromptExtra = o.optString(KEY_AI_PROMPT_EXTRA, aiPromptExtra)
    // COMMON-BEGIN: config.bigfish-voice-import
        aiBigfishVoice = o.optString(KEY_AI_BIGFISH_VOICE, aiBigfishVoice)
    // COMMON-END: config.bigfish-voice-import
        aiPersonaInheritMain = o.optBoolean(KEY_AI_PERSONA_INHERIT_MAIN, aiPersonaInheritMain)
        aiPersonaPreset = o.optString(KEY_AI_PERSONA_PRESET, aiPersonaPreset)
    // COMMON-BEGIN: config.persona-import
        if (o.has(KEY_AI_BANTER_LEVEL)) aiBanterLevel = o.optInt(KEY_AI_BANTER_LEVEL, aiBanterLevel)
        else if (o.has(KEY_AI_BANTER)) aiBanterLevel = if (o.optBoolean(KEY_AI_BANTER, true)) 1 else -1
        if (o.has("ai_tsundere")) aiTsundere = o.optBoolean("ai_tsundere", aiTsundere)
    // COMMON-END: config.persona-import
        proactiveEnabled = o.optBoolean(KEY_PROACTIVE_ENABLED, proactiveEnabled)
        proactivePostEnabled = o.optBoolean(KEY_PROACTIVE_POST_ENABLED, proactivePostEnabled)
        proactiveForwardEnabled = o.optBoolean(KEY_PROACTIVE_FORWARD_ENABLED, proactiveForwardEnabled)
        proactiveQuoteToday = o.optBoolean(KEY_PROACTIVE_QUOTE_TODAY, proactiveQuoteToday)
        proactiveCountdown = o.optBoolean(KEY_PROACTIVE_COUNTDOWN, proactiveCountdown)
        proactiveTimeWindow = o.optBoolean(KEY_PROACTIVE_TIME_WINDOW, proactiveTimeWindow)
        proactiveStartHour = o.optInt(KEY_PROACTIVE_START_HOUR, proactiveStartHour)
        proactiveEndHour = o.optInt(KEY_PROACTIVE_END_HOUR, proactiveEndHour)
        proactivePostIntervalMin = o.optInt(KEY_PROACTIVE_POST_INTERVAL_MIN, proactivePostIntervalMin)
        proactiveForwardIntervalMin = o.optInt(KEY_PROACTIVE_FORWARD_INTERVAL_MIN, proactiveForwardIntervalMin)
        proactiveAllowPrivateForward = o.optBoolean(KEY_PROACTIVE_ALLOW_PRIVATE_FORWARD, proactiveAllowPrivateForward)
        proactiveSensitiveGuard = o.optBoolean(KEY_PROACTIVE_SENSITIVE_GUARD, proactiveSensitiveGuard)
        proactiveTargetGuard = o.optBoolean(KEY_PROACTIVE_TARGET_GUARD, proactiveTargetGuard)
        myNickname = o.optString(KEY_MY_NICKNAME, myNickname)
        showUiAnnotations = o.optBoolean(KEY_SHOW_UI_ANNOTATIONS, showUiAnnotations)
        debugLogs = o.optBoolean(KEY_DEBUG_LOGS, debugLogs)
        mischiefEnabled = o.optBoolean(KEY_MISCHIEF_ENABLED, mischiefEnabled)
        gameLaunchHintEnabled = o.optBoolean(KEY_GAME_LAUNCH_HINT_ENABLED, gameLaunchHintEnabled)
        o.optJSONObject(KEY_ACHIEVEMENT_DATA)?.let { imported ->
            achievementDataJson = mergeAchievementData(achievementDataJson, imported)
        }
        achievementToastEnabled = o.optBoolean(KEY_ACHIEVEMENT_TOAST, achievementToastEnabled)
        hiddenAchievementHints = o.optBoolean(KEY_HIDDEN_ACHIEVEMENT_HINTS, hiddenAchievementHints)
        floatingPanelX = o.optInt(KEY_PANEL_X, floatingPanelX)
        floatingPanelY = o.optInt(KEY_PANEL_Y, floatingPanelY)
        floatingPanelWidth = o.optInt(KEY_PANEL_W, floatingPanelWidth)
        floatingPanelHeight = o.optInt(KEY_PANEL_H, floatingPanelHeight)
        if (!o.has("ai_custom_cards") && listOf(KEY_AI_PERSONA_NAME, KEY_AI_PERSONA_DESC, KEY_AI_PERSONA_STYLE,
                KEY_AI_PERSONA_SUFFIX, KEY_AI_PERSONA_TASTES).any { o.has(it) }) {
            sp.edit().putBoolean("ai_cards_migrated", false).apply()
            migrateLegacyPersona()
        }
    }

    private fun jsonToStringList(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    }

    private fun jsonToRules(a: JSONArray?): List<ReplacementRule> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { ReplacementRule.fromJson(a.getJSONObject(it)) }
    }

    private fun jsonToReplyRules(a: JSONArray?): List<ReplyRule> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { ReplyRule.fromJson(a.getJSONObject(it)) }
    }

    private fun mergeAchievementData(currentRaw: String, imported: JSONObject): String {
        val current = runCatching { JSONObject(currentRaw) }.getOrDefault(JSONObject())
        val mergedUnlocked = JSONObject(current.optJSONObject("unlocked")?.toString() ?: "{}")
        val incomingUnlocked = imported.optJSONObject("unlocked") ?: JSONObject()
        incomingUnlocked.keys().forEach { id ->
            val incomingAt = incomingUnlocked.optLong(id, 0L)
            val currentAt = mergedUnlocked.optLong(id, 0L)
            if (incomingAt > 0L && (currentAt <= 0L || incomingAt < currentAt)) {
                mergedUnlocked.put(id, incomingAt)
            }
        }
        // Achievement counters belong to this installation. Importing another
        // device's counters would either erase local progress or let a backup
        // manufacture unlocks on the next refresh; only merge unlock timestamps.
        val stats = current.optJSONObject("stats") ?: JSONObject()
        return JSONObject().put("stats", stats).put("unlocked", mergedUnlocked).toString()
    }

    // ---------- 备份 / 恢复 ----------

    private fun backupDir(context: Context): File =
        File(context.applicationContext.filesDir, "backup").apply { mkdirs() }

    /** 手动导出：写一个带时间戳的备份文件，返回绝对路径 */
    fun exportToFile(context: Context): String {
        val dir = File(context.applicationContext.filesDir, "exports").apply { mkdirs() }
        val f = File(dir, "miaomiao_config_${timestamp()}.json")
        f.writeText(exportJson())
        return f.absolutePath
    }

    /** 自动备份：每次保存时写一份，最多保留 MAX_AUTO_BACKUPS 份 */
    fun autoBackup(context: Context) {
        val dir = backupDir(context)
        File(dir, "auto_${timestamp()}.json").writeText(exportJson())
        val autos = dir.listFiles { f -> f.name.startsWith("auto_") } ?: emptyArray()
        if (autos.size > MAX_AUTO_BACKUPS) {
            autos.sortedBy { it.lastModified() }
                .take(autos.size - MAX_AUTO_BACKUPS)
                .forEach { it.delete() }
        }
    }

    /** 恢复默认：清空所有配置（后续需重新初始化内置种子并刷新 UI） */
    fun resetDefaults() {
        sp.edit()
            .clear()
            .putString(KEY_ACHIEVEMENT_DATA, achievementDataJson)
            .putBoolean(KEY_ACHIEVEMENT_TOAST, achievementToastEnabled)
            .putBoolean(KEY_HIDDEN_ACHIEVEMENT_HINTS, hiddenAchievementHints)
            .apply()
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
}
