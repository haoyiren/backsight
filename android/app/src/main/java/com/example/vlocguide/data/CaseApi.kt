package com.example.vlocguide.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class CaseApi(private val baseUrl: String, private val token: String) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val uploadClient = client.newBuilder()
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build()

    private fun url(path: String) = baseUrl.trimEnd('/') + path
    private fun auth(builder: Request.Builder) = builder.header("Authorization", "Bearer $token")

    fun health(): Boolean {
        val req = Request.Builder().url(url("/api/health")).get().build()
        return runCatching {
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    fun me(): JSONObject? {
        val req = auth(Request.Builder().url(url("/api/me"))).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) JSONObject(resp.body!!.string()) else null
            }
        }.getOrNull()
    }

    fun patchMe(nickname: String): JSONObject? {
        val body = JSONObject().put("nickname", nickname).toString().toRequestBody(jsonType)
        val req = auth(Request.Builder().url(url("/api/me"))).patch(body).build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) JSONObject(resp.body!!.string()) else null
            }
        }.getOrNull()
    }

    fun listCases(scope: String, lat: Double, lon: Double, radius: Int = 500): List<Case> {
        val u = url("/api/cases?scope=$scope&lat=$lat&lon=$lon&radius=$radius")
        val req = auth(Request.Builder().url(u)).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONArray(resp.body!!.string())
                (0 until arr.length()).map { Case.fromJson(arr.getJSONObject(it)) }
            }
        }.getOrDefault(emptyList())
    }

    fun getCase(id: String): Case? {
        val req = auth(Request.Builder().url(url("/api/cases/$id"))).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) Case.fromJson(JSONObject(resp.body!!.string())) else null
            }
        }.getOrNull()
    }

    fun download(id: String, kind: String, dest: File): Boolean {
        dest.parentFile?.mkdirs()
        val req = auth(Request.Builder().url(url("/api/cases/$id/$kind"))).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                resp.body!!.byteStream().use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                dest.length() > 0
            }
        }.getOrDefault(false)
    }

    fun downloads(): List<DownloadRecord> {
        val req = auth(Request.Builder().url(url("/api/downloads"))).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONArray(resp.body!!.string())
                (0 until arr.length()).map { DownloadRecord.fromJson(arr.getJSONObject(it)) }
            }
        }.getOrDefault(emptyList())
    }

    fun markDownload(id: String): Boolean {
        val req = auth(
            Request.Builder().url(url("/api/cases/$id/download"))
                .post("{}".toRequestBody(jsonType))
        ).build()
        return runCatching { client.newCall(req).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    fun deleteCase(id: String): Boolean {
        val req = auth(Request.Builder().url(url("/api/cases/$id")).delete()).build()
        return runCatching { client.newCall(req).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    fun patchCase(id: String, name: String?, visibility: String?): Case? {
        val obj = JSONObject()
        if (name != null) obj.put("name", name)
        if (visibility != null) obj.put("visibility", visibility)
        val req = auth(
            Request.Builder().url(url("/api/cases/$id"))
                .patch(obj.toString().toRequestBody(jsonType))
        ).build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) Case.fromJson(JSONObject(resp.body!!.string())) else null
            }
        }.getOrNull()
    }

    fun uploadCase(meta: String, ref: File, frames: File): Case {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("meta", meta)
            .addFormDataPart("ref", "ref.jpg", ref.asRequestBody("image/jpeg".toMediaType()))
            .addFormDataPart("frames", "frames.zip", frames.asRequestBody("application/zip".toMediaType()))
            .build()
        val req = auth(Request.Builder().url(url("/api/cases")).post(body)).build()
        uploadClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException(parseError(text, resp.code))
            return Case.fromJson(JSONObject(text))
        }
    }

    private fun parseError(text: String, code: Int): String {
        return runCatching {
            JSONObject(text).optString("detail", "HTTP $code")
        }.getOrDefault("HTTP $code")
    }

    companion object {
        fun register(baseUrl: String): Pair<String, String>? {
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/api/register")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            return runCatching {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val obj = JSONObject(resp.body!!.string())
                    val token = obj.getString("token")
                    val nickname = obj.getJSONObject("user").optString("nickname", "机主")
                    token to nickname
                }
            }.getOrNull()
        }
    }
}
