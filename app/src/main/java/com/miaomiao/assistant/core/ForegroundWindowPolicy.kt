package com.miaomiao.assistant.core

/** A visible QQ window is not actionable while a system dialog owns the active window. */
object ForegroundWindowPolicy {
    fun canInteractWithQq(
        activePackage: String,
        ownPackage: String,
        visiblePackages: List<String>,
        qqPackages: List<String>
    ): Boolean {
        if (activePackage.isNotEmpty() && activePackage != ownPackage && activePackage !in qqPackages) {
            return false
        }
        return visiblePackages.any { it in qqPackages }
    }
}
