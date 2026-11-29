package com.example.vlocguide.data

import android.content.Context
import android.graphics.Bitmap
import com.example.vlocguide.vloc.MapData
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CaseRepository(private val context: Context) {
    private val casesDir: File get() = File(context.filesDir, "cases").apply { mkdirs() }

    fun caseDir(id: String): File = File(casesDir, id)
    fun mapFile(id: String): File = File(caseDir(id), "map.bin")
    fun refFile(id: String): File = File(caseDir(id), "ref.jpg")
    fun thumbFile(id: String): File = File(caseDir(id), "thumb.jpg")
    fun cachedThumb(id: String): File = File(File(context.cacheDir, "thumbs").apply { mkdirs() }, "$id.jpg")
    fun thumbFor(c: Case): File? {
        if (c.downloaded && thumbFile(c.id).exists()) return thumbFile(c.id)
        val cached = cachedThumb(c.id)
        return if (cached.exists()) cached else null
    }

    fun seedDemo() {
        val dir = caseDir("demo")
        if (File(dir, "map.bin").exists()) return
        runCatching {
            val bytes = context.assets.open("demo_map.bin").use { it.readBytes() }
            val map = MapData.load(bytes)
            dir.mkdirs()
            File(dir, "map.bin").writeBytes(bytes)
            val ref = map.refImage
            if (ref != null) {
                FileOutputStream(File(dir, "ref.jpg")).use {
                    ref.compress(Bitmap.CompressFormat.JPEG, 92, it)
                }
                val thumb = Bitmap.createScaledBitmap(
                    ref,
                    (ref.width * 360f / maxOf(ref.width, ref.height)).toInt().coerceAtLeast(1),
                    (ref.height * 360f / maxOf(ref.width, ref.height)).toInt().coerceAtLeast(1),
                    true,
                )
                FileOutputStream(File(dir, "thumb.jpg")).use {
                    thumb.compress(Bitmap.CompressFormat.JPEG, 85, it)
                }
                thumb.recycle()
            }
            val info = Case(
                id = "demo",
                name = map.name.ifBlank { "South Building" },
                owner = "demo",
                visibility = "public",
                lat = 30.29,
                lon = 120.07,
                created = "",
                width = map.width,
                height = map.height,
                rotation = map.rotation,
                numPoints = map.numUniquePoints,
                hasMap = true,
                downloaded = true,
                localDir = dir,
            )
            File(dir, "info.json").writeText(info.toJson().toString(2))
        }
    }

    fun listLocal(): List<Case> {
        seedDemo()
        return casesDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                runCatching {
                    val info = File(dir, "info.json")
                    val obj = if (info.exists()) JSONObject(info.readText()) else JSONObject()
                    if (!obj.has("id")) obj.put("id", dir.name)
                    Case.fromJson(obj, dir)
                }.getOrNull()
            }
            ?.filter { it.downloaded }
            ?.sortedByDescending { it.created }
            ?: emptyList()
    }

    fun mergeRemote(remote: List<Case>): List<Case> {
        seedDemo()
        val local = listLocal().associateBy { it.id }
        val all = LinkedHashMap<String, Case>()
        for (c in remote) {
            val dir = caseDir(c.id)
            all[c.id] = if (mapFile(c.id).exists() && refFile(c.id).exists()) {
                Case.fromJson(c.toJson(), dir)
            } else {
                c
            }
        }
        for ((id, c) in local) {
            all.putIfAbsent(id, c)
        }
        return all.values.sortedWith(
            compareByDescending<Case> { it.downloaded }.thenByDescending { it.created }
        )
    }

    fun download(api: CaseApi, token: String, c: Case, onProgress: (Int) -> Unit = {}): Case {
        val dir = caseDir(c.id)
        dir.mkdirs()
        onProgress(10)
        check(api.download(c.id, "map", mapFile(c.id))) { "地图下载失败" }
        onProgress(55)
        check(api.download(c.id, "ref", refFile(c.id))) { "参考图下载失败" }
        onProgress(85)
        runCatching { api.download(c.id, "thumb", thumbFile(c.id)) }
        File(dir, "info.json").writeText(c.toJson().toString(2))
        runCatching { api.markDownload(c.id) }
        onProgress(100)
        return Case.fromJson(c.toJson(), dir)
    }

    fun delete(c: Case) {
        caseDir(c.id).deleteRecursively()
    }

    private fun historyFile(): File = File(context.filesDir, "download_history.json")

    fun localHistory(): List<DownloadRecord> {
        val f = historyFile()
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                runCatching { DownloadRecord.fromJson(arr.getJSONObject(i)) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    fun removeHistory(id: String) {
        val all = localHistory().filterNot { it.id == id }
        val arr = JSONArray()
        all.forEach { arr.put(it.toJson()) }
        runCatching { historyFile().writeText(arr.toString()) }
    }

    fun recordDownload(c: Case) {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val all = localHistory().toMutableList()
        all.removeAll { it.id == c.id }
        all.add(0, DownloadRecord(c.id, c.name, now, c.owner))
        val arr = JSONArray()
        all.take(500).forEach { arr.put(it.toJson()) }
        runCatching { historyFile().writeText(arr.toString()) }
    }

    fun updateInfo(c: Case) {
        val dir = caseDir(c.id)
        if (!dir.exists()) dir.mkdirs()
        File(dir, "info.json").writeText(c.toJson().toString(2))
    }
}
