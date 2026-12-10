package io.github.phillhf.openrisk

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Länderumrisse (Asset countries.geojson): welches Land liegt an einem Punkt? */
object CountryGeo {
    class C(val iso: String, val name: String, val box: DoubleArray)

    private var cache: List<C>? = null
    private val memo = HashMap<String, String?>()

    @Synchronized
    fun all(): List<C> {
        cache?.let { return it }
        val f = JSONObject(App.ctx.assets.open("countries.geojson").bufferedReader().use { it.readText() }).getJSONArray("features")
        val out = ArrayList<C>()
        for (i in 0 until f.length()) {
            val ft = f.getJSONObject(i)
            val p = ft.getJSONObject("properties")
            val g = ft.getJSONObject("geometry")
            val coords = g.getJSONArray("coordinates")
            val polygons = if (g.getString("type") == "Polygon") listOf(coords) else (0 until coords.length()).map { coords.getJSONArray(it) }
            var x0 = 999.0; var y0 = 999.0; var x1 = -999.0; var y1 = -999.0
            val polys = polygons.map { poly ->
                (0 until poly.length()).map { r ->
                    val ring = poly.getJSONArray(r)
                    val a = DoubleArray(ring.length() * 2)
                    for (k in 0 until ring.length()) {
                        val pt = ring.getJSONArray(k)
                        a[2 * k] = pt.getDouble(0); a[2 * k + 1] = pt.getDouble(1)
                        if (a[2 * k] < x0) x0 = a[2 * k]; if (a[2 * k] > x1) x1 = a[2 * k]
                        if (a[2 * k + 1] < y0) y0 = a[2 * k + 1]; if (a[2 * k + 1] > y1) y1 = a[2 * k + 1]
                    }
                    a
                }
            }
            out += C(p.getString("iso"), p.optString("name", p.getString("iso")), doubleArrayOf(x0, y0, x1, y1))
            polysOf[p.getString("iso")] = polys
        }
        cache = out
        return out
    }

    private val polysOf = HashMap<String, List<List<DoubleArray>>>()

    fun inside(rings: List<DoubleArray>, x: Double, y: Double): Boolean {
        var c = false
        for (r in rings) {
            var j = r.size - 2; var i = 0
            while (i < r.size) {
                val xi = r[i]; val yi = r[i + 1]; val xj = r[j]; val yj = r[j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
                j = i; i += 2
            }
        }
        return c
    }

    /** Land am Punkt (Umrisse sind vereinfacht – an Küsten und Grenzen kann es danebenliegen). */
    @Synchronized
    fun at(lat: Double, lon: Double): C? {
        val list = all()
        for (c in list) {
            if (lon < c.box[0] || lon > c.box[2] || lat < c.box[1] || lat > c.box[3]) continue
            if (polysOf[c.iso]!!.any { inside(it, lon, lat) }) return c
        }
        return null
    }

    @Synchronized
    fun iso(lat: Double, lon: Double): String? {
        val key = "${(lat * 20).toInt()}:${(lon * 20).toInt()}"
        return memo.getOrPut(key) { at(lat, lon)?.iso }
    }

    fun name(iso: String) = all().firstOrNull { it.iso == iso }?.name ?: iso
}

class Risk(val iso: String, val score: Double, val events: Int, val top: Int)

/** Länder-Risikoindex 0–100 aus den Ereignissen (gleiche Rechnung wie am PC: Stufe gewichtet, Halbwertszeit 2 Tage). */
object RiskIndex {
    val sources = listOf("quakes", "gdacs", "eonet", "nina", "dwd", "conflicts", "news", "outages")
    private val weight = mapOf(1 to 1.0, 2 to 3.0, 3 to 8.0, 4 to 20.0)

