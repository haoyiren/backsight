package com.example.vlocguide.data

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = CaseRepository(app)
    private val _settings = MutableStateFlow(AppSettings.load(app))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _cases = MutableStateFlow<List<Case>>(emptyList())
    val cases: StateFlow<List<Case>> = _cases.asStateFlow()

    private val _serverOk = MutableStateFlow(false)
    val serverOk: StateFlow<Boolean> = _serverOk.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private val _thumbRev = MutableStateFlow(0)
    val thumbRev: StateFlow<Int> = _thumbRev.asStateFlow()

    private val _history = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val history: StateFlow<List<DownloadRecord>> = _history.asStateFlow()

    init {
        repo.seedDemo()
        _cases.value = repo.listLocal()
        _history.value = repo.localHistory()
        refresh("all")
    }

    fun api(): CaseApi = CaseApi(_settings.value.serverUrl, _settings.value.token)

    private fun ensureToken(s: AppSettings): AppSettings {
        if (s.token.isNotBlank()) return s
        Log.i("VlocGuide", "register at ${s.serverUrl}")
        val pair = CaseApi.register(s.serverUrl)
        if (pair == null) {
            Log.w("VlocGuide", "register failed at ${s.serverUrl}")
            return s
        }
        val updated = s.copy(token = pair.first, nickname = pair.second)
        AppSettings.save(getApplication(), updated)
        _settings.value = updated
        return updated
    }

    fun refresh(scope: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            val base = AppSettings.load(getApplication())
            val s = ensureToken(base)
            val local = repo.listLocal()
            Log.i("VlocGuide", "refresh base=${s.serverUrl} token=${s.token.take(8)} scope=$scope")
            val api = CaseApi(s.serverUrl, s.token)
            val remote = runCatching {
                api.listCases(scope, s.lat, s.lon)
            }.onFailure { Log.w("VlocGuide", "listCases failed", it) }.getOrDefault(emptyList())
            val ok = runCatching { api.health() }
                .onFailure { Log.w("VlocGuide", "health failed", it) }.getOrDefault(false)
            var fetched = 0
            for (c in remote.take(20)) {
                if (repo.mapFile(c.id).exists()) continue
                val f = repo.cachedThumb(c.id)
                if (!f.exists() && runCatching { api.download(c.id, "thumb", f) }.getOrDefault(false)) {
                    fetched++
                }
            }
            Log.i("VlocGuide", "refresh local=${local.size} remote=${remote.size} ok=$ok thumbs=$fetched")
            withContext(Dispatchers.Main) {
                _serverOk.value = ok
                _cases.value = if (remote.isNotEmpty()) repo.mergeRemote(remote) else local
                if (fetched > 0) _thumbRev.value++
                _busy.value = false
                _message.value = if (!ok) "服务器未连接，使用已下载案例" else ""
            }
        }
    }

    fun refreshHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            val local = repo.localHistory()
            withContext(Dispatchers.Main) { _history.value = local }
            val s = ensureToken(AppSettings.load(getApplication()))
            val remote = runCatching {
                CaseApi(s.serverUrl, s.token).downloads()
            }.onFailure { Log.w("VlocGuide", "downloads failed", it) }.getOrDefault(emptyList())
            val merged = LinkedHashMap<String, DownloadRecord>()
            for (r in remote) merged[r.id] = r
            for (r in local) merged.putIfAbsent(r.id, r)
            withContext(Dispatchers.Main) {
                _history.value = merged.values.toList().take(500)
            }
        }
    }

    fun updateLocation(context: Context) {
        LocationHelper.requestCurrent(context) { lat, lon ->
            Log.i("VlocGuide", "location=$lat,$lon")
            val s = _settings.value.copy(lat = lat, lon = lon)
            AppSettings.save(context, s)
            _settings.value = s
            refresh("all")
        }
    }

    fun health() {
        viewModelScope.launch(Dispatchers.IO) {
            val s = _settings.value
            val ok = runCatching { CaseApi(s.serverUrl, s.token).health() }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                _serverOk.value = ok
                _message.value = if (ok) "服务器已连接" else "服务器未连接"
            }
        }
    }

    fun download(c: Case, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = ensureToken(_settings.value)
            val ok = runCatching {
                val downloaded = repo.download(CaseApi(s.serverUrl, s.token), s.token, c)
                repo.recordDownload(downloaded)
                withContext(Dispatchers.Main) {
                    _cases.value = repo.mergeRemote(_cases.value)
                    _history.value = repo.localHistory()
                }
                downloaded
            }.isSuccess
            withContext(Dispatchers.Main) {
                _message.value = if (ok) "下载完成" else "下载失败"
                onDone(ok)
            }
        }
    }

    fun deleteLocal(c: Case) {
        repo.delete(c)
        _cases.value = repo.mergeRemote(_cases.value)
        _message.value = "已删除本地案例"
        refresh("all")
    }

    fun deleteCloud(c: Case, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = ensureToken(_settings.value)
            val ok = runCatching { CaseApi(s.serverUrl, s.token).deleteCase(c.id) }
                .onFailure { Log.w("VlocGuide", "deleteCase failed", it) }
                .getOrDefault(false)
            if (ok) {
                repo.delete(c)
                repo.removeHistory(c.id)
            }
            withContext(Dispatchers.Main) {
                _message.value = if (ok) "已删除服务器和本地案例" else "删除失败"
                if (ok) {
                    _cases.value = repo.mergeRemote(_cases.value.filter { it.id != c.id })
                    _history.value = repo.localHistory()
                    refresh("all")
                }
                onDone(ok)
            }
        }
    }

    fun rename(c: Case, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = _settings.value
            val updated = c.copy(name = name)
            repo.updateInfo(updated)
            if (c.id != "demo") {
                runCatching { CaseApi(s.serverUrl, s.token).patchCase(c.id, name, null) }
            }
            withContext(Dispatchers.Main) {
                _cases.value = repo.listLocal()
                _message.value = "已重命名"
            }
        }
    }

    fun setCaptureAspect(aspect: String) {
        val current = _settings.value
        if (current.captureAspect == aspect) return
        val updated = current.copy(captureAspect = aspect)
        AppSettings.save(getApplication(), updated)
        _settings.value = updated
        _message.value = "建图画幅已切换为 $aspect"
    }

    fun saveSettings(s: AppSettings) {
        AppSettings.save(getApplication(), s)
        _settings.value = s.copy(revision = s.revision + 1)
        _message.value = if (s.gatewayEnabled) "已保存（网关客户端未实现，将使用直连）" else "已保存"
        refresh("all")
    }

    fun setNickname(name: String) {
        val s = _settings.value
        _settings.value = s.copy(nickname = name)
        AppSettings.save(getApplication(), s.copy(nickname = name))
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { CaseApi(s.serverUrl, s.token).patchMe(name) }
        }
    }

    fun uploadCase(
        name: String,
        rotation: Int?,
        width: Int,
        height: Int,
        ref: File,
        framesZip: File,
        onDone: (Case?, String?) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = ensureToken(_settings.value)
            val meta = JSONObject().apply {
                put("name", name)
                put("rotation", rotation ?: JSONObject.NULL)
                put("width", width)
                put("height", height)
                put("device", android.os.Build.MODEL)
                put("visibility", "public")
                put("lat", s.lat)
                put("lon", s.lon)
            }
            val result = runCatching {
                CaseApi(s.serverUrl, s.token).uploadCase(meta.toString(), ref, framesZip)
            }
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    _message.value = "建图完成"
                    refresh("all")
                    onDone(result.getOrNull(), null)
                } else {
                    val msg = result.exceptionOrNull()?.message ?: "上传失败"
                    _message.value = msg
                    onDone(null, msg)
                }
            }
        }
    }

    fun caseById(id: String): Case? = _cases.value.find { it.id == id } ?: repo.listLocal().find { it.id == id }
}
