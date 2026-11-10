package com.miaomiao.assistant.core

enum class VerdictSource { NAME, DESCRIPTION, STRUCTURE, SCOPE }

data class Verdict(val reason: String, val source: VerdictSource)
