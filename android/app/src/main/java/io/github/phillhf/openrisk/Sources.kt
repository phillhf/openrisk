package io.github.phillhf.openrisk

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream

/** Ein Ereignis (Eintrag der Liste, Auswahl auf der Karte). sev: 1 gering … 4 kritisch. */
data class Ev(
    val id: String, val layer: String, val title: String, val text: String,
    val lat: Double, val lon: Double, val sev: Int, val time: Long, val source: String, val url: String = "",
    val lbl: String = "", val gone: Boolean = false,
)

/** Ergebnis eines Abrufs: GeoJSON für die Karte, Anzahl und (für Listen-Ebenen) die Ereignisse. */
class Out(val json: String?, val count: Int, val list: List<Ev> = emptyList())

enum class Render { CIRCLE, FILL, LINE, RASTER, ARROW, TERRAIN }

/**
 * Eine Ebene der Karte. fetch liefert GeoJSON (null bei Raster). describe macht aus den Eigenschaften
 * eines angetippten Objekts Titel und Text. ttlMin: so lange gilt ein gespeicherter Stand als frisch.
 */
class Layer(
    val id: String, val label: String, val color: Int, val group: String, val render: Render,
    val onList: Boolean = false, val defaultOn: Boolean = true, val small: Boolean = false, val cluster: Boolean = false,
    val rasterUrl: String? = null, val ttlMin: Int = 0, val colorProp: String? = null, val labelZoom: Float = 0f,
    val describe: (JSONObject) -> Triple<String, String, Int> = { Triple(it.optString("t", "Eintrag"), it.optString("x"), it.optInt("sev", 1)) },
    val fetch: (() -> Out)? = null,
)

object App {
    lateinit var dir: File
    lateinit var ctx: android.content.Context
    lateinit var prefs: android.content.SharedPreferences
}

/** Namensauflösung mit Ausweg: schlägt die des Handys fehl, fragt die App per HTTPS direkt bei Cloudflare/Google nach. */
object Resolver : okhttp3.Dns {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, List<java.net.InetAddress>>()
    override fun lookup(hostname: String): List<java.net.InetAddress> {
        try { return okhttp3.Dns.SYSTEM.lookup(hostname).also { cache[hostname] = it } } catch (e: java.net.UnknownHostException) {
            cache[hostname]?.let { return it }
            val found = doh(hostname)
            if (found.isEmpty()) throw e
            cache[hostname] = found
            return found
        }
    }

    private fun doh(host: String): List<java.net.InetAddress> {
        for (server in listOf("https://1.1.1.1/dns-query", "https://1.0.0.1/dns-query", "https://8.8.8.8/resolve", "https://8.8.4.4/resolve")) {
            try {
                val c = URL("$server?name=${URLEncoder.encode(host, "UTF-8")}&type=A").openConnection() as HttpURLConnection
                c.connectTimeout = 6_000; c.readTimeout = 6_000
                c.setRequestProperty("Accept", "application/dns-json")
                val text = try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
                val answers = JSONObject(text).optJSONArray("Answer") ?: continue
                val out = ArrayList<java.net.InetAddress>()
                for (i in 0 until answers.length()) {
                    val a = answers.getJSONObject(i)
                    if (a.optInt("type") == 1) out += java.net.InetAddress.getByName(a.getString("data"))
                }
                if (out.isNotEmpty()) return out
            } catch (e: Exception) { /* nächster Server */ }
        }
        return emptyList()
    }
}

object Http {
    val client = okhttp3.OkHttpClient.Builder()
        .dns(Resolver)
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private fun request(url: String) = okhttp3.Request.Builder().url(url)
        .header("User-Agent", "OpenRisk-Android (github.com/phillhf/openrisk)")

    fun get(url: String, timeoutMs: Int = 45_000): String {
        var last: Exception? = null
        val c = client.newBuilder().readTimeout(timeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS).build()
        repeat(3) { attempt ->
            try {
                c.newCall(request(url).header("Accept", "application/json, text/plain, */*").build()).execute().use { r ->
                    if (r.code != 200) throw IllegalStateException("HTTP ${r.code}")
                    return r.body!!.string()
                }
            } catch (e: Exception) {
                last = e
                if (attempt < 2) Thread.sleep(2_000L * (attempt + 1))
            }
        }
        throw last ?: IllegalStateException("unbekannter Fehler")
    }

    /** Große Datei aus mehreren Teilen laden (<name>.parts nennt Teil und Größe); setzt nach Abbrüchen fort. */
    fun downloadParts(base: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val parts = get("$base${dest.name}.parts").trim().lines().map { it.substringBefore(' ') to it.substringAfter(' ').trim().toLong() }
        val total = parts.sumOf { it.second }
        val tmp = File(dest.path + ".dl")
        if (tmp.length() > total) tmp.delete()
        val free = dest.parentFile!!.usableSpace
        if (free < total - tmp.length() + 200_000_000L)
            throw java.io.IOException("Zu wenig Speicherplatz: ${(total - tmp.length()) / 100_000_000 / 10.0} GB nötig, ${free / 100_000_000 / 10.0} GB frei")
        var attempt = 0
        while (tmp.length() < total) {
            var offset = tmp.length()
            val part = parts.first { p -> (offset < p.second).also { if (!it) offset -= p.second } }
            try {
                val rb = request(base + part.first)
                if (offset > 0) rb.header("Range", "bytes=$offset-")
                client.newCall(rb.build()).execute().use { r ->
                    if (r.code != (if (offset > 0) 206 else 200)) throw java.io.IOException("HTTP ${r.code}")
                    r.body!!.byteStream().use { input ->
                        java.io.FileOutputStream(tmp, true).use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = tmp.length()
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                onProgress(done, total)
                            }
                        }
                    }
                }
                attempt = 0
            } catch (e: java.io.IOException) {
                if (++attempt > 15) throw e
                Thread.sleep(3_000)
            }
        }
        dest.delete()
        if (!tmp.renameTo(dest)) throw IllegalStateException("Datei konnte nicht gespeichert werden")
    }

    /** Datei laden (mit Fortschritt). Große Dateien werden bei Abbrüchen fortgesetzt und auf Vollständigkeit geprüft. */
    fun download(url: String, dest: File, unzip: Boolean = false, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val tmp = File(dest.path + ".dl")
        if (unzip || !tmp.exists()) tmp.delete()
        var attempt = 0
        while (true) {
            val have = if (unzip) 0L else tmp.length()
            try {
                val rb = request(url)
                if (have > 0) rb.header("Range", "bytes=$have-")
                client.newCall(rb.build()).execute().use { r ->
                    val code = r.code
                    if (code == 416) return@use
                    if (code != 200 && code != 206) throw java.io.IOException("HTTP $code")
                    val resumed = code == 206 && have > 0
                    if (!resumed) tmp.delete()
                    val start = if (resumed) have else 0L
                    val len = r.body!!.contentLength()
                    val total = if (len > 0) start + len else -1L
                    var done = start
                    r.body!!.byteStream().use { raw ->
                        val input = if (unzip) GZIPInputStream(raw.buffered()) else raw
                        java.io.FileOutputStream(tmp, resumed).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                onProgress(done, total)
                            }
                        }
                    }
                    if (!unzip && total > 0 && tmp.length() != total) throw java.io.IOException("Download unvollständig (${tmp.length()} von $total Bytes)")
                }
                break
            } catch (e: java.io.IOException) {
                if (++attempt > 15) throw e
                Thread.sleep(3_000)
            }
        }
        if (dest.name.endsWith(".pmtiles")) {
            val head = ByteArray(7)
            tmp.inputStream().use { it.read(head) }
            if (String(head) != "PMTiles") { tmp.delete(); throw java.io.IOException("Kartendatei beschädigt") }
        }
        dest.delete()
        if (!tmp.renameTo(dest)) throw IllegalStateException("Datei konnte nicht gespeichert werden")
    }
}

