package com.example.vlocguide.data

import android.content.Context

data class AppSettings(
    var gatewayEnabled: Boolean = false,
    var serverUrl: String = "http://127.0.0.1:6666",
    var gatewayUrl: String = "https://cloud-agent-composition-pre.vivo.com.cn",
    var ghostEnabled: Boolean = true,
    var captureAspect: String = "4:3",
    var maxSide: Int = 640,
    var maxKeypoints: Int = 0,
    var threads: Int = 4,
    var stride: Int = 1,
    var relocEvery: Int = 10,
    var nnapi: Boolean = false,
    var token: String = "",
    var nickname: String = "",
    var lat: Double = 30.29,
    var lon: Double = 120.07,
    var revision: Int = 0,
) {
    companion object {
        private const val PREF = "vloc_settings"

        fun load(context: Context): AppSettings {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            return AppSettings(
                gatewayEnabled = p.getBoolean("gatewayEnabled", false),
                serverUrl = p.getString("serverUrl", "http://127.0.0.1:6666") ?: "http://127.0.0.1:6666",
                gatewayUrl = p.getString(
                    "gatewayUrl",
                    "https://cloud-agent-composition-pre.vivo.com.cn"
                ) ?: "https://cloud-agent-composition-pre.vivo.com.cn",
                ghostEnabled = p.getBoolean("ghostEnabled", true),
                captureAspect = p.getString("captureAspect", "4:3") ?: "4:3",
                maxSide = p.getInt("maxSide", 640),
                maxKeypoints = p.getInt("maxKeypoints", 0),
                threads = p.getInt("threads", 4),
                stride = p.getInt("stride", 1),
                relocEvery = p.getInt("relocEvery", 10),
                nnapi = p.getBoolean("nnapi", false),
                token = p.getString("token", "") ?: "",
                nickname = p.getString("nickname", "") ?: "",
                lat = p.getFloat("lat", 30.29f).toDouble(),
                lon = p.getFloat("lon", 120.07f).toDouble(),
                revision = p.getInt("revision", 0),
            )
        }

        fun save(context: Context, s: AppSettings) {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean("gatewayEnabled", s.gatewayEnabled)
                .putString("serverUrl", s.serverUrl)
                .putString("gatewayUrl", s.gatewayUrl)
                .putBoolean("ghostEnabled", s.ghostEnabled)
                .putString("captureAspect", s.captureAspect)
                .putInt("maxSide", s.maxSide)
                .putInt("maxKeypoints", s.maxKeypoints)
                .putInt("threads", s.threads)
                .putInt("stride", s.stride)
                .putInt("relocEvery", s.relocEvery)
                .putBoolean("nnapi", s.nnapi)
                .putString("token", s.token)
                .putString("nickname", s.nickname)
                .putFloat("lat", s.lat.toFloat())
                .putFloat("lon", s.lon.toFloat())
                .putInt("revision", s.revision + 1)
                .apply()
        }
    }
}
