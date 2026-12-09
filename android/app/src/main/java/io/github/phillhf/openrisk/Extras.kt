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

    private fun inside(rings: List<DoubleArray>, x: Double, y: Double): Boolean {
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

    fun compute(events: Map<String, List<Ev>>, now: Long): List<Risk> {
        val raw = HashMap<String, Double>(); val counts = HashMap<String, Int>(); val top = HashMap<String, Int>()
        val seen = HashSet<String>()
        for (layer in sources) for (e in events[layer].orEmpty()) {
            val w = weight[e.sev] ?: continue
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
        val rows = events.filterKeys { it != "conflicts" }.flatMap { (layer, list) -> list.map { layer to it } }
            .filter { it.second.sev > 0 && (it.second.time <= 0 || now - it.second.time <= 86400) }
            .sortedWith(compareByDescending<Pair<String, Ev>> { it.second.sev }.thenByDescending { it.second.time }).take(45)
        for ((layer, e) in rows) {
            val where = CountryGeo.iso(e.lat, e.lon)?.let { CountryGeo.name(it) }
            sb.append("- [${sev[e.sev.coerceIn(0, 4)]}] ${label[layer] ?: layer}: ${e.title}").append(if (where != null) " ($where)" else "").append('\n')
        }
        val conflicts = events["conflicts"].orEmpty().filter { it.time <= 0 || now - it.time <= 2 * 86400 }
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
