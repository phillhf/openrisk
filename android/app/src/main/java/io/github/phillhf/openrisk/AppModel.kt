package io.github.phillhf.openrisk

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import java.io.File

/** Bundesland-Pakete: Kürzel, Name, Größe. */
val STATES = listOf(
    Triple("DE-BW", "Baden-Württemberg", "857 MB"),
    Triple("DE-BY", "Bayern", "1,3 GB"),
    Triple("DE-BE", "Berlin", "93 MB"),
    Triple("DE-BB", "Brandenburg", "421 MB"),
    Triple("DE-HB", "Bremen", "56 MB"),
    Triple("DE-HH", "Hamburg", "77 MB"),
    Triple("DE-HE", "Hessen", "559 MB"),
    Triple("DE-MV", "Mecklenburg-Vorpommern", "249 MB"),
    Triple("DE-NI", "Niedersachsen", "888 MB"),
    Triple("DE-NW", "Nordrhein-Westfalen", "1,2 GB"),
    Triple("DE-RP", "Rheinland-Pfalz", "565 MB"),
    Triple("DE-SL", "Saarland", "110 MB"),
    Triple("DE-SN", "Sachsen", "438 MB"),
    Triple("DE-ST", "Sachsen-Anhalt", "320 MB"),
    Triple("DE-SH", "Schleswig-Holstein", "289 MB"),
    Triple("DE-TH", "Thüringen", "328 MB"),
)

/** Stand einer Ebene: wartet, lädt, fertig oder Fehler. */
data class Status(val state: String = "idle", val message: String = "", val time: Long = 0, val count: Int = 0)

class AppModel(app: Application) : AndroidViewModel(app) {
    private val dir = File(app.filesDir, "cache").apply { mkdirs() }
    private val prefs = app.getSharedPreferences("openrisk", 0)
    private val mapDir = File(app.filesDir, "map").apply { mkdirs() }
    /** Jede Stufe hat einen eigenen Dateinamen: so verwechselt die Karte nie den Zwischenspeicher einer anderen Datei. */
    val mapFile get() = File(mapDir, "world-z$mapLevel.pmtiles")

    /** Zähler je Ebene: steigt, wenn die Datei der Ebene neu geschrieben wurde (die Karte liest die Datei selbst). */
    val rev = mutableStateMapOf<String, Int>()
    fun file(id: String) = File(dir, "$id.json")
    val events = mutableStateMapOf<String, List<Ev>>()
    val status = mutableStateMapOf<String, Status>()
    val visible = mutableStateMapOf<String, Boolean>()
    var selected by mutableStateOf<Ev?>(null)
    var refreshing by mutableStateOf(false)
    var notify by mutableStateOf(prefs.getBoolean("notify", false))
    var notifyMin by mutableStateOf(prefs.getInt("notifyMin", 3))

    // Offline-Karte
    var mapLevel by mutableIntStateOf(prefs.getInt("mapLevel", 0))
    var mapProgress by mutableStateOf(-1f)
    var mapError by mutableStateOf("")
    var mapVersion by mutableIntStateOf(if (mapLevel > 0 && mapFile.exists()) 1 else 0)
    /** Deutschland-Paket: höchste vorhandene Detailstufe (0 = keins). */
    var regionLevel by mutableIntStateOf(listOf(15, 13, 11).firstOrNull { File(mapDir, "DEU-z$it.pmtiles").exists() } ?: 0)
    val regionFile get() = File(mapDir, "DEU-z$regionLevel.pmtiles")
    var testDeu = false

    /** Geladene Bundesländer (ISO-Kürzel). */
    var states by mutableStateOf(STATES.map { it.first }.filter { File(mapDir, "$it.pmtiles").exists() })
    fun stateFile(code: String) = File(mapDir, "$code.pmtiles")

    fun toggleState(code: String) {
        if (mapProgress >= 0) return
        mapError = ""
        if (code in states) { stateFile(code).delete(); states = states - code; mapVersion++; return }
        if (mapLevel == 0 && !testDeu) { mapError = "Bitte zuerst eine Weltkarte wählen, das Bundesland wird darüber eingeblendet."; return }
        mapProgress = 0f
        viewModelScope.launch(Dispatchers.IO) {
            try {
                Http.downloadParts(Static.BASE, stateFile(code)) { done, total -> if (total > 0) mapProgress = done.toFloat() / total }
                withContext(Dispatchers.Main) { states = states + code; mapVersion++ }
            } catch (e: Exception) {
                mapError = e.message ?: e.javaClass.simpleName
            } finally {
                mapProgress = -1f
            }
        }
    }
    var testCam: DoubleArray? = null

