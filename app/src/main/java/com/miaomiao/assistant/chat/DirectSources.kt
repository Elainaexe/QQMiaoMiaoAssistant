package com.miaomiao.assistant.chat

import java.net.URI

/** Display fields from search results, kept separate from opaque tool signatures sent to the API. */
object DirectSources {
    fun host(source: DirectSource): String = runCatching { URI(source.url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
    fun site(source: DirectSource): String = source.site.ifBlank { host(source) }
    fun date(source: DirectSource): String = Regex("^\\d{4}-\\d{2}-\\d{2}").find(source.publishedAt)?.value.orEmpty().replace('-', '/')

    fun read(value: Map<*, *>): DirectSource? {
        val url = (value["url"] as? String)?.takeIf { it.length <= 4096 && DirectChatPolicy.safeUrl(it) } ?: return null
        return DirectSource((value["title"] as? String).orEmpty().ifBlank { url }.take(200), url,
            (value["snippet"] as? String).orEmpty().take(400), (value["site_name"] as? String).orEmpty().take(80),
            (value["published_at"] as? String).orEmpty().take(40))
    }

    fun fromTools(steps: List<*>): List<DirectSource> = steps.flatMap { step ->
        ((step as? Map<*, *>)?.get("calls") as? List<*>).orEmpty().flatMap callLoop@ { value ->
            val call = value as? Map<*, *> ?: return@callLoop emptyList<DirectSource>()
            if (call["status"] == "failed") return@callLoop emptyList<DirectSource>()
            ((call["sources"] as? List<*>).orEmpty() + listOfNotNull(call["page"]))
                .mapNotNull { (it as? Map<*, *>)?.let(::read) }
        }
    }.take(100)

    /** Preserve citation order and enrich already-seen links as the final metadata arrives. */
    fun merge(previous: List<DirectSource>, incoming: List<DirectSource>): List<DirectSource> {
        val result = linkedMapOf<String, DirectSource>()
        (previous + incoming).forEach { source ->
            val old = result[source.url]
            if (old != null) result[source.url] = source.copy(
                title = source.title.takeUnless { it == source.url || it.isBlank() } ?: old.title,
                snippet = source.snippet.ifBlank { old.snippet }, site = source.site.ifBlank { old.site },
                publishedAt = source.publishedAt.ifBlank { old.publishedAt }
            ) else if (result.size < 100) result[source.url] = source
        }
        return result.values.toList()
    }
}
