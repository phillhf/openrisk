package io.github.phillhf.openrisk

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/** Stand einer Ebene: wartet, lädt, fertig oder Fehler. */
data class Status(val state: String = "idle", val message: String = "", val time: Long = 0, val count: Int = 0)

class AppModel(app: Application) : AndroidViewModel(app) {
    private val dir = File(app.filesDir, "cache").apply { mkdirs() }
    private val prefs = app.getSharedPreferences("openrisk", 0)

    val events = mutableStateMapOf<String, List<Ev>>()
    val status = mutableStateMapOf<String, Status>()
    val visible = mutableStateMapOf<String, Boolean>()
    var selected by mutableStateOf<Ev?>(null)
    var refreshing by mutableStateOf(false)
    var notify by mutableStateOf(prefs.getBoolean("notify", false))
    var notifyMin by mutableStateOf(prefs.getInt("notifyMin", 3))

    init {
        for (l in Sources.layers) {
            visible[l.id] = prefs.getBoolean("vis_${l.id}", l.id != Sources.FIRES)
            val f = File(dir, "${l.id}.json")
            if (f.exists()) try {
                val a = JSONArray(f.readText())
                events[l.id] = (0 until a.length()).map { Ev.from(a.getJSONObject(it)) }
                status[l.id] = Status("ok", "", f.lastModified() / 1000, a.length())
            } catch (e: Exception) { f.delete() }
        }
        refresh()
    }

    fun setVisible(id: String, on: Boolean) { visible[id] = on; prefs.edit().putBoolean("vis_$id", on).apply() }

    fun enableNotify(on: Boolean) {
        notify = on; prefs.edit().putBoolean("notify", on).apply()
        WarnWorker.schedule(getApplication(), on)
    }

    fun chooseNotifyMin(v: Int) { notifyMin = v; prefs.edit().putInt("notifyMin", v).apply() }

    /** Alle Ebenen gleichzeitig abrufen; jede meldet sich einzeln, damit nichts auf eine langsame Quelle wartet. */
    fun refresh() {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            Sources.layers.map { l ->
                async(Dispatchers.IO) {
                    status[l.id] = Status("loading", "", status[l.id]?.time ?: 0, status[l.id]?.count ?: 0)
                    try {
                        val list = l.fetch()
                        File(dir, "${l.id}.json").writeText(JSONArray(list.map { it.toJson() }).toString())
                        withContext(Dispatchers.Main) {
                            events[l.id] = list
                            status[l.id] = Status("ok", "", System.currentTimeMillis() / 1000, list.size)
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            status[l.id] = Status("error", e.message ?: e.javaClass.simpleName, status[l.id]?.time ?: 0, status[l.id]?.count ?: 0)
                        }
                    }
                }
            }.awaitAll()
            refreshing = false
        }
    }
}
