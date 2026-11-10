package com.miaomiao.assistant.core

/** Only used after opening the actual chat-header settings button. */
object ChatSettingsReader {
    data class Result(val isSettingsPage: Boolean, val type: ChatTypeClassifier.Result? = null)

    private val titles = setOf("聊天设置", "聊天信息", "好友设置", "群聊设置", "群设置", "讨论组设置")
    private val commonRows = setOf("查找聊天记录", "聊天记录", "聊天背景", "设置聊天背景",
        "消息免打扰", "置顶聊天", "设为置顶", "清空聊天记录")
    private val privateRows = setOf("屏蔽此人", "屏蔽此人消息", "删除好友", "设置备注和标签", "设置备注", "备注", "好友关系",
        "亲密关系", "好友互动标识", "互动标识", "加好友", "特别关心")
    private val groupRows = setOf("群管理", "群成员", "查看群成员", "群公告", "群号",
        "退出群聊", "退出该群", "退出群", "解散群", "群昵称", "我的本群昵称", "群聊名称",
        "讨论组成员", "退出讨论组")

    fun read(
        nodes: List<ChatPageReader.Node>, width: Int, height: Int,
        environment: ChatPageReader.Environment, windowClass: String = ""
    ): Result {
        if (!environment.qqForeground || !environment.qqRoot) return Result(false)
        val candidates = nodes.filter {
            !it.editable && it.bounds.isOnScreen(width, height) &&
                it.bounds.bottom - it.bounds.top < height / 3 &&
                (it.text.isNotBlank() || it.description.isNotBlank())
        }
        val covered = environment.ownOverlayAttached && candidates.isNotEmpty() && candidates.none { it.visible }
        val readable = candidates.filter { it.visible || covered }
        val labels = readable.flatMap { listOf(it.text.trim(), it.description.trim()) }.toSet()
        val activity = windowClass.substringAfterLast('.')
        val friendActivity = activity == "ChatSettingForFriends"
        val groupActivity = activity in setOf("TroopSettingActivity", "ChatSettingForTroop", "ChatSettingForDiscussion")
        // Recent QQ builds host the friend settings fragment in this generic
        // activity.  The activity name alone is not evidence (it is shared by
        // several QQ settings fragments), so it is used only together with a
        // concrete friend/group row below.
        val publicSettingsActivity = activity == "QPublicFragmentActivity"
        // The chat page itself exposes a clickable top-right "聊天设置" button.
        // It is not a settings-page title.  Requiring a non-clickable title
        // prevents a covered chat page (where hidden descendants are rescued)
        // from being mistaken for the settings Activity.
        val hasSettingsTitle = readable.any { node ->
            !node.clickable && node.bounds.bottom <= height / 5 &&
                listOf(node.text.trim(), node.description.trim()).any { it in titles }
        }
        val commonCount = labels.count { it in commonRows }
        val privateRow = labels.firstOrNull { it in privateRows }
        val groupRow = labels.firstOrNull { it in groupRows }
        // Both the screen context and a concrete friend/group signal are required.
        // Generic rows (mute, history, background) and absence of group rows prove nothing.
        val settings = hasSettingsTitle ||
            ((friendActivity || groupActivity || publicSettingsActivity) &&
                (commonCount > 0 || privateRow != null || groupRow != null))
        if (!settings) return Result(false)
        // A contradictory page must stay unknown.  In particular, do not let
        // a stale row from the previous fragment turn a group into a friend.
        if ((friendActivity && groupRow != null) ||
            (groupActivity && privateRow != null) ||
            (publicSettingsActivity && privateRow != null && groupRow != null)) return Result(true)
        if (groupActivity || groupRow != null) return Result(true, ChatTypeClassifier.Result(
            true, "聊天设置群证据「${groupRow ?: activity}」", "page:group:settings:v1"))
        // `特别关心` is a row that exists on the friend settings screen even
        // when the switch itself is off.  It proves the page's kind, not the
        // user's preference.  Accept it only with a friend-specific activity
        // context; a bare label on a generic page remains inconclusive.
        if (friendActivity || (publicSettingsActivity && privateRow != null) ||
            (privateRow != null && privateRow != "特别关心")) return Result(true, ChatTypeClassifier.Result(
            false, "聊天设置中的好友专属项「${privateRow ?: activity}」", "page:private:settings:v2"))
        return Result(true)
    }
}