    fun compute(events: Map<String, List<Ev>>, now: Long, back: Boolean = false): List<Risk> {
        val raw = HashMap<String, Double>(); val counts = HashMap<String, Int>(); val top = HashMap<String, Int>()
        val seen = HashSet<String>()
        for (layer in sources) for (e in events[layer].orEmpty()) {
            val w = weight[e.sev] ?: continue
            if (!back && e.gone) continue
            if (back && e.time > now) continue
            val iso = CountryGeo.iso(e.lat, e.lon) ?: continue
            // regionale Warnungen (DWD, NINA) zählen je Land und Art nur einmal
            if (layer == "dwd" || layer == "nina") { if (!seen.add("$iso|$layer|${e.title}")) continue }
            val ts = if (e.time > 0) e.time else now
            if (now - ts > 7 * 86400) continue
            val ageDays = maxOf(0.0, (now - ts) / 86400.0)
            val share = if (layer == "conflicts") 0.15 else 1.0
            raw[iso] = (raw[iso] ?: 0.0) + share * w * Math.pow(0.5, ageDays / 2.0)
            counts[iso] = (counts[iso] ?: 0) + 1
            top[iso] = maxOf(top[iso] ?: 0, e.sev)
        }
        return raw.map { (iso, v) -> Risk(iso, Math.round(10 * 100 * (1 - Math.exp(-v / 40))) / 10.0, counts[iso]!!, top[iso]!!) }.sortedByDescending { it.score }
    }

    /** Farbe je Wert: gelb (niedrig) bis rot (hoch). */
    fun color(score: Double): Int {
        val t = (score / 60.0).coerceIn(0.0, 1.0)
        val r = 253 + (239 - 253) * t; val g = 224 + (68 - 224) * t; val b = 71 + (68 - 71) * t
        return android.graphics.Color.rgb(r.toInt(), g.toInt(), b.toInt())
    }
}

/** Länderinfos für das Antippen eines Landes: GeoNames (Grunddaten) und Weltbank (Kennzahlen). */
object CountryData {
    class Info(val capital: String, val area: Double?, val continent: String, val currency: String, val phone: String,
               val languages: String, val neighbours: List<String>, val population: Double?, val populationYear: Int,
               val gdp: Double?, val gdpCapita: Double?, val life: Double?)

    private val continents = mapOf("AF" to "Afrika", "AS" to "Asien", "EU" to "Europa", "NA" to "Nordamerika", "OC" to "Ozeanien", "SA" to "Südamerika", "AN" to "Antarktis")

    private fun geonames(): List<List<String>> {
        val f = File(App.dir, "cache/countryinfo.txt")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 30 * 86_400_000L) {
            try { f.writeText(Http.get("https://download.geonames.org/export/dump/countryInfo.txt", 60_000)) } catch (e: Exception) { if (!f.exists()) throw e }
        }
        return f.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("\t") }.filter { it.size >= 18 }
    }

    private fun bank(iso: String, indicator: String): Pair<Double, Int>? = try {
        val a = JSONArray(Http.get("https://api.worldbank.org/v2/country/$iso/indicator/$indicator?format=json&mrnev=1", 30_000))
        val item = a.getJSONArray(1).getJSONObject(0)
        if (item.isNull("value")) null else item.getDouble("value") to item.getString("date").toInt()
    } catch (e: Exception) { null }

    fun load(iso: String): Info? {
        val rows = geonames()
        val row = rows.firstOrNull { it[1] == iso || (iso == "KOS" && it[1] == "XKX") } ?: return null
        val toIso3 = rows.associate { it[0] to it[1] }
        val neighbours = row[17].split(",").filter { it.isNotBlank() }.mapNotNull { toIso3[it] }.map { CountryGeo.name(it) }
        val pop = bank(iso, "SP.POP.TOTL")
        return Info(row[5], row[6].toDoubleOrNull(), continents[row[8]] ?: row[8], listOf(row[10], row[11]).filter { it.isNotBlank() }.joinToString(" – "),
            if (row[12].isNotBlank()) "+${row[12]}" else "", row[15].split(",").filter { it.isNotBlank() }.take(4).joinToString(", "), neighbours,
            pop?.first ?: row[7].toDoubleOrNull(), pop?.second ?: 0, bank(iso, "NY.GDP.MKTP.CD")?.first, bank(iso, "NY.GDP.PCAP.CD")?.first, bank(iso, "SP.DYN.LE00.IN")?.first)
    }
}

/** Wetter an einem beliebigen Punkt (Open-Meteo). */
object PointWeather {
    class Day(val date: String, val code: Int, val max: Double, val min: Double, val rain: Double, val gust: Double)
    class Now(val temp: Double, val feels: Double, val humidity: Double, val wind: Double, val gust: Double, val rain: Double, val code: Int, val pressure: Double)

