package com.amanfamily.app.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.amanfamily.app.AmanApp
import com.amanfamily.app.chat.Chat
import com.amanfamily.app.chat.ChatHeader
import com.amanfamily.app.data.AmanJson
import com.amanfamily.app.data.ApiClient
import com.amanfamily.app.data.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// ------------------------------------------------------------------ wire --
/** What is inside an encrypted position (only the family's apps can read it). */
@Serializable
data class LocPayload(
    val lat: Double,
    val lon: Double,
    val acc: Float = 0f,
    val t: Long = 0,
    val bat: Int? = null,
    val spd: Float? = null,
    val zone: ZoneHit? = null,
)

@Serializable data class ZoneHit(val id: String, val name: String, val action: String)  // action: enter | leave
/** A safe place. [alarm]: ring a loud alarm on the parents' phones when the child leaves it. */
@Serializable data class Zone(val id: String, val name: String, val lat: Double, val lon: Double, val r: Int, val alarm: Boolean = true)
@Serializable data class RoutePoint(val lat: Double, val lon: Double)
/** A way the child usually takes (e.g. home to school), drawn by a parent; [w] is how far off it still counts as on it, in metres. */
@Serializable data class SafeRoute(val id: String, val name: String, val points: List<RoutePoint>, val w: Int = 200)
@Serializable data class Zones(val zones: List<Zone> = emptyList(), val routes: List<SafeRoute> = emptyList())

@Serializable
data class LocPointWire(
    val id: String,
    @SerialName("child_id") val childId: String,
    @SerialName("device_id") val deviceId: String,
    val device: String = "",
    val reason: String = "auto",
    val created: Long,
    val seq: Long = 0,
    val header: ChatHeader? = null,
    val body: String? = null,
    val key: String? = null,
)

@Serializable private data class Points(val points: List<LocPointWire>)
@Serializable private data class ZonesWire(val version: Int = 0, val header: ChatHeader? = null, val body: String? = null,
                                           val key: String? = null, val stale: Boolean = false)
@Serializable private data class ZonesResp(val zones: ZonesWire? = null)
@Serializable private data class LocationIn(val header: ChatHeader, val body: String, val keys: Map<String, String>, val reason: String)
@Serializable private data class ZonesIn(@SerialName("child_id") val childId: String, val header: ChatHeader, val body: String, val keys: Map<String, String>)
@Serializable private data class LocateIn(@SerialName("child_id") val childId: String)
@Serializable data class LocateOut(val devices: Int = 0)

/** A decrypted position for the map. [data] is null when it was encrypted for another of the family's apps. */
data class Point(val wire: LocPointWire, val data: LocPayload?)

/** Distance in metres between two coordinates. */
fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(a), sqrt(1 - a))
}

/**
 * Pure safe-place logic, kept apart for unit tests: which places the child is in now, and the arrivals
 * and departures since [wasInside]. A place is left only when clearly outside (radius + accuracy margin),
 * so a jumpy GPS fix at the edge does not send "left home / arrived home" over and over.
 */
object ZoneLogic {
    fun evaluate(zones: List<Zone>, wasInside: Set<String>, lat: Double, lon: Double, acc: Float): Pair<Set<String>, List<ZoneHit>> {
        val now = HashSet<String>()
        val hits = ArrayList<ZoneHit>()
        val margin = maxOf(50.0, acc.toDouble().coerceAtMost(300.0))
        for (z in zones) {
            val d = distanceM(lat, lon, z.lat, z.lon)
            val inside = if (z.id in wasInside) d <= z.r + margin else d <= z.r && acc <= maxOf(z.r * 2f, 150f)
            if (inside) now.add(z.id)
            if (inside && z.id !in wasInside) hits.add(ZoneHit(z.id, z.name, "enter"))
            if (!inside && z.id in wasInside) hits.add(ZoneHit(z.id, z.name, "leave"))
        }
        return now to hits
    }
}

/**
 * Pure route logic: the child is off their routes when outside every safe place and farther than the route's
 * width (plus a GPS margin) from every route. Without routes nobody is ever "off route".
 */
object RouteLogic {
    /** Shortest distance in metres from a point to a polyline (flat-earth approximation, fine at city scale). */
    fun distanceToRoute(r: SafeRoute, lat: Double, lon: Double): Double {
        if (r.points.isEmpty()) return Double.MAX_VALUE
        if (r.points.size == 1) return distanceM(lat, lon, r.points[0].lat, r.points[0].lon)
        val mLat = 111_320.0
        val mLon = 111_320.0 * cos(Math.toRadians(lat))
        var best = Double.MAX_VALUE
        for (i in 0 until r.points.size - 1) {
            val a = r.points[i]; val b = r.points[i + 1]
            val ax = (a.lon - lon) * mLon; val ay = (a.lat - lat) * mLat
            val bx = (b.lon - lon) * mLon; val by = (b.lat - lat) * mLat
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            best = minOf(best, sqrt(px * px + py * py))
        }
        return best
    }