private fun utc(text: String?): Long = try {
    if (text == null || text.isBlank()) 0 else if (text.endsWith("Z") || text.contains("+")) Instant.parse(text).epochSecond
    else LocalDateTime.parse(text).toEpochSecond(ZoneOffset.UTC)
} catch (e: Exception) { 0 }

private fun titleCase(s: String) = s.lowercase().split(' ').joinToString(" ") { w -> if (w in setOf("mit", "und", "oder", "vor", "bei", "von")) w else w.replaceFirstChar { it.uppercase() } }

private fun esc(s: String) = JSONObject.quote(s)

/** GeoJSON-Sammlung aus Ereignissen (jedes Objekt trägt alles, was zum Antippen gebraucht wird). */
fun collection(list: List<Ev>): String {
    val sb = StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[")
    list.forEachIndexed { i, e ->
        if (i > 0) sb.append(',')
        sb.append("{\"type\":\"Feature\",\"properties\":{\"id\":").append(esc(e.id)).append(",\"sev\":").append(e.sev)
            .append(",\"t\":").append(esc(e.title)).append(",\"x\":").append(esc(e.text)).append(",\"s\":").append(esc(e.source))
            .append(",\"u\":").append(esc(e.url)).append(",\"tm\":").append(e.time)
        val lbl = if (e.lbl.isNotBlank()) e.lbl else if (e.layer == "radiation") e.title.substringBefore(' ') else ""
        if (lbl.isNotBlank()) sb.append(",\"lbl\":").append(esc(lbl))
        if (e.gone) sb.append(",\"gone\":1")
        sb
            .append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":[").append(e.lon).append(',').append(e.lat).append("]}}")
    }
    return sb.append("]}").toString()
}

private fun ofEvents(list: List<Ev>) = Out(collection(list), list.size, list)

/** Ereignisse aus dem gespeicherten GeoJSON einer Listen-Ebene zurückgewinnen. */
fun eventsOf(layer: String, json: String): List<Ev> {
    val a = JSONObject(json).optJSONArray("features") ?: return emptyList()
    val out = ArrayList<Ev>(a.length())
    for (i in 0 until a.length()) {
        val f = a.getJSONObject(i)
        val p = f.optJSONObject("properties") ?: continue
        val g = f.optJSONObject("geometry")
        var lat = p.optDouble("lat", Double.NaN); var lon = p.optDouble("lon", Double.NaN)
        if (g != null && g.optString("type") == "Point") { val c = g.getJSONArray("coordinates"); lon = c.getDouble(0); lat = c.getDouble(1) }
        if (lat.isNaN() || lon.isNaN()) continue
        out += Ev(p.optString("id", "$layer$i"), layer, p.optString("t"), p.optString("x"), lat, lon, p.optInt("sev", 1), p.optLong("tm"), p.optString("s"), p.optString("u"), p.optString("lbl"), p.optInt("gone") == 1)
    }
    return out
}

object Static {
    const val BASE = "https://github.com/phillhf/openrisk/releases/download/daten/"

    /** Fertig gebaute Datei aus dem Release "daten" (im Zwischenspeicher; wird erst nach Tagen erneut geholt). */
    fun file(name: String, maxAgeDays: Int = 30, maxAgeMin: Long = -1, remote: String = name): File {
        val dir = File(App.dir, "cache").apply { mkdirs() }
        val f = File(dir, "$name.json")
        val maxMs = if (maxAgeMin >= 0) maxAgeMin * 60_000L else maxAgeDays * 86_400_000L
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > maxMs) {
            try {
                Http.download("$BASE$remote.geojson.gz", f, unzip = true)
            } catch (e: Exception) {
                if (!f.exists()) throw e
            }
        }
        return f
    }

    /** Ebene aus einer Release-Datei: nichts im Speicher halten, die Karte liest die Datei selbst. */
    fun geo(name: String, maxAgeDays: Int = 30): Out {
        val f = file(name, maxAgeDays)
        var n = 0
        val needle = "\"Feature\""
        f.bufferedReader().use { r ->
            val buf = CharArray(64 * 1024)
            var tail = ""
            while (true) {
                val k = r.read(buf)
                if (k < 0) break
                val chunk = tail + String(buf, 0, k)
                var i = chunk.indexOf(needle)
                while (i >= 0) { n++; i = chunk.indexOf(needle, i + needle.length) }
                tail = chunk.takeLast(needle.length - 1)
            }
        }
        f.setLastModified(System.currentTimeMillis())
        return Out(null, n)
    }
}

object Sources {
    /** Stündlich vorgebaute Live-Daten (GitHub-Job): Konflikte, Nachrichten, Internet-Ausfälle. */
    fun live(layer: String): Out {
        val f = Static.file(layer, maxAgeMin = 10)
        val text = f.readText()
        val list = eventsOf(layer, text)
        return Out(null, list.size, list)
    }

    fun quakes(): Out {
        val a = JSONObject(Http.get("https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/4.5_week.geojson")).getJSONArray("features")
        return ofEvents((0 until a.length()).map { a.getJSONObject(it) }.map { f ->
            val p = f.getJSONObject("properties")
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val mag = p.optDouble("mag", 0.0)
            Ev("usgs:" + f.getString("id"), "quakes", "Erdbeben M%.1f".format(mag), p.optString("place"), c.getDouble(1), c.getDouble(0),
                if (mag >= 7) 4 else if (mag >= 6) 3 else if (mag >= 5) 2 else 1, p.optLong("time") / 1000, "USGS", p.optString("url"))
        })
    }

    fun gdacs(): Out {
        val out = LinkedHashMap<String, Ev>()
        val today = java.time.LocalDate.now(ZoneOffset.UTC)
        for ((types, levels, days) in listOf(Triple("EQ;TC;FL;VO;DR;WF", "Orange;Red", 14L), Triple("TC;FL;VO;DR", "Green", 7L))) {
            val url = "https://www.gdacs.org/gdacsapi/api/events/geteventlist/SEARCH?eventlist=" + URLEncoder.encode(types, "UTF-8") +
                "&alertlevel=" + URLEncoder.encode(levels, "UTF-8") + "&fromDate=${today.minusDays(days)}&toDate=$today"
            val body = Http.get(url).trim()
            if (body.isEmpty()) continue
            val a = JSONObject(body).optJSONArray("features") ?: continue
            for (i in 0 until a.length()) {
                val f = a.getJSONObject(i)
                val p = f.getJSONObject("properties")
                val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                val type = when (p.optString("eventtype")) {
                    "EQ" -> "Erdbeben"; "TC" -> "Wirbelsturm"; "FL" -> "Überschwemmung"; "VO" -> "Vulkan"
                    "DR" -> "Dürre"; "WF" -> "Waldbrand"; else -> "Ereignis"
                }
                val sev = when (p.optString("alertlevel")) { "Red" -> 4; "Orange" -> 3; else -> 1 }
                val id = "gdacs:" + p.optString("eventtype") + p.optString("eventid")
                val name = p.optString("eventname").ifBlank { p.optString("country").ifBlank { p.optString("name") } }
                out[id] = Ev(id, "gdacs", "$type: $name", listOf(p.optString("country"), p.optJSONObject("severitydata")?.optString("severitytext") ?: "")
                    .filter { it.isNotBlank() }.joinToString(" · "), c.getDouble(1), c.getDouble(0), sev,
                    utc(p.optString("fromdate")), "GDACS", p.optJSONObject("url")?.optString("report") ?: "")
            }
        }
        return ofEvents(out.values.toList())
    }

