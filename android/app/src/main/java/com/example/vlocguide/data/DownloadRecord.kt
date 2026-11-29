package com.example.vlocguide.data

import org.json.JSONObject

data class DownloadRecord(
    val id: String,
    val name: String = "",
    val time: String = "",
    val owner: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("time", time)
        put("owner", owner)
    }

    companion object {
        fun fromJson(o: JSONObject): DownloadRecord = DownloadRecord(
            id = o.optString("id"),
            name = o.optString("name"),
            time = o.optString("time"),
            owner = o.optString("owner"),
        )
    }
}