    val codes = mapOf(0 to "klar", 1 to "überwiegend klar", 2 to "wolkig", 3 to "bedeckt", 45 to "Nebel", 48 to "Reifnebel", 51 to "leichter Nieselregen", 53 to "Nieselregen",
        55 to "starker Nieselregen", 56 to "gefrierender Nieselregen", 57 to "gefrierender Nieselregen", 61 to "leichter Regen", 63 to "Regen", 65 to "starker Regen",
        66 to "gefrierender Regen", 67 to "gefrierender Regen", 71 to "leichter Schneefall", 73 to "Schneefall", 75 to "starker Schneefall", 77 to "Schneegriesel",
        80 to "leichte Schauer", 81 to "Schauer", 82 to "heftige Schauer", 85 to "Schneeschauer", 86 to "starke Schneeschauer", 95 to "Gewitter", 96 to "Gewitter mit Hagel", 99 to "schweres Gewitter mit Hagel")

    fun load(lat: Double, lon: Double): Pair<Now, List<Day>> {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_gusts_10m,precipitation,weather_code,pressure_msl" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_gusts_10m_max&forecast_days=4&timezone=auto"
        val o = JSONObject(Http.get(url, 30_000))
        val c = o.getJSONObject("current")
        val now = Now(c.optDouble("temperature_2m"), c.optDouble("apparent_temperature"), c.optDouble("relative_humidity_2m"), c.optDouble("wind_speed_10m"),
            c.optDouble("wind_gusts_10m"), c.optDouble("precipitation"), c.optInt("weather_code"), c.optDouble("pressure_msl"))
        val d = o.getJSONObject("daily")
        val days = (0 until d.getJSONArray("time").length()).map { i ->
            Day(d.getJSONArray("time").getString(i), d.getJSONArray("weather_code").optInt(i), d.getJSONArray("temperature_2m_max").optDouble(i),
                d.getJSONArray("temperature_2m_min").optDouble(i), d.getJSONArray("precipitation_sum").optDouble(i), d.getJSONArray("wind_gusts_10m_max").optDouble(i))
        }
        return now to days
    }
}

/** KI-Lagebericht: fasst die Meldungen der App in einem kurzen Text zusammen (eigener Dienst, eigener Schlüssel). */
object Brief {
    val providers = listOf(
        listOf("ollama", "Ollama", "http://192.168.0.10:11434", ""),
        listOf("openai", "OpenAI-kompatibel", "https://api.openai.com/v1", "gpt-4o-mini"),
        listOf("anthropic", "Claude", "https://api.anthropic.com", "claude-haiku-5-5"),
        listOf("gemini", "Gemini", "https://generativelanguage.googleapis.com", "gemini-2.5-flash"),
    )
    private val sev = listOf("Info", "gering", "mittel", "hoch", "kritisch")
    private const val INSTRUCTION = "Du bist ein nüchterner Lageanalyst. Schreibe aus den folgenden Meldungen einen kurzen Lagebericht auf Deutsch " +
        "(höchstens 250 Wörter) mit den Abschnitten „Weltlage“, „Deutschland“, „Wetter und Umwelt“ und „Worauf achten“. " +
        "Nutze nur die Angaben unten, erfinde nichts, nenne keine Quellen-Links. Fasse Gleichartiges zusammen, das " +
        "Wichtigste zuerst. Gibt es zu einem Abschnitt nichts Nennenswertes, schreibe das kurz. Keine Einleitung, " +
        "kein Fazit, schlichter Text mit den Abschnittsüberschriften."

