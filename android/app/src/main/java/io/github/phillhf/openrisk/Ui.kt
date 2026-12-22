package io.github.phillhf.openrisk

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/** Höhe der eingeklappten Ereignisliste. */
internal val PEEK = 168.dp
private val Accent = Color(0xFF4C8DF6)
private val AccentBg = Color(0xFF1E3A5F)
private val Warn = Color(0xFFFBBF24)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Screen(model: AppModel) {
    // Bildschirm bleibt an, solange eine Karte lädt
    LocalView.current.keepScreenOn = model.mapProgress >= 0
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var settings by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    val locate = rememberLocate(model)
    val sheet = rememberBottomSheetScaffoldState()

    LaunchedEffect(model.selected) {
        val e = model.selected ?: return@LaunchedEffect
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(e.lat, e.lon), if (e.layer == "place") 9.0 else if (e.layer == "me") 8.0 else maxOf(map!!.cameraPosition.zoom, 5.0)), 600)
    }

    BottomSheetScaffold(
        scaffoldState = sheet, sheetPeekHeight = PEEK, containerColor = Bg,
        sheetContainerColor = Panel, sheetContentColor = Text1, sheetShadowElevation = 16.dp,
        sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        sheetDragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 8.dp).size(36.dp, 4.dp).clip(CircleShape).background(Line)) },
        sheetContent = { EventList(model) },
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
            MapPane(model) { map = it }
            Column(Modifier.statusBarsPadding().padding(top = 8.dp)) {
                // Suchleiste
                Surface(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(52.dp).clip(CircleShape).clickable { searchOpen = true },
                    shape = CircleShape, color = Panel.copy(alpha = .96f), border = BorderStroke(1.dp, Line), shadowElevation = 6.dp) {
                    Row(Modifier.padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Search, null, tint = Muted, modifier = Modifier.size(20.dp))
                        Text("Ort, Flugzeug oder Schiff suchen", color = Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 12.dp))
                        IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, "Einstellungen", tint = Text1) }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionChip(if (model.hours > 0) "Zeitraum: ${hoursLabel(model.hours)}" else "Zeitraum", model.hours > 0) { filterOpen = true }
                    ActionChip(if (model.at != null) "Rückblick: ${ago(model.at!!)}" else "Rückblick", model.at != null) { model.rewindOpen = true }
                    ActionChip("Lagebericht", false) { model.briefOpen = true }
                    for (l in Catalog.layers.filter { it.group == Catalog.RISK_GROUP || it.id == "radiation" })
                        LayerChip(l, model.visible[l.id] == true, model.status[l.id]?.state == "error") { model.setVisible(l.id, model.visible[l.id] != true) }
                }
                if (model.mapProgress >= 0) Surface(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { settings = true },
                    shape = RoundedCornerShape(14.dp), color = Panel.copy(alpha = .96f), border = BorderStroke(1.dp, Line)) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text("Lade ${model.mapBusy} · ${(model.mapProgress * 100).toInt()} %", fontSize = 12.sp)
                        LinearProgressIndicator(progress = { model.mapProgress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                }
            }
            val e = model.selected
            if (e != null) SelectedCard(model, e, Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = pad.calculateBottomPadding() + 10.dp))
            else Column(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = pad.calculateBottomPadding() + 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                RoundButton({ model.refresh() }) {
                    if (model.refreshing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Accent)
                    else Icon(Icons.Default.Refresh, "Aktualisieren", tint = Text1)
                }
                RoundButton(locate) { Icon(Icons.Default.LocationOn, "Mein Standort", tint = Text1) }
                BadgedBox(badge = { Badge(containerColor = Accent, contentColor = Color.White) { Text("${Catalog.layers.count { model.visible[it.id] == true }}") } }) {
                    RoundButton({ layersOpen = true }, 56) { Icon(Icons.Default.List, "Ebenen", tint = Text1) }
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

@Composable
private fun RoundButton(onClick: () -> Unit, size: Int = 46, content: @Composable () -> Unit) {
    Surface(Modifier.size(size.dp).clip(CircleShape).clickable(onClick = onClick), shape = CircleShape, color = Panel.copy(alpha = .96f),
        border = BorderStroke(1.dp, Line), shadowElevation = 6.dp) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/** Kopf mit Stand und Stufenfilter, darunter die Meldungen. */
@Composable
private fun EventList(model: AppModel) {
    val list = model.list
    val timed = model.timed
    val counts = remember(timed) { IntArray(5).also { c -> timed.forEach { c[it.sev.coerceIn(0, 4)]++ } } }
    val newest = model.status.values.maxOfOrNull { it.time } ?: 0L
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.Bottom) {
            Text("${list.size} Meldungen", fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
            Text(if (model.refreshing) "Aktualisiere …" else if (newest > 0) "Stand ${ago(newest)}" else "noch keine Daten", color = Muted, fontSize = 12.sp)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SevChip("Alle", null, timed.size, model.minSev <= 1) { model.setFilter(model.hours, 1) }
            var above = 0
            val sums = IntArray(5)
            for (s in 4 downTo 1) { above += counts[s]; sums[s] = above }
            for (s in listOf(2, 3, 4)) SevChip(if (s == 4) "Extrem" else "ab ${SevName[s]}", SevColor[s], sums[s], model.minSev == s) {
                model.setFilter(model.hours, if (model.minSev == s) 1 else s)
            }
        }
        HorizontalDivider(color = Line)
        LazyColumn(Modifier.fillMaxWidth()) {
            if (list.isEmpty()) item { Text("Keine Meldungen für diese Auswahl.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(20.dp)) }
            items(list, key = { it.id }, contentType = { "event" }) { e -> EventRow(e) { model.selected = e } }
        }
    }
}

@Composable
private fun SevChip(label: String, color: Color?, count: Int, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.clip(CircleShape).background(if (on) AccentBg else PanelHi).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (color != null) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(color))
        Text(label, fontSize = 13.sp, color = if (on) Text1 else Muted)
        Text("  $count", fontSize = 12.sp, color = if (on) Text1 else Muted, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun EventRow(e: Ev, onClick: () -> Unit) {
    val layer = remember(e.layer) { Catalog.layers.firstOrNull { it.id == e.layer } }
    val sev = SevColor[e.sev] ?: Muted
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(14.dp))
        .background(PanelHi).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(sev.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(sev))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 19.sp)
            Text(listOfNotNull(layer?.label?.substringBefore(" ("), ago(e.time).ifBlank { null }).joinToString(" · "), color = Muted, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SelectedCard(model: AppModel, e: Ev, modifier: Modifier) {
    val ctx = LocalContext.current
    Surface(modifier, shape = RoundedCornerShape(20.dp), color = PanelHi, border = BorderStroke(1.dp, Line), shadowElevation = 10.dp) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 8.dp, end = 6.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(SevColor[e.sev] ?: Muted))
                Spacer(Modifier.width(10.dp))
                Text(e.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = { model.selected = null }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Schließen", tint = Muted) }
            }
            if (e.text.isNotBlank()) Column(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
                Text(e.text, color = Text1.copy(alpha = .85f), fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, top = 2.dp, end = 10.dp))
            }
            Text(listOfNotNull(SevName[e.sev], e.source, ago(e.time)).filter { it.isNotBlank() }.joinToString(" · "),
                color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 20.dp, top = 4.dp))
            Row {
                if (e.url.isNotBlank()) TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.url))) },
                    modifier = Modifier.padding(start = 10.dp)) { Text("Quelle öffnen") }
                if (e.layer == "stations" || e.layer == "cityweather" || (e.layer == "radiation" && e.id.startsWith("bfs:"))) TextButton(onClick = { model.historyOf = e }) { Text("Verlauf") }
                if (e.layer == "aircraft" || e.layer == "ships") Text(if (Tracks.get(e.id).size >= 2) "Spur der letzten Stunden eingezeichnet" else "Spur: noch keine Bewegung aufgezeichnet",
                    color = Muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically).padding(start = 10.dp))
            }
        }
    }
}

