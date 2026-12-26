package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.meme.MemeLibrary

object GroupReplyQuality {
    const val PASS = "MM_SKIP_TURN"
    private val placeholder = Regex("""(?:表情\[[^\]\r\n]{1,40}]\s*)+""")
    private val unfinished = Regex("但是|可是|因为|所以|不过|然后|就是说|比如说|虽然|如果|而且")
    private val asking = Regex("什么梗|啥梗|什么意思|啥意思|怎么用|怎么读|怎么理解|解释|求教|科普|出处|含义|啥来头|别玩梗|不要玩梗|别接梗|会玩梗吗|怎么玩梗")
    private val vague = Regex("这个|那个|这也行|确实|也是|原来如此|太有生活了|那可不|就是说啊|可不是嘛")
    private val contextDependent = Regex("上述|这段|上题|那段|这道|刚才|之前|其中|前文|刚发|上一个|上一道|刚给|刚提|上面的|前面那|这几个|这几句|这几条|这句|这句话|这些词|这些|那些|这个词|这词|那个词|那词|那句|那几句|那几个|哪几个|哪些词|哪个词|什么词|啥词|这个|那个")
    private val unopenableLink = Regex("https?://|www\\.|://|复制链接|链接打开|打开游戏|点击链接|点开链接|taptap|888:/", RegexOption.IGNORE_CASE)
    private val awkwardApology = Regex("认错人|认错啦|确实认错|抱歉抱歉|好尴尬|尴尬呀|不好意思.{0,6}(?:认错|搞错)|怪我.{0,4}(?:认错|搞错)")
    private val correctionCue = Regex("认错|搞错|不是他|不是她|不是这个|没问你|没让你|答非所问|说错|胡说|瞎编|你是谁|你谁")
    private val guessing = Regex("这.{0,5}(?:字母|缩写).{0,6}(?:什么|啥)意思|(?:什么|啥)梗[啊呀嘛呢吗？? ]*$|(?:打错|手滑|输错)了吧|(?:是|说)啥意思[呀啊呢？? ]*$")
    private val memeCue = Regex("接(?:一下|个|一波|这个|下)?梗|接住.{0,6}梗|接下句|接下一句|对暗号|玩个梗|玩梗|来个.{0,8}梗|(?:你|这|又|还)在玩.{0,6}梗")
    private val slang = Regex("(?:希腊奶|奈啊|soga|hyw|(?:看来)?(?:这|那|你|我|他|她)(?:个)?(?:就|又)?是\\s*or|什么\\s*or)", RegexOption.IGNORE_CASE)
    private val initials = Regex("[a-z]{3,5}", RegexOption.IGNORE_CASE)
    private val everyday = setOf("yes", "hey", "hello", "nice", "sorry", "good", "thanks", "bye", "okay", "help", "sos", "java", "linux", "steam", "wifi", "http", "https", "api", "cpu", "gpu", "sql", "git", "apk", "qq")

    fun grounded(reference: MemeLibrary.Reference) = reference.groupTopic == null && !reference.byTopic &&
        !reference.listing && reference.selected.any { it.entry.id !in reference.windowIds }

    fun skipReason(incoming: String, directHit: Boolean, mentioned: Boolean, prior: Int = Int.MAX_VALUE): String? {
        val body = AiGroupParticipation.body(incoming)
        val text = body.trimEnd { it in "。！!？?~～… " }
        if (unopenableLink.containsMatchIn(body)) return "链接/游戏邀请打不开，不接"
        if (placeholder.matches(body) || body.any { it.isISOControl() && !it.isWhitespace() } || '\uFFFD' in body)
            return "表情占位或乱码"
        if (unfinished.matches(text) && !body.endsWith('?') && !body.endsWith('？')) return "话还没说完"
        if (!mentioned && prior < 2 && (vague.matches(text) || contextDependent.containsMatchIn(body)))
            return "上文不足，指代不明"
        if (directHit || asking.containsMatchIn(body)) return null
        if (slang.matches(text) || memeCue.containsMatchIn(body) ||
            (!mentioned && initials.matches(text) && text.lowercase() !in everyday && text.lowercase().none { it in "aeiou" }))
            return "疑似群内梗或暗号，来信无可用梗条目"
        // Do not hard-skip every non-question when the page context is sparse; a clear
        // self-contained statement can still be answered, while sparseContext guidance
        // keeps short reactions and unclear references behind the model's PASS choice.
        return null
    }

    fun guessesMeaning(incoming: String, answer: String) =
        !asking.containsMatchIn(incoming) && guessing.containsMatchIn(answer)

    /** 用户没要求认错/道歉时，不自己演“认错人、抱歉抱歉、好尴尬”。 */
    fun awkwardSelfTalk(incoming: String, answer: String): Boolean =
        awkwardApology.containsMatchIn(answer) && !correctionCue.containsMatchIn(AiGroupParticipation.body(incoming))

    fun guidance(directHit: Boolean, pinnedMention: Boolean = false, sparseContext: Boolean = false): String {
        if (pinnedMention) return "本轮是已定位且确认发言人的 @ 呼叫，必须回应这条来信，不能选旁听或输出 $PASS。" +
            "只回答这位成员的原文，后续群友普通闲聊不替换目标。缺少信息或不懂暗号时简短说明不确定，必要时问一个澄清问题，未知事实不要编造。正文不写 @，名字由发送端处理。"
        return "群聊允许旁听。先判断他们在接谁的话，有没有必要插嘴。意思完整、能独立理解的陈述或请求正常接话，不要一律旁听；别人之间的对话、没说完的半句、仅附和、指代不清且只能靠猜时，只输出 $PASS。" +
        "没有明确说你认错或搞错时，不要自说自话认错人、连说抱歉或感叹尴尬；链接、游戏邀请打不开时只输出 $PASS，不解释自己打不开。" +
        (if (sparseContext) "本轮可核对的上文很少：只接意思完整、能独立理解的陈述或请求；短评价、附和、指代不明或可能针对别人的话，只输出 $PASS，别靠猜。" else "") +
        (if (directHit) "梗只按本轮命中的含义理解，语境对不上就跳过。" else
            "本轮没有直接匹配的梗。遇到接梗、谐音、圈内暗号、无把握的缩写，只输出 $PASS，别拆字、硬接、猜手滑或反问梗义。") +
        "认真提问、明确问词义或直接叫你时自然回应，未知含义不要编。不要复述、点评对方语气或为了显得活泼硬加反问。名字由发送端处理，正文不写@。"
    }
}
