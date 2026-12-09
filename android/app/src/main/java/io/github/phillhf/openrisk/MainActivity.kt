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

private val Bg = Color(0xFF0B0F14)
private val Panel = Color(0xFF131C26)
private val PanelHi = Color(0xFF1A2633)
private val Line = Color(0xFF263545)
private val Muted = Color(0xFF93A4B8)
private val Text1 = Color(0xFFE8EEF5)
private val SevColor = mapOf(1 to Color(0xFF60A5FA), 2 to Color(0xFFFBBF24), 3 to Color(0xFFF97316), 4 to Color(0xFFEF4444))
private val SevName = mapOf(1 to "Gering", 2 to "Mittel", 3 to "Hoch", 4 to "Extrem")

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
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Color(0xFF4C8DF6), onSurface = Text1)) {
                Screen(model)
            }
        }
    }
}

private fun ago(t: Long): String {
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
private fun Screen(model: AppModel) {
    // Bildschirm bleibt an, solange eine Karte lädt
    androidx.compose.ui.platform.LocalView.current.keepScreenOn = model.mapProgress >= 0
    val ctx = LocalContext.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var settings by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    val locate = rememberLocate(model)
    val sheet = rememberBottomSheetScaffoldState()
    val list = Catalog.layers.filter { it.onList && model.visible[it.id] == true }
        .flatMap { model.events[it.id].orEmpty() }.filter { model.passes(it) }.sortedWith(compareByDescending<Ev> { it.sev }.thenByDescending { it.time })
    val total = Catalog.layers.filter { it.onList }.sumOf { l -> model.events[l.id].orEmpty().count { !it.gone } }
    val newest = model.status.values.maxOfOrNull { it.time } ?: 0L
    val done = model.status.values.count { it.state == "ok" || it.state == "error" }

    LaunchedEffect(model.selected) {
        val e = model.selected ?: return@LaunchedEffect
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(e.lat, e.lon), if (e.layer == "place") 9.0 else if (e.layer == "me") 8.0 else maxOf(map!!.cameraPosition.zoom, 5.0)), 600)
    }

    BottomSheetScaffold(
        scaffoldState = sheet, sheetPeekHeight = 196.dp, containerColor = Bg,
        sheetContainerColor = Panel, sheetContentColor = Text1, sheetShadowElevation = 16.dp,
        sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        sheetContent = {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${list.size} Ereignisse", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    for (s in 1..4) {
                        Box(Modifier.padding(start = 10.dp).size(9.dp).clip(CircleShape).background(SevColor.getValue(s)))
                        Text(SevName.getValue(s), color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 3.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = Line)
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(list, key = { it.id }) { e -> EventRow(e) { model.selected = e } }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
            MapPane(model) { map = it }
            Column(Modifier.statusBarsPadding().padding(top = 10.dp)) {
                Surface(Modifier.padding(horizontal = 12.dp).fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                    color = Panel.copy(alpha = .96f), border = BorderStroke(1.dp, Line), shadowElevation = 6.dp) {
                    Row(Modifier.padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("OpenRisk", fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
                            Text(if (model.refreshing) "Aktualisiere … $done von ${Catalog.layers.count { model.visible[it.id] == true && it.fetch != null }}"
                                else if (newest > 0) "Stand ${ago(newest)} · $total Meldungen" else "noch keine Daten",
                                color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val angle by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f,
                            infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "a")
                        IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, "Ort suchen", tint = Text1) }
                        IconButton(onClick = locate) { Icon(Icons.Default.LocationOn, "Mein Standort", tint = Text1) }
                        IconButton(onClick = { model.refresh() }) {
                            Icon(Icons.Default.Refresh, "Aktualisieren", tint = Text1, modifier = if (model.refreshing) Modifier.rotate(angle) else Modifier)
                        }
                        IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, "Einstellungen", tint = Text1) }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(Modifier.clip(RoundedCornerShape(18.dp)).clickable { layersOpen = true }, shape = RoundedCornerShape(18.dp), color = Color(0xFF1E3A5F),
                        border = BorderStroke(1.dp, Color(0xFF4C8DF6)), shadowElevation = 3.dp) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.List, "Ebenen", tint = Text1, modifier = Modifier.size(16.dp))
                            Text("  Ebenen ${Catalog.layers.count { model.visible[it.id] == true }}", fontSize = 13.sp)
                        }
                    }
                    ActionChip(if (model.hours > 0 || model.minSev > 1) "Filter: ${hoursLabel(model.hours)}${if (model.minSev > 1) " · ab ${SevName[model.minSev]}" else ""}" else "Zeitraum", model.hours > 0 || model.minSev > 1) { filterOpen = true }
                    ActionChip(if (model.at != null) "Rückblick: ${ago(model.at!!)}" else "Rückblick", model.at != null) { model.rewindOpen = true }
                    ActionChip("Lagebericht", false) { model.briefOpen = true }
                    for (l in Catalog.layers.filter { it.group == Catalog.RISK_GROUP || it.id == "radiation" }) LayerChip(l, model.events[l.id]?.size ?: model.status[l.id]?.count ?: 0, model.visible[l.id] == true, model.status[l.id]?.state == "error") {
                        model.setVisible(l.id, model.visible[l.id] != true)
                    }
                }
            }
            model.selected?.let { e ->
                Surface(Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = pad.calculateBottomPadding() + 10.dp),
                    shape = RoundedCornerShape(20.dp), color = PanelHi, border = BorderStroke(1.dp, Line), shadowElevation = 10.dp) {
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 8.dp, end = 6.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(SevColor[e.sev] ?: Muted))
                            Spacer(Modifier.width(10.dp))
                            Text(e.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            IconButton(onClick = { model.selected = null }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Schließen", tint = Muted) }
                        }
                        if (e.text.isNotBlank()) Text(e.text, color = Text1.copy(alpha = .85f), fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, top = 2.dp, end = 10.dp))
                        Text(listOf(SevName[e.sev], e.source, ago(e.time)).filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                            color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 20.dp, top = 4.dp))
                        Row {
                            if (e.url.isNotBlank()) TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.url))) },
                                modifier = Modifier.padding(start = 10.dp)) { Text("Quelle öffnen") }
                            if (e.layer == "stations" || e.layer == "cityweather" || (e.layer == "radiation" && e.id.startsWith("bfs:"))) TextButton(onClick = { model.historyOf = e }) { Text("Verlauf") }
                            if (e.layer == "aircraft" || e.layer == "ships") Text(if (Tracks.get(e.id).size >= 2) "Spur der letzten Stunden eingezeichnet" else "Spur: noch keine Bewegung aufgezeichnet", color = Muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically).padding(start = 10.dp))
                        }
                    }
                }
            }
        }
    }
    if (settings) SettingsSheet(model) { settings = false }
    if (layersOpen) LayersSheet(model) { layersOpen = false }
    if (searchOpen) SearchSheet(model) { searchOpen = false }
    if (filterOpen) FilterSheet(model) { filterOpen = false }
    if (model.briefOpen) BriefSheet(model) { model.briefOpen = false }
    model.countryIso?.let { CountrySheet(model, it) { model.countryIso = null } }
    model.weatherAt?.let { PlaceSheet(model, it) { model.weatherAt = null } }
    if (model.rewindOpen) RewindSheet(model) { model.rewindOpen = false }
    model.historyOf?.let { HistorySheet(it) { model.historyOf = null } }
}

