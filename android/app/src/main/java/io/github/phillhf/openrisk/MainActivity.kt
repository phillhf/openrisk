package io.github.phillhf.openrisk

import androidx.lifecycle.lifecycleScope
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource

internal val Bg = Color(0xFF0B0F14)
internal val Panel = Color(0xFF131C26)
internal val PanelHi = Color(0xFF1A2633)
internal val Line = Color(0xFF263545)
internal val Muted = Color(0xFF93A4B8)
internal val Text1 = Color(0xFFE8EEF5)
internal val SevColor = mapOf(1 to Color(0xFF60A5FA), 2 to Color(0xFFFBBF24), 3 to Color(0xFFF97316), 4 to Color(0xFFEF4444))
internal val SevName = mapOf(1 to "Gering", 2 to "Mittel", 3 to "Hoch", 4 to "Extrem")

private const val STYLE = """{"version":8,"name":"openrisk",
"glyphs":"https://demotiles.maplibre.org/font/{fontstack}/{range}.pbf",
"sources":{"countries":{"type":"geojson","data":"asset://countries.geojson"}},
"layers":[{"id":"bg","type":"background","paint":{"background-color":"#0a141d"}},
{"id":"land","type":"fill","source":"countries","paint":{"fill-color":"#1a2733"}},
{"id":"border","type":"line","source":"countries","paint":{"line-color":"#3a5066","line-width":0.8}},
{"id":"names","type":"symbol","source":"countries","minzoom":2.6,"maxzoom":7,
 "layout":{"text-field":["get","name"],"text-font":["Open Sans Regular","Arial Unicode MS Regular"],"text-size":["interpolate",["linear"],["zoom"],3,10,6,14],"text-max-width":6},
 "paint":{"text-color":"#7f93a8","text-halo-color":"#0a141d","text-halo-width":1.2}}]}"""

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MapLibre.getInstance(this)
        // Testhilfe für die CI: Offline-Karte laden und alle Ebenen einschalten
        if (intent.hasExtra("zoom")) model.testCam = doubleArrayOf(intent.getFloatExtra("lat", 52.5f).toDouble(), intent.getFloatExtra("lon", 13.4f).toDouble(), intent.getFloatExtra("zoom", 9f).toDouble())
        // wartet, bis die Weltkarte da ist
        val land = intent.getStringExtra("land")
        if (land != null) lifecycleScope.launch {
            while (model.mapProgress >= 0) kotlinx.coroutines.delay(1000)
            if (land.startsWith("DE-")) model.toggleState(land) else model.addCountry(land)
        }
        if (intent.getBooleanExtra("all", false)) Catalog.layers.filter { it.render != Render.RASTER }.forEach { model.setVisible(it.id, true) }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Color(0xFF4C8DF6), onPrimary = Color.White, onSurface = Text1)) {
                Screen(model)
            }
        }
    }
}

