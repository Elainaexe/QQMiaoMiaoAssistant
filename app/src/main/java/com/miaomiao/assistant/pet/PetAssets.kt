package com.miaomiao.assistant.pet

import android.content.Context
import org.json.JSONObject

object PetAssets {
    data class Animation(val name: String, val file: String)
    fun catalog(context: Context): List<Animation> {
        val json = context.assets.open("dsh_pet/catalog.json").bufferedReader().use { JSONObject(it.readText()) }
        require(json.getString("format") == "rgb-alpha-h264-v1")
        val rows = json.getJSONArray("animations")
        return (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val file = row.getString("file")
            require(file.matches(Regex("[a-f0-9]{20}\\.mp4")))
            Animation(row.getString("name"), file)
        }
    }
}
