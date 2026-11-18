package com.miaomiao.assistant.config

import android.content.SharedPreferences

/** 导入期间的私有副本。全部解析成功后，用一次 Editor 提交差异，避免坏备份覆盖一半设置。 */
internal class BufferedPreferences(initial: Map<String, *>) : SharedPreferences {
    private val original = initial.toMap()
    private val values = initial.toMutableMap()

    override fun getAll(): Map<String, *> = values.toMap()
    override fun contains(key: String): Boolean = values.containsKey(key)
    override fun getString(key: String, defValue: String?): String? = values[key]?.let { it as String } ?: defValue
    override fun getInt(key: String, defValue: Int): Int = values[key]?.let { it as Int } ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key]?.let { it as Long } ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key]?.let { it as Float } ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key]?.let { it as Boolean } ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (values[key] as? Set<String>)?.toMutableSet() ?: defValues?.toMutableSet()

    // 仅用作导入缓冲，不向真实配置的监听者暴露中间状态。
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = mutableMapOf<String, Any?>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { changes[key] = value }
        override fun putStringSet(key: String, value: MutableSet<String>?) = apply { changes[key] = value?.toSet() }
        override fun putInt(key: String, value: Int) = apply { changes[key] = value }
        override fun putLong(key: String, value: Long) = apply { changes[key] = value }
        override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
        override fun remove(key: String) = apply { changes[key] = null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clear) values.clear()
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            clear = false
            changes.clear()
        }
    }

    private fun applyTo(target: SharedPreferences) {
        val editor = target.edit()
        (original.keys + values.keys).filter { original[it] != values[it] }.forEach { key ->
            when (val value = values[key]) {
                null -> editor.remove(key)
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toMutableSet())
                else -> error("不支持的配置类型：$key")
            }
        }
        editor.apply()
    }

    companion object {
        fun transaction(target: SharedPreferences, update: (SharedPreferences) -> Unit): Boolean = runCatching {
            val buffer = BufferedPreferences(target.all)
            update(buffer)
            buffer.applyTo(target)
            true
        }.getOrDefault(false)
    }
}