    fun facts(events: Map<String, List<Ev>>, risk: List<Risk>, now: Long): String {
        val sb = StringBuilder("Stand: ${java.text.SimpleDateFormat("dd.MM. HH:mm", java.util.Locale.GERMANY).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(now * 1000))} UTC\n\n")
        sb.append("Meldungen der letzten 24 Stunden (Stufe, Art, Titel, Ort):\n")
        val label = Catalog.layers.associate { it.id to it.label }
        val rows = events.filterKeys { it != "conflicts" && Catalog.layers.firstOrNull { l -> l.id == it }?.onList == true }.flatMap { (layer, list) -> list.map { layer to it } }
            .filter { !it.second.gone && it.second.sev > 0 && (it.second.time <= 0 || now - it.second.time <= 86400) }
            .sortedWith(compareByDescending<Pair<String, Ev>> { it.second.sev }.thenByDescending { it.second.time }).take(45)
        for ((layer, e) in rows) {
            val where = CountryGeo.iso(e.lat, e.lon)?.let { CountryGeo.name(it) }
            sb.append("- [${sev[e.sev.coerceIn(0, 4)]}] ${label[layer] ?: layer}: ${e.title}").append(if (where != null) " ($where)" else "").append('\n')
        }
        val conflicts = events["conflicts"].orEmpty().filter { !it.gone && (it.time <= 0 || now - it.time <= 2 * 86400) }
        if (conflicts.isNotEmpty()) {
            sb.append("\nKonfliktereignisse der letzten 48 Stunden (automatisch erkannt, je Land):\n")
            conflicts.groupBy { CountryGeo.iso(it.lat, it.lon) ?: "?" }.entries.sortedByDescending { it.value.size }.take(15).forEach { (iso, list) ->
                sb.append("- ${list.size}× in ${if (iso == "?") "unbekannt" else CountryGeo.name(iso)} (höchste Stufe ${sev[list.maxOf { it.sev }.coerceIn(0, 4)]})\n")
            }
        }
        if (risk.isNotEmpty()) {
            sb.append("\nLänder mit dem höchsten Risiko-Index (0-100, letzte 7 Tage):\n")
            risk.take(8).forEach { sb.append("- ${CountryGeo.name(it.iso)}: ${Math.round(it.score)}\n") }
        }
        return sb.toString()
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val rb = okhttp3.Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> rb.header(k, v) }
        val c = Http.client.newBuilder().readTimeout(300, TimeUnit.SECONDS).build()
        c.newCall(rb.build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw IllegalStateException("Zugang abgelehnt – API-Schlüssel prüfen")
            if (r.code == 404) throw IllegalStateException("Modell oder Adresse nicht gefunden")
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            return JSONObject(r.body!!.string())
        }
    }

    fun configured(p: android.content.SharedPreferences) = (p.getString("ai_provider", "") ?: "").isNotBlank()

    fun generate(p: android.content.SharedPreferences, prompt: String): String {
        val provider = p.getString("ai_provider", "") ?: ""
        val url = (p.getString("ai_url", "") ?: "").trim().trimEnd('/')
        val model = (p.getString("ai_model", "") ?: "").trim()
        val key = (p.getString("ai_key", "") ?: "").trim()
        if (provider.isBlank() || url.isBlank()) throw IllegalStateException("Kein KI-Dienst eingerichtet (Einstellungen)")
        val system = JSONObject().put("role", "system").put("content", INSTRUCTION)
        val user = JSONObject().put("role", "user").put("content", prompt)
        val text = when (provider) {
            "ollama" -> post("$url/api/chat", emptyMap(), JSONObject().put("model", model).put("stream", false).put("think", false)
                .put("messages", JSONArray().put(system).put(user))).getJSONObject("message").getString("content")
            "openai" -> post("$url/chat/completions", mapOf("Authorization" to "Bearer $key"), JSONObject().put("model", model)
                .put("messages", JSONArray().put(system).put(user))).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            "anthropic" -> post("$url/v1/messages", mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), JSONObject().put("model", model)
                .put("max_tokens", 1200).put("system", INSTRUCTION).put("messages", JSONArray().put(user))).getJSONArray("content").let { a ->
                (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("text") } }
            "gemini" -> post("$url/v1beta/models/$model:generateContent", mapOf("x-goog-api-key" to key), JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", INSTRUCTION))))
                .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))).getJSONArray("candidates")
                .getJSONObject(0).getJSONObject("content").getJSONArray("parts").let { a -> (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("text") } }
            else -> throw IllegalStateException("Kein KI-Dienst eingerichtet")
        }
        var t = text
        if ("</think>" in t) t = t.substringAfter("</think>")
        t = t.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1").replace(Regex("(?m)^#+\\s*"), "").trim()
        if (t.isEmpty()) throw IllegalStateException("Das Modell hat keinen Text geliefert")
        return t
    }
}