    fun eonet(): Out {
        val a = JSONObject(Http.get("https://eonet.gsfc.nasa.gov/api/v3/events?status=open&days=30", 90_000)).getJSONArray("events")
        val labels = mapOf("wildfires" to "Waldbrand", "volcanoes" to "Vulkan", "severeStorms" to "Sturm", "floods" to "Überschwemmung",
            "seaLakeIce" to "Eis", "landslides" to "Erdrutsch", "drought" to "Dürre", "dustHaze" to "Staub/Dunst", "tempExtremes" to "Extremtemperatur", "snow" to "Schnee")
        val out = mutableListOf<Ev>()
        for (i in 0 until a.length()) {
            val ev = a.getJSONObject(i)
            val geo = ev.optJSONArray("geometry") ?: continue
            val cat = ev.optJSONArray("categories")?.optJSONObject(0)?.optString("id") ?: continue
            if (geo.length() == 0 || cat !in labels) continue
            val last = geo.getJSONObject(geo.length() - 1)
            val c = last.optJSONArray("coordinates") ?: continue
            if (last.optString("type") != "Point") continue
            out += Ev("eonet:" + ev.getString("id"), "eonet", labels[cat] + ": " + ev.getString("title"), "", c.getDouble(1), c.getDouble(0),
                if (cat == "volcanoes" || cat == "severeStorms") 2 else 1, utc(last.optString("date")), "NASA EONET",
                ev.optJSONArray("sources")?.optJSONObject(0)?.optString("url") ?: "")
        }
        return ofEvents(out)
    }

    fun nina(): Out = ofEvents(ninaEvents())

    fun ninaEvents(): List<Ev> {
        val out = mutableListOf<Ev>()
        val base = "https://warnung.bund.de/api31/"
        for (provider in listOf("mowas", "katwarn", "biwapp", "lhp", "police")) {
            val a = try { JSONArray(Http.get(base + provider + "/mapData.json")) } catch (e: Exception) { continue }
            for (i in 0 until a.length()) {
                val e = a.getJSONObject(i)
                if (e.optString("type") == "Cancel") continue
                val id = e.getString("id")
                val title = e.optJSONObject("i18nTitle")?.optString("de").orEmpty().ifBlank { "Warnung" }
                val sev = when (e.optString("severity")) { "Extreme" -> 4; "Severe" -> 3; "Moderate" -> 2; else -> 1 }
                val (lat, lon) = center(id) ?: continue
                out += Ev("nina:$id", "nina", title, "", lat, lon, sev, utc(e.optString("startDate")), provider.uppercase(), "https://warnung.bund.de/meldungen")
                if (out.size >= 80) return out
            }
        }
        return out
    }

    private fun center(id: String): Pair<Double, Double>? = try {
        val f = JSONObject(Http.get("https://warnung.bund.de/api31/warnings/$id.geojson")).getJSONArray("features")
        var lat = 0.0; var lon = 0.0; var n = 0
        for (i in 0 until f.length()) {
            val g = f.getJSONObject(i).optJSONObject("geometry") ?: continue
            val ring = when (g.optString("type")) {
                "Polygon" -> g.getJSONArray("coordinates").getJSONArray(0)
                "MultiPolygon" -> g.getJSONArray("coordinates").getJSONArray(0).getJSONArray(0)
                else -> continue
            }
            for (k in 0 until ring.length()) { lon += ring.getJSONArray(k).getDouble(0); lat += ring.getJSONArray(k).getDouble(1); n++ }
        }
        if (n == 0) null else Pair(lat / n, lon / n)
    } catch (e: Exception) { null }

    /** DWD-Warngebiete (Umrisse aus dem Release "daten") eingefärbt nach der höchsten aktuellen Warnstufe. */
    fun dwdWarnings(): Out {
        val raw = Http.get("https://www.dwd.de/DWD/warnungen/warnapp/json/warnings.json")
        val data = JSONObject(raw.substring(raw.indexOf('(') + 1, raw.lastIndexOf(')')))
        val cells = JSONObject(Static.file("dwd_cells", 365).readText()).getJSONArray("features")
        val now = System.currentTimeMillis()
        val levels = mapOf(1 to 2, 2 to 1, 3 to 2, 4 to 3, 5 to 4)
        val colors = mapOf(1 to "#5aa9ff", 2 to "#fde047", 3 to "#fb923c", 4 to "#ef4444")
        val features = StringBuilder()
        var n = 0
        val warnings = data.optJSONObject("warnings") ?: JSONObject()
        for (i in 0 until cells.length()) {
            val f = cells.getJSONObject(i)
            val p = f.getJSONObject("properties")
            val list = warnings.optJSONArray(p.getString("id")) ?: continue
            var best: JSONObject? = null; var bestSev = 0
            for (k in 0 until list.length()) {
                val w = list.getJSONObject(k)
                if (w.optLong("end", Long.MAX_VALUE) < now) continue
                val sev = levels[w.optInt("level")] ?: 1
                if (sev > bestSev) { best = w; bestSev = sev }
            }
            val w = best ?: continue
            val until = w.optLong("end", 0).let { if (it > 0) java.text.SimpleDateFormat("dd.MM. HH:mm", java.util.Locale.GERMANY).format(java.util.Date(it)) else "auf Weiteres" }
            val props = JSONObject().put("id", "dwd:" + p.getString("id")).put("sev", bestSev).put("c", colors[bestSev])
                .put("t", titleCase(w.optString("event")) + " – " + p.optString("name"))
                .put("x", w.optString("description").trim() + " Gültig bis $until.").put("s", "DWD").put("tm", w.optLong("start") / 1000)
                .put("u", "https://www.dwd.de/DE/wetter/warnungen/warnWetter_node.html").put("lat", p.optDouble("lat")).put("lon", p.optDouble("lon"))
            if (n++ > 0) features.append(',')
            features.append(JSONObject().put("type", "Feature").put("properties", props).put("geometry", f.getJSONObject("geometry")).toString())
        }
        val json = "{\"type\":\"FeatureCollection\",\"features\":[$features]}"
        return Out(json, n, eventsOf("dwd", json))
    }

    private val cpm = mapOf("lnd_7318u" to 334.0, "lnd_7318c" to 334.0, "lnd_7317" to 334.0, "lnd_712u" to 123.0, "lnd_7128ec" to 108.0)

    private fun radSev(v: Double) = if (v >= 1) 3 else if (v >= 0.3) 2 else 1

