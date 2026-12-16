package com.amanfamily.app.ui.parent

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.data.LocationPolicy
import com.amanfamily.app.location.FamilyLocation
import com.amanfamily.app.location.Point
import com.amanfamily.app.location.Zone
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.Pill
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.rememberActions
import com.amanfamily.app.ui.rememberRemote
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import androidx.compose.foundation.layout.Box
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

private fun initMaps(c: Context) {
    val cfg = Configuration.getInstance()
    cfg.userAgentValue = c.packageName  // the OpenStreetMap tile servers ask every app to identify itself
    cfg.osmdroidBasePath = File(c.cacheDir, "osmdroid")
    cfg.osmdroidTileCache = File(c.cacheDir, "osmdroid/tiles")
}

private fun ago(ts: Long, now: Long = System.currentTimeMillis()) =
    DateUtils.getRelativeTimeSpanString(ts * 1000, now, 60_000).toString()

/**
 * Where the children are, on an OpenStreetMap map. Without [childId]: the last position of every device.
 * With it: that child's route for a day, their safe places (long-press the map to add one) and sharing settings.
 */
@Composable
fun LocationScreen(nav: NavHostController, childId: String?) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val snack = remember { SnackbarHostState() }
    val act = rememberActions(snack)
    var dayOffset by remember { mutableIntStateOf(0) }
    var bump by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { FamilyLocation.changes.collect { if (childId == null || it == childId) bump++ } }

    val family = rememberRemote("fam") { app.parentApi.family() }
    val points = rememberRemote(childId, dayOffset, bump, pollMs = 60_000) {
        if (childId == null) FamilyLocation.latest(app) else {
            val day = LocalDate.now().minusDays(dayOffset.toLong())
            val since = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
            FamilyLocation.history(app, childId, since, since + 86_400)
        }
    }
    var zones by remember { mutableStateOf<List<Zone>>(emptyList()) }
    var zonesReadable by remember { mutableStateOf(true) }
    LaunchedEffect(childId) {
        if (childId != null) runCatching { FamilyLocation.zones(app, childId) }.onSuccess {
            zonesReadable = it != null; zones = it ?: emptyList()
        }
    }
    var newZoneAt by remember { mutableStateOf<GeoPoint?>(null) }
    val names = family.data?.children?.associate { it.id to it.name } ?: emptyMap()
    val detail = rememberRemote("child", childId) { childId?.let { app.parentApi.child(it) } }
    val child = detail.data ?: family.data?.children?.firstOrNull { it.id == childId }
    val askedMsg = stringResource(R.string.loc_asked)
    val offlineMsg = stringResource(R.string.loc_offline)

    // "Where is my child now": centre the map on the newest position, and again when the fresh one arrives.
    var focus by remember { mutableIntStateOf(0) }
    var follow by remember { mutableStateOf(false) }
    LaunchedEffect(points.data) { if (follow) focus++ }

    fun locate(id: String) = act.run {
        follow = true; focus++
        val n = FamilyLocation.locate(app, id)
        snack.showSnackbar(if (n > 0) askedMsg else offlineMsg)
    }

    AmanScaffold(
        title = child?.name?.let { "📍 $it" } ?: stringResource(R.string.loc_title),
        onBack = { nav.popBackStack() },
        snackbar = snack,
        actions = {
            IconButton(onClick = { points.reload() }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
            if (childId != null) IconButton(onClick = { locate(childId) }, modifier = Modifier.semantics { contentDescription = "locate-now" }) {
                Icon(Icons.Default.MyLocation, stringResource(R.string.loc_locate))
            }
        },
    ) { mod ->
        Column(mod.fillMaxSize()) {
            val pts = points.data ?: emptyList()
            Box(Modifier.fillMaxWidth().height(340.dp)) {
                OsmMap(Modifier.fillMaxSize(), pts, zones, names, childId != null, focus,
                    onLongPress = if (childId != null) { p -> newZoneAt = p } else null)
                androidx.compose.material3.SmallFloatingActionButton(
                    onClick = { follow = true; focus++ },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).semantics { contentDescription = "center-map" },
                ) { Icon(Icons.Default.MyLocation, stringResource(R.string.loc_center)) }
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Spacer(Modifier.height(4.dp)); Text(stringResource(R.string.loc_e2e), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline) }
                if (childId == null) {
                    val byChild = pts.groupBy { it.wire.childId }
                    items(family.data?.children ?: emptyList(), key = { it.id }) { c ->
                        SectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(c.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { locate(c.id) }) { Text(stringResource(R.string.loc_where_now)) }
                            }
                            val mine = byChild[c.id].orEmpty()
                            if (mine.isEmpty()) Text(stringResource(R.string.loc_none), style = MaterialTheme.typography.bodySmall)
                            mine.forEach { p -> PointLine(p) }
                            TextButton(onClick = { nav.navigate(com.amanfamily.app.Routes.map(c.id)) }, modifier = Modifier.semantics { contentDescription = "loc-child-${c.id}" }) {
                                Text(stringResource(R.string.loc_history))
                            }
                        }
                    }
                } else {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0 to R.string.today, 1 to R.string.yesterday).forEach { (d, label) ->
                                FilterChip(selected = dayOffset == d, onClick = { dayOffset = d }, label = { Text(stringResource(label)) })
                            }
                        }
                        val readable = pts.count { it.data != null }
                        Text(if (readable > 0) stringResource(R.string.loc_points_n, readable) else stringResource(R.string.loc_none_day),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { contentDescription = "loc-info" })
                        pts.lastOrNull { it.data != null }?.let { PointLine(it) }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.loc_zones)) {
                            Text(stringResource(R.string.loc_zones_help_phone), style = MaterialTheme.typography.bodySmall)
                            if (!zonesReadable) Text(stringResource(R.string.loc_zones_unreadable), color = MaterialTheme.colorScheme.error)
                            zones.forEach { z ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("🏠 ${z.name} · ${stringResource(R.string.loc_radius_m, z.r)}", Modifier.weight(1f))
                                    IconButton(onClick = {
                                        val next = zones - z
                                        act.run { FamilyLocation.saveZones(app, childId, next); zones = next }
                                    }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                                }
                            }
                        }
                    }
                    child?.policy?.let { pol ->
                        item {
                            SharingCard(pol.location) { lp ->
                                act.run(app.getString(R.string.saved)) { app.parentApi.savePolicy(childId, pol.copy(location = lp)); detail.reload() }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    newZoneAt?.let { at ->
        var name by remember { mutableStateOf("") }
        var radius by remember { mutableIntStateOf(200) }
        AlertDialog(
            onDismissRequest = { newZoneAt = null },
            title = { Text(stringResource(R.string.loc_zone_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.loc_zone_name)) }, singleLine = true,
                        modifier = Modifier.semantics { contentDescription = "zone-name" })
                    Text(stringResource(R.string.loc_radius))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(100, 200, 500, 1000).forEach { m ->
                            FilterChip(selected = radius == m, onClick = { radius = m }, label = { Text(stringResource(R.string.loc_radius_m, m)) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val z = Zone(com.amanfamily.app.chat.ChatCrypto.b64(com.amanfamily.app.chat.ChatCrypto.random(9)), name.trim(),
                        Math.round(at.latitude * 1e6) / 1e6, Math.round(at.longitude * 1e6) / 1e6, radius)
                    val next = zones + z
                    newZoneAt = null
                    act.run(app.getString(R.string.saved)) { FamilyLocation.saveZones(app, childId!!, next); zones = next }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { newZoneAt = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PointLine(p: Point) {
    val d = p.data
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (p.wire.reason == "sos") Pill("SOS", MaterialTheme.colorScheme.error)
        if (p.wire.reason == "battery") Pill("🔋", MaterialTheme.colorScheme.tertiary)
        Text(buildString {
            append(p.wire.device); append(" · "); append(ago(p.wire.created))
            if (d != null) {
                append(" · ±${d.acc.toInt()} m")
                d.bat?.let { append(" · 🔋$it%") }
                d.zone?.let { append(" · 🏠 ${it.name}") }
            }
        }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        if (d == null) Text(stringResource(R.string.loc_locked_other), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun SharingCard(lp: LocationPolicy, onChange: (LocationPolicy) -> Unit) {
    SectionCard(title = stringResource(R.string.loc_sharing)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.loc_enabled), Modifier.weight(1f))
            Switch(lp.enabled, { onChange(lp.copy(enabled = it)) })
        }
        Text(stringResource(R.string.loc_interval))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(5, 15, 30, 60).forEach { m ->
                FilterChip(selected = lp.intervalMinutes == m, onClick = { onChange(lp.copy(intervalMinutes = m)) },
                    label = { Text(com.amanfamily.app.ui.minutesText(m)) })
            }
        }
        Text(stringResource(R.string.loc_sharing_help), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun OsmMap(
    modifier: Modifier,
    points: List<Point>,
    zones: List<Zone>,
    names: Map<String, String>,
    route: Boolean,
    focus: Int,
    onLongPress: ((GeoPoint) -> Unit)?,
) {
    val ctx = LocalContext.current
    val map = remember {
        initMaps(ctx)
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(4.0)
            controller.setCenter(GeoPoint(24.7, 46.7))
            contentDescription = "osm-map"
        }
    }
    var fitted by remember { mutableStateOf(false) }
    var focused by remember { mutableIntStateOf(0) }
    DisposableEffect(map) {
        map.onResume()
        onDispose { map.onPause(); map.onDetach() }
    }
    AndroidView({ map }, modifier) { m ->
        m.overlays.clear()
        if (onLongPress != null) m.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?) = false
            override fun longPressHelper(p: GeoPoint?): Boolean { p?.let(onLongPress); return true }
        }))
        zones.forEach { z ->
            m.overlays.add(Polygon(m).apply {
                this.setPoints(Polygon.pointsAsCircle(GeoPoint(z.lat, z.lon), z.r.toDouble()))
                fillPaint.color = 0x222563EB
                outlinePaint.color = 0xFF2563EB.toInt()
                outlinePaint.strokeWidth = 4f
                title = "🏠 " + z.name
            })
        }
        val readable = points.filter { it.data != null }
        val geo = readable.map { GeoPoint(it.data!!.lat, it.data.lon) }
        if (route && geo.size > 1) m.overlays.add(Polyline(m).apply {
            setPoints(geo)
            outlinePaint.color = 0xAA0F766E.toInt()
            outlinePaint.strokeWidth = 8f
        })
        val pins = if (route) listOfNotNull(readable.lastOrNull()) + readable.filter { it.wire.reason == "sos" } else readable
        pins.distinct().forEach { p ->
            m.overlays.add(Marker(m).apply {
                position = GeoPoint(p.data!!.lat, p.data.lon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = (names[p.wire.childId] ?: "") + " · " + p.wire.device
                snippet = (if (p.wire.reason == "sos") "SOS · " else "") + ago(p.wire.created)
            })
        }
        // The map can only frame a place once it knows its own size: wait for the first layout.
        fun whenLaidOut(block: () -> Unit) = if (m.width > 0 && m.height > 0) m.post(block) else m.addOnFirstLayoutListener { _, _, _, _, _ -> block() }
        val newest = geo.lastOrNull()
        if (focus != focused && newest != null) {
            focused = focus
            fitted = true
            whenLaidOut { m.controller.setZoom(17.0); m.controller.animateTo(newest) }
        } else if (!fitted) {
            // Open on the child (newest position), not on a box around everything that may leave them off-centre.
            val target = newest ?: zones.firstOrNull()?.let { GeoPoint(it.lat, it.lon) }
            if (!route && geo.size > 1) {
                // The family view: frame every child.
                fitted = true
                whenLaidOut { m.zoomToBoundingBox(BoundingBox.fromGeoPoints(geo).increaseByScale(1.4f), false) }
            } else if (target != null) {
                fitted = true
                whenLaidOut { m.controller.setZoom(16.0); m.controller.setCenter(target) }
            }
        }
        m.invalidate()
    }
}