/** Verlaufskurven: DWD-Station (Bright Sky), BfS-Sonde, Punkt (Open-Meteo, mit Vorhersage). */
object History {
    class Series(val points: List<Pair<Long, Double>>, val unit: String, val title: String, val source: String)

    fun station(lat: Double, lon: Double): Series {
        val today = java.time.LocalDate.now(ZoneOffsetUtc)
        val a = JSONObject(Http.get("https://api.brightsky.dev/weather?lat=$lat&lon=$lon&date=${today.minusDays(3)}&last_date=$today", 30_000)).getJSONArray("weather")
        val pts = (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            if (o.isNull("temperature")) null else java.time.OffsetDateTime.parse(o.getString("timestamp")).toEpochSecond() to o.getDouble("temperature")
        }
        return Series(pts, "°C", "Temperatur, letzte Tage", "DWD über Bright Sky")
    }

    fun radiation(id: String): Series {
        val url = "https://www.imis.bfs.de/ogc/opendata/ows?service=WFS&version=1.1.0&request=GetFeature&typeName=opendata:odlinfo_timeseries_odl_1h&outputFormat=application/json" +
            "&maxFeatures=168&sortBy=end_measure+D&propertyName=id,end_measure,value&CQL_FILTER=" + java.net.URLEncoder.encode("id='$id'", "UTF-8")
        val a = JSONObject(Http.get(url, 60_000)).getJSONArray("features")
        val pts = (0 until a.length()).mapNotNull { i ->
            val p = a.getJSONObject(i).getJSONObject("properties")
            if (p.isNull("value")) null else java.time.Instant.parse(p.getString("end_measure")).epochSecond to p.getDouble("value")
        }.reversed()
        return Series(pts, "µSv/h", "Ortsdosisleistung, letzte 7 Tage", "BfS (ODL-Messnetz)")
    }

    fun point(lat: Double, lon: Double): Series {
        val o = JSONObject(Http.get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&hourly=temperature_2m&past_days=3&forecast_days=2&timezone=UTC", 30_000)).getJSONObject("hourly")
        val t = o.getJSONArray("time"); val v = o.getJSONArray("temperature_2m")
        val pts = (0 until t.length()).mapNotNull { i -> if (v.isNull(i)) null else java.time.LocalDateTime.parse(t.getString(i)).toEpochSecond(ZoneOffsetUtc) to v.getDouble(i) }
        return Series(pts, "°C", "Temperatur: 3 Tage zurück, 2 Tage voraus", "Open-Meteo")
    }
}

val ZoneOffsetUtc: java.time.ZoneOffset = java.time.ZoneOffset.UTC

/** Bewegungsspuren von Flugzeugen und Schiffen: die App merkt sich die Positionen der letzten 12 Stunden. */
object Tracks {
    private val map = HashMap<String, ArrayList<DoubleArray>>()
    private var loaded = false
    private var lastSave = 0L
    private fun file() = File(App.dir, "cache/tracks.json")

    @Synchronized private fun ensure() {
        if (loaded) return
        loaded = true
        try {
            val o = JSONObject(file().readText())
            for (k in o.keys()) { val a = o.getJSONArray(k); map[k] = ArrayList((0 until a.length()).map { val p = a.getJSONArray(it); doubleArrayOf(p.getDouble(0), p.getDouble(1), p.getDouble(2)) }) }
        } catch (e: Exception) { }
    }

    @Synchronized fun record(list: List<Ev>) {
        ensure()
        val now = System.currentTimeMillis() / 1000
        for (e in list) {
            val a = map.getOrPut(e.id) { ArrayList() }
            val last = a.lastOrNull()
            if (last == null || (now - last[0] >= 60 && (Math.abs(e.lat - last[1]) > 0.001 || Math.abs(e.lon - last[2]) > 0.001))) a += doubleArrayOf(now.toDouble(), e.lat, e.lon)
        }
        val it = map.entries.iterator()
        while (it.hasNext()) { val a = it.next().value; a.removeAll { now - it[0] > 12 * 3600 }; if (a.isEmpty()) it.remove() }
        if (now - lastSave > 180) {
            lastSave = now
            try {
                val sb = StringBuilder("{")
                var first = true
                for ((k, a) in map) { if (a.size < 2) continue; if (!first) sb.append(','); first = false
                    sb.append(JSONObject.quote(k)).append(":[").append(a.joinToString(",") { "[${it[0].toLong()},${it[1]},${it[2]}]" }).append(']') }
                file().writeText(sb.append('}').toString())
            } catch (e: Exception) { }
        }
    }