    /** Strahlung: BfS-Messnetz Deutschland, Telerad Belgien, Safecast weltweit (jede Quelle einzeln, Ausfälle bleiben still). */
    fun radiation(): Out {
        val out = mutableListOf<Ev>()
        var errors = 0
        try {
            val url = "https://www.imis.bfs.de/ogc/opendata/ows?service=WFS&version=1.1.0&request=GetFeature&typeName=opendata:odlinfo_odl_1h_latest" +
                "&outputFormat=application/json&propertyName=id,name,site_status,end_measure,value,geom"
            val a = JSONObject(Http.get(url, 90_000)).getJSONArray("features")
            for (i in 0 until a.length()) {
                val f = a.getJSONObject(i)
                val p = f.getJSONObject("properties")
                if (p.isNull("value") || f.isNull("geometry")) continue
                val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                val v = p.getDouble("value")
                out += Ev("bfs:" + p.optString("id"), "radiation", "%.3f µSv/h".format(v), p.optString("name"), c.getDouble(1), c.getDouble(0), radSev(v),
                    utc(p.optString("end_measure")), "BfS (Deutschland)", "https://odlinfo.bfs.de/")
            }
        } catch (e: Exception) { errors++ }
        try {
            val url = "https://services2.arcgis.com/u7PyKqO7hEPx3GAs/arcgis/rest/services/Station_WebProj2_1_PROD/FeatureServer/0/query?where=" +
                URLEncoder.encode("StationType='L'", "UTF-8") + "&returnGeometry=false&resultRecordCount=2000&f=json&outFields=Name,Location,Lat,Lon,Unite,Station_Value,Date_Time"
            val a = JSONObject(Http.get(url, 60_000)).optJSONArray("features") ?: JSONArray()
            for (i in 0 until a.length()) {
                val p = a.getJSONObject(i).getJSONObject("attributes")
                if (p.isNull("Lat") || p.isNull("Lon") || p.isNull("Station_Value")) continue
                val v = p.getDouble("Station_Value")
                out += Ev("be:" + p.optString("Name"), "radiation", "%.3f µSv/h".format(v), p.optString("Location"), p.getDouble("Lat"), p.getDouble("Lon"),
                    radSev(v), 0, "Telerad (Belgien)", "https://telerad.fgov.be/")
            }
        } catch (e: Exception) { errors++ }
        try {
            val a = JSONArray(Http.get("https://tt.safecast.org/devices", 90_000))
            val now = System.currentTimeMillis() / 1000
            for (i in 0 until a.length()) {
                val d = a.getJSONObject(i)
                if (d.isNull("loc_lat") || d.isNull("loc_lon") || d.optBoolean("dev_test") || !d.has("when_captured")) continue
                val t = utc(d.optString("when_captured"))
                if (now - t > 48 * 3600) continue
                val key = cpm.keys.firstOrNull { d.optDouble(it, 0.0) > 0 } ?: continue
                val usv = d.getDouble(key) / cpm.getValue(key)
                out += Ev("sc:" + d.optString("device"), "radiation", "%.2f µSv/h".format(usv), d.optString("loc_name").ifBlank { "Safecast-Gerät" },
                    d.getDouble("loc_lat"), d.getDouble("loc_lon"), radSev(usv), t, "Safecast (Bürgermessnetz)", "https://map.safecast.org/")
            }
        } catch (e: Exception) { errors++ }
        if (out.isEmpty() && errors > 0) throw IllegalStateException("keine Strahlungsquelle erreichbar")
        return ofEvents(out)
    }

    fun fires(): Out {
        val out = mutableListOf<Ev>()
        val it = Http.get("https://firms.modaps.eosdis.nasa.gov/data/active_fire/noaa-20-viirs-c2/csv/J1_VIIRS_C2_Global_24h.csv", 120_000).lineSequence().iterator()
        if (!it.hasNext()) return ofEvents(out)
        val head = it.next().split(",")
        val iLat = head.indexOf("latitude"); val iLon = head.indexOf("longitude"); val iConf = head.indexOf("confidence"); val iFrp = head.indexOf("frp")
        while (it.hasNext()) {
            val c = it.next().split(",")
            if (c.size <= maxOf(iLat, iLon, iConf, iFrp) || c[iConf].startsWith("l")) continue
            val frp = c[iFrp].toDoubleOrNull() ?: 0.0
            out += Ev("fire:${out.size}", "fires", "Brandherd", "%.0f MW".format(frp), c[iLat].toDouble(), c[iLon].toDouble(), if (frp >= 100) 3 else if (frp >= 30) 2 else 1, 0, "NASA FIRMS", "https://firms.modaps.eosdis.nasa.gov/map/")
        }
        return ofEvents(out)
    }

    /** Militärbasen und Kasernen teilen sich eine Datei; jede Ebene bekommt ihre eigene (sonst bündelt die Karte beides zusammen). */
    @Synchronized
    fun bases(barracks: Boolean): Out {
        val raw = Static.file("bases-all", remote = "bases")
        val dir = File(App.dir, "cache")
        val a = File(dir, "bases.json"); val b = File(dir, "barracks.json")
        if (!a.exists() || !b.exists() || a.lastModified() < raw.lastModified() - 1000 || b.lastModified() < raw.lastModified() - 1000) {
            val feats = JSONObject(raw.readText()).getJSONArray("features")
            val sa = StringBuilder(); val sb = StringBuilder(); var na = 0; var nb = 0
            for (i in 0 until feats.length()) {
                val f = feats.getJSONObject(i)
                if (f.optJSONObject("properties")?.optString("type") == "barracks") { if (nb++ > 0) sb.append(','); sb.append(f.toString()) }
                else { if (na++ > 0) sa.append(','); sa.append(f.toString()) }
            }
            a.writeText("{\"type\":\"FeatureCollection\",\"features\":[$sa]}"); b.writeText("{\"type\":\"FeatureCollection\",\"features\":[$sb]}")
            a.setLastModified(System.currentTimeMillis()); b.setLastModified(System.currentTimeMillis())
        }
        return Out(null, if (barracks) b.readText().split("\"Feature\"").size - 1 else a.readText().split("\"Feature\"").size - 1)
    }

