package io.github.phillhf.openrisk

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Ein Ereignis auf der Karte. sev: 1 gering … 4 kritisch. */
data class Ev(
    val id: String, val layer: String, val title: String, val text: String,
    val lat: Double, val lon: Double, val sev: Int, val time: Long, val source: String, val url: String = "",
) {
    fun toJson() = JSONObject().put("id", id).put("layer", layer).put("title", title).put("text", text)
        .put("lat", lat).put("lon", lon).put("sev", sev).put("time", time).put("source", source).put("url", url)

    companion object {
        fun from(o: JSONObject) = Ev(o.getString("id"), o.getString("layer"), o.getString("title"), o.optString("text"),
            o.getDouble("lat"), o.getDouble("lon"), o.getInt("sev"), o.optLong("time"), o.optString("source"), o.optString("url"))
    }
}

/** Eine Ebene der Karte samt Abruf. */
class Layer(val id: String, val label: String, val color: Int, val onList: Boolean, val fetch: () -> List<Ev>)

object Http {
    fun get(url: String, timeoutMs: Int = 45_000): String {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 20_000
                c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", "OpenRisk-Android (github.com/phillhf/openrisk)")
                c.setRequestProperty("Accept", "application/json, text/plain, */*")
                try {
                    if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
                    return c.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                last = e
                if (attempt < 2) Thread.sleep(2_000L * (attempt + 1))
            }
        }
        throw last ?: IllegalStateException("unbekannter Fehler")
    }
}

private fun utc(text: String?): Long = try {
    if (text == null) 0 else if (text.endsWith("Z") || text.contains("+")) Instant.parse(text).epochSecond
    else LocalDateTime.parse(text).toEpochSecond(ZoneOffset.UTC)
} catch (e: Exception) { 0 }

object Sources {
    const val QUAKES = "quakes"
    const val GDACS = "gdacs"
    const val EONET = "eonet"
    const val NINA = "nina"
    const val RADIATION = "radiation"
    const val FIRES = "fires"

    val layers = listOf(
        Layer(QUAKES, "Erdbeben", 0xFFF59E0B.toInt(), true, ::quakes),
        Layer(GDACS, "Katastrophen", 0xFFEF4444.toInt(), true, ::gdacs),
        Layer(EONET, "Naturereignisse", 0xFF22C55E.toInt(), true, ::eonet),
        Layer(NINA, "Warnungen Deutschland", 0xFFF97316.toInt(), true, ::nina),
        Layer(RADIATION, "Strahlung (Safecast)", 0xFFA855F7.toInt(), false, ::radiation),
        Layer(FIRES, "Brände (NASA)", 0xFFFB7185.toInt(), false, ::fires),
    )

    fun quakes(): List<Ev> {
        val j = JSONObject(Http.get("https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/4.5_week.geojson"))
        val a = j.getJSONArray("features")
        return (0 until a.length()).map { a.getJSONObject(it) }.map { f ->
            val p = f.getJSONObject("properties")
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val mag = p.optDouble("mag", 0.0)
            Ev("usgs:" + f.getString("id"), QUAKES, "Erdbeben M%.1f".format(mag), p.optString("place"), c.getDouble(1), c.getDouble(0),
                if (mag >= 7) 4 else if (mag >= 6) 3 else if (mag >= 5) 2 else 1, p.optLong("time") / 1000, "USGS", p.optString("url"))
        }
    }

    fun gdacs(): List<Ev> {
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
                out[id] = Ev(id, GDACS, "$type: $name", listOf(p.optString("country"), p.optJSONObject("severitydata")?.optString("severitytext") ?: "")
                    .filter { it.isNotBlank() }.joinToString(" · "), c.getDouble(1), c.getDouble(0), sev,
                    utc(p.optString("fromdate")), "GDACS", p.optJSONObject("url")?.optString("report") ?: "")
            }
        }
        return out.values.toList()
    }

    fun eonet(): List<Ev> {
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
            out += Ev("eonet:" + ev.getString("id"), EONET, labels[cat] + ": " + ev.getString("title"), "", c.getDouble(1), c.getDouble(0),
                if (cat == "volcanoes" || cat == "severeStorms") 2 else 1, utc(last.optString("date")), "NASA EONET",
                ev.optJSONArray("sources")?.optJSONObject(0)?.optString("url") ?: "")
        }
        return out
    }

    fun nina(): List<Ev> {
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
                out += Ev("nina:$id", NINA, title, "", lat, lon, sev, utc(e.optString("startDate")), provider.uppercase(), "https://warnung.bund.de/meldungen")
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

    private val cpm = mapOf("lnd_7318u" to 334.0, "lnd_7318c" to 334.0, "lnd_7317" to 334.0, "lnd_712u" to 123.0, "lnd_7128ec" to 108.0)

    fun radiation(): List<Ev> {
        val a = JSONArray(Http.get("https://tt.safecast.org/devices", 90_000))
        val now = System.currentTimeMillis() / 1000
        val out = mutableListOf<Ev>()
        for (i in 0 until a.length()) {
            val d = a.getJSONObject(i)
            if (d.isNull("loc_lat") || d.isNull("loc_lon") || d.optBoolean("dev_test") || !d.has("when_captured")) continue
            val t = utc(d.optString("when_captured"))
            if (now - t > 48 * 3600) continue
            val key = cpm.keys.firstOrNull { d.optDouble(it, 0.0) > 0 } ?: continue
            val usv = d.getDouble(key) / cpm.getValue(key)
            out += Ev("sc:" + d.optString("device"), RADIATION, "%.2f µSv/h".format(usv), d.optString("loc_name").ifBlank { "Safecast-Gerät" },
                d.getDouble("loc_lat"), d.getDouble("loc_lon"), if (usv >= 1) 3 else if (usv >= 0.3) 2 else 1, t, "Safecast", "https://map.safecast.org/")
        }
        return out
    }

    fun fires(): List<Ev> {
        val out = mutableListOf<Ev>()
        val lines = Http.get("https://firms.modaps.eosdis.nasa.gov/data/active_fire/noaa-20-viirs-c2/csv/J1_VIIRS_C2_Global_24h.csv", 120_000).lineSequence()
        val it = lines.iterator()
        if (!it.hasNext()) return out
        val head = it.next().split(",")
        val iLat = head.indexOf("latitude"); val iLon = head.indexOf("longitude"); val iConf = head.indexOf("confidence"); val iFrp = head.indexOf("frp")
        while (it.hasNext()) {
            val c = it.next().split(",")
            if (c.size <= maxOf(iLat, iLon, iConf, iFrp) || !c[iConf].startsWith("h")) continue
            val frp = c[iFrp].toDoubleOrNull() ?: 0.0
            out += Ev("fire:${out.size}", FIRES, "Brandherd", "%.0f MW".format(frp), c[iLat].toDouble(), c[iLon].toDouble(), if (frp >= 100) 3 else if (frp >= 30) 2 else 1, 0, "NASA FIRMS", "https://firms.modaps.eosdis.nasa.gov/map/")
        }
        return out
    }
}
