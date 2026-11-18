package com.miaomiao.assistant.core.agent

import com.miaomiao.assistant.core.StructuredJson
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/** Persist before crossing an external boundary. An ambiguous outcome is never a retry ticket. */
class ActionLedger(private val file: File, private val capacity: Int = 1000) {
    enum class State { DISPATCHING, ACCEPTED, UNKNOWN, FAILED }
    data class Entry(val id: String, val key: String, val action: String, val target: String,
                     val at: Long, val state: State, val messageId: String = "", val intentKey: String = "")
    private val entries = mutableListOf<Entry>()
    private val archive = File(file.path + ".archive")
    private val archivedKeys = hashSetOf<String>()
    private val archivedIntents = hashSetOf<String>()
    init {
        require(capacity in 1..2000)
        if (archive.exists()) archive.useLines { lines -> lines.filter { it.isNotBlank() }.forEach { line ->
            val e = decode(line)
            if (e.state != State.FAILED) {
                if (e.state == State.UNKNOWN) archivedKeys += e.key
                if (e.intentKey.isNotBlank()) archivedIntents += e.intentKey
            }
        } }
        val backup = File(file.path + ".bak")
        if (!file.exists() && backup.exists()) check(backup.renameTo(file)) { "账本恢复失败" }
        if (file.exists()) {
            val lines = file.readLines().filter { it.isNotBlank() }
            require(lines.size <= 2000) { "账本容量异常" }
            entries += lines.map(::decode)
            require(entries.all { it.state != State.ACCEPTED || it.messageId.isNotBlank() })
            if (entries.any { it.state == State.DISPATCHING }) {
                entries.replaceAll { if (it.state == State.DISPATCHING) it.copy(state = State.UNKNOWN) else it }
                save()
            }
        }
    }

    @Synchronized fun snapshot(includeArchive: Boolean = false): List<Entry> = if (!includeArchive) entries.toList() else
        (if (archive.exists()) archive.readLines().filter { it.isNotBlank() }.map(::decode) else emptyList())
            .plus(entries).distinctBy { it.id }

    @Synchronized fun hasIntent(action: String, target: String, identity: String): Boolean {
        if (identity.isBlank()) return false
        val key = hash("$action|$target|$identity")
        return key in archivedIntents || entries.any { it.intentKey == key && it.state != State.FAILED }
    }

    @Synchronized fun begin(action: String, target: String, payload: String, now: Long = System.currentTimeMillis(),
                            identity: String = ""): Entry? {
        require(action.isNotBlank() && target.isNotBlank())
        val key = hash("$action|$target|${hash(payload)}" + if (identity.isBlank()) "" else "|${hash(identity)}")
        val intentKey = if (identity.isBlank()) "" else hash("$action|$target|$identity")
        if (key in archivedKeys || intentKey.isNotBlank() && intentKey in archivedIntents || entries.any {
                intentKey.isNotBlank() && it.intentKey == intentKey && it.state != State.FAILED }) return null
        // UNKNOWN is retained across time buckets. Clock rollback also suppresses duplicates.
        if (entries.any { it.state != State.FAILED && it.key == key && (it.state in setOf(State.UNKNOWN, State.DISPATCHING) ||
                    now < it.at || now - it.at < 300_000) }) return null
        // Archive completed evidence before compacting. Uncertain keys still suppress replay forever.
        // An in-flight entry is never compacted, because its caller must still be able to finish it.
        while (entries.size >= capacity) {
            val index = entries.indexOfFirst { it.state != State.DISPATCHING }
            check(index >= 0) { "账本中有过多派发中动作，请先检查" }
            val old = entries[index]
            check(archive.length() < 64L * 1024 * 1024) { "账本归档达到64 MiB，请导出检查" }
            FileOutputStream(archive, true).use { it.write((encode(old) + "\n").toByteArray(Charsets.UTF_8)); it.fd.sync() }
            if (old.state != State.FAILED) {
                if (old.state == State.UNKNOWN) archivedKeys += old.key
                if (old.intentKey.isNotBlank()) archivedIntents += old.intentKey
            }
            entries.removeAt(index)
        }
        val entry = Entry(UUID.randomUUID().toString(), key, action, target, now, State.DISPATCHING, intentKey = intentKey)
        entries += entry
        try { save() } catch (problem: Exception) { entries.remove(entry); throw problem }
        return entry
    }

    @Synchronized fun finish(id: String, state: State, messageId: String = "") {
        require(state != State.DISPATCHING && (state != State.ACCEPTED || messageId.isNotBlank()))
        val index = entries.indexOfFirst { it.id == id }
        require(index >= 0 && entries[index].state == State.DISPATCHING)
        val old = entries[index]
        entries[index] = old.copy(state = state, messageId = messageId)
        try { save() } catch (problem: Exception) { entries[index] = old; throw problem }
    }

    private fun save() {
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        val temp = File(file.path + ".tmp")
        val bytes = entries.joinToString("\n", postfix = "\n", transform = ::encode).toByteArray(Charsets.UTF_8)
        FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
        val backup = File(file.path + ".bak")
        check(!backup.exists() || backup.delete())
        if (file.exists()) check(file.renameTo(backup)) { "账本备份失败" }
        if (!temp.renameTo(file)) {
            if (!file.exists() && backup.exists()) backup.renameTo(file)
            error("账本提交失败")
        }
        backup.delete()
    }

    private fun encode(e: Entry) = StructuredJson.encode(mapOf("id" to e.id, "key" to e.key, "action" to e.action,
        "target" to e.target, "at" to e.at, "state" to e.state.name, "messageId" to e.messageId, "intentKey" to e.intentKey))

    private fun decode(line: String): Entry {
        val o = StructuredJson.obj(line)
        val e = Entry(o["id"] as String, o["key"] as String, o["action"] as String, o["target"] as String,
            (o["at"] as Number).toLong(), State.valueOf(o["state"] as String), o["messageId"] as? String ?: "", o["intentKey"] as? String ?: "")
        require(e.id.isNotBlank() && e.key.matches(Regex("[a-f0-9]{64}")) && e.at > 0)
        require(e.state != State.ACCEPTED || e.messageId.isNotBlank())
        return e
    }

    companion object {
        fun hash(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