    /** Messwerte der DWD-Wetterstationen (SYNOP-Meldungen der letzten Stunden, Open Data). */
    fun stations(): Out {
        val base = "https://opendata.dwd.de/weather/weather_reports/synoptic/germany/geojson/"
        val names = Regex("href=\"(Z__C_EDZW_\\d{14}_[^\"]+\\.geojson\\.gz)\"").findAll(Http.get(base, 60_000)).map { it.groupValues[1] }.toSet()
            .sortedBy { java.net.URLDecoder.decode(it, "UTF-8") }.takeLast(16)
        if (names.isEmpty()) throw IllegalStateException("DWD-Verzeichnis leer")
        val best = HashMap<String, DoubleArray>(); val label = HashMap<String, String>()
        for (n in names) {
            try {
                Http.client.newCall(okhttp3.Request.Builder().url(base + n).build()).execute().use { r ->
                    if (r.code != 200) return@use
                    android.util.JsonReader(java.io.InputStreamReader(java.util.zip.GZIPInputStream(r.body!!.byteStream().buffered()), Charsets.UTF_8)).use { rd -> readStations(rd, best, label) }
                }
            } catch (e: Exception) { if (best.isEmpty() && n == names.last()) throw e }
        }
        val now = System.currentTimeMillis() / 1000
        val out = mutableListOf<Ev>()
        for ((id, v) in best) {
            // v: ts, lat, lon, temp, wind, gust, precip, humidity, pressure
            if (now - v[0] > 6 * 3600) continue
            val parts = mutableListOf<String>()
            if (!v[3].isNaN()) parts += "%.1f °C".format(v[3])
            if (!v[4].isNaN()) parts += "Wind %.0f km/h".format(v[4]) + if (!v[5].isNaN()) " (Böen %.0f)".format(v[5]) else ""
            if (!v[6].isNaN() && v[6] > 0) parts += "%.1f mm".format(v[6])
            if (!v[7].isNaN()) parts += "%.0f %% Feuchte".format(v[7])
            if (!v[8].isNaN()) parts += "%.0f hPa".format(v[8])
            val gust = if (v[5].isNaN()) 0.0 else v[5]
            out += Ev("st:$id", "stations", label[id] ?: id, parts.joinToString(" · "), v[1], v[2], if (gust >= 120) 4 else if (gust >= 100) 3 else if (gust >= 75) 2 else 1, v[0].toLong(), "DWD", lbl = if (v[3].isNaN()) "" else "%.0f°".format(v[3]))
        }
        if (out.isEmpty()) throw IllegalStateException("keine aktuellen Stationsmeldungen")
        return ofEvents(out)
    }

    private fun readStations(rd: android.util.JsonReader, best: HashMap<String, DoubleArray>, label: HashMap<String, String>) {
        val wanted = setOf("wigosLocalIdentifierCharacter", "stationOrSiteName", "year", "month", "day", "hour", "minute", "airTemperature", "relativeHumidity",
            "windSpeed", "maximumWindGustSpeed", "totalPrecipitationOrTotalWaterEquivalent", "pressureReducedToMeanSeaLevel", "blockNumber", "stationNumber")
        rd.beginObject()
        while (rd.hasNext()) {
            if (rd.nextName() != "features") { rd.skipValue(); continue }
            rd.beginArray()
            while (rd.hasNext()) {
                val v = HashMap<String, Any>(); var lat = Double.NaN; var lon = Double.NaN
                rd.beginObject()
                while (rd.hasNext()) when (rd.nextName()) {
                    "geometry" -> { rd.beginObject(); while (rd.hasNext()) if (rd.nextName() == "coordinates") { rd.beginArray(); lon = rd.nextDouble(); lat = rd.nextDouble(); while (rd.hasNext()) rd.skipValue(); rd.endArray() } else rd.skipValue(); rd.endObject() }
                    "properties" -> {
                        rd.beginObject()
                        while (rd.hasNext()) {
                            if (!rd.nextName().startsWith("data_")) { rd.skipValue(); continue }
                            var short = ""; var value: Any? = null
                            rd.beginObject()
                            while (rd.hasNext()) when (rd.nextName()) {
                                "shortname" -> short = rd.nextString()
                                "value" -> value = when (rd.peek()) { android.util.JsonToken.NULL -> { rd.nextNull(); null }; android.util.JsonToken.STRING -> rd.nextString(); else -> rd.nextDouble() }
                                else -> rd.skipValue()
                            }
                            rd.endObject()
                            if (short in wanted && value != null && short !in v) v[short] = value!!
                        }
                        rd.endObject()
                    }
                    else -> rd.skipValue()
                }
                rd.endObject()
                if (lat.isNaN() || lon.isNaN() || "year" !in v) continue
                val id = (v["wigosLocalIdentifierCharacter"] as? String)?.trim().orEmpty().ifBlank { "${(v["blockNumber"] as? Double)?.toInt()}${(v["stationNumber"] as? Double)?.toInt()}" }
                if (id.isBlank()) continue
                fun d(k: String) = (v[k] as? Double)
                val ts = try { java.time.LocalDateTime.of(d("year")!!.toInt(), d("month")!!.toInt(), d("day")!!.toInt(), (d("hour") ?: 0.0).toInt(), (d("minute") ?: 0.0).toInt()).toEpochSecond(ZoneOffset.UTC).toDouble() } catch (e: Exception) { continue }
                val old = best[id]
                if (old != null && old[0] > ts) continue
                val n = Double.NaN
                best[id] = doubleArrayOf(ts, lat, lon, d("airTemperature")?.let { it - 273.15 } ?: old?.get(3) ?: n, d("windSpeed")?.let { it * 3.6 } ?: old?.get(4) ?: n,
                    d("maximumWindGustSpeed")?.let { it * 3.6 } ?: old?.get(5) ?: n, d("totalPrecipitationOrTotalWaterEquivalent") ?: old?.get(6) ?: n,
                    d("relativeHumidity") ?: old?.get(7) ?: n, d("pressureReducedToMeanSeaLevel")?.let { it / 100 } ?: old?.get(8) ?: n)
                (v["stationOrSiteName"] as? String)?.trim()?.let { label[id] = it }
            }
            rd.endArray()
        }
        rd.endObject()
    }

    private val flags = mapOf("201" to "Albanien", "205" to "Belgien", "207" to "Bulgarien", "209" to "Zypern", "210" to "Zypern", "211" to "Deutschland", "218" to "Deutschland",
        "219" to "Dänemark", "220" to "Dänemark", "224" to "Spanien", "225" to "Spanien", "226" to "Frankreich", "227" to "Frankreich", "228" to "Frankreich", "230" to "Finnland",
        "232" to "Großbritannien", "233" to "Großbritannien", "234" to "Großbritannien", "235" to "Großbritannien", "237" to "Griechenland", "239" to "Griechenland",
        "240" to "Griechenland", "241" to "Griechenland", "244" to "Niederlande", "245" to "Niederlande", "246" to "Niederlande", "247" to "Italien", "250" to "Irland",
        "257" to "Norwegen", "258" to "Norwegen", "259" to "Norwegen", "261" to "Polen", "263" to "Portugal", "264" to "Rumänien", "265" to "Schweden", "266" to "Schweden",
        "271" to "Türkei", "272" to "Ukraine", "273" to "Russland", "275" to "Lettland", "276" to "Estland", "277" to "Litauen", "316" to "Kanada", "338" to "USA", "366" to "USA",
        "367" to "USA", "368" to "USA", "369" to "USA", "403" to "Saudi-Arabien", "412" to "China", "413" to "China", "414" to "China", "416" to "Taiwan", "419" to "Indien",
        "422" to "Iran", "428" to "Israel", "431" to "Japan", "432" to "Japan", "440" to "Südkorea", "441" to "Südkorea", "463" to "Pakistan", "470" to "VAE", "503" to "Australien",
        "512" to "Neuseeland", "525" to "Indonesien", "533" to "Malaysia", "548" to "Philippinen", "563" to "Singapur", "564" to "Singapur", "565" to "Singapur", "566" to "Singapur",
        "567" to "Thailand", "574" to "Vietnam", "601" to "Südafrika", "622" to "Ägypten", "701" to "Argentinien", "710" to "Brasilien", "725" to "Chile")