internal fun ago(t: Long): String {
    if (t <= 0) return ""
    val s = System.currentTimeMillis() / 1000 - t
    return when {
        s < 90 -> "gerade eben"
        s < 3600 -> "vor ${s / 60} Min"
        s < 86400 -> "vor ${s / 3600} Std"
        else -> "vor ${s / 86400} Tg"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterSheet(model: AppModel, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Zeitraum & Stufe", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text("Gilt für Liste und Karte. Meldungen ohne Zeitangabe bleiben immer sichtbar.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Text("Nicht älter als", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (h in listOf(1, 6, 24, 48, 168, 0)) FilterChip(selected = model.hours == h, onClick = { model.setFilter(h, model.minSev) }, label = { Text(hoursLabel(h).replaceFirstChar { it.uppercase() }) })
            }
            Text("Mindeststufe", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((v, t) in listOf(1 to "Alle", 2 to "Mittel", 3 to "Hoch", 4 to "Extrem")) FilterChip(selected = model.minSev == v, onClick = { model.setFilter(model.hours, v) }, label = { Text(t) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BriefSheet(model: AppModel, close: () -> Unit) {
    val ready = Brief.configured(model.prefs)
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Lagebericht", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text("Ein KI-Dienst deiner Wahl fasst die aktuellen Meldungen zusammen. Es gehen nur Titel, Orte und Stufen der Meldungen hinaus – nichts von deinem Gerät.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            if (!ready) Text("Noch kein KI-Dienst eingerichtet: Einstellungen → KI-Lagebericht.", color = Color(0xFFFBBF24), fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp))
            else Button(onClick = { model.makeBrief() }, enabled = !model.briefBusy, modifier = Modifier.padding(top = 14.dp)) { Text(if (model.briefBusy) "Wird erstellt …" else if (model.briefText.isBlank()) "Lagebericht erstellen" else "Neu erstellen") }
            if (model.briefError.isNotBlank()) Text("Fehler: ${model.briefError}", color = Color(0xFFFBBF24), fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            if (model.briefText.isNotBlank()) {
                Text("Stand ${ago(model.briefTime)}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp))
                Text(model.briefText, fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 6.dp))
                Text("KI-Text aus den Meldungen – kann Fehler enthalten, bitte gegen die Quellen prüfen.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

internal fun fmtNum(v: Double?, unit: String = ""): String = if (v == null) "–" else when {
    v >= 1e12 -> "%.2f Bio.".format(v / 1e12); v >= 1e9 -> "%.1f Mrd.".format(v / 1e9); v >= 1e6 -> "%.1f Mio.".format(v / 1e6)
    v >= 1000 -> "%,.0f".format(v); else -> "%.1f".format(v)
} + unit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CountrySheet(model: AppModel, iso: String, close: () -> Unit) {
    var info by remember(iso) { mutableStateOf<CountryData.Info?>(null) }
    var failed by remember(iso) { mutableStateOf(false) }
    LaunchedEffect(iso) {
        try { info = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CountryData.load(iso) } } catch (e: Exception) { failed = true }
    }
    val rank = model.risk.indexOfFirst { it.iso == iso }
    val mine = remember(iso, model.events.values.toList()) { model.events.filterKeys { it in RiskIndex.sources }.flatMap { it.value }.filter { it.sev > 0 && CountryGeo.iso(it.lat, it.lon) == iso }
        .sortedWith(compareByDescending<Ev> { it.sev }.thenByDescending { it.time }).take(8) }
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(CountryGeo.name(iso), fontWeight = FontWeight.Bold, fontSize = 22.sp)
            if (rank >= 0) Text("Risiko-Index ${Math.round(model.risk[rank].score)} von 100 · Platz ${rank + 1} · ${model.risk[rank].events} Meldungen in 7 Tagen", color = Color(0xFFFB923C), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            else Text(if (model.visible["risk"] == true) "Keine Meldungen in den letzten 7 Tagen." else "Schalte die Ebene „Länder-Risiko“ ein, um den Risiko-Index zu sehen.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            val i = info
            if (i != null) {
                for ((k, v) in listOf("Hauptstadt" to i.capital, "Kontinent" to i.continent, "Einwohner" to (fmtNum(i.population) + if (i.populationYear > 0) " (${i.populationYear})" else ""),
                    "Fläche" to (if (i.area != null) "%,.0f km²".format(i.area) else "–"), "Wirtschaftsleistung" to (if (i.gdp != null) fmtNum(i.gdp) + " US-$" else "–"),
                    "BIP je Einwohner" to (if (i.gdpCapita != null) "%,.0f US-$".format(i.gdpCapita) else "–"), "Lebenserwartung" to (if (i.life != null) "%.1f Jahre".format(i.life) else "–"),
                    "Währung" to i.currency, "Sprachen" to i.languages, "Vorwahl" to i.phone, "Nachbarn" to i.neighbours.joinToString(", ")).filter { it.second.isNotBlank() && it.second != "–" }) {
                    Row(Modifier.padding(top = 8.dp)) {
                        Text(k, color = Muted, fontSize = 13.sp, modifier = Modifier.width(140.dp))
                        Text(v, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    }
                }
            } else if (failed) Text("Länderdaten konnten nicht geladen werden (Netz prüfen).", color = Color(0xFFFBBF24), fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
            else Text("Lade Länderdaten …", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
            if (mine.isNotEmpty()) {
                Text("MELDUNGEN", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
                for (e in mine) EventRow(e) { model.selected = e; close() }
            }
            Text("Daten: GeoNames, Weltbank (jeweils neuester veröffentlichter Wert)", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 14.dp))
        }
    }
}

@Composable
internal fun Chart(series: History.Series) {
    val pts = series.points
    if (pts.size < 2) { Text("Keine Verlaufsdaten vorhanden.", color = Muted, fontSize = 13.sp); return }
    val lo = pts.minOf { it.second }; val hi = pts.maxOf { it.second }
    val span = if (hi - lo < 0.001) 1.0 else hi - lo
    val t0 = pts.first().first; val t1 = pts.last().first
    val now = System.currentTimeMillis() / 1000
    val unit = series.unit
    Column {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(160.dp).padding(top = 6.dp)) {
            fun x(t: Long) = size.width * (t - t0).toFloat() / maxOf(1L, t1 - t0)
            fun y(v: Double) = size.height * (1f - ((v - lo) / span).toFloat())
            for (k in 0..3) drawLine(Line, androidx.compose.ui.geometry.Offset(0f, size.height * k / 3f), androidx.compose.ui.geometry.Offset(size.width, size.height * k / 3f), 1f)
            if (now in t0..t1) drawLine(Muted, androidx.compose.ui.geometry.Offset(x(now), 0f), androidx.compose.ui.geometry.Offset(x(now), size.height), 2f)
            val path = androidx.compose.ui.graphics.Path()
            pts.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
            drawPath(path, Color(0xFF4C8DF6), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val fmt = java.text.SimpleDateFormat("dd.MM. HH:mm", java.util.Locale.GERMANY)
            Text(fmt.format(java.util.Date(t0 * 1000)), color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text("%.2f–%.2f %s".format(lo, hi, unit), color = Muted, fontSize = 11.sp)
            Text(fmt.format(java.util.Date(t1 * 1000)), color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        Text("${series.title} · Quelle: ${series.source}" + if (t1 > now + 3600) " · senkrechte Linie = jetzt" else "", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistorySheet(e: Ev, close: () -> Unit) {
    var series by remember(e.id) { mutableStateOf<History.Series?>(null) }
    var failed by remember(e.id) { mutableStateOf(false) }
    LaunchedEffect(e.id) {
        try {
            series = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                when {
                    e.layer == "radiation" -> History.radiation(e.id.removePrefix("bfs:"))
                    e.layer == "stations" -> History.station(e.lat, e.lon)
                    else -> History.point(e.lat, e.lon)
                }
            }
        } catch (x: Exception) { failed = true }
    }
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(e.title, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(e.text, color = Muted, fontSize = 12.sp)
            val s = series
            if (s != null) Chart(s) else if (failed) Text("Verlauf konnte nicht geladen werden (Netz prüfen).", color = Color(0xFFFBBF24), fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
            else Text("Lade Verlauf …", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RewindSheet(model: AppModel, close: () -> Unit) {
    var value by remember { mutableStateOf(if (model.at == null) 0f else ((System.currentTimeMillis() / 1000 - model.at!!) / 3600f)) }
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Rückblick", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text("Zeigt die Lage zu einem früheren Zeitpunkt. Die App merkt sich Meldungen bis zu 14 Tage, auch wenn die Dienste sie nicht mehr liefern – ältere Zeitpunkte sind also erst nach einigen Tagen Nutzung gefüllt.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Text(if (value < 0.5f) "Jetzt" else if (value < 48) "vor %.0f Std".format(value) else "vor %.1f Tagen".format(value / 24), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp))
            androidx.compose.material3.Slider(value = value, onValueChange = { value = it }, valueRange = 0f..336f, onValueChangeFinished = { model.setBack(value.toDouble()) })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                for ((h, t) in listOf(0 to "Jetzt", 6 to "6 Std", 24 to "1 Tag", 72 to "3 Tage", 168 to "7 Tage")) FilterChip(selected = false, onClick = { value = h.toFloat(); model.setBack(h.toDouble()) }, label = { Text(t) })
            }
            Button(onClick = { model.play() }, modifier = Modifier.padding(top = 14.dp)) { Text(if (model.playing) "Zeitraffer anhalten" else "Zeitraffer: letzte 24 Stunden abspielen") }
            Text("Der Zeitraum (Chip „Zeitraum“) bestimmt, wie viele Stunden vor dem gewählten Zeitpunkt sichtbar sind (ohne Auswahl: 24).", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaceSheet(model: AppModel, at: DoubleArray, close: () -> Unit) {
    val name = model.placeName
    var weather by remember(at) { mutableStateOf<Pair<PointWeather.Now, List<PointWeather.Day>>?>(null) }
    var curve by remember(at) { mutableStateOf<History.Series?>(null) }
    var radon by remember(at) { mutableStateOf<Pair<String, Int>?>(null) }
    var failed by remember(at) { mutableStateOf(false) }
    val country = remember(at) { CountryGeo.at(at[0], at[1]) }
    LaunchedEffect(at) {
        val io = kotlinx.coroutines.Dispatchers.IO
        try { weather = kotlinx.coroutines.withContext(io) { PointWeather.load(at[0], at[1]) } } catch (e: Exception) { failed = true }
        try { curve = kotlinx.coroutines.withContext(io) { History.point(at[0], at[1]) } } catch (e: Exception) { }
        if (country?.iso == "DEU") try { radon = kotlinx.coroutines.withContext(io) { Radon.at(at[0], at[1]) } } catch (e: Exception) { }
    }
    fun nearest(layer: String, maxKm: Double) = model.events[layer].orEmpty().minByOrNull { distKm(at[0], at[1], it.lat, it.lon) }?.takeIf { distKm(at[0], at[1], it.lat, it.lon) <= maxKm }
    val data = model.events.values.toList()
    val station = remember(at, data) { nearest("stations", 80.0) }
    val rad = remember(at, data) { nearest("radiation", 60.0) }
    val near = remember(at, data) { Catalog.layers.filter { it.onList }.flatMap { l -> model.events[l.id].orEmpty().filter { !it.gone && it.sev >= 2 && distKm(at[0], at[1], it.lat, it.lon) <= 100 } }
        .sortedWith(compareByDescending<Ev> { it.sev }.thenByDescending { it.time }).take(6) }
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(name.ifBlank { "Ort auf der Karte" }, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text("%.3f, %.3f".format(at[0], at[1]) + (country?.let { " · ${it.name}" } ?: ""), color = Muted, fontSize = 12.sp)
            val w = weather
            if (w != null) {
                val (n, days) = w
                Text("%.1f °C".format(n.temp), fontSize = 36.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Text(PointWeather.codes[n.code] ?: "", fontSize = 15.sp)
                Text("gefühlt %.1f °C · Wind %.0f km/h (Böen %.0f) · %.0f %% Feuchte · %.0f hPa · %.1f mm/h".format(n.feels, n.wind, n.gust, n.humidity, n.pressure, n.rain), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                curve?.let { Chart(it) }
                Text("VORHERSAGE", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
                for (day in days) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(day.date.takeLast(5).split("-").reversed().joinToString("."), color = Muted, fontSize = 13.sp, modifier = Modifier.width(60.dp))
                    Text(PointWeather.codes[day.code] ?: "", fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("%.0f / %.0f °C · %.1f mm · Böen %.0f".format(day.max, day.min, day.rain, day.gust), fontSize = 12.sp, color = Muted)
                }
            } else if (failed) Text("Wetter konnte nicht geladen werden (Netz prüfen).", color = Color(0xFFFBBF24), fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
            else Text("Lade …", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
            if (station != null || rad != null || radon != null || near.isNotEmpty()) Text("IN DER NÄHE", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
            station?.let { Text("Wetterstation ${it.title} (%.0f km): ${it.text}".format(distKm(at[0], at[1], it.lat, it.lon)), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            rad?.let { Text("Strahlung ${it.title} (%.0f km): ${it.text}".format(distKm(at[0], at[1], it.lat, it.lon)), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            radon?.let { Text("Radon im Landkreis ${it.first}: ${it.second} Bq/m³ (Referenzwert 300)", fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            for (e in near) EventRow(e) { model.selected = e; close() }
            Text("Daten: Open-Meteo, DWD, BfS, OpenStreetMap-Kartenlabels", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 14.dp))
        }
    }
}

private val EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}"

internal fun layerIds(l: Layer): List<String> = when {
    l.render == Render.RASTER -> listOf("lyr-${l.id}")
    l.render == Render.TERRAIN -> listOf("lyr-terrain", "lyr-terrain-c", "lyr-terrain-l")
    l.id == "cables" -> listOf("lyr-cables", "lyr-cables-p")
    l.labelZoom > 0f && l.cluster -> listOf("lyr-${l.id}", "lyr-${l.id}-c", "lyr-${l.id}-n", "lyr-${l.id}-t")
    l.labelZoom > 0f -> listOf("lyr-${l.id}", "lyr-${l.id}-t")
    l.render == Render.FILL -> listOf("lyr-${l.id}", "lyr-${l.id}-o")
    l.cluster -> listOf("lyr-${l.id}", "lyr-${l.id}-c", "lyr-${l.id}-n")
    else -> listOf("lyr-${l.id}")
}

internal fun styleJson(ctx: android.content.Context, model: AppModel): String {
    val asset = org.json.JSONObject(ctx.assets.open("style-basemap.json").bufferedReader().use { it.readText() })
    val hasWorld = model.mapFile.exists()
    val regions = buildList {
        model.countries.forEach { if (model.countryFile(it).exists()) add(it to model.countryFile(it)) }
        model.states.forEach { if (model.stateFile(it).exists()) add(it to model.stateFile(it)) }
    }
    if (!hasWorld && regions.isEmpty()) return withDem(org.json.JSONObject(STYLE)).toString()
    val style = if (hasWorld) asset else org.json.JSONObject(STYLE).put("glyphs", asset.getString("glyphs")).put("sprite", asset.getString("sprite"))
    if (hasWorld) style.getJSONObject("sources").getJSONObject("basemap").put("url", "pmtiles://file://" + model.mapFile.absolutePath)
    val base = org.json.JSONObject(ctx.assets.open("style-basemap.json").bufferedReader().use { it.readText() }).getJSONArray("layers")
    for ((key, file) in regions) {
        // Gebiet in hoher Detailstufe: erst oberhalb der Weltkarte einblenden, Ebenen der Grundkarte kopieren
        val src = org.json.JSONObject().put("type", "vector").put("url", "pmtiles://file://" + file.absolutePath)
            .put("minzoom", if (hasWorld) 6 else 0).put("attribution", "© OpenStreetMap · Protomaps")
        style.getJSONObject("sources").put("region-$key", src)
        val layers = style.getJSONArray("layers")
        for (i in 0 until base.length()) {
            val l = org.json.JSONObject(base.getJSONObject(i).toString())
            if (l.getString("type") == "background") continue
            l.put("id", "$key-" + l.getString("id")).put("source", "region-$key")
            layers.put(l)
        }
    }
    return withDem(style).toString()
}

internal fun placeLabel(map: MapLibreMap, ll: LatLng): String {
    val pt = map.projection.toScreenLocation(ll)
    val box = android.graphics.RectF(pt.x - 40, pt.y - 40, pt.x + 40, pt.y + 40)
    val kinds = setOf("locality", "neighbourhood", "macrohood", "region", "county")
    for (f in map.queryRenderedFeatures(box)) {
        val p = f.properties() ?: continue
        if (p.has("name") && p.has("kind") && p.get("kind").asString in kinds) return p.get("name").asString
    }
    return ""
}

internal fun withDem(o: org.json.JSONObject): org.json.JSONObject {
    o.getJSONObject("sources").put("src-dem", org.json.JSONObject().put("type", "raster-dem").put("tiles", org.json.JSONArray().put("http://127.0.0.1:${Dem.port}/{z}/{x}/{y}.png"))
        .put("tileSize", 256).put("maxzoom", Dem.MAX_Z).put("encoding", "terrarium"))
    return o
}

internal fun nuclearColor(): Expression = Expression.match(Expression.get("status"), Expression.color(android.graphics.Color.parseColor("#475569")),
    Expression.stop("operational", Expression.color(android.graphics.Color.parseColor("#facc15"))), Expression.stop("suspended", Expression.color(android.graphics.Color.parseColor("#60a5fa"))),
    Expression.stop("construction", Expression.color(android.graphics.Color.parseColor("#fb923c"))), Expression.stop("planned", Expression.color(android.graphics.Color.parseColor("#c084fc"))),
    Expression.stop("shutdown", Expression.color(android.graphics.Color.parseColor("#64748b"))))

internal fun riskFill(list: List<Risk>): Expression {
    val clear = Expression.color(android.graphics.Color.TRANSPARENT)
    val stops = list.filter { it.score >= 3 }.map { Expression.stop(it.iso, Expression.color(RiskIndex.color(it.score))) }
    return if (stops.isEmpty()) clear else Expression.match(Expression.get("iso"), clear, *stops.toTypedArray())
}

internal fun arrowBitmap(): android.graphics.Bitmap {
    val b = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    val path = android.graphics.Path().apply { moveTo(24f, 4f); lineTo(38f, 40f); lineTo(24f, 32f); lineTo(10f, 40f); close() }
    c.drawPath(path, p)
    return b
}

internal fun addOverlays(style: Style) {
    fun cl(v: Int) = String.format("#%06X", 0xFFFFFF and v)
    val order = listOf(Render.RASTER, Render.FILL, Render.LINE, Render.CIRCLE, Render.ARROW)
    style.addImage("arrow", arrowBitmap(), true)
    for (r in order) for (l in Catalog.layers.filter { it.render == r }) {
        val hex = cl(l.color)
        when (r) {
            Render.TERRAIN -> {}
            Render.RASTER -> {
                style.addSource(RasterSource("src-${l.id}", TileSet("2.2.0", l.rasterUrl!!), 256))
                style.addLayer(RasterLayer("lyr-${l.id}", "src-${l.id}").withProperties(PropertyFactory.rasterOpacity(0.55f)))
            }
            Render.FILL -> {
                style.addSource(if (l.id == "risk") GeoJsonSource("src-risk", java.net.URI("asset://countries.geojson")) else GeoJsonSource("src-${l.id}", EMPTY))
                val fill = when {
                    l.id == "radon" -> Expression.step(Expression.toNumber(Expression.get("bq")), Expression.color(android.graphics.Color.parseColor("#4ade80")),
                        Expression.stop(100, Expression.color(android.graphics.Color.parseColor("#fde047"))), Expression.stop(300, Expression.color(android.graphics.Color.parseColor("#ef4444"))))
                    l.colorProp != null -> Expression.toColor(Expression.get(l.colorProp!!))
                    l.id == "risk" -> riskFill(emptyList())
                    else -> Expression.color(l.color)
                }
                style.addLayer(FillLayer("lyr-${l.id}", "src-${l.id}").withProperties(PropertyFactory.fillColor(fill), PropertyFactory.fillOpacity(if (l.id == "risk") 0.5f else 0.38f)))
                style.addLayer(LineLayer("lyr-${l.id}-o", "src-${l.id}").withProperties(PropertyFactory.lineColor(if (l.colorProp != null) Expression.toColor(Expression.get(l.colorProp!!)) else Expression.color(l.color)),
                    PropertyFactory.lineWidth(if (l.id == "radon") Expression.literal(0.2f) else Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(4, 0.2f), Expression.stop(9, 1f))), PropertyFactory.lineOpacity(0.8f)))
            }
            Render.LINE -> {
                style.addSource(GeoJsonSource("src-${l.id}", EMPTY))
                val line = LineLayer("lyr-${l.id}", "src-${l.id}").withProperties(PropertyFactory.lineColor(l.color), PropertyFactory.lineWidth(1.4f), PropertyFactory.lineOpacity(0.85f))
                if (l.id == "cables") {
                    line.setFilter(Expression.not(Expression.toBool(Expression.get("planned"))))
                    style.addLayer(LineLayer("lyr-cables-p", "src-cables").withFilter(Expression.toBool(Expression.get("planned"))).withProperties(
                        PropertyFactory.lineColor("#c084fc"), PropertyFactory.lineWidth(1.2f), PropertyFactory.lineOpacity(0.8f), PropertyFactory.lineDasharray(arrayOf(2f, 2f))))
                }
                style.addLayer(line)
            }
            Render.CIRCLE -> {
                style.addSource(if (l.cluster) GeoJsonSource("src-${l.id}", EMPTY, GeoJsonOptions().withCluster(true).withClusterMaxZoom(8).withClusterRadius(70)) else GeoJsonSource("src-${l.id}", EMPTY))
                fun bySev(f: Float) = Expression.interpolate(Expression.linear(), Expression.get("sev"), Expression.stop(1, f * if (l.small) 3f else 5f), Expression.stop(4, f * if (l.small) 6f else 10f))
                val radius = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(3, bySev(0.65f)), Expression.stop(8, bySev(1f)))
                val dot = CircleLayer("lyr-${l.id}", "src-${l.id}").withProperties(PropertyFactory.circleColor(if (l.id == "nuclear") nuclearColor() else Expression.color(l.color)), PropertyFactory.circleOpacity(0.9f),
                    PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(if (l.small) 0f else 1f), PropertyFactory.circleRadius(radius))
                if (l.cluster) {
                    dot.setFilter(Expression.not(Expression.has("point_count")))
                    style.addLayer(CircleLayer("lyr-${l.id}-c", "src-${l.id}").withFilter(Expression.has("point_count")).withProperties(
                        PropertyFactory.circleColor(l.color), PropertyFactory.circleOpacity(0.8f), PropertyFactory.circleStrokeColor("#0b0f14"), PropertyFactory.circleStrokeWidth(1f),
                        PropertyFactory.circleRadius(Expression.step(Expression.get("point_count"), Expression.literal(10), Expression.stop(100, 13), Expression.stop(1000, 17)))))
                    style.addLayer(SymbolLayer("lyr-${l.id}-n", "src-${l.id}").withFilter(Expression.has("point_count")).withProperties(
                        PropertyFactory.textField(Expression.toString(Expression.get("point_count"))), PropertyFactory.textFont(arrayOf("Noto Sans Medium")),
                        PropertyFactory.textSize(11f), PropertyFactory.textColor("#0b0f14"), PropertyFactory.textAllowOverlap(true)))
                }
                style.addLayer(dot)
                if (l.labelZoom > 0f) style.addLayer(SymbolLayer("lyr-${l.id}-t", "src-${l.id}").withFilter(Expression.all(Expression.has("lbl"), Expression.not(Expression.has("point_count")))).withProperties(
                    PropertyFactory.textField(Expression.get("lbl")), PropertyFactory.textFont(arrayOf("Noto Sans Medium")), PropertyFactory.textSize(11f), PropertyFactory.textColor("#ffffff"),
                    PropertyFactory.textHaloColor("#0a141d"), PropertyFactory.textHaloWidth(1.4f), PropertyFactory.textOffset(arrayOf(0f, -1.1f)), PropertyFactory.textOptional(true)).also { it.minZoom = l.labelZoom })
            }
            Render.ARROW -> {
                style.addSource(GeoJsonSource("src-${l.id}", EMPTY))
                style.addLayer(SymbolLayer("lyr-${l.id}", "src-${l.id}").withProperties(PropertyFactory.iconImage("arrow"), PropertyFactory.iconRotate(Expression.get("rot")),
                    PropertyFactory.iconColor(hex), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconRotationAlignment("map"),
                    PropertyFactory.iconSize(Expression.interpolate(Expression.linear(), Expression.get("spd"), Expression.stop(0, 0.45f), Expression.stop(60, 1.1f)))))
            }
        }
    }
    // Gelände: Schummerung unter den Beschriftungen, Höhenlinien oben
    val firstSymbol = style.layers.firstOrNull { it is SymbolLayer }?.id
    val hill = org.maplibre.android.style.layers.HillshadeLayer("lyr-terrain", "src-dem").withProperties(PropertyFactory.hillshadeExaggeration(0.45f),
        PropertyFactory.hillshadeAccentColor(android.graphics.Color.parseColor("#111111")))
    if (firstSymbol != null) style.addLayerBelow(hill, firstSymbol) else style.addLayer(hill)
    style.addSource(GeoJsonSource("src-contours", EMPTY))
    style.addLayer(LineLayer("lyr-terrain-c", "src-contours").withFilter(Expression.eq(Expression.geometryType(), Expression.literal("MultiLineString"))).withProperties(
        PropertyFactory.lineColor("#c9b48a"), PropertyFactory.lineOpacity(0.55f), PropertyFactory.lineWidth(Expression.match(Expression.get("idx"), Expression.literal(0.5f), Expression.stop(1, 1.1f)))).also { it.minZoom = 9f })
    style.addLayer(SymbolLayer("lyr-terrain-l", "src-contours").withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point"))).withProperties(
        PropertyFactory.textField(Expression.get("ele")), PropertyFactory.textFont(arrayOf("Noto Sans Medium")), PropertyFactory.textSize(10f), PropertyFactory.textColor("#d9c79c"),
        PropertyFactory.textHaloColor("#0a141d"), PropertyFactory.textHaloWidth(1.2f)).also { it.minZoom = 11f })
    style.addSource(GeoJsonSource("src-track", EMPTY))
    style.addLayer(LineLayer("lyr-track", "src-track").withProperties(PropertyFactory.lineColor("#ffffff"), PropertyFactory.lineWidth(2.2f), PropertyFactory.lineOpacity(0.9f), PropertyFactory.lineDasharray(arrayOf(2f, 1.5f))))
    style.addSource(GeoJsonSource("src-sel", EMPTY))
    style.addLayer(CircleLayer("lyr-sel", "src-sel").withProperties(PropertyFactory.circleColor("#00000000"), PropertyFactory.circleStrokeColor("#ffffff"),
        PropertyFactory.circleStrokeWidth(2.5f), PropertyFactory.circleRadius(17f)))
}

@Composable
internal fun MapPane(model: AppModel, onMap: (MapLibreMap) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { MapView(ctx) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, ev ->
            when (ev) {
                Lifecycle.Event.ON_CREATE -> view.onCreate(null)
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                Lifecycle.Event.ON_DESTROY -> view.onDestroy()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    var ready by remember { mutableStateOf<MapLibreMap?>(null) }
    var styled by remember { mutableIntStateOf(0) }
    var first by remember { mutableStateOf(true) }
    val loaded = remember { mutableMapOf<String, Int>() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val contourUpdate = remember { arrayOfNulls<() -> Unit>(1) }
    val bottom = with(androidx.compose.ui.platform.LocalDensity.current) { (PEEK + 36.dp).roundToPx() }
    LaunchedEffect(view, model.mapVersion) {
        view.getMapAsync { map ->
            if (first) {
                first = false
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isAttributionEnabled = true
                map.uiSettings.setLogoEnabled(false)
                map.uiSettings.setAttributionMargins(16, 0, 0, bottom)
                map.cameraPosition = model.testCam?.let { CameraPosition.Builder().target(LatLng(it[0], it[1])).zoom(it[2]).build() } ?: CameraPosition.Builder().target(LatLng(48.0, 12.0)).zoom(3.4).build()
                map.setMinZoomPreference(1.5)
                map.addOnMapClickListener { ll ->
                    val pt = map.projection.toScreenLocation(ll)
                    val box = android.graphics.RectF(pt.x - 28, pt.y - 28, pt.x + 28, pt.y + 28)
                    for (l in Catalog.layers.reversed()) {
                        if (l.render == Render.RASTER || l.render == Render.ARROW && false || model.visible[l.id] != true) continue
                        val hit = map.queryRenderedFeatures(box, *layerIds(l).toTypedArray()).firstOrNull() ?: continue
                        val props = try { org.json.JSONObject(hit.properties().toString()) } catch (e: Exception) { org.json.JSONObject() }
                        if (props.has("point_count")) {
                            map.animateCamera(CameraUpdateFactory.newLatLngZoom(ll, map.cameraPosition.zoom + 2.5), 450)
                            return@addOnMapClickListener true
                        }
                        val (title, text, sev) = l.describe(props)
                        val g = hit.geometry()
                        val lat = if (g is org.maplibre.geojson.Point) g.latitude() else ll.latitude
                        val lon = if (g is org.maplibre.geojson.Point) g.longitude() else ll.longitude
                        model.selected = Ev(props.optString("id").ifBlank { "sel" }, l.id, title.ifBlank { l.label }, text, lat, lon, sev, props.optLong("tm"), props.optString("s").ifBlank { l.label }, props.optString("u"))
                        return@addOnMapClickListener true
                    }
                    if (model.selected != null) { model.selected = null; return@addOnMapClickListener true }
                    if (map.cameraPosition.zoom >= 8.0) { model.placeName = placeLabel(map, ll); model.weatherAt = doubleArrayOf(ll.latitude, ll.longitude); return@addOnMapClickListener true }
                    val c = CountryGeo.at(ll.latitude, ll.longitude)
                    if (c != null) { model.countryIso = c.iso; return@addOnMapClickListener true }
                    false
                }
                var contourJob: kotlinx.coroutines.Job? = null
                val update: () -> Unit = {
                    if (model.visible["terrain"] == true) {
                        val z = map.cameraPosition.zoom; val b = map.projection.visibleRegion.latLngBounds
                        contourJob?.cancel()
                        contourJob = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val json = try { Contours.build(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast, z) } catch (e: Exception) { null }
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { map.getStyle { st -> st.getSourceAs<GeoJsonSource>("src-contours")?.setGeoJson(json ?: EMPTY) } }
                        }
                    }
                }
                contourUpdate[0] = update
                map.addOnCameraIdleListener { update() }
                map.addOnMapLongClickListener { ll -> model.placeName = placeLabel(map, ll); model.weatherAt = doubleArrayOf(ll.latitude, ll.longitude); true }
                onMap(map)
            }
            // nur nach einem Kartenwechsel verwerfen – beim Start bleibt der Kachelspeicher erhalten
            if (styled > 0) org.maplibre.android.offline.OfflineManager.getInstance(ctx).clearAmbientCache(object : org.maplibre.android.offline.OfflineManager.FileSourceCallback {
                override fun onSuccess() {}
                override fun onError(message: String) {}
            })
            scope.launch {
                val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { styleJson(ctx, model) }
                map.setStyle(Style.Builder().fromJson(json)) { style ->
                    addOverlays(style)
                    loaded.clear()
                    ready = map
                    styled++
                }
            }
        }
    }
    // Daten, Filter, Auswahl in die Karte schreiben – jeweils nur, wenn sich genau das ändert
    ready?.let { map ->
        val sel = model.selected
        val snapshot = Catalog.layers.associate { it.id to model.rev[it.id] }
        val vis = Catalog.layers.associate { it.id to (model.visible[it.id] == true) }
        LaunchedEffect(snapshot, vis, styled) {
            map.getStyle { style ->
                for (l in Catalog.layers) {
                    // ausgeschaltete Ebenen werden gar nicht erst in die Karte geladen (spart Speicher und Rechenzeit)
                    if (l.fetch != null && vis[l.id] == true && snapshot[l.id] != null && loaded[l.id] != snapshot[l.id]) {
                        style.getSourceAs<GeoJsonSource>("src-${l.id}")?.setUri(java.net.URI("file://" + model.file(l.id).absolutePath))
                        loaded[l.id] = snapshot[l.id]!!
                    }
                    for (id in layerIds(l)) style.getLayer(id)?.setProperties(PropertyFactory.visibility(if (vis[l.id] == true) "visible" else "none"))
                }
            }
        }
        LaunchedEffect(styled, model.hours, model.minSev, model.at) {
            map.getStyle { style ->
                val back = model.at
                val cutoff = if (model.hours > 0) System.currentTimeMillis() / 1000 - model.hours * 3600L else 0L
                val tm = Expression.coalesce(Expression.toNumber(Expression.get("tm")), Expression.literal(0))
                val sevOk = Expression.gte(Expression.coalesce(Expression.toNumber(Expression.get("sev")), Expression.literal(0)), Expression.literal(model.minSev))
                val timeOk = if (back == null) Expression.any(Expression.eq(tm, Expression.literal(0)), Expression.gte(tm, Expression.literal(cutoff)))
                    else { val win = (if (model.hours > 0) model.hours else 24) * 3600L; Expression.all(Expression.gt(tm, Expression.literal(back - win)), Expression.lte(tm, Expression.literal(back))) }
                val goneOk = if (back == null) Expression.eq(Expression.coalesce(Expression.toNumber(Expression.get("gone")), Expression.literal(0)), Expression.literal(0)) else Expression.literal(true)
                val filt = Expression.all(sevOk, timeOk, goneOk)
                for (l in Catalog.layers.filter { it.onList }) for (id in layerIds(l)) when (val ly = style.getLayer(id)) {
                    is CircleLayer -> ly.setFilter(filt); is FillLayer -> ly.setFilter(filt); is LineLayer -> ly.setFilter(filt); else -> {}
                }
            }
        }
        LaunchedEffect(styled, model.riskRev) {
            map.getStyle { style -> (style.getLayer("lyr-risk") as? FillLayer)?.setProperties(PropertyFactory.fillColor(riskFill(model.risk))) }
        }
        LaunchedEffect(sel, styled) {
            map.getStyle { style ->
                style.getSourceAs<GeoJsonSource>("src-sel")?.setGeoJson(if (sel == null) EMPTY else collection(listOf(sel)))
                style.getSourceAs<GeoJsonSource>("src-track")?.setGeoJson(if (sel != null && (sel.layer == "aircraft" || sel.layer == "ships")) Tracks.geojson(sel.id) else EMPTY)
            }
        }
        LaunchedEffect(vis["terrain"], styled) { contourUpdate[0]?.invoke() }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
}

@Composable
internal fun rememberLocate(model: AppModel): () -> Unit {
    val ctx = LocalContext.current
    fun go() {
        val lm = ctx.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
        fun show(l: android.location.Location) {
            model.selected = Ev("me", "me", "Mein Standort", "%.4f, %.4f".format(l.latitude, l.longitude), l.latitude, l.longitude, 1, l.time / 1000, "GPS/Netz")
        }
        val best = try { lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time } } catch (e: SecurityException) { null }
        if (best != null) { show(best); return }
        if (Build.VERSION.SDK_INT >= 30) try {
            val p = lm.getProviders(true).firstOrNull() ?: return
            lm.getCurrentLocation(p, null, ContextCompat.getMainExecutor(ctx)) { l -> if (l != null) show(l) }
        } catch (e: SecurityException) { }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() }
    return {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) go()
        else ask.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchSheet(model: AppModel, close: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<PlaceSearch.Hit>>(emptyList()) }
    var have by remember { mutableStateOf(PlaceSearch.ready()) }
    var progress by remember { mutableStateOf(-1f) }
    var error by remember { mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text("Suchen", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.OutlinedTextField(value = text, onValueChange = { text = it; hits = if (have && it.length >= 2) PlaceSearch.search(it) else emptyList() },
                modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Ort, Land, Flugzeug, Schiff …") })
            val cars = if (text.length >= 2) (model.events["aircraft"].orEmpty() + model.events["ships"].orEmpty()).filter {
                it.title.contains(text, true) || it.text.contains(text, true) || it.id.contains(text, true) }.take(8) else emptyList()
            if (!have) {
                Text("Für die Ortssuche lädt die App einmalig das Ortsverzeichnis (17 MB, danach ohne Netz). Fahrzeuge (Militärflugzeuge, Schiffe) findest du schon jetzt, wenn die Ebene an ist.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(10.dp))
                if (progress >= 0) androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                else Button(onClick = {
                    progress = 0f; error = ""
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        try {
                            PlaceSearch.download { d, t -> if (t > 0) progress = d.toFloat() / t }
                            have = true
                        } catch (e: Exception) { error = e.message ?: "Fehler" }
                        progress = -1f
                    }
                }) { Text("Ortsverzeichnis laden") }
                if (error.isNotBlank()) Text("Fehler: $error", color = Color(0xFFFBBF24), fontSize = 12.sp)
            }
            LazyColumn(Modifier.fillMaxWidth().height(320.dp).padding(top = 8.dp)) {
                items(cars, key = { "car-" + it.id }) { e ->
                    Column(Modifier.fillMaxWidth().clickable { model.selected = e; close() }.padding(vertical = 10.dp)) {
                        Text(e.title, fontSize = 16.sp)
                        Text((if (e.layer == "ships") "Schiff · " else "Flugzeug · ") + e.text, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    HorizontalDivider(color = Line)
                }
                items(hits, key = { it.id }) { h ->
                    Column(Modifier.fillMaxWidth().clickable {
                        model.selected = Ev("place", "place", h.name, listOf(h.kind, h.region, h.country).filter { it.isNotBlank() }.joinToString(" · ") + if (h.population > 0) " · ${"%,d".format(h.population)} Einw." else "",
                            h.lat, h.lon, 1, 0, "Ortsverzeichnis (GeoNames)")
                        close()
                    }.padding(vertical = 10.dp)) {
                        Text(h.name, fontSize = 16.sp)
                        Text(listOf(h.kind, h.region, h.country).filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 12.sp)
                    }
                    HorizontalDivider(color = Line)
                }
            }
        }
    }
}
