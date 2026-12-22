package io.github.phillhf.openrisk

import android.app.Application
import androidx.compose.runtime.derivedStateOf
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
    val prefs = app.getSharedPreferences("openrisk", 0)
    private val mapDir = File(app.filesDir, "map").apply { mkdirs() }
    /** Grobe Weltkarte (Länder, Hauptstädte); wird beim ersten Start von selbst geladen. */
    val mapFile = File(mapDir, "world-z5.pmtiles")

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

    // Filter: Zeitraum in Stunden (0 = alles) und Mindeststufe
    var hours by mutableIntStateOf(prefs.getInt("hours", 0))
    var minSev by mutableIntStateOf(prefs.getInt("minSev", 1))
    fun setFilter(h: Int, s: Int) { hours = h; minSev = s; prefs.edit().putInt("hours", h).putInt("minSev", s).apply() }
    /** Rückblick: null = jetzt, sonst der Zeitpunkt (Sekunden), zu dem die Lage angezeigt wird. */
    var at by mutableStateOf<Long?>(null)
    var playing by mutableStateOf(false)
    fun setBack(hoursAgo: Double) {
        at = if (hoursAgo <= 0.0) null else System.currentTimeMillis() / 1000 - (hoursAgo * 3600).toLong()
        scheduleRisk()
    }
    fun play() {
        if (playing) { playing = false; return }
        playing = true
        viewModelScope.launch {
            var h = 24.0
            while (playing && h > 0) { setBack(h); h -= 0.5; kotlinx.coroutines.delay(600) }
            playing = false; setBack(0.0)
        }
    }
    private fun inTime(e: Ev): Boolean {
        val a = at
        if (a == null) return !e.gone && (hours <= 0 || e.time <= 0 || e.time >= System.currentTimeMillis() / 1000 - hours * 3600L)
        val win = (if (hours > 0) hours else 24) * 3600L
        return e.time in (a - win + 1)..a
    }

    /** Meldungen der sichtbaren Listen-Ebenen im gewählten Zeitraum; wird nur neu berechnet, wenn sich etwas davon ändert. */
    val timed by derivedStateOf { Catalog.layers.filter { it.onList && visible[it.id] == true }.flatMap { events[it.id].orEmpty() }.filter { inTime(it) } }
    val list by derivedStateOf { val min = minSev; timed.filter { it.sev >= min }.sortedWith(compareByDescending<Ev> { it.sev }.thenByDescending { it.time }) }

    // Länder-Risiko, Länderinfo, Wetterpunkt, Lagebericht
    var risk by mutableStateOf<List<Risk>>(emptyList())
    var riskRev by mutableIntStateOf(0)
    var countryIso by mutableStateOf<String?>(null)
    var weatherAt by mutableStateOf<DoubleArray?>(null)
    var placeName by mutableStateOf("")
    var historyOf by mutableStateOf<Ev?>(null)
    var rewindOpen by mutableStateOf(false)
    var briefOpen by mutableStateOf(false)
    var briefText by mutableStateOf(prefs.getString("brief_text", "") ?: "")
    var briefTime by mutableStateOf(prefs.getLong("brief_time", 0))
    var briefBusy by mutableStateOf(false)
    var briefError by mutableStateOf("")

    private var riskJob: kotlinx.coroutines.Job? = null
    fun scheduleRisk() {
        if (visible["risk"] != true) return
        riskJob?.cancel()
        val snap = HashMap(events)
        riskJob = viewModelScope.launch(Dispatchers.IO) {
            val r = try { RiskIndex.compute(snap, at ?: (System.currentTimeMillis() / 1000), at != null) } catch (e: Exception) { return@launch }
            withContext(Dispatchers.Main) { risk = r; riskRev++ }
        }
    }

    fun makeBrief() {
        if (briefBusy) return
        briefBusy = true; briefError = ""
        val snap = HashMap(events); val rk = risk
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { Brief.generate(prefs, Brief.facts(snap, rk, System.currentTimeMillis() / 1000)) }
                briefText = text; briefTime = System.currentTimeMillis() / 1000
                prefs.edit().putString("brief_text", text).putLong("brief_time", briefTime).apply()
            } catch (e: java.net.UnknownHostException) { briefError = "KI-Dienst nicht erreichbar (Adresse prüfen)"
            } catch (e: java.net.ConnectException) { briefError = "KI-Dienst nicht erreichbar (Adresse prüfen, läuft Ollama?)"
            } catch (e: java.net.SocketTimeoutException) { briefError = "Zeitüberschreitung – das Modell braucht zu lange"
            } catch (e: Exception) { briefError = e.message ?: e.javaClass.simpleName }
            briefBusy = false
        }
    }

    // Offline-Karte
    var mapProgress by mutableStateOf(-1f)
    var mapBusy by mutableStateOf("") // Name des Pakets, das gerade lädt
    var mapStep by mutableStateOf("")
    var mapError by mutableStateOf("")
    var mapVersion by mutableIntStateOf(if (mapFile.exists()) 1 else 0)

    /** Geladene Bundesländer (DE-NW …) und andere Länder (ISO3). */
    var states by mutableStateOf(STATES.map { it.first }.filter { File(mapDir, "$it.pmtiles").exists() })
    var countries by mutableStateOf(mapDir.list().orEmpty().filter { it.startsWith("land-") && it.endsWith(".pmtiles") }
        .map { it.removePrefix("land-").removeSuffix(".pmtiles") })
    fun stateFile(code: String) = File(mapDir, "$code.pmtiles")
    fun countryFile(iso: String) = File(mapDir, "land-$iso.pmtiles")

    /** Alle Länder außer Deutschland (das gibt es je Bundesland): Kürzel und Name. */
    val allCountries: List<Pair<String, String>> by lazy {
        val f = geo()
        (0 until f.length()).map { f.getJSONObject(it).getJSONObject("properties") }
            .map { it.getString("iso") to it.getString("name") }.filter { it.first != "DEU" }.sortedBy { it.second }
    }

    private fun geo() = org.json.JSONObject(getApplication<Application>().assets.open("countries.geojson").bufferedReader().use { it.readText() }).getJSONArray("features")

    private fun polygons(iso: String): List<Polygon> {
        val f = geo()
        val g = (0 until f.length()).map { f.getJSONObject(it) }.first { it.getJSONObject("properties").getString("iso") == iso }.getJSONObject("geometry")
        val c = g.getJSONArray("coordinates")
        val list = if (g.getString("type") == "Polygon") listOf(c) else (0 until c.length()).map { c.getJSONArray(it) }
        return list.map { p -> (0 until p.length()).map { r -> val ring = p.getJSONArray(r)
            (0 until ring.length()).map { val pt = ring.getJSONArray(it); doubleArrayOf(pt.getDouble(0), pt.getDouble(1)) } } }
    }

    var testCam: DoubleArray? = null
    private val demFailed = HashSet<String>()

    init {
        App.dir = app.filesDir; App.ctx = app.applicationContext; App.prefs = prefs
        Dem.start(app.filesDir)
        // seit 2026.12.9.2 gibt es Militärbasen und Kasernen getrennt: alte gemeinsame Datei verwerfen
        if (!prefs.getBoolean("mig_bases", false)) {
            File(dir, "bases.json").delete(); File(dir, "bases-all.json").delete(); prefs.edit().putBoolean("mig_bases", true).remove("count_bases").apply()
        }
        for (l in Catalog.layers) visible[l.id] = prefs.getBoolean("vis_${l.id}", l.defaultOn)
        // gespeicherte Stände im Hintergrund einlesen, damit die Oberfläche sofort da ist
        viewModelScope.launch {
            for (l in Catalog.layers) {
                if (l.fetch == null) continue
                val f = File(dir, "${l.id}.json")
                val need = l.onList || l.id in Catalog.keep
                val (found, list) = withContext(Dispatchers.IO) {
                    if (!f.exists()) false to null else try { true to (if (need) eventsOf(l.id, f.readText()) else null) } catch (e: Exception) { f.delete(); false to null }
                }
                if (!found || rev[l.id] != null) continue
                if (list != null) events[l.id] = list
                rev[l.id] = 1
                status[l.id] = Status("ok", "", f.lastModified() / 1000, list?.size ?: prefs.getInt("count_${l.id}", 0))
            }
            refresh(force = false)
            scheduleRisk()
        }
        viewModelScope.launch(Dispatchers.IO) { try { CountryGeo.all() } catch (e: Exception) { } }
        loadWorld()
        ensureDem()
    }

    fun setVisible(id: String, on: Boolean) {
        visible[id] = on; prefs.edit().putBoolean("vis_$id", on).apply()
        if (on && id == "risk") { refresh(force = false); scheduleRisk() }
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
        if (old?.state == "loading") return@withContext
        val fresh = old != null && old.state == "ok" && rev[l.id] != null && System.currentTimeMillis() / 1000 - old.time < l.ttlMin * 60
        if (fresh && !(force && l.ttlMin < 1440)) return@withContext
        status[l.id] = Status("loading", "", old?.time ?: 0, old?.count ?: 0)
        try {
            var out = fetch()
            if (l.onList && l.render == Render.CIRCLE) out = withArchive(l, out)
            if (out.json != null) File(dir, "${l.id}.json").writeText(out.json)
            if (l.id == "aircraft" || l.id == "ships") Tracks.record(out.list)
            prefs.edit().putInt("count_${l.id}", out.count).apply()
            withContext(Dispatchers.Main) {
                rev[l.id] = (rev[l.id] ?: 0) + 1
                if (l.onList || l.id in Catalog.keep) events[l.id] = out.list
                status[l.id] = Status("ok", "", System.currentTimeMillis() / 1000, out.count)
                if (visible["risk"] == true && l.id in RiskIndex.sources) scheduleRisk()
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                status[l.id] = Status("error", e.message ?: e.javaClass.simpleName, old?.time ?: 0, old?.count ?: 0)
            }
        }
    }

    /** Archiv für den Rückblick: Meldungen, die der Dienst nicht mehr liefert, bleiben bis zu 14 Tage (als „gone“) in der Datei. */
    private fun withArchive(l: Layer, out: Out): Out {
        val now = System.currentTimeMillis() / 1000
        val fresh = out.list.map { it.copy(gone = false) }
        val ids = fresh.mapTo(HashSet()) { it.id }
        val old = try { eventsOf(l.id, file(l.id).readText()) } catch (e: Exception) { emptyList() }
        val gone = old.filter { it.id !in ids && it.time > now - 14 * 86400L }.take(3000).map { it.copy(gone = true) }
        val all = fresh + gone
        return Out(collection(all), out.count, all)
    }

    /** Sichtbare Ebenen gleichzeitig abrufen; jede meldet sich einzeln, keine wartet auf eine langsame. */
    fun refresh(force: Boolean = true) {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            Catalog.layers.filter { it.fetch != null && (visible[it.id] == true || (visible["risk"] == true && it.id in RiskIndex.sources)) }.map { l -> async { load(l, force) } }.awaitAll()
            refreshing = false
        }
    }

    // ---------------------------------------------------------------- Offline-Karte
    private fun job(name: String, work: () -> Unit, done: () -> Unit) {
        if (mapProgress >= 0) return
        mapError = ""; mapStep = ""; mapBusy = name; mapProgress = 0f
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { work() }
                done(); mapVersion++
            } catch (e: Throwable) {
                mapError = if (e is OutOfMemoryError) "Dieses Land ist zu groß für den Arbeitsspeicher des Geräts." else e.message ?: e.javaClass.simpleName
            } finally {
                mapProgress = -1f; mapBusy = ""; mapStep = ""
            }
            ensureDem()
        }
    }

    // ---------------------------------------------------------------- Gelände offline
    private fun demWork(key: String) {
        val tiles = if (key.startsWith("DE-")) Dem.plan(polygons("DEU"), Dem.packBounds(stateFile(key))) else Dem.plan(polygons(key), null)
        Dem.fetchAll(tiles) { d, t -> if (t > 0) { mapProgress = d.toFloat() / t; mapStep = "Gelände: $d von $t Kacheln" } }
        prefs.edit().putBoolean("dem_$key", true).apply()
    }

    /** Geladene Gebiete ohne Höhenkacheln (früherer Stand der App) bekommen sie nachträglich, eines nach dem anderen. */
    fun ensureDem() {
        if (mapProgress >= 0) return
        val key = (states + countries).firstOrNull { !prefs.getBoolean("dem_$it", false) && it !in demFailed } ?: return
        val name = STATES.firstOrNull { it.first == key }?.second ?: allCountries.firstOrNull { it.first == key }?.second ?: key
        job("Gelände $name", { try { demWork(key) } catch (e: Exception) { demFailed += key; throw e } }) { }
    }

    private fun report(done: Long, total: Long) {
        if (total > 0) { mapProgress = done.toFloat() / total; mapStep = "%.2f von %.2f GB".format(done / 1e9, total / 1e9) }
    }

    fun loadWorld() {
        if (mapFile.exists()) { removeOld(); return }
        job("Weltkarte", { Http.download("${Static.BASE}world-z5.pmtiles", mapFile) { d, t -> report(d, t) } }) { removeOld() }
    }

    /** Pakete früherer Versionen (Zoomstufen, ganz Deutschland) belegen nur Speicher. */
    private fun removeOld() {
        mapDir.listFiles { f -> f.name != mapFile.name && (f.name.startsWith("world") || f.name.startsWith("DEU")) }?.forEach { it.delete() }
    }

    fun toggleState(code: String) {
        if (mapProgress >= 0) return
        if (code in states) { stateFile(code).delete(); states = states - code; prefs.edit().remove("dem_$code").apply(); mapVersion++; return }
        val name = STATES.first { it.first == code }.second
        job(name, {
            Http.downloadParts(Static.BASE, stateFile(code)) { d, t -> report(d, t) }
            try { demWork(code) } catch (e: Exception) { mapError = "Karte geladen, Gelände unvollständig: ${e.message}" }
        }) { states = states + code }
    }

    fun addCountry(iso: String) {
        if (iso in countries) return
        val name = allCountries.firstOrNull { it.first == iso }?.second ?: iso
        job(name, {
            MapExtract.extract(Http.client, polygons(iso), countryFile(iso), say = { mapStep = it }) { d, t -> report(d, t) }
            try { demWork(iso) } catch (e: Exception) { mapError = "Karte geladen, Gelände unvollständig: ${e.message}" }
        }) { countries = countries + iso }
    }

    fun removeCountry(iso: String) {
        if (mapProgress >= 0) return
        countryFile(iso).delete(); countries = countries - iso; prefs.edit().remove("dem_$iso").apply(); mapVersion++
    }
}