    @Synchronized fun get(id: String): List<DoubleArray> { ensure(); return map[id]?.toList() ?: emptyList() }

    fun geojson(id: String): String {
        val a = get(id)
        if (a.size < 2) return "{\"type\":\"FeatureCollection\",\"features\":[]}"
        return "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[" +
            a.joinToString(",") { "[${it[2]},${it[1]}]" } + "]}}]}"
    }
}

/** Höhenlinien aus Höhenkacheln (Terrarium-Kodierung, AWS Open Data) für den sichtbaren Kartenausschnitt. */
object Contours {
    private const val URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png"
    private val tiles = object : LinkedHashMap<String, FloatArray>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, FloatArray>) = size > 40 }

    private fun tile(z: Int, x: Int, y: Int): FloatArray? = synchronized(tiles) { tiles["$z/$x/$y"] } ?: try {
        val bytes = Dem.tile(z, x, y) ?: return null
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val px = IntArray(256 * 256); bmp.getPixels(px, 0, 256, 0, 0, 256, 256)
        FloatArray(256 * 256) { i -> val c = px[i]; ((c shr 16 and 255) * 256 + (c shr 8 and 255) + (c and 255) / 256f) - 32768f }
            .also { synchronized(tiles) { tiles["$z/$x/$y"] = it } }
    } catch (e: Exception) { null }

    private fun tx(lon: Double, z: Int) = Math.floor((lon + 180) / 360 * (1 shl z)).toInt()
    private fun ty(lat: Double, z: Int): Int { val r = Math.toRadians(lat); return Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 shl z)).toInt() }
    private fun lonOf(x: Double, z: Int) = x / (1 shl z) * 360 - 180
    private fun latOf(y: Double, z: Int) = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y / (1 shl z)))))

    fun build(south: Double, west: Double, north: Double, east: Double, zoom: Double): String? {
        if (zoom < 9) return null
        var z = Math.round(zoom).toInt().coerceIn(9, Dem.MAX_Z)
        var x0 = tx(west, z); var x1 = tx(east, z); var y0 = ty(north, z); var y1 = ty(south, z)
        while ((x1 - x0 + 1) * (y1 - y0 + 1) > 12 && z > 9) { z--; x0 = tx(west, z); x1 = tx(east, z); y0 = ty(north, z); y1 = ty(south, z) }
        // keine Kachel in dieser Stufe (offline, außerhalb geladener Gebiete): gröbere Stufe nehmen
        while (z > 9 && tile(z, (x0 + x1) / 2, (y0 + y1) / 2) == null) { z--; x0 = tx(west, z); x1 = tx(east, z); y0 = ty(north, z); y1 = ty(south, z) }
        if ((x1 - x0 + 1) * (y1 - y0 + 1) > 16) return null
        var step = when { z <= 9 -> 200; z == 10 -> 100; z == 11 -> 50; else -> 20 }
        while (true) {
            val feats = ArrayList<String>()
            var segs = 0
            for (ty in y0..y1) for (tx in x0..x1) {
                val g = tile(z, tx, ty) ?: continue
                var min = Float.MAX_VALUE; var max = -Float.MAX_VALUE
                for (v in g) { if (v < min) min = v; if (v > max) max = v }
                var level = Math.ceil(min / step.toDouble()).toInt() * step
                while (level <= max) {
                    val lv = level.toFloat(); val idx = level % (step * 5) == 0
                    val line = StringBuilder(); var n = 0
                    var j = 0
                    while (j < 255) {
                        var i = 0
                        while (i < 255) {
                            val i2 = minOf(i + 2, 255); val j2 = minOf(j + 2, 255)
                            val tl = g[j * 256 + i]; val tr = g[j * 256 + i2]; val br = g[j2 * 256 + i2]; val bl = g[j2 * 256 + i]
                            val c = (if (tl >= lv) 8 else 0) or (if (tr >= lv) 4 else 0) or (if (br >= lv) 2 else 0) or (if (bl >= lv) 1 else 0)
                            if (c != 0 && c != 15) {
                                fun lerp(a: Float, b: Float) = if (b == a) .5 else ((lv - a) / (b - a)).toDouble().coerceIn(0.0, 1.0)
                                val top = doubleArrayOf(i + 2 * lerp(tl, tr), j.toDouble()); val bottom = doubleArrayOf(i + 2 * lerp(bl, br), j2.toDouble())
                                val left = doubleArrayOf(i.toDouble(), j + 2 * lerp(tl, bl)); val right = doubleArrayOf(i2.toDouble(), j + 2 * lerp(tr, br))
                                val pairs = when (c) {
                                    1, 14 -> listOf(left to bottom); 2, 13 -> listOf(bottom to right); 3, 12 -> listOf(left to right); 4, 11 -> listOf(top to right)
                                    5 -> listOf(left to top, bottom to right); 6, 9 -> listOf(top to bottom); 7, 8 -> listOf(left to top); else -> listOf(top to right, left to bottom)
                                }
                                for ((p, q) in pairs) {
                                    if (n++ > 0) line.append(',')
                                    val ax = lonOf(tx + p[0] / 256, z); val ay = latOf(ty + p[1] / 256, z)
                                    line.append(String.format(java.util.Locale.US, "[[%.5f,%.5f],[%.5f,%.5f]]", ax, ay, lonOf(tx + q[0] / 256, z), latOf(ty + q[1] / 256, z)))
                                    if (idx && n % 60 == 1) feats += String.format(java.util.Locale.US, "{\"type\":\"Feature\",\"properties\":{\"ele\":\"%d\"},\"geometry\":{\"type\":\"Point\",\"coordinates\":[%.5f,%.5f]}}", level, ax, ay)
                                }
                                segs += pairs.size
                            }
                            i += 2
                        }
                        j += 2
                    }
                    if (n > 0) feats += "{\"type\":\"Feature\",\"properties\":{\"ele\":$level,\"idx\":${if (idx) 1 else 0}},\"geometry\":{\"type\":\"MultiLineString\",\"coordinates\":[$line]}}"
                    level += step
                }
            }
            if (segs > 90_000 && step < 400) { step *= 2; continue }
            return "{\"type\":\"FeatureCollection\",\"features\":[" + feats.joinToString(",") + "]}"
        }
    }
}