internal fun hoursLabel(h: Int) = when (h) { 0 -> "alle"; 1 -> "1 Std"; 6 -> "6 Std"; 24 -> "24 Std"; 48 -> "48 Std"; 168 -> "7 Tage"; else -> "$h Std" }

@Composable
private fun ActionChip(label: String, on: Boolean, onClick: () -> Unit) {
    Surface(Modifier.clip(CircleShape).clickable(onClick = onClick), shape = CircleShape,
        color = if (on) AccentBg else Panel.copy(alpha = .94f), border = BorderStroke(1.dp, if (on) Accent else Line), shadowElevation = 3.dp) {
        Text(label, fontSize = 13.sp, color = Text1, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
private fun LayerChip(l: Layer, on: Boolean, error: Boolean, onClick: () -> Unit) {
    val c = Color(l.color)
    Surface(Modifier.clip(CircleShape).clickable(onClick = onClick), shape = CircleShape,
        color = if (on) c.copy(alpha = .2f).compositeOver(Panel) else Panel.copy(alpha = .94f),
        border = BorderStroke(1.dp, if (on) c.copy(alpha = .8f) else Line), shadowElevation = 3.dp) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (on) c else Muted.copy(alpha = .5f)))
            Spacer(Modifier.width(7.dp))
            Text(l.label.substringBefore(" ("), fontSize = 13.sp, color = if (on) Text1 else Muted)
            if (error) Text("  !", fontSize = 12.sp, color = Warn, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LayersSheet(model: AppModel, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Ebenen", fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.padding(horizontal = 20.dp))
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            for (g in Catalog.groups) {
                item(key = g) { Text(g.uppercase(), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 6.dp)) }
                items(Catalog.layers.filter { it.group == g }, key = { it.id }) { l -> LayerRow(model, l) }
            }
        }
    }
}

