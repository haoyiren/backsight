package com.example.vlocguide.data

import org.json.JSONObject
import java.io.File

data class Case(
    val id: String,
    val name: String,
    val owner: String = "",
    val visibility: String = "public",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val created: String = "",
    val status: String = "ready",
    val width: Int = 0,
    val height: Int = 0,
    val rotation: Int? = null,
    val numPoints: Int = 0,
    val hasMap: Boolean = true,
    val downloaded: Boolean = false,
    val localDir: File? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("owner", owner)
        put("visibility", visibility)
        put("lat", lat)
        put("lon", lon)
        put("created", created)
        put("status", status)
        put("width", width)
        put("height", height)
        put("rotation", rotation ?: JSONObject.NULL)
        put("num_points", numPoints)
        put("has_map", hasMap)
    }

    companion object {
        fun fromJson(o: JSONObject, localDir: File? = null): Case {
            val map = localDir?.let { File(it, "map.bin") }
            val ref = localDir?.let { File(it, "ref.jpg") }
            return Case(
                id = o.optString("id"),
                name = o.optString("name", "未命名"),
                owner = o.optString("owner", ""),
                visibility = o.optString("visibility", "public"),
                lat = o.optDouble("lat", 0.0),
                lon = o.optDouble("lon", 0.0),
                created = o.optString("created", ""),
                status = o.optString("status", "ready"),
                width = o.optInt("width"),
                height = o.optInt("height"),
                rotation = if (o.isNull("rotation")) null else o.optInt("rotation"),
                numPoints = o.optInt("num_points"),
                hasMap = o.optBoolean("has_map", true),
                downloaded = map?.exists() == true && ref?.exists() == true,
                localDir = localDir,
            )
        }
    }
}