fun distKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
    val a = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
    return 6371.0 * 2 * Math.asin(Math.sqrt(a))
}

/** Radon-Wert (BfS) des Landkreises an einem Punkt – nur in Deutschland. */
object Radon {
    fun at(lat: Double, lon: Double): Pair<String, Int>? {
        val f = Static.file("radon")
        val feats = JSONObject(f.readText()).getJSONArray("features")
        for (i in 0 until feats.length()) {
            val ft = feats.getJSONObject(i)
            val g = ft.optJSONObject("geometry") ?: continue
            val c = g.getJSONArray("coordinates")
            val polys = if (g.getString("type") == "Polygon") listOf(c) else (0 until c.length()).map { c.getJSONArray(it) }
            for (poly in polys) {
                val rings = (0 until poly.length()).map { r -> val ring = poly.getJSONArray(r); DoubleArray(ring.length() * 2).also { a -> for (k in 0 until ring.length()) { val pt = ring.getJSONArray(k); a[2 * k] = pt.getDouble(0); a[2 * k + 1] = pt.getDouble(1) } } }
                val outer = rings[0]
                var x0 = 999.0; var x1 = -999.0; var y0 = 999.0; var y1 = -999.0
                var k = 0; while (k < outer.size) { x0 = minOf(x0, outer[k]); x1 = maxOf(x1, outer[k]); y0 = minOf(y0, outer[k + 1]); y1 = maxOf(y1, outer[k + 1]); k += 2 }
                if (lon < x0 || lon > x1 || lat < y0 || lat > y1) continue
                if (CountryGeo.inside(rings, lon, lat)) { val p = ft.getJSONObject("properties"); return p.optString("name") to p.optInt("bq") }
            }
        }
        return null
    }
}