    /**
     * Militärschiffe über AIS (aisstream.io, eigener kostenloser Schlüssel). Die App hört bei jedem Abruf rund 45 Sekunden zu; Schiffe senden ihre
     * Stammdaten nur alle paar Minuten, deshalb merkt sie sich erkannte Militärschiffe (AIS-Typ 35) und führt sie über spätere Positionsmeldungen nach.
     */
    fun ships(): Out {
        val key = (App.prefs.getString("ais_key", "") ?: "").trim()
        if (key.isEmpty()) throw IllegalStateException("kein AIS-Schlüssel – unter Einstellungen eintragen")
        val file = File(App.dir, "cache/ships-known.json")
        val known = LinkedHashMap<String, JSONObject>()
        if (file.exists()) try { val o = JSONObject(file.readText()); for (k in o.keys()) known[k] = o.getJSONObject(k) } catch (e: Exception) { }
        val now = System.currentTimeMillis() / 1000
        known.values.removeAll { now - it.optLong("seen") > 86400 }
        val sub = JSONObject().put("APIKey", key).put("BoundingBoxes", JSONArray().put(JSONArray().put(JSONArray().put(-90).put(-180)).put(JSONArray().put(90).put(180))))
            .put("FilterMessageTypes", JSONArray().put("ShipStaticData").put("PositionReport"))
        val done = java.util.concurrent.CountDownLatch(1)
        var failure: String? = null
        var received = 0
        val ws = Http.client.newWebSocket(okhttp3.Request.Builder().url("wss://stream.aisstream.io/v0/stream").build(), object : okhttp3.WebSocketListener() {
            override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) { webSocket.send(sub.toString()) }
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                try {
                    val m = JSONObject(text)
                    if (m.has("error")) { failure = m.optString("error"); done.countDown(); return }
                    val meta = m.optJSONObject("MetaData") ?: return
                    val lat = meta.optDouble("latitude"); val lon = meta.optDouble("longitude")
                    val mmsi = meta.optLong("MMSI").toString()
                    synchronized(known) {
                        received++
                        if (lat.isNaN() || lon.isNaN() || (lat == 0.0 && lon == 0.0) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return
                        if (m.optString("MessageType") == "ShipStaticData") {
                            val st = m.getJSONObject("Message").getJSONObject("ShipStaticData")
                            if (st.optInt("Type") != 35) return
                            val dim = st.optJSONObject("Dimension")
                            val length = (dim?.optInt("A") ?: 0) + (dim?.optInt("B") ?: 0)
                            val dest = st.optString("Destination").trim(' ', '@')
                            val info = listOf(flags[mmsi.take(3)] ?: "", if (length > 0) "$length m" else "", if (dest.isNotEmpty()) "Ziel: $dest" else "").filter { it.isNotBlank() }.joinToString(" · ")
                            known[mmsi] = JSONObject().put("name", meta.optString("ShipName").trim().ifBlank { st.optString("Name").trim() }).put("info", info)
                                .put("lat", lat).put("lon", lon).put("seen", System.currentTimeMillis() / 1000)
                        } else known[mmsi]?.put("lat", lat)?.put("lon", lon)?.put("seen", System.currentTimeMillis() / 1000)
                    }
                } catch (e: Exception) { }
            }
            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) { failure = t.message ?: t.javaClass.simpleName; done.countDown() }
            override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) { done.countDown() }
        })
        done.await(45, java.util.concurrent.TimeUnit.SECONDS)
        ws.close(1000, null)
        val list = synchronized(known) {
            if (received == 0 && failure != null) throw IllegalStateException(if (failure!!.contains("key", true) || failure!!.contains("API", true)) "Schlüssel abgelehnt – ist der AIS-Schlüssel gültig?" else failure!!.take(120))
            val o = JSONObject(); for ((k, v) in known) o.put(k, v)
            file.writeText(o.toString())
            known.map { (k, v) -> Ev("ship:$k", "ships", v.optString("name").ifBlank { "MMSI $k" }, v.optString("info"), v.getDouble("lat"), v.getDouble("lon"), 1, v.optLong("seen"), "aisstream.io (AIS)") }
        }
        return ofEvents(list)
    }

    /** Wetter der großen Städte (Open-Meteo): größte Stadt je Land zuerst, dann nach Einwohnern, höchstens 150. */
    fun cityWeather(): Out {
        val arr = JSONObject(App.ctx.assets.open("gazetteer.json").bufferedReader().use { it.readText() }).getJSONArray("places")
        val all = (0 until arr.length()).map { arr.getJSONObject(it) }.sortedByDescending { it.optInt("pop") }
        val seen = HashSet<String>(); val first = ArrayList<JSONObject>(); val rest = ArrayList<JSONObject>()
        for (p in all) (if (seen.add(p.getString("iso"))) first else rest) += p
        val cities = (first + rest).take(150)
        val now = System.currentTimeMillis() / 1000
        val out = mutableListOf<Ev>()
        for (batch in cities.chunked(50)) {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=" + batch.joinToString(",") { it.getDouble("lat").toString() } + "&longitude=" + batch.joinToString(",") { it.getDouble("lon").toString() } +
                "&current=temperature_2m,wind_speed_10m,wind_gusts_10m,precipitation,weather_code&timezone=UTC"
            val text = Http.get(url, 60_000)
            val res = if (text.trimStart().startsWith("[")) JSONArray(text) else JSONArray().put(JSONObject(text))
            for (i in 0 until minOf(res.length(), batch.size)) {
                val cur = res.getJSONObject(i).optJSONObject("current") ?: continue
                val t = cur.optDouble("temperature_2m"); val gust = cur.optDouble("wind_gusts_10m"); val code = cur.optInt("weather_code"); val rain = cur.optDouble("precipitation")
                if (t.isNaN()) continue
                var sev = 1
                if (!gust.isNaN() && gust >= 75) sev = maxOf(sev, if (gust >= 120) 4 else if (gust >= 100) 3 else 2)
                if (t >= 40) sev = maxOf(sev, if (t >= 45) 3 else 2)
                if (t <= -35) sev = maxOf(sev, 2)
                if (code in 95..99) sev = maxOf(sev, 2)
                if (!rain.isNaN() && rain >= 20) sev = maxOf(sev, 2)
                val parts = listOfNotNull("%.1f °C".format(t), PointWeather.codes[code], if (!cur.isNull("wind_speed_10m")) "Wind %.0f km/h".format(cur.optDouble("wind_speed_10m")) + (if (!gust.isNaN()) " (Böen %.0f)".format(gust) else "") else null)
                val p = batch[i]
                out += Ev("city:${p.getString("name")}:${p.getString("iso")}", "cityweather", p.getString("name"), parts.joinToString(" · "), p.getDouble("lat"), p.getDouble("lon"), sev, now, "Open-Meteo", lbl = "%.0f°".format(t))
            }
        }
        if (out.isEmpty()) throw IllegalStateException("keine Wetterdaten")
        return ofEvents(out)
    }

    fun aircraft(): Out {
        var data: JSONObject? = null
        for (url in listOf("https://api.adsb.lol/v2/mil", "https://opendata.adsb.fi/api/v2/mil")) {
            try { data = JSONObject(Http.get(url)); break } catch (e: Exception) { }
        }
        val a = data?.optJSONArray("ac") ?: throw IllegalStateException("adsb.lol und adsb.fi nicht erreichbar")
        val out = mutableListOf<Ev>()
        for (i in 0 until a.length()) {
            val p = a.getJSONObject(i)
            if (p.isNull("lat") || p.isNull("lon") || p.optDouble("seen_pos", 9999.0) > 600) continue
            val alt = if (p.opt("alt_baro") == "ground") "am Boden" else p.optString("alt_baro").let { if (it.isBlank()) "" else "$it ft" }
            val text = listOf(p.optString("desc"), p.optString("ownOp"), alt, if (p.has("gs")) "%.0f kn".format(p.optDouble("gs")) else "").filter { it.isNotBlank() }.joinToString(" · ")
            out += Ev("air:" + p.optString("hex"), "aircraft", p.optString("flight").trim().ifBlank { p.optString("r").ifBlank { p.optString("hex") } },
                text, p.getDouble("lat"), p.getDouble("lon"), 1, System.currentTimeMillis() / 1000, "adsb.lol (Freiwilligen-Empfänger)")
        }
        return ofEvents(out)
    }

    fun frontline(): Out {
        val data = JSONObject(Http.get("https://deepstatemap.live/api/history/last", 90_000))
        val feats = data.optJSONObject("map")?.optJSONArray("features") ?: throw IllegalStateException("DeepStateMap: kein Format")
        val stand = data.optLong("id")
        val status = listOf("status.occupied" to "Von Russland besetzt", "territories" to "Besetzt", "status.dismissed" to "Zuletzt befreit", "status.unknown" to "Umkämpft / unklar")
        val color = mapOf("Von Russland besetzt" to "#ef4444", "Besetzt" to "#ef4444", "Zuletzt befreit" to "#22c55e", "Umkämpft / unklar" to "#f59e0b")
        val sb = StringBuilder()
        var n = 0
        for (i in 0 until feats.length()) {
            val f = feats.getJSONObject(i)
            val g = f.optJSONObject("geometry") ?: continue
            if (g.optString("type") !in listOf("Polygon", "MultiPolygon")) continue
            val name = f.optJSONObject("properties")?.optString("name") ?: continue
            val st = status.firstOrNull { name.contains("geoJSON." + it.first) }?.second ?: continue
            val props = JSONObject().put("t", st).put("x", "Einschätzung von DeepStateMap, keine amtliche Lage").put("s", "DeepStateMap")
                .put("c", color[st]).put("sev", 3).put("tm", stand).put("u", "https://deepstatemap.live/")
            if (n++ > 0) sb.append(',')
            sb.append(JSONObject().put("type", "Feature").put("properties", props).put("geometry", g).toString())
        }
        if (n == 0) throw IllegalStateException("DeepStateMap hat keine Gebiete geliefert")
        return Out("{\"type\":\"FeatureCollection\",\"features\":[$sb]}", n)
    }

    /** Windfeld Europa (Open-Meteo, Raster 7 × 9) als Pfeile. */
    fun wind(): Out {
        val lats = (0 until 8).map { 36.0 + it * 5.0 }
        val lons = (0 until 11).map { -12.0 + it * 5.0 }
        val pts = lats.flatMap { la -> lons.map { lo -> la to lo } }
        val url = "https://api.open-meteo.com/v1/forecast?latitude=" + pts.joinToString(",") { it.first.toString() } +
            "&longitude=" + pts.joinToString(",") { it.second.toString() } + "&current=wind_speed_10m,wind_direction_10m&wind_speed_unit=kmh"
        val a = JSONArray(Http.get(url, 60_000))
        val out = mutableListOf<Ev>()
        val sb = StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i).optJSONObject("current") ?: continue
            val spd = c.optDouble("wind_speed_10m"); val dir = c.optDouble("wind_direction_10m")
            if (spd.isNaN() || dir.isNaN()) continue
            if (out.isNotEmpty()) sb.append(',')
            out += Ev("wind$i", "wind", "Wind %.0f km/h".format(spd), "aus %.0f°".format(dir), pts[i].first, pts[i].second, 1, 0, "Open-Meteo")
            sb.append("{\"type\":\"Feature\",\"properties\":{\"t\":").append(esc("Wind %.0f km/h".format(spd))).append(",\"x\":").append(esc("Richtung aus %.0f°".format(dir)))
                .append(",\"s\":\"Open-Meteo\",\"rot\":").append((dir + 180) % 360).append(",\"spd\":").append(spd)
                .append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":[").append(pts[i].second).append(',').append(pts[i].first).append("]}}")
        }
        return Out(sb.append("]}").toString(), out.size)
    }
}