@Composable
private fun LayerRow(model: AppModel, l: Layer) {
    val on = model.visible[l.id] == true
    val st = model.status[l.id]
    val c = Color(l.color)
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).background(if (on) PanelHi else Color.Transparent)
        .clickable { model.setVisible(l.id, !on) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(c.copy(alpha = if (on) .22f else .1f)), contentAlignment = Alignment.Center) {
            Box(Modifier.size(11.dp).clip(CircleShape).background(c.copy(alpha = if (on) 1f else .5f)))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(l.label, fontSize = 14.sp, color = if (on) Text1 else Muted, lineHeight = 19.sp)
            if (on && l.fetch != null) Text(when (st?.state) {
                "loading" -> "lädt …"
                "error" -> "Fehler: ${st.message.take(60)}"
                "ok" -> (if (st.count > 0) "${st.count} Einträge · " else "") + ago(st.time)
                else -> ""
            }, fontSize = 12.sp, color = if (st?.state == "error") Warn else Muted)
        }
        Switch(checked = on, onCheckedChange = { model.setVisible(l.id, it) })
    }
}

/** Aufklappbare Karte in den Einstellungen; der Inhalt wird erst beim Öffnen aufgebaut. */
@Composable
private fun Section(title: String, summary: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Surface(Modifier.padding(top = 12.dp), shape = RoundedCornerShape(16.dp), color = PanelHi) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(summary, color = Muted, fontSize = 12.sp)
                }
                Text(if (open) "▲" else "▼", color = Muted, fontSize = 11.sp)
            }
            if (open) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), content = content)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(model: AppModel, close: () -> Unit) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> model.enableNotify(ok) }
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = Text1, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Einstellungen", fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.padding(horizontal = 4.dp))

            if (model.mapProgress >= 0) Column(Modifier.padding(top = 12.dp)) {
                Text("Lade ${model.mapBusy} … ${(model.mapProgress * 100).toInt()} % ${model.mapStep}", color = Muted, fontSize = 12.sp)
                LinearProgressIndicator(progress = { model.mapProgress }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Text("Bitte die App offen lassen. Nach einem Abbruch geht es beim nächsten Antippen weiter.", color = Muted, fontSize = 12.sp)
            }
            if (model.mapError.isNotBlank()) Text("Fehler: ${model.mapError}", color = Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))

            val regions = model.states.size + model.countries.size
            Section("Offline-Karte", if (regions == 0) "Länder für unterwegs ohne Netz laden" else "$regions Gebiet(e) geladen") {
                Text("Die grobe Weltkarte ist immer dabei. Dazu lädst du Länder mit allen Straßen und Häusern; sie funktionieren ohne Netz.", color = Muted, fontSize = 12.sp)
                if (!model.mapFile.exists() && model.mapProgress < 0) TextButton(onClick = { model.loadWorld() }) { Text("Weltkarte laden (15 MB)") }
                Text("Deutschland", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                for ((code, name, size) in STATES) {
                    Row(Modifier.fillMaxWidth().clickable { model.toggleState(code) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = code in model.states, onCheckedChange = { model.toggleState(code) })
                        Text(name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(size, color = Muted, fontSize = 12.sp)
                    }
                }
                Text("Andere Länder", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                for (iso in model.countries) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val name = model.allCountries.firstOrNull { it.first == iso }?.second ?: iso
                        Text("$name (%.2f GB)".format(model.countryFile(iso).length() / 1e9), fontSize = 14.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { model.removeCountry(iso) }) { Text("Löschen") }
                    }
                }
                var pick by remember { mutableStateOf(false) }
                OutlinedButton(onClick = { pick = true }, enabled = model.mapProgress < 0) { Text("Land hinzufügen") }
                if (pick) CountryDialog(model) { pick = false }
            }

            Section("Warnungen melden", if (model.notify) "An, ab Stufe ${SevName[model.notifyMin]}" else "Aus") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Neue Meldungen von NINA, KATWARN und MoWaS als Benachrichtigung, auch wenn die App zu ist.", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
                    Switch(checked = model.notify, onCheckedChange = { on ->
                        if (on && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else model.enableNotify(on)
                    })
                }
                if (model.notify) {
                    Text("Melden ab Stufe", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((v, t) in listOf(2 to "Mittel", 3 to "Hoch", 4 to "Extrem")) FilterChip(selected = model.notifyMin == v, onClick = { model.chooseNotifyMin(v) }, label = { Text(t) })
                    }
                }
            }

            val errors = Catalog.layers.count { model.visible[it.id] == true && model.status[it.id]?.state == "error" }
            Section("Datenquellen", if (errors > 0) "$errors mit Fehler" else "Stand der eingeschalteten Ebenen") {
                Button(onClick = { model.refresh() }, enabled = !model.refreshing) { Text(if (model.refreshing) "Lädt …" else "Alle aktualisieren") }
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
                            }, fontSize = 12.sp, color = if (st.state == "error") Warn else Muted)
                        }
                    }
                }
            }

            Section("KI-Lagebericht", if (Brief.configured(model.prefs)) "Dienst eingerichtet" else "Optional, mit eigenem Dienst") { AiSettings(model) }

            Section("Militärschiffe (AIS)", "Optional, kostenloser Schlüssel") {
                var ais by remember { mutableStateOf(model.prefs.getString("ais_key", "") ?: "") }
                Text("Kostenloser Schlüssel von aisstream.io. Die App hört bei jedem Abruf kurz zu und merkt sich erkannte Militärschiffe – die Ebene füllt sich also nach und nach. Kriegsschiffe schalten AIS im Einsatz oft ab.", color = Muted, fontSize = 12.sp)
                OutlinedTextField(value = ais, onValueChange = { ais = it; model.prefs.edit().putString("ais_key", it.trim()).apply() }, label = { Text("AIS-Schlüssel") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }

            val version = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
            Text("OpenRisk $version · quelloffen auf github.com/phillhf/openrisk", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 16.dp, start = 4.dp))
        }
    }
}