    /** The route the child strayed from, or null when on a route (or there are none). */
    fun offRoute(routes: List<SafeRoute>, lat: Double, lon: Double, acc: Float): SafeRoute? {
        if (routes.isEmpty()) return null
        val margin = maxOf(30.0, acc.toDouble().coerceAtMost(200.0))
        val near = routes.minByOrNull { distanceToRoute(it, lat, lon) - it.w } ?: return null
        return if (routes.all { distanceToRoute(it, lat, lon) > it.w + margin }) near else null
    }
}

/**
 * Location on the child's phone: takes a fix every few minutes (as the parents set), encrypts it for the
 * family's apps and sends it; checks the safe places itself; answers "where are you now?" and SOS at once.
 */
object Locator {
    private const val TAG = "AmanLocation"
    private val lock = Mutex()
    private val executor = Executors.newSingleThreadExecutor()

    private fun sp(c: Context) = c.getSharedPreferences("aman_location", Context.MODE_PRIVATE)

    fun reset(c: Context) = sp(c).edit { clear() }

    fun permitted(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun precise(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** "Allow all the time": needed to send the position while the child uses other apps. */
    fun background(c: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun enabledByParents(app: AmanApp) = app.prefs.state.value?.policy?.location?.enabled ?: true

    /** True when the phone is sharing its position: shown to the child, who always knows. */
    fun sharing(app: AmanApp) = app.prefs.role == Role.CHILD && enabledByParents(app) && permitted(app)

    fun lastSentAt(c: Context) = sp(c).getLong("last_at", 0)

    // ------------------------------------------------------------ getting a fix
    @SuppressLint("MissingPermission")
    private suspend fun single(lm: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { cont ->
            if (Build.VERSION.SDK_INT >= 30) {
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                lm.getCurrentLocation(provider, cancel, executor) { if (cont.isActive) cont.resume(it) }
            } else {
                val l = object : LocationListener {
                    override fun onLocationChanged(location: Location) { if (cont.isActive) cont.resume(location) }
                    @Deprecated("old API") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) = Unit
                    override fun onProviderEnabled(p: String) = Unit
                    override fun onProviderDisabled(p: String) { if (cont.isActive) cont.resume(null) }
                }
                cont.invokeOnCancellation { lm.removeUpdates(l) }
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, l, Looper.getMainLooper())
            }
        }

    /**
     * A good-enough position as fast as possible, for "where is my child now": a very recent known position
     * at once, else the first fresh one that is accurate to [goodM] metres, else the best within ~25 seconds.
     */
    @SuppressLint("MissingPermission")
    suspend fun quickFix(c: Context, goodM: Float = 60f): Location? {
        if (!permitted(c)) return null
        val lm = c.getSystemService(LocationManager::class.java) ?: return null
        val providers = usable(c, lm)
        providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 45_000 && it.hasAccuracy() && it.accuracy <= goodM }
            .minByOrNull { it.accuracy }?.let { return it }
        val results = kotlinx.coroutines.channels.Channel<Location?>(providers.size)
        return coroutineScope {
            val jobs = providers.map { p -> launch { results.send(runCatching { withTimeoutOrNull(25_000) { single(lm, p) } }.getOrNull()) } }
            var best: Location? = null
            repeat(providers.size) {
                val l = results.receive() ?: return@repeat
                if (best == null || (l.hasAccuracy() && l.accuracy < (best?.accuracy ?: 9999f))) best = l
                if (l.hasAccuracy() && l.accuracy <= goodM) { jobs.forEach { it.cancel() }; return@coroutineScope l }
            }
            best ?: providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .filter { System.currentTimeMillis() - it.time < 10 * 60_000 }.minByOrNull { if (it.hasAccuracy()) it.accuracy else 9999f }
        }
    }

    private fun usable(c: Context, lm: LocationManager) = buildList {
        if (precise(c)) add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
    }.filter { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) || p == LocationManager.FUSED_PROVIDER }
        .filter { p -> runCatching { lm.allProviders.contains(p) }.getOrDefault(false) }