    init {
        App.dir = app.filesDir
        File(mapDir, "world.pmtiles").delete(); File(mapDir, "DEU.pmtiles").delete() // alte Dateinamen
        for (l in Catalog.layers) {
            visible[l.id] = prefs.getBoolean("vis_${l.id}", l.defaultOn)
            if (l.fetch == null) continue
            val f = File(dir, "${l.id}.json")
            if (f.exists()) try {
                if (l.onList) events[l.id] = eventsOf(l.id, f.readText())
                rev[l.id] = 1
                val old = prefs.getInt("count_${l.id}", 0)
                status[l.id] = Status("ok", "", f.lastModified() / 1000, if (l.onList) events[l.id]!!.size else old)
            } catch (e: Exception) { f.delete() }
        }
        refresh(force = false)
    }

    fun setVisible(id: String, on: Boolean) {
        visible[id] = on; prefs.edit().putBoolean("vis_$id", on).apply()
        if (on) Catalog.layers.firstOrNull { it.id == id }?.let { if (it.fetch != null && rev[id] == null) viewModelScope.launch { load(it, true) } }
    }

    fun enableNotify(on: Boolean) {
        notify = on; prefs.edit().putBoolean("notify", on).apply()
        WarnWorker.schedule(getApplication(), on)
    }

    fun chooseNotifyMin(v: Int) { notifyMin = v; prefs.edit().putInt("notifyMin", v).apply() }

    private suspend fun load(l: Layer, force: Boolean) = withContext(Dispatchers.IO) {
        val fetch = l.fetch ?: return@withContext
        val old = status[l.id]
        val fresh = old != null && old.state == "ok" && rev[l.id] != null && System.currentTimeMillis() / 1000 - old.time < l.ttlMin * 60
        if (fresh && !(force && l.ttlMin < 1440)) return@withContext
        status[l.id] = Status("loading", "", old?.time ?: 0, old?.count ?: 0)
        try {
            val out = fetch()
            if (out.json != null) File(dir, "${l.id}.json").writeText(out.json)
            prefs.edit().putInt("count_${l.id}", out.count).apply()
            withContext(Dispatchers.Main) {
                rev[l.id] = (rev[l.id] ?: 0) + 1
                if (l.onList) events[l.id] = out.list
                status[l.id] = Status("ok", "", System.currentTimeMillis() / 1000, out.count)
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                status[l.id] = Status("error", e.message ?: e.javaClass.simpleName, old?.time ?: 0, old?.count ?: 0)
            }
        }
    }

    /** Sichtbare Ebenen gleichzeitig abrufen; jede meldet sich einzeln, keine wartet auf eine langsame. */
    fun refresh(force: Boolean = true) {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            Catalog.layers.filter { it.fetch != null && (visible[it.id] == true) }.map { l -> async { load(l, force) } }.awaitAll()
            refreshing = false
        }
    }

    // ---------------------------------------------------------------- Offline-Karte
    fun chooseRegion(level: Int) {
        if (mapProgress >= 0 || level == regionLevel) return
        mapError = ""
        fun others(keep: String) = mapDir.listFiles { f -> f.name.startsWith("DEU-z") && f.name != keep }?.forEach { it.delete() }
        if (level == 0) { others(""); regionLevel = 0; mapVersion++; return }
        if (mapLevel == 0 && !testDeu) { mapError = "Bitte zuerst eine Weltkarte wählen, Deutschland wird darüber eingeblendet."; return }
        val dest = File(mapDir, "DEU-z$level.pmtiles")
        mapProgress = 0f
        viewModelScope.launch(Dispatchers.IO) {
            try {
                Http.downloadParts(Static.BASE, dest) { done, total -> if (total > 0) mapProgress = done.toFloat() / total }
                withContext(Dispatchers.Main) { regionLevel = level; others(dest.name); mapVersion++ }
            } catch (e: Exception) {
                mapError = e.message ?: e.javaClass.simpleName
            } finally {
                mapProgress = -1f
            }
        }
    }

    fun chooseMap(level: Int) {
        if (mapProgress >= 0) return
        val previous = mapLevel
        mapError = ""
        if (level == 0) {
            mapLevel = 0; prefs.edit().putInt("mapLevel", 0).apply()
            mapDir.listFiles { f -> f.name.startsWith("world-z") }?.forEach { it.delete() }
            mapVersion++
            return
        }
        mapLevel = level; prefs.edit().putInt("mapLevel", level).apply()
        if (mapFile.exists()) { mapVersion++; return }
        mapProgress = 0f
        viewModelScope.launch(Dispatchers.IO) {
            try {
                Http.download("${Static.BASE}world-z$level.pmtiles", mapFile) { done, total ->
                    if (total > 0) mapProgress = done.toFloat() / total
                }
                mapDir.listFiles { f -> f.name.startsWith("world-z") && f.name != mapFile.name }?.forEach { it.delete() }
                withContext(Dispatchers.Main) { mapVersion++ }
            } catch (e: Exception) {
                mapError = e.message ?: e.javaClass.simpleName
                mapLevel = previous; prefs.edit().putInt("mapLevel", previous).apply()
            } finally {
                mapProgress = -1f
            }
        }
    }
}
