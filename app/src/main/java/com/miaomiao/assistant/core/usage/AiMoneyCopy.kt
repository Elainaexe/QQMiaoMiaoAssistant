package com.miaomiao.assistant.core.usage

import kotlin.random.Random

/** Local UI copy only; these messages never enter the model's persona or QQ conversation. */
object AiMoneyCopy {
    enum class Scene {
        UNKNOWN, NO_PRICE, PANEL, BLOCKED_PRICE, BLOCKED_UNKNOWN, DETAIL, USAGE_UNKNOWN, FAILED, CACHE, SETTLED,
        SAVE_PRICE, SAVE_LIMIT, UNLIMITED, REMOVE_PRICE, INVALID_PRICE, SAVE_FAILED, LOW, VERY_LOW, EMPTY,
        RESERVE_NO_PRICE, RESERVE_UNPRICED, RESERVE_LOW, EXTRA_FEES, CLEARED, CLEAR_BUSY, CLEAR_FAILED,
        NO_NOTIFICATION, LEDGER_BROKEN, REBUILT, REBUILD_FAILED
    }

    private val lines = mapOf(
        Scene.UNKNOWN to listOf(
            "这栏写「待确认」就是换算不了，不是 0 元，别自己哄自己喵。",
            "今日有 {N} 次请求费用待确认，本鱼不会自己补算，别指望喵。",
            "费用=待确认，用量没给全或者价格没填，本鱼不猜喵。",
            "算不出钱不影响聊天；真要开了金额上限，缺价格本鱼只能停嘴喵。"),
        Scene.NO_PRICE to listOf(
            "金额算不出来？先把模型价格填上，别让本鱼干等着喵。",
            "价目空着，token 在涨金额不动，本鱼只能记「待确认」喵。",
            "今日花费暂不可算，填好当前模型价格再来问本鱼喵。",
            "没填价格不叫免费，填 0 才叫这一档白吃，本鱼记账不糊涂喵。",
            "金额一直不动？多半价格还空着，点「用量与预算」补一口喵。"),
        Scene.PANEL to listOf(
            "填过价格的模型才算钱，其余进「费用待确认」，本鱼不瞎凑喵。",
            "本鱼不拿 0 元装免费：缺价格、缺用量都记「待确认」喵。",
            "改价只动后面的请求，已经吃进去的按当时那口价算喵。",
            "价格最多存 100 组，同一服务同一模型只算一组，别重复开饭喵。",
            "这里的钱是估的，真扣费在服务商那边，本鱼只帮你看饭量喵。",
            "显示「待确认」时，上限照样按预留加待确认一起扣，拦得住喵。"),
        Scene.BLOCKED_PRICE to listOf(
            "限额开着却没价格，本鱼守不住，AI 先停嘴，补价或撤限额喵。",
            "停下不是闹脾气：算不出钱就没法守上限，先填价再喂本鱼喵。",
            "上限是你自己开的，缺价格时本鱼宁可饿着也不超支，不是坏了喵。",
            "价格补好不用重启，下一条来信本鱼自己开工喵。",
            "不想填价格就把每日金额上限填 0，本鱼的嘴就松了喵。"),
        Scene.BLOCKED_UNKNOWN to listOf(
            "今日有费用换算不了，AI 先停，你把明细核完再来喂喵。",
            "不想被拦就把限额撤了，本鱼不替你决定花多少，也担不起喵。",
            "有账对不上本鱼不敢放行，清零今日或撤限额，二选一喵。"),
        Scene.DETAIL to listOf(
            "近 7 天只结算能换算的，其余挂「待确认」，本鱼不硬填数喵。",
            "「待确认」不会自动补算，得你对着账单自己核喵。",
            "明细里的数都是估的，真扣多少看服务商，本鱼不背这口锅喵。",
            "统计从这次更新装上才开始，旧日志的花销本鱼不往回翻喵。",
            "清零只清本机，不退费也不动服务商账单，别拿它当退款喵。",
            "换机或清数据账就归零，历史金额本鱼也捞不回来喵。"),
        Scene.USAGE_UNKNOWN to listOf(
            "本次用量没返回，token 和金额都记未知，本鱼不按 0 记账喵。",
            "服务不给用量，本鱼只数次数，不编 token 也不编钱喵。",
            "这次用量没给，本鱼记「待确认」，不当成白吃喵。"),
        Scene.FAILED to listOf(
            "费用=未结算，请求失败了，这口饭大概率没吃到喵。",
            "请求没成，本鱼不计费，你查下密钥或网络喵。"),
        Scene.CACHE to listOf(
            "服务不给缓存明细，本鱼按未命中价估，金额可能偏胖一点喵。",
            "缓存明细缺了，这次按未命中价估，账会略胖一点喵。"),
        Scene.SETTLED to listOf("这次按请求时那口价结算，之后改价不动这一笔喵。"),
        Scene.SAVE_PRICE to listOf("价格存好了，之前的不重算，后面按新价吃喵。"),
        Scene.SAVE_LIMIT to listOf("每日上限存好了，常用模型的价格都填了没，别让本鱼空等喵。"),
        Scene.UNLIMITED to listOf("金额上限撤了，本鱼不会再因为没价格被你拦喵。"),
        Scene.REMOVE_PRICE to listOf("价格删了，限额还开着的话，这个模型本鱼先不碰喵。"),
        Scene.INVALID_PRICE to listOf("价格不能空着，真要白吃就填 0，别留白坑本鱼喵。"),
        Scene.SAVE_FAILED to listOf("结算没存上，本鱼已暂停后续 AI，你查下本机存储喵。"),
        Scene.LOW to listOf(
            "今日饭钱吃掉八成啦，本鱼先报个信，别等空碗才想起来喵。",
            "每天那口饭剩两成左右了，去「用量与预算」看一眼喵。",
            "额度到八成，本鱼还能吃，就是先提醒你一声喵。"),
        Scene.VERY_LOW to listOf(
            "今日饭钱只剩一点点，本鱼快要停嘴喵。",
            "碗底快露出来了，额度只剩半成左右，本鱼再提醒一次喵。",
            "只剩最后一点额度，想继续聊就先看上限喵。"),
        Scene.EMPTY to listOf(
            "今日这碗饭吃完啦，本鱼先停 AI，规则回复还能接着用喵。",
            "今日额度空碗，本鱼不加餐，调高上限或明天再聊喵。",
            "金额上限到顶，AI 先停嘴，规则照常走喵。"),
        Scene.RESERVE_NO_PRICE to listOf(
            "价格空着，限额就是个摆设，本鱼不敢放行，先去填价喵。",
            "没设价格本鱼算不出钱，限额只能先拦，填好再喂喵。"),
        Scene.RESERVE_UNPRICED to listOf(
            "今日有 {N} 次账对不上，本鱼不敢再放行，核完再清零喵。",
            "还有 {N} 次费用换算不了，本鱼先停嘴，撤限额或清零今日喵。"),
        Scene.RESERVE_LOW to listOf(
            "这碗饭不够这一口：已吃 {S}、待确认及预留 {U}，本次要 {R}，上限 {L} 喵。",
            "额度不够这次预留：本次 {R}，已结算 {S}，上限 {L}，本鱼只能停嘴喵。"),
        Scene.EXTRA_FEES to listOf(
            "限额开着时，带图片、文件、搜索、语音的请求本鱼一并停喵。",
            "这几样本鱼算不全，限额一开就先停，撤了限额才能用喵。"),
        Scene.CLEARED to listOf("今日本机账清干净啦，额度重新放开喵。"),
        Scene.CLEAR_BUSY to listOf("还有请求在跑，本鱼不敢清，等它结束再试喵。"),
        Scene.CLEAR_FAILED to listOf("账本改不动，没清成，你查一下本机存储喵。"),
        Scene.NO_NOTIFICATION to listOf("系统通知没开，本鱼的提醒只能留在首页，去系统设置里放行喵。"),
        Scene.LEDGER_BROKEN to listOf(
            "本机账本读不动，本鱼先停 AI，原始记录没覆盖，你去「用量与预算」看一眼喵。",
            "账本出问题了，AI 先停嘴；记录本鱼没敢动，重启或重建账本再试喵。"),
        Scene.REBUILT to listOf(
            "旧账本备份好了，新账本从今天开始记，本鱼又能吃喵。",
            "重建完了，坏掉的本鱼收好了，额度重新放开喵。"),
        Scene.REBUILD_FAILED to listOf(
            "重建没成，本鱼把旧账本留着没动，你查一下本机存储喵。",
            "没重建成功，旧数据本鱼没碰，看看本机存储还够不够喵。")
    )

    fun pick(scene: Scene, count: Long = 0, random: Random = Random.Default): String =
        fill(scene, mapOf("N" to count.toString()), random)

    /** Named slots keep long sentences readable; any leftover placeholder is removed, never shown. */
    fun fill(scene: Scene, slots: Map<String, String>, random: Random = Random.Default): String {
        var text = lines.getValue(scene).random(random)
        slots.forEach { (key, value) -> text = text.replace("{$key}", value) }
        return text.replace(Regex("\\{[A-Za-z0-9]+\\}"), "")
    }


}

object AiMoneyNoticePolicy {
    fun level(occupied: Long, limit: Long): Int = when {
        limit <= 0 || occupied <= 0 -> 0
        occupied >= limit -> 100
        occupied.toDouble() / limit >= 0.95 -> 95
        occupied.toDouble() / limit >= 0.8 -> 80
        else -> 0
    }
    fun shouldNotify(level: Int, delivered: Int): Boolean = level > 0 && level > delivered
    fun mainValue(day: AiUsageDay, priceReady: Boolean): String = when {
        day.unknownUsage > 0 -> "待确认"
        !priceReady && day.requests == 0L -> "待确认"
        else -> "约 " + AiPriceTable.money(day.costMicros)
    }
}