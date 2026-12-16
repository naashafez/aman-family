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
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.MyLocation
import com.amanfamily.app.location.Zones
import com.amanfamily.app.location.RoutePoint
import com.amanfamily.app.location.SafeRoute
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.NotificationsActive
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
    var doc by remember { mutableStateOf(Zones()) }
    val zones = doc.zones
    var zonesReadable by remember { mutableStateOf(true) }
    LaunchedEffect(childId) {
        if (childId != null) runCatching { FamilyLocation.places(app, childId) }.onSuccess {
            zonesReadable = it != null; doc = it ?: Zones()
        }
    }
    fun save(next: Zones) = act.run(app.getString(R.string.saved)) { FamilyLocation.savePlaces(app, childId!!, next); doc = next }
    var newZoneAt by remember { mutableStateOf<GeoPoint?>(null) }
    // Drawing a route: each tap on the map adds a point.
    var drawing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<List<GeoPoint>>(emptyList()) }
    var namingRoute by remember { mutableStateOf(false) }
    val names = family.data?.children?.associate { it.id to it.name } ?: emptyMap()
    val detail = rememberRemote("child", childId) { childId?.let { app.parentApi.child(it) } }
    val child = detail.data ?: family.data?.children?.firstOrNull { it.id == childId }
    val askedMsg = stringResource(R.string.loc_asked)
    val offlineMsg = stringResource(R.string.loc_offline)
    val noMapsMsg = stringResource(R.string.loc_no_maps)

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
                    onLongPress = if (childId != null && !drawing) { p -> newZoneAt = p } else null,
                    routes = doc.routes, draft = draft,
                    onTap = if (drawing) { p -> draft = draft + p } else null)
                if (drawing) Row(Modifier.align(Alignment.TopCenter).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    androidx.compose.material3.FilledTonalButton(onClick = { draft = draft.dropLast(1) }, enabled = draft.isNotEmpty()) {
                        Text(stringResource(R.string.route_undo)) }
                    androidx.compose.material3.FilledTonalButton(onClick = { drawing = false; draft = emptyList() }) {
                        Text(stringResource(R.string.cancel)) }
                    androidx.compose.material3.Button(onClick = { namingRoute = true }, enabled = draft.size >= 2,
                        modifier = Modifier.semantics { contentDescription = "route-done" }) { Text(stringResource(R.string.route_done)) }
                }
                // Drive or walk to the child: hands the newest position to the phone's maps app (the parent picks which).
                val dest = pts.lastOrNull { it.data != null }?.data
                if (childId != null && dest != null && !drawing) androidx.compose.material3.ExtendedFloatingActionButton(
                    onClick = { if (!openDirections(ctx, dest.lat, dest.lon, child?.name ?: "")) act.run { snack.showSnackbar(noMapsMsg) } },
                    icon = { Icon(Icons.Default.Directions, null) },
                    text = { Text(stringResource(R.string.loc_navigate)) },
                    modifier = Modifier.align(Alignment.BottomStart).padding(12.dp).semantics { contentDescription = "navigate-to" },
                )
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
                                val last = byChild[c.id].orEmpty().lastOrNull { it.data != null }?.data
                                if (last != null) IconButton(onClick = { if (!openDirections(ctx, last.lat, last.lon, c.name)) act.run { snack.showSnackbar(noMapsMsg) } }) {
                                    Icon(Icons.Default.Directions, stringResource(R.string.loc_navigate))
                                }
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
                                    // the bell: ring an alarm on the parents' phones when the child leaves this place
                                    IconButton(onClick = { save(doc.copy(zones = zones.map { if (it.id == z.id) it.copy(alarm = !it.alarm) else it })) }) {
                                        Icon(if (z.alarm) Icons.Default.NotificationsActive else Icons.Default.NotificationsOff,
                                            stringResource(R.string.zone_alarm), tint = if (z.alarm) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline)
                                    }
                                    IconButton(onClick = { save(doc.copy(zones = zones - z)) }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                                }
                            }
                            if (zones.isNotEmpty()) Text(stringResource(R.string.zone_alarm_help), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.routes_title)) {
                            Text(stringResource(R.string.routes_help), style = MaterialTheme.typography.bodySmall)
                            doc.routes.forEach { r ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("🛣️ ${r.name} · ±${r.w} m", Modifier.weight(1f))
                                    IconButton(onClick = { save(doc.copy(routes = doc.routes - r)) }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                                }
                            }
                            OutlinedButton(onClick = { drawing = true; draft = emptyList() }, enabled = zonesReadable && !drawing,
                                modifier = Modifier.semantics { contentDescription = "route-draw" }) { Text(stringResource(R.string.route_draw)) }
                            if (drawing) Text(stringResource(R.string.route_drawing_help), color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall)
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
        var alarm by remember { mutableStateOf(true) }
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.zone_alarm), Modifier.weight(1f))
                        Switch(alarm, { alarm = it })
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val z = Zone(com.amanfamily.app.chat.ChatCrypto.b64(com.amanfamily.app.chat.ChatCrypto.random(9)), name.trim(),
                        Math.round(at.latitude * 1e6) / 1e6, Math.round(at.longitude * 1e6) / 1e6, radius, alarm)
                    newZoneAt = null
                    save(doc.copy(zones = zones + z))
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { newZoneAt = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (namingRoute) {
        var name by remember { mutableStateOf("") }
        var width by remember { mutableIntStateOf(200) }
        AlertDialog(
            onDismissRequest = { namingRoute = false },
            title = { Text(stringResource(R.string.route_save)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.route_name)) }, singleLine = true,
                        modifier = Modifier.semantics { contentDescription = "route-name" })
                    Text(stringResource(R.string.route_width))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(100, 200, 400).forEach { m ->
                            FilterChip(selected = width == m, onClick = { width = m }, label = { Text(stringResource(R.string.loc_radius_m, m)) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val r = SafeRoute(com.amanfamily.app.chat.ChatCrypto.b64(com.amanfamily.app.chat.ChatCrypto.random(9)), name.trim(),
                        draft.map { RoutePoint(Math.round(it.latitude * 1e6) / 1e6, Math.round(it.longitude * 1e6) / 1e6) }, width)
                    namingRoute = false; drawing = false; draft = emptyList()
                    save(doc.copy(routes = doc.routes + r))
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { namingRoute = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * Opens directions to a place in a maps app. Google Maps is asked to start navigating straight away;
 * every other maps app (Waze, Yandex, Organic Maps...) gets the place and offers its own route.
 * With several apps the parent chooses; the phone can remember the choice.
 */
fun openDirections(ctx: Context, lat: Double, lon: Double, label: String): Boolean {
    val geo = android.net.Uri.parse("geo:$lat,$lon?q=$lat,$lon(${android.net.Uri.encode(label.ifBlank { "📍" })})")
    val apps = ctx.packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_VIEW, geo), 0)
        .map { it.activityInfo.packageName }.distinct()
    val intents = apps.map { pkg ->
        val uri = if (pkg == "com.google.android.apps.maps") android.net.Uri.parse("google.navigation:q=$lat,$lon") else geo
        android.content.Intent(android.content.Intent.ACTION_VIEW, uri).setPackage(pkg)
    }
    val launch = when {
        intents.isEmpty() -> android.content.Intent(android.content.Intent.ACTION_VIEW, geo)
        intents.size == 1 -> intents[0]
        else -> android.content.Intent.createChooser(intents[0], ctx.getString(R.string.loc_navigate))
            .putExtra(android.content.Intent.EXTRA_INITIAL_INTENTS, intents.drop(1).toTypedArray())
    }
    return try { ctx.startActivity(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }
    catch (_: android.content.ActivityNotFoundException) { false }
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
    routes: List<SafeRoute> = emptyList(),
    draft: List<GeoPoint> = emptyList(),
    onTap: ((GeoPoint) -> Unit)? = null,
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
        if (onLongPress != null || onTap != null) m.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean { if (onTap == null) return false; p?.let(onTap); return true }
            override fun longPressHelper(p: GeoPoint?): Boolean { if (onLongPress == null) return false; p?.let(onLongPress); return true }
        }))
        routes.forEach { r ->
            m.overlays.add(Polyline(m).apply {
                setPoints(r.points.map { GeoPoint(it.lat, it.lon) })
                outlinePaint.color = 0x667C3AED
                outlinePaint.strokeWidth = 18f
                outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                title = "🛣️ " + r.name
            })
        }
        if (draft.isNotEmpty()) m.overlays.add(Polyline(m).apply {
            setPoints(if (draft.size == 1) listOf(draft[0], draft[0]) else draft)
            outlinePaint.color = 0xFFE11D48.toInt()
            outlinePaint.strokeWidth = 10f
            outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
        })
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