    /** The best position available within ~25 seconds (GPS and network asked together), else a recent known one. */
    @SuppressLint("MissingPermission")
    suspend fun fix(c: Context): Location? {
        if (!permitted(c)) return null
        val lm = c.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (precise(c)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
        }.filter { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) || p == LocationManager.FUSED_PROVIDER }
            .filter { p -> runCatching { lm.allProviders.contains(p) }.getOrDefault(false) }
        val fresh = coroutineScope {
            providers.map { p -> async { runCatching { withTimeoutOrNull(25_000) { single(lm, p) } }.getOrNull() } }.awaitAll()
        }.filterNotNull()
        val known = providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 10 * 60_000 }
        return (fresh.ifEmpty { known }).minByOrNull { if (it.hasAccuracy()) it.accuracy else 9999f }
    }

    // ------------------------------------------------------------ sending
    /** Called after every sync: sends a position when the parents' interval has passed. */
    suspend fun maybeShare(app: AmanApp) {
        if (!sharing(app) || app.prefs.deviceToken == null) return
        val every = (app.prefs.state.value?.policy?.location?.intervalMinutes ?: 15).coerceIn(5, 60) * 60_000L
        if (System.currentTimeMillis() - lastSentAt(app) < every - 30_000) return
        share(app, "auto")
    }

    /**
     * With alarms on safe places or routes, the phone checks where it is every few minutes (without sending
     * the position unless something happened), so a departure is noticed in minutes, not at the next report.
     */
    suspend fun maybeWatch(app: AmanApp) {
        if (!sharing(app) || app.prefs.deviceToken == null) return
        val doc = places(app)
        if (doc.routes.isEmpty() && doc.zones.none { it.alarm }) return
        if (System.currentTimeMillis() - sp(app).getLong("watch_at", 0) < WATCH_MS) return
        sp(app).edit { putLong("watch_at", System.currentTimeMillis()) }
        share(app, "check", sendPosition = false)
    }

    /** Takes a fix and sends it now. reason: auto | request | sos | manual. Returns true when sent. */
    suspend fun share(app: AmanApp, reason: String, sendPosition: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        if (app.prefs.role != Role.CHILD || app.prefs.deviceToken == null) return@withContext false
        if (reason != "sos" && !enabledByParents(app)) return@withContext false
        lock.withLock {
            // A parent waiting on the map (or an SOS) gets the first good position at once, not after 25 seconds.
            val loc = (if (reason == "request" || reason == "sos" || reason == "checkin") quickFix(app) else fix(app))
                ?: return@withLock false.also { Log.i(TAG, "no fix ($reason)") }
            val cid = app.prefs.state.value?.child?.id ?: return@withLock false
            val bat = app.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?.takeIf { it in 0..100 }
            val base = LocPayload(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy else 0f, loc.time, bat,
                if (loc.hasSpeed()) loc.speed else null)
            val ok = if (sendPosition) send(app, cid, base, reason) else false
            if (ok) sp(app).edit { putLong("last_at", System.currentTimeMillis()) }
            // safe places and routes: checked here so the server never learns where they are
            val doc = places(app)
            val zones = doc.zones
            var inside: Set<String> = emptySet()
            if (zones.isNotEmpty()) {
                val was = sp(app).getStringSet("inside", emptySet()) ?: emptySet()
                val (now, hits) = ZoneLogic.evaluate(zones, was, base.lat, base.lon, base.acc)
                inside = now
                sp(app).edit { putStringSet("inside", now) }
                for (h in hits) {
                    val alarm = h.action == "leave" && zones.firstOrNull { it.id == h.id }?.alarm == true
                    val kind = when { h.action == "enter" -> "zone_enter"; alarm -> "zone_alarm"; else -> "zone_leave" }
                    runCatching { app.deviceApi.deviceEvent(kind, null, h.id) }
                    send(app, cid, base.copy(zone = h), "zone")
                }
            }
            // a route only matters on the way: outside every safe place
            val off = if (inside.isEmpty()) RouteLogic.offRoute(doc.routes, base.lat, base.lon, base.acc) else null
            val wasOff = sp(app).getString("off_route", null)
            if (off != null && wasOff == null) {
                runCatching { app.deviceApi.deviceEvent("off_route", null, off.id) }
                send(app, cid, base, "route")
            }
            sp(app).edit { if (off == null) remove("off_route") else putString("off_route", off.id) }
            ok
        }
    }

    private suspend fun send(app: AmanApp, cid: String, p: LocPayload, reason: String): Boolean = runCatching {
        val (header, body, keys) = Chat.encryptFor("loc:$cid", AmanJson.encodeToString(p), "child:$cid")
        app.deviceApi.client.raw("POST", "/v1/device/location", AmanJson.encodeToString(LocationIn(header, body, keys, reason)))
        Log.i(TAG, "sent ($reason)")
        true
    }.getOrElse { Log.w(TAG, "send failed ($reason): ${it.message}"); false }

    // ------------------------------------------------------------ safe places (child side)
    private const val WATCH_MS = 3 * 60_000L

    /** The safe places and routes the parents set, as last fetched. */
    fun places(c: Context): Zones = sp(c).getString("zones", null)?.let {
        runCatching { AmanJson.decodeFromString<Zones>(it) }.getOrNull()
    } ?: Zones()

    fun zones(c: Context): List<Zone> = places(c).zones

    /** Fetches the parents' safe places when they changed (the version comes with the device state). */
    suspend fun syncZones(app: AmanApp, version: Int) {
        if (version == sp(app).getInt("zones_version", -1)) return
        val cid = app.prefs.state.value?.child?.id ?: return
        runCatching {
            val z = AmanJson.decodeFromString<ZonesResp>(app.deviceApi.client.raw("GET", "/v1/location/zones?child_id=$cid")).zones
            val json = z?.let { Chat.decryptWith("zones:$cid", it.header, it.body, it.key) }
            if (z != null && json == null) return  // not readable yet (key published after): retry next sync
            sp(app).edit { putString("zones", json ?: "{\"zones\":[]}"); putInt("zones_version", version) }
        }.onFailure { Log.w(TAG, "zones: ${it.message}") }
    }
}

