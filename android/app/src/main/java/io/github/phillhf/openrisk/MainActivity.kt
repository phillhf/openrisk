package io.github.phillhf.openrisk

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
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
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource

private val Bg = Color(0xFF0B0F14)
private val Panel = Color(0xFF121A23)
private val Line = Color(0xFF243140)
private val Muted = Color(0xFF8B9BAD)
private val SevColor = mapOf(1 to Color(0xFF60A5FA), 2 to Color(0xFFFBBF24), 3 to Color(0xFFF97316), 4 to Color(0xFFEF4444))

private const val STYLE = """{"version":8,"name":"openrisk","sources":{"countries":{"type":"geojson","data":"asset://countries.geojson"}},
"layers":[{"id":"bg","type":"background","paint":{"background-color":"#0b1620"}},
{"id":"land","type":"fill","source":"countries","paint":{"fill-color":"#18242f"}},
{"id":"border","type":"line","source":"countries","paint":{"line-color":"#34495c","line-width":0.8}}]}"""

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MapLibre.getInstance(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Color(0xFF3B82F6), onSurface = Color(0xFFE6EDF3))) {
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
    val ctx = LocalContext.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var settings by remember { mutableStateOf(false) }
    val sheet = rememberBottomSheetScaffoldState()
    val list = Sources.layers.filter { it.onList && model.visible[it.id] == true }
        .flatMap { model.events[it.id].orEmpty() }.sortedWith(compareByDescending<Ev> { it.sev }.thenByDescending { it.time })

    LaunchedEffect(model.selected) {
        val e = model.selected ?: return@LaunchedEffect
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(e.lat, e.lon), maxOf(map!!.cameraPosition.zoom, 5.0)), 600)
    }

    BottomSheetScaffold(
        scaffoldState = sheet, sheetPeekHeight = 132.dp, containerColor = Bg,
        sheetContainerColor = Panel, sheetContentColor = Color(0xFFE6EDF3), sheetShadowElevation = 12.dp,
        sheetContent = {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                Text("${list.size} Ereignisse", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                Text("nach Dringlichkeit, Ebenen oben ein- und ausschalten", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
                Spacer(Modifier.size(8.dp))
                LazyColumn(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    items(list, key = { it.id }) { e -> EventRow(e) { model.selected = e } }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
            MapPane(model) { map = it }
            Column(Modifier.statusBarsPadding().padding(top = 8.dp)) {
                Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = RoundedCornerShape(20.dp), color = Panel.copy(alpha = .92f), border = androidx.compose.foundation.BorderStroke(1.dp, Line)) {
                        Text("OpenRisk", fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    RoundButton(if (model.refreshing) "…" else "⟳", spinning = model.refreshing) { model.refresh() }
                    Spacer(Modifier.width(8.dp))
                    RoundButton("⚙") { settings = true }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (l in Sources.layers) {
                        val n = model.events[l.id]?.size ?: 0
                        val st = model.status[l.id]
                        FilterChip(
                            selected = model.visible[l.id] == true, onClick = { model.setVisible(l.id, model.visible[l.id] != true) },
                            label = { Text(l.label + if (n > 0) " $n" else "", fontSize = 12.sp) },
                            leadingIcon = { Box(Modifier.size(9.dp).clip(CircleShape).background(if (st?.state == "error" && n == 0) Color(0xFF6B7280) else Color(l.color))) },
                            colors = FilterChipDefaults.filterChipColors(containerColor = Panel.copy(alpha = .92f), selectedContainerColor = Color(0xFF1E3A5F)),
                        )
                    }
                }
            }
            model.selected?.let { e ->
                Surface(Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = pad.calculateBottomPadding() + 8.dp), shape = RoundedCornerShape(16.dp),
                    color = Panel, border = androidx.compose.foundation.BorderStroke(1.dp, Line), shadowElevation = 8.dp) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(SevColor[e.sev] ?: Muted))
                            Spacer(Modifier.width(8.dp))
                            Text(e.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { model.selected = null }) { Text("✕") }
                        }
                        if (e.text.isNotBlank()) Text(e.text, color = Muted, fontSize = 13.sp)
                        Text(listOf(e.source, ago(e.time)).filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 12.sp)
                        if (e.url.isNotBlank()) TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.url))) }) { Text("Quelle öffnen") }
                    }
                }
            }
        }
    }
    if (settings) SettingsDialog(model) { settings = false }
}

@Composable
private fun RoundButton(label: String, spinning: Boolean = false, onClick: () -> Unit) {
    val angle by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart), label = "a")
    Surface(Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onClick), shape = CircleShape, color = Panel.copy(alpha = .92f),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line)) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontSize = 20.sp, modifier = if (spinning) Modifier.rotate(angle) else Modifier)
        }
    }
}

@Composable
private fun EventRow(e: Ev, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(SevColor[e.sev] ?: Muted))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                Text(listOf(e.text, e.source, ago(e.time)).filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(color = Line)
    }
}