private fun nameType(p: JSONObject, vararg keys: String): String = keys.mapNotNull { k -> p.optString(k).takeIf { it.isNotBlank() && it != "null" } }.joinToString(" · ")

private fun c(hex: Long) = hex.toInt()

object Catalog {
    const val RISK_GROUP = "Warnungen & Katastrophen"
    val layers: List<Layer> = listOf(
        // ---- Warnungen & Katastrophen
        Layer("quakes", "Erdbeben", c(0xFFF59E0B), RISK_GROUP, Render.CIRCLE, onList = true, ttlMin = 10, fetch = Sources::quakes),
        Layer("gdacs", "Katastrophen (GDACS)", c(0xFFEF4444), RISK_GROUP, Render.CIRCLE, onList = true, ttlMin = 30, fetch = Sources::gdacs),
        Layer("eonet", "Naturereignisse (NASA)", c(0xFF22C55E), RISK_GROUP, Render.CIRCLE, onList = true, ttlMin = 60, fetch = Sources::eonet),
        Layer("nina", "Warnungen Deutschland (NINA)", c(0xFFF97316), RISK_GROUP, Render.CIRCLE, onList = true, ttlMin = 10, fetch = Sources::nina),
        Layer("dwd", "Wetterwarnungen (DWD)", c(0xFFFDE047), RISK_GROUP, Render.FILL, onList = true, ttlMin = 10, colorProp = "c", fetch = Sources::dwdWarnings),
        Layer("risk", "Länder-Risiko", c(0xFFEF4444), RISK_GROUP, Render.FILL, defaultOn = false),
        Layer("fires", "Brände (NASA)", c(0xFFFB7185), RISK_GROUP, Render.CIRCLE, defaultOn = false, small = true, cluster = true, ttlMin = 180, fetch = Sources::fires),
        // ---- Wetter
        Layer("radar", "Regenradar (DWD)", c(0xFF38BDF8), "Wetter", Render.RASTER, defaultOn = false,
            rasterUrl = "https://maps.dwd.de/geoserver/dwd/wms?service=WMS&version=1.1.1&request=GetMap&layers=dwd:Niederschlagsradar&styles=&format=image/png&transparent=true&srs=EPSG:3857&width=256&height=256&bbox={bbox-epsg-3857}"),
        Layer("cityweather", "Städtewetter", c(0xFF3DD6D0), "Wetter", Render.CIRCLE, defaultOn = false, small = true, labelZoom = 2f, ttlMin = 60, fetch = Sources::cityWeather),
        Layer("stations", "Wetterstationen (DWD)", c(0xFF2DD4BF), "Wetter", Render.CIRCLE, defaultOn = false, small = true, labelZoom = 6f, ttlMin = 30, fetch = Sources::stations),
        Layer("clouds", "Wolken (Satellit)", c(0xFFE2E8F0), "Wetter", Render.RASTER, defaultOn = false,
            rasterUrl = "https://view.eumetsat.int/geoserver/ows?service=WMS&version=1.3.0&request=GetMap&layers=mtg_fd:ir105_hrfi&styles=&crs=EPSG:3857&width=256&height=256&bbox={bbox-epsg-3857}&format=image/png&transparent=true"),
        Layer("wind", "Wind (Europa)", c(0xFFA7F3D0), "Wetter", Render.ARROW, defaultOn = false, ttlMin = 90, fetch = Sources::wind),
        // ---- Strahlung & Lage
        Layer("radiation", "Strahlung (DE, BE, weltweit)", c(0xFFA855F7), "Strahlung & Lage", Render.CIRCLE, small = true, cluster = true, labelZoom = 7f, ttlMin = 30, fetch = Sources::radiation),
        Layer("radon", "Radon (BfS)", c(0xFFF5D90A), "Strahlung & Lage", Render.FILL, defaultOn = false, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name"), if (it.has("bq")) "Radon in Wohnräumen: ${it.optInt("bq")} Bq/m³ (Referenzwert 300)" else "", if (it.optInt("bq") >= 300) 3 else if (it.optInt("bq") >= 100) 2 else 1) },
            fetch = { Static.geo("radon") }),
        Layer("frontline", "Frontverlauf Ukraine", c(0xFFEF4444), "Strahlung & Lage", Render.FILL, defaultOn = false, ttlMin = 360, colorProp = "c", fetch = Sources::frontline),
        Layer("conflicts", "Konflikte (GDELT)", c(0xFFFF5D8F), "Strahlung & Lage", Render.CIRCLE, onList = true, defaultOn = false, ttlMin = 15, fetch = { Sources.live("conflicts") }),
        Layer("news", "Nachrichten", c(0xFF5AA9FF), "Strahlung & Lage", Render.CIRCLE, onList = true, defaultOn = false, small = true, ttlMin = 15, fetch = { Sources.live("news") }),
        Layer("outages", "Internet-Ausfälle (IODA)", c(0xFF94A3B8), "Strahlung & Lage", Render.CIRCLE, onList = true, defaultOn = false, ttlMin = 15, fetch = { Sources.live("outages") }),
        // ---- Militär
        Layer("aircraft", "Militärflugzeuge", c(0xFFFFE066), "Militär", Render.CIRCLE, defaultOn = false, ttlMin = 2, fetch = Sources::aircraft),
        Layer("ships", "Militärschiffe (AIS, füllt sich nach und nach)", c(0xFF38BDF8), "Militär", Render.CIRCLE, defaultOn = false, ttlMin = 5, fetch = Sources::ships),
        Layer("bases", "Militärbasen", c(0xFFA3E635), "Militär", Render.CIRCLE, defaultOn = false, small = true, cluster = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name").ifBlank { "Militäranlage" }, nameType(it, "type"), 1) }, fetch = { Sources.bases(false) }),
        Layer("barracks", "Kasernen", c(0xFFA8A29E), "Militär", Render.CIRCLE, defaultOn = false, small = true, cluster = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name").ifBlank { "Kaserne" }, nameType(it, "operator"), 1) }, fetch = { Sources.bases(true) }),
        Layer("terrain", "Gelände (Schummerung, Höhenlinien; offline in geladenen Gebieten)", c(0xFFB08850), "Karte & Gelände", Render.TERRAIN, defaultOn = false),
        // ---- Infrastruktur
        Layer("nuclear", "Kernkraftwerke", c(0xFFFACC15), "Infrastruktur", Render.CIRCLE, defaultOn = false, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name"), listOf(it.optString("country"), "${it.optInt("reactors")} Reaktoren", "${it.optInt("active")} aktiv", if (it.optInt("mw") > 0) "${it.optInt("mw")} MW" else "").filter { s -> s.isNotBlank() }.joinToString(" · "), if (it.optInt("active") > 0) 2 else 1) },
            fetch = { Static.geo("nuclear") }),
        Layer("pipelines", "Öl-Pipelines", c(0xFFE879F9), "Infrastruktur", Render.LINE, defaultOn = false, ttlMin = 60 * 24 * 30,
            describe = { Triple("Pipeline", nameType(it, "operator", "substance"), 1) }, fetch = { Static.geo("pipelines") }),
        Layer("cables", "Seekabel", c(0xFF22D3EE), "Infrastruktur", Render.LINE, defaultOn = false, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name"), nameType(it, "length", "owners", "landings"), 1) }, fetch = { Static.geo("cables") }),
        Layer("landings", "Kabelanlandungen", c(0xFF67E8F9), "Infrastruktur", Render.CIRCLE, defaultOn = false, small = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name"), nameType(it, "cables"), 1) }, fetch = { Static.geo("landings") }),
        Layer("ixp", "Internetknoten (IXP)", c(0xFFFACC15), "Infrastruktur", Render.CIRCLE, defaultOn = false, small = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name"), listOf(it.optString("city"), "${it.optInt("members")} Mitglieder").filter { s -> s.isNotBlank() }.joinToString(" · "), 1) }, fetch = { Static.geo("ixp") }),
        Layer("datacenters", "Rechenzentren", c(0xFF818CF8), "Infrastruktur", Render.CIRCLE, defaultOn = false, small = true, cluster = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name"), nameType(it, "operator", "city"), 1) }, fetch = { Static.geo("datacenters") }),
        // ---- Deutschland (OpenStreetMap)
        Layer("masts", "Mobilfunkmasten (DE)", c(0xFFF472B6), "Deutschland (OpenStreetMap)", Render.CIRCLE, defaultOn = false, small = true, cluster = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name").ifBlank { it.optString("kind", "Mast") }, nameType(it, "operator", "bands", "height"), 1) }, fetch = { Static.geo("masts") }),
        Layer("bunkers", "Bunker (DE)", c(0xFFCBD5E1), "Deutschland (OpenStreetMap)", Render.CIRCLE, defaultOn = false, small = true, cluster = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name").ifBlank { it.optString("type", "Bunker") }, nameType(it, "type", "operator", "note"), 1) }, fetch = { Static.geo("bunkers") }),
        Layer("water", "Quellen & Wasserstellen (DE)", c(0xFF60A5FA), "Deutschland (OpenStreetMap)", Render.CIRCLE, defaultOn = false, small = true, cluster = true, ttlMin = 60 * 24 * 30,
            describe = { Triple(it.optString("name").ifBlank { it.optString("type", "Wasserstelle") }, nameType(it, "type", "note"), 1) }, fetch = { Static.geo("water") }),
        Layer("telecom", "Fernmeldeleitungen (DE)", c(0xFFF97316), "Deutschland (OpenStreetMap)", Render.LINE, defaultOn = false, ttlMin = 60 * 24 * 30,
            describe = { Triple("Fernmelde-/Glasfaserleitung", nameType(it, "operator", "medium", "location"), 1) }, fetch = { Static.geo("telecom") }),
    )
    /** Ebenen, deren Ereignisse für Suche, Spuren und Ortsinfo im Speicher bleiben, ohne in der Liste zu stehen. */
    val keep = setOf("aircraft", "ships", "stations", "radiation")
    val groups: List<String> = layers.map { it.group }.distinct()
}