/** Parent side: reads and decrypts the family's positions and safe places. */
object FamilyLocation {
    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Child ids whose position just changed (from the live hub). */
    val changes: SharedFlow<String> = _changes

    fun onNotice(childId: String) { _changes.tryEmit(childId) }

    private fun api(app: AmanApp): ApiClient = app.parentApi.client

    private suspend fun open(p: LocPointWire): Point {
        val json = Chat.decryptWith("loc:${p.childId}", p.header, p.body, p.key)
        return Point(p, json?.let { runCatching { AmanJson.decodeFromString<LocPayload>(it) }.getOrNull() })
    }

    suspend fun latest(app: AmanApp): List<Point> =
        AmanJson.decodeFromString<Points>(api(app).raw("GET", "/v1/location/latest")).points.map { open(it) }

    suspend fun history(app: AmanApp, childId: String, since: Long, until: Long): List<Point> =
        AmanJson.decodeFromString<Points>(api(app).raw("GET",
            "/v1/location/history?child_id=$childId&since=$since&until=$until&limit=2000")).points.map { open(it) }

    suspend fun askUpdate(app: AmanApp, childId: String): Int =
        AmanJson.decodeFromString<LocateOut>(api(app).raw("POST", "/v1/children/$childId/update-app")).devices

    suspend fun locate(app: AmanApp, childId: String): Int =
        AmanJson.decodeFromString<LocateOut>(api(app).raw("POST", "/v1/location/locate", AmanJson.encodeToString(LocateIn(childId)))).devices

    /** Safe places and routes of a child; null when they exist but were saved for other apps only. */
    suspend fun places(app: AmanApp, childId: String): Zones? {
        val z = AmanJson.decodeFromString<ZonesResp>(api(app).raw("GET", "/v1/location/zones?child_id=$childId")).zones
            ?: return Zones()
        val json = Chat.decryptWith("zones:$childId", z.header, z.body, z.key) ?: return null
        val doc = AmanJson.decodeFromString<Zones>(json)
        if (z.stale && (doc.zones.isNotEmpty() || doc.routes.isNotEmpty())) runCatching { savePlaces(app, childId, doc) }  // seal them for a new phone too
        return doc.also { cacheNames(app, it) }
    }

    suspend fun savePlaces(app: AmanApp, childId: String, doc: Zones) {
        val (header, body, keys) = Chat.encryptFor("zones:$childId", AmanJson.encodeToString(doc), "child:$childId")
        api(app).raw("PUT", "/v1/location/zones", AmanJson.encodeToString(ZonesIn(childId, header, body, keys)))
        cacheNames(app, doc)
    }

    /** Place and route names kept on this phone so an alert can say which place or route. */
    private fun cacheNames(c: Context, doc: Zones) =
        c.getSharedPreferences("aman_location_names", Context.MODE_PRIVATE).edit {
            doc.zones.forEach { putString(it.id, it.name) }
            doc.routes.forEach { putString(it.id, it.name) }
        }

    fun placeName(c: Context, zoneId: String?): String? =
        zoneId?.let { c.getSharedPreferences("aman_location_names", Context.MODE_PRIVATE).getString(it, null) }
}