@Composable
private fun AiSettings(model: AppModel) {
    var provider by remember { mutableStateOf(model.prefs.getString("ai_provider", "") ?: "") }
    var url by remember { mutableStateOf(model.prefs.getString("ai_url", "") ?: "") }
    var model2 by remember { mutableStateOf(model.prefs.getString("ai_model", "") ?: "") }
    var key by remember { mutableStateOf(model.prefs.getString("ai_key", "") ?: "") }
    Text("Wähle einen Dienst und trage Adresse, Modell und (falls nötig) deinen Schlüssel ein. Der Schlüssel bleibt auf diesem Gerät.", color = Muted, fontSize = 12.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in Brief.providers) FilterChip(selected = provider == p[0], onClick = {
            provider = p[0]; url = p[2]; model2 = p[3]
            model.prefs.edit().putString("ai_provider", p[0]).putString("ai_url", p[2]).putString("ai_model", p[3]).apply()
        }, label = { Text(p[1]) })
    }
    if (provider.isBlank()) return
    OutlinedTextField(value = url, onValueChange = { url = it; model.prefs.edit().putString("ai_url", it).apply() }, label = { Text("Adresse") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    OutlinedTextField(value = model2, onValueChange = { model2 = it; model.prefs.edit().putString("ai_model", it).apply() }, label = { Text("Modell") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    if (provider != "ollama") OutlinedTextField(value = key, onValueChange = { key = it; model.prefs.edit().putString("ai_key", it).apply() }, label = { Text("API-Schlüssel") }, singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    TextButton(onClick = { provider = ""; url = ""; model2 = ""; key = ""; model.prefs.edit().remove("ai_provider").remove("ai_url").remove("ai_model").remove("ai_key").apply() }) { Text("Dienst entfernen") }
}

@Composable
private fun CountryDialog(model: AppModel, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("Abbrechen") } },
        title = { Text("Land hinzufügen") },
        text = {
            Column {
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Suchen") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.fillMaxWidth().height(360.dp)) {
                    val found = model.allCountries.filter { it.first !in model.countries && it.second.contains(query.trim(), ignoreCase = true) }
                    items(found, key = { it.first }) { c ->
                        Text(c.second, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { model.addCountry(c.first); close() }.padding(vertical = 12.dp))
                    }
                }
            }
        },
    )
}