@Composable
private fun SettingsDialog(model: AppModel, close: () -> Unit) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> model.enableNotify(ok) }
    AlertDialog(
        onDismissRequest = close, confirmButton = { TextButton(onClick = close) { Text("Fertig") } },
        title = { Text("Einstellungen") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Warnungen melden")
                        Text("NINA, KATWARN, MoWaS: neue Meldungen als Benachrichtigung", color = Muted, fontSize = 12.sp)
                    }
                    Switch(checked = model.notify, onCheckedChange = { on ->
                        if (on && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else model.enableNotify(on)
                    })
                }
                if (model.notify) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((v, t) in listOf(2 to "ab mittel", 3 to "ab hoch", 4 to "nur extrem")) {
                        FilterChip(selected = model.notifyMin == v, onClick = { model.chooseNotifyMin(v) }, label = { Text(t, fontSize = 12.sp) })
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Line)
                Text("Quellen", fontWeight = FontWeight.SemiBold)
                for (l in Sources.layers) {
                    val st = model.status[l.id] ?: Status()
                    val icon = when (st.state) { "ok" -> "✓"; "error" -> "⚠"; "loading" -> "⏳"; else -> "…" }
                    Text("$icon ${l.label}" + when (st.state) {
                        "ok" -> " · ${st.count} · ${ago(st.time)}"
                        "error" -> " · ${st.message.take(80)}"
                        else -> ""
                    }, fontSize = 12.sp, color = if (st.state == "error") Color(0xFFFBBF24) else Muted, modifier = Modifier.padding(top = 4.dp))
                }
                Text("Version ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName}", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp))
            }
        },
    )
}

private fun collection(list: List<Ev>): String {
    val sb = StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[")
    list.forEachIndexed { i, e ->
        if (i > 0) sb.append(',')
        sb.append("{\"type\":\"Feature\",\"properties\":{\"id\":\"").append(e.id).append("\",\"sev\":").append(e.sev)
            .append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":[").append(e.lon).append(',').append(e.lat).append("]}}")
    }
    return sb.append("]}").toString()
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
    LaunchedEffect(view) {
        view.getMapAsync { map ->
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isCompassEnabled = false
            map.uiSettings.isAttributionEnabled = true
            map.uiSettings.setLogoEnabled(false)
            map.cameraPosition = CameraPosition.Builder().target(LatLng(48.0, 12.0)).zoom(3.4).build()
            map.setMinZoomPreference(1.5)
            map.setStyle(Style.Builder().fromJson(STYLE)) { style ->
                for (l in Sources.layers) {
                    style.addSource(GeoJsonSource("src-${l.id}", collection(emptyList())))
                    val small = l.id == Sources.FIRES || l.id == Sources.RADIATION
                    style.addLayer(CircleLayer("lyr-${l.id}", "src-${l.id}").withProperties(
                        PropertyFactory.circleColor(l.color), PropertyFactory.circleOpacity(0.88f),
                        PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(if (small) 0.4f else 1f),
                        PropertyFactory.circleRadius(Expression.interpolate(Expression.linear(), Expression.get("sev"),
                            Expression.stop(1, if (small) 2.5f else 5f), Expression.stop(4, if (small) 5f else 11f)))))
                }
                style.addSource(GeoJsonSource("src-sel", collection(emptyList())))
                style.addLayer(CircleLayer("lyr-sel", "src-sel").withProperties(PropertyFactory.circleColor("#00000000"),
                    PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(2.5f), PropertyFactory.circleRadius(16f)))
                ready = map
            }
            map.addOnMapClickListener { ll ->
                val pt = map.projection.toScreenLocation(ll)
                val box = android.graphics.RectF(pt.x - 24, pt.y - 24, pt.x + 24, pt.y + 24)
                val hit = map.queryRenderedFeatures(box, *Sources.layers.map { "lyr-${it.id}" }.toTypedArray()).firstOrNull()
                val id = hit?.getStringProperty("id")
                model.selected = if (id == null) null else Sources.layers.flatMap { model.events[it.id].orEmpty() }.firstOrNull { it.id == id }
                id != null
            }
            onMap(map)
        }
    }
    // Daten und Sichtbarkeit in die Karte schreiben, sobald sie sich ändern
    ready?.let { map ->
        val sel = model.selected
        val snapshot = Sources.layers.associate { it.id to (model.events[it.id] ?: emptyList()) }
        val vis = Sources.layers.associate { it.id to (model.visible[it.id] == true) }
        LaunchedEffect(snapshot, vis, sel) {
            map.getStyle { style ->
                for (l in Sources.layers) {
                    style.getSourceAs<GeoJsonSource>("src-${l.id}")?.setGeoJson(collection(snapshot[l.id].orEmpty()))
                    style.getLayer("lyr-${l.id}")?.setProperties(PropertyFactory.visibility(if (vis[l.id] == true) "visible" else "none"))
                }
                style.getSourceAs<GeoJsonSource>("src-sel")?.setGeoJson(collection(listOfNotNull(sel)))
            }
        }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
}
