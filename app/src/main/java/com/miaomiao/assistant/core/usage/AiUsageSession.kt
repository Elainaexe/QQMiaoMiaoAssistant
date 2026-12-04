package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.core.AiTokenUsage

/** Transport hook also used by streaming clients; accounting stays outside UI callbacks. */
class AiUsageSession(val sent: () -> Unit, val finish: (AiTokenUsage?, Int) -> Unit)