private fun hoursLabel(h: Int) = when (h) { 0 -> "alle"; 1 -> "1 Std"; 6 -> "6 Std"; 24 -> "24 Std"; 48 -> "48 Std"; 168 -> "7 Tage"; else -> "$h Std" }

@Composable
private fun ActionChip(label: String, on: Boolean, onClick: () -> Unit) {
    Surface(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick), shape = RoundedCornerShape(18.dp),
        color = if (on) Color(0xFF1E3A5F) else Panel.copy(alpha = .94f), border = BorderStroke(1.dp, if (on) Color(0xFF4C8DF6) else Line), shadowElevation = 3.dp) {
        Text(label, fontSize = 13.sp, color = if (on) Text1 else Muted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(model: AppModel, close: () -> Unit) {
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
private fun BriefSheet(model: AppModel, close: () -> Unit) {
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

private fun fmtNum(v: Double?, unit: String = ""): String = if (v == null) "–" else when {
    v >= 1e12 -> "%.2f Bio.".format(v / 1e12); v >= 1e9 -> "%.1f Mrd.".format(v / 1e9); v >= 1e6 -> "%.1f Mio.".format(v / 1e6)
    v >= 1000 -> "%,.0f".format(v); else -> "%.1f".format(v)
} + unit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CountrySheet(model: AppModel, iso: String, close: () -> Unit) {
    var info by remember(iso) { mutableStateOf<CountryData.Info?>(null) }
    var failed by remember(iso) { mutableStateOf(false) }
    LaunchedEffect(iso) {
        try { info = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CountryData.load(iso) } } catch (e: Exception) { failed = true }
    }
    val rank = model.risk.indexOfFirst { it.iso == iso }
    val mine = model.events.filterKeys { it in RiskIndex.sources }.flatMap { it.value }.filter { CountryGeo.iso(it.lat, it.lon) == iso && it.sev > 0 }
        .sortedWith(compareByDescending<Ev> { it.sev }.thenByDescending { it.time }).take(8)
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
private fun Chart(series: History.Series) {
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
private fun HistorySheet(e: Ev, close: () -> Unit) {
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
private fun RewindSheet(model: AppModel, close: () -> Unit) {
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
private fun PlaceSheet(model: AppModel, at: DoubleArray, close: () -> Unit) {
    val name = model.placeName
    var weather by remember(at) { mutableStateOf<Pair<PointWeather.Now, List<PointWeather.Day>>?>(null) }
    var curve by remember(at) { mutableStateOf<History.Series?>(null) }
    var radon by remember(at) { mutableStateOf<Pair<String, Int>?>(null) }
    var failed by remember(at) { mutableStateOf(false) }
    val country = CountryGeo.at(at[0], at[1])
    LaunchedEffect(at) {
        val io = kotlinx.coroutines.Dispatchers.IO
        try { weather = kotlinx.coroutines.withContext(io) { PointWeather.load(at[0], at[1]) } } catch (e: Exception) { failed = true }
        try { curve = kotlinx.coroutines.withContext(io) { History.point(at[0], at[1]) } } catch (e: Exception) { }
        if (country?.iso == "DEU") try { radon = kotlinx.coroutines.withContext(io) { Radon.at(at[0], at[1]) } } catch (e: Exception) { }
    }
    fun nearest(layer: String, maxKm: Double) = model.events[layer].orEmpty().minByOrNull { distKm(at[0], at[1], it.lat, it.lon) }?.takeIf { distKm(at[0], at[1], it.lat, it.lon) <= maxKm }
    val station = nearest("stations", 80.0)
    val rad = nearest("radiation", 60.0)
    val near = Catalog.layers.filter { it.onList }.flatMap { l -> model.events[l.id].orEmpty().filter { !it.gone && it.sev >= 2 && distKm(at[0], at[1], it.lat, it.lon) <= 100 } }
        .sortedWith(compareByDescending<Ev> { it.sev }.thenByDescending { it.time }).take(6)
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

@Composable
private fun LayerChip(l: Layer, count: Int, on: Boolean, error: Boolean, onClick: () -> Unit) {
    val c = Color(l.color)
    Surface(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick), shape = RoundedCornerShape(18.dp),
        color = if (on) c.copy(alpha = .2f).compositeOver(Panel) else Panel.copy(alpha = .94f),
        border = BorderStroke(1.dp, if (on) c.copy(alpha = .8f) else Line), shadowElevation = 3.dp) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (on) c else Muted.copy(alpha = .5f)))
            Spacer(Modifier.width(7.dp))
            Text(l.label, fontSize = 13.sp, color = if (on) Text1 else Muted)
            if (count > 0) Text("  $count", fontSize = 12.sp, color = if (on) c else Muted.copy(alpha = .7f), fontWeight = FontWeight.SemiBold)
            else if (error) Text("  !", fontSize = 12.sp, color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EventRow(e: Ev, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(38.dp).clip(RoundedCornerShape(2.dp)).background(SevColor[e.sev] ?: Muted))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(listOfNotNull(SevName[e.sev], e.text.ifBlank { null }, e.source).joinToString(" · "), color = Muted, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (e.time > 0) Text(ago(e.time), color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 10.dp))
        }
        HorizontalDivider(color = Line.copy(alpha = .6f), modifier = Modifier.padding(start = 38.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(model: AppModel, close: () -> Unit) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> model.enableNotify(ok) }
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text("Einstellungen", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Spacer(Modifier.height(16.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = PanelHi, border = BorderStroke(1.dp, Line)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Warnungen melden", fontWeight = FontWeight.SemiBold)
                            Text("Neue Meldungen von NINA, KATWARN und MoWaS als Benachrichtigung, auch wenn die App zu ist.", color = Muted, fontSize = 12.sp)
                        }
                        Switch(checked = model.notify, onCheckedChange = { on ->
                            if (on && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else model.enableNotify(on)
                        })
                    }
                    if (model.notify) {
                        Text("Melden ab Stufe", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((v, t) in listOf(2 to "Mittel", 3 to "Hoch", 4 to "Extrem")) {
                                FilterChip(selected = model.notifyMin == v, onClick = { model.chooseNotifyMin(v) }, label = { Text(t) })
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = PanelHi, border = BorderStroke(1.dp, Line)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Datenquellen", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Button(onClick = { model.refresh() }, enabled = !model.refreshing) { Text(if (model.refreshing) "Lädt …" else "Alle aktualisieren") }
                    }
                    for (l in Catalog.layers.filter { it.fetch != null && model.visible[it.id] == true }) {
                        val st = model.status[l.id] ?: Status()
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Top) {
                            Box(Modifier.padding(top = 5.dp).size(9.dp).clip(CircleShape).background(Color(l.color)))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(l.label, fontSize = 14.sp)
                                Text(when (st.state) {
                                    "ok" -> "${st.count} Einträge · ${ago(st.time)}"
                                    "loading" -> "lädt …"
                                    "error" -> "Fehler: ${st.message.take(100)}" + if (st.count > 0) " (letzter Stand ${ago(st.time)})" else ""
                                    else -> "noch nicht geladen"
                                }, fontSize = 12.sp, color = if (st.state == "error") Color(0xFFFBBF24) else Muted)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = PanelHi, border = BorderStroke(1.dp, Line)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    var provider by remember { mutableStateOf(model.prefs.getString("ai_provider", "") ?: "") }
                    var url by remember { mutableStateOf(model.prefs.getString("ai_url", "") ?: "") }
                    var model2 by remember { mutableStateOf(model.prefs.getString("ai_model", "") ?: "") }
                    var key by remember { mutableStateOf(model.prefs.getString("ai_key", "") ?: "") }
                    var ais by remember { mutableStateOf(model.prefs.getString("ais_key", "") ?: "") }
                    Text("KI-Lagebericht", fontWeight = FontWeight.SemiBold)
                    Text("Optional. Wähle einen Dienst und trage Adresse, Modell und (falls nötig) deinen Schlüssel ein. Der Schlüssel bleibt auf diesem Gerät.", color = Muted, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (p in Brief.providers) FilterChip(selected = provider == p[0], onClick = {
                            provider = p[0]; url = p[2]; model2 = p[3]
                            model.prefs.edit().putString("ai_provider", p[0]).putString("ai_url", p[2]).putString("ai_model", p[3]).apply()
                        }, label = { Text(p[1]) })
                    }
                    if (provider.isNotBlank()) {
                        androidx.compose.material3.OutlinedTextField(value = url, onValueChange = { url = it; model.prefs.edit().putString("ai_url", it).apply() }, label = { Text("Adresse") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        androidx.compose.material3.OutlinedTextField(value = model2, onValueChange = { model2 = it; model.prefs.edit().putString("ai_model", it).apply() }, label = { Text("Modell") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        if (provider != "ollama") androidx.compose.material3.OutlinedTextField(value = key, onValueChange = { key = it; model.prefs.edit().putString("ai_key", it).apply() }, label = { Text("API-Schlüssel") }, singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        TextButton(onClick = { provider = ""; url = ""; model2 = ""; key = ""; model.prefs.edit().remove("ai_provider").remove("ai_url").remove("ai_model").remove("ai_key").apply() }) { Text("Dienst entfernen") }
                    }
                    HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 12.dp))
                    Text("Militärschiffe (AIS)", fontWeight = FontWeight.SemiBold)
                    Text("Kostenloser Schlüssel von aisstream.io. Die App hört bei jedem Abruf kurz zu und merkt sich erkannte Militärschiffe – die Ebene füllt sich also nach und nach. Kriegsschiffe schalten AIS im Einsatz oft ab.", color = Muted, fontSize = 12.sp)
                    androidx.compose.material3.OutlinedTextField(value = ais, onValueChange = { ais = it; model.prefs.edit().putString("ais_key", it.trim()).apply() }, label = { Text("AIS-Schlüssel") }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = PanelHi, border = BorderStroke(1.dp, Line)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Offline-Karte", fontWeight = FontWeight.SemiBold)
                    Text("Die grobe Weltkarte ist immer dabei. Dazu lädst du Länder mit allen Straßen und Häusern; sie funktionieren ohne Netz.", color = Muted, fontSize = 12.sp)
                    if (model.mapProgress >= 0) {
                        androidx.compose.material3.LinearProgressIndicator(progress = { model.mapProgress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                        Text("Lade ${model.mapBusy} … ${(model.mapProgress * 100).toInt()} % ${model.mapStep}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        Text("Bitte die App offen lassen. Nach einem Abbruch geht es beim nächsten Antippen weiter.", color = Muted, fontSize = 12.sp)
                    }
                    if (model.mapError.isNotBlank()) Text("Fehler: ${model.mapError}", color = Color(0xFFFBBF24), fontSize = 12.sp)
                    if (!model.mapFile.exists() && model.mapProgress < 0) androidx.compose.material3.TextButton(onClick = { model.loadWorld() }) { Text("Weltkarte laden (15 MB)") }

                    Text("Deutschland", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                    for ((code, name, size) in STATES) {
                        Row(Modifier.fillMaxWidth().clickable { model.toggleState(code) }, verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(checked = code in model.states, onCheckedChange = { model.toggleState(code) })
                            Text("$name ($size)", fontSize = 14.sp)
                        }
                    }

                    Text("Andere Länder", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                    for (iso in model.countries) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val name = model.allCountries.firstOrNull { it.first == iso }?.second ?: iso
                            Text("$name (%.2f GB)".format(model.countryFile(iso).length() / 1e9), fontSize = 14.sp, modifier = Modifier.weight(1f))
                            androidx.compose.material3.TextButton(onClick = { model.removeCountry(iso) }) { Text("Löschen") }
                        }
                    }
                    var pick by remember { mutableStateOf(false) }
                    androidx.compose.material3.OutlinedButton(onClick = { pick = true }, enabled = model.mapProgress < 0) { Text("Land hinzufügen") }
                    if (pick) CountryDialog(model) { pick = false }
                }
            }
            Text("OpenRisk ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName} · quelloffen auf github.com/phillhf/openrisk",
                color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 16.dp))
        }
    }
}

@Composable
private fun CountryDialog(model: AppModel, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = close,
        confirmButton = { androidx.compose.material3.TextButton(onClick = close) { Text("Abbrechen") } },
        title = { Text("Land hinzufügen") },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Suchen") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().height(360.dp)) {
                    val found = model.allCountries.filter { it.first !in model.countries && it.second.contains(query.trim(), ignoreCase = true) }
                    items(found.size) { i ->
                        Text(found[i].second, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { model.addCountry(found[i].first); close() }.padding(vertical = 12.dp))
                    }
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LayersSheet(model: AppModel, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text("Ebenen", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            for (g in Catalog.groups) {
                Text(g.uppercase(), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
                for (l in Catalog.layers.filter { it.group == g }) {
                    val st = model.status[l.id]
                    Row(Modifier.fillMaxWidth().clickable { model.setVisible(l.id, model.visible[l.id] != true) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(11.dp).clip(CircleShape).background(Color(l.color)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.label, fontSize = 15.sp)
                            if (model.visible[l.id] == true && l.fetch != null) Text(when (st?.state) {
                                "loading" -> "lädt …"
                                "error" -> "Fehler: ${st.message.take(60)}"
                                "ok" -> (if (st.count > 0) "${st.count} Einträge · " else "") + ago(st.time)
                                else -> ""
                            }, fontSize = 12.sp, color = if (st?.state == "error") Color(0xFFFBBF24) else Muted)
                        }
                        Switch(checked = model.visible[l.id] == true, onCheckedChange = { model.setVisible(l.id, it) })
                    }
                }
            }
        }
    }
}

private val EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}"

private fun layerIds(l: Layer): List<String> = when {
    l.render == Render.RASTER -> listOf("lyr-${l.id}")
    l.render == Render.TERRAIN -> listOf("lyr-terrain", "lyr-terrain-c", "lyr-terrain-l")
    l.id == "cables" -> listOf("lyr-cables", "lyr-cables-p")
    l.labelZoom > 0f && l.cluster -> listOf("lyr-${l.id}", "lyr-${l.id}-c", "lyr-${l.id}-n", "lyr-${l.id}-t")
    l.labelZoom > 0f -> listOf("lyr-${l.id}", "lyr-${l.id}-t")
    l.render == Render.FILL -> listOf("lyr-${l.id}", "lyr-${l.id}-o")
    l.cluster -> listOf("lyr-${l.id}", "lyr-${l.id}-c", "lyr-${l.id}-n")
    else -> listOf("lyr-${l.id}")
}

private fun styleJson(ctx: android.content.Context, model: AppModel): String {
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

private fun placeLabel(map: MapLibreMap, ll: LatLng): String {
    val pt = map.projection.toScreenLocation(ll)
    val box = android.graphics.RectF(pt.x - 40, pt.y - 40, pt.x + 40, pt.y + 40)
    val kinds = setOf("locality", "neighbourhood", "macrohood", "region", "county")
    for (f in map.queryRenderedFeatures(box)) {
        val p = f.properties() ?: continue
        if (p.has("name") && p.has("kind") && p.get("kind").asString in kinds) return p.get("name").asString
    }
    return ""
}

private fun withDem(o: org.json.JSONObject): org.json.JSONObject {
    o.getJSONObject("sources").put("src-dem", org.json.JSONObject().put("type", "raster-dem").put("tiles", org.json.JSONArray().put("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"))
        .put("tileSize", 256).put("maxzoom", 15).put("encoding", "terrarium"))
    return o
}

private fun nuclearColor(): Expression = Expression.match(Expression.get("status"), Expression.color(android.graphics.Color.parseColor("#475569")),
    Expression.stop("operational", Expression.color(android.graphics.Color.parseColor("#facc15"))), Expression.stop("suspended", Expression.color(android.graphics.Color.parseColor("#60a5fa"))),
    Expression.stop("construction", Expression.color(android.graphics.Color.parseColor("#fb923c"))), Expression.stop("planned", Expression.color(android.graphics.Color.parseColor("#c084fc"))),
    Expression.stop("shutdown", Expression.color(android.graphics.Color.parseColor("#64748b"))))

private fun riskFill(list: List<Risk>): Expression {
    val clear = Expression.color(android.graphics.Color.TRANSPARENT)
    val stops = list.filter { it.score >= 3 }.map { Expression.stop(it.iso, Expression.color(RiskIndex.color(it.score))) }
    return if (stops.isEmpty()) clear else Expression.match(Expression.get("iso"), clear, *stops.toTypedArray())
}

private fun arrowBitmap(): android.graphics.Bitmap {
    val b = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    val path = android.graphics.Path().apply { moveTo(24f, 4f); lineTo(38f, 40f); lineTo(24f, 32f); lineTo(10f, 40f); close() }
    c.drawPath(path, p)
    return b
}

private fun addOverlays(style: Style) {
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
                    PropertyFactory.lineWidth(if (l.id == "radon") 0.2f else 1f), PropertyFactory.lineOpacity(0.8f)))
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
                style.addSource(if (l.cluster) GeoJsonSource("src-${l.id}", EMPTY, GeoJsonOptions().withCluster(true).withClusterMaxZoom(8).withClusterRadius(48)) else GeoJsonSource("src-${l.id}", EMPTY))
                val radius = Expression.interpolate(Expression.linear(), Expression.get("sev"), Expression.stop(1, if (l.small) 3f else 5f), Expression.stop(4, if (l.small) 6f else 11f))
                val dot = CircleLayer("lyr-${l.id}", "src-${l.id}").withProperties(PropertyFactory.circleColor(if (l.id == "nuclear") nuclearColor() else Expression.color(l.color)), PropertyFactory.circleOpacity(0.9f),
                    PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(if (l.small) 0.5f else 1f), PropertyFactory.circleRadius(radius))
                if (l.cluster) {
                    dot.setFilter(Expression.not(Expression.has("point_count")))
                    style.addLayer(CircleLayer("lyr-${l.id}-c", "src-${l.id}").withFilter(Expression.has("point_count")).withProperties(
                        PropertyFactory.circleColor(l.color), PropertyFactory.circleOpacity(0.85f), PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(1f),
                        PropertyFactory.circleRadius(Expression.step(Expression.get("point_count"), Expression.literal(13), Expression.stop(100, 17), Expression.stop(1000, 22)))))
                    style.addLayer(SymbolLayer("lyr-${l.id}-n", "src-${l.id}").withFilter(Expression.has("point_count")).withProperties(
                        PropertyFactory.textField(Expression.toString(Expression.get("point_count"))), PropertyFactory.textFont(arrayOf("Noto Sans Medium")),
                        PropertyFactory.textSize(12f), PropertyFactory.textColor("#0b0f14"), PropertyFactory.textAllowOverlap(true)))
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
private fun MapPane(model: AppModel, onMap: (MapLibreMap) -> Unit) {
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
    LaunchedEffect(view, model.mapVersion) {
        view.getMapAsync { map ->
            if (first) {
                first = false
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isAttributionEnabled = true
                map.uiSettings.setLogoEnabled(false)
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
            org.maplibre.android.offline.OfflineManager.getInstance(ctx).clearAmbientCache(object : org.maplibre.android.offline.OfflineManager.FileSourceCallback {
                override fun onSuccess() {}
                override fun onError(message: String) {}
            })
            map.setStyle(Style.Builder().fromJson(styleJson(ctx, model))) { style ->
                addOverlays(style)
                loaded.clear()
                ready = map
                styled++
            }
        }
    }
    // Daten und Sichtbarkeit in die Karte schreiben, sobald sie sich ändern
    ready?.let { map ->
        val sel = model.selected
        val snapshot = Catalog.layers.associate { it.id to model.rev[it.id] }
        val vis = Catalog.layers.associate { it.id to (model.visible[it.id] == true) }
        LaunchedEffect(snapshot, vis, sel, styled, model.riskRev, model.hours, model.minSev, model.at) {
            map.getStyle { style ->
                (style.getLayer("lyr-risk") as? FillLayer)?.setProperties(PropertyFactory.fillColor(riskFill(model.risk)))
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
                for (l in Catalog.layers) {
                    if (l.fetch != null && snapshot[l.id] != null && loaded[l.id] != snapshot[l.id]) {
                        style.getSourceAs<GeoJsonSource>("src-${l.id}")?.setUri(java.net.URI("file://" + model.file(l.id).absolutePath))
                        loaded[l.id] = snapshot[l.id]!!
                    }
                    for (id in layerIds(l)) style.getLayer(id)?.setProperties(PropertyFactory.visibility(if (vis[l.id] == true) "visible" else "none"))
                }
                style.getSourceAs<GeoJsonSource>("src-sel")?.setGeoJson(if (sel == null) EMPTY else collection(listOf(sel)))
                style.getSourceAs<GeoJsonSource>("src-track")?.setGeoJson(if (sel != null && (sel.layer == "aircraft" || sel.layer == "ships")) Tracks.geojson(sel.id) else EMPTY)
                contourUpdate[0]?.invoke()
            }
        }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
}

@Composable
private fun rememberLocate(model: AppModel): () -> Unit {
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
private fun SearchSheet(model: AppModel, close: () -> Unit) {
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
