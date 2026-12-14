package com.amanfamily.app.engine

/**
 * Turns a time-ordered stream of foreground events into minutes per app.
 * Mirrors UsageEvents semantics without depending on Android, so it is unit-testable.
 */
object UsageCalculator {
    enum class Kind { RESUMED, PAUSED, SCREEN_OFF, SHUTDOWN }
    data class Ev(val timeMs: Long, val pkg: String, val kind: Kind)

    data class Result(val perAppMs: Map<String, Long>, val totalMs: Long, val currentPkg: String?) {
        fun minutes(pkg: String) = ((perAppMs[pkg] ?: 0) / 60_000).toInt()
        val totalMinutes get() = (totalMs / 60_000).toInt()
        val perAppMinutes get() = perAppMs.mapValues { (it.value / 60_000).toInt() }.filterValues { it > 0 }
    }

    /**
     * @param dayStartMs start of the local day; time before it is not counted.
     * @param nowMs end of the window; an app still in the foreground is counted until now.
     * @param excluded packages that never count (launcher, system UI, this app).
     */
    fun compute(events: List<Ev>, dayStartMs: Long, nowMs: Long, excluded: Set<String>): Result {
        val per = HashMap<String, Long>()
        var current: String? = null
        var since = dayStartMs
        fun close(at: Long) {
            val pkg = current ?: return
            val from = maxOf(since, dayStartMs)
            val to = minOf(at, nowMs)
            if (to > from && pkg !in excluded) per[pkg] = (per[pkg] ?: 0) + (to - from)
            current = null
        }
        for (e in events.sortedBy { it.timeMs }) {
            if (e.timeMs > nowMs) break
            when (e.kind) {
                Kind.RESUMED -> { if (current != e.pkg) { close(e.timeMs); current = e.pkg; since = e.timeMs } }
                Kind.PAUSED -> if (current == e.pkg) close(e.timeMs)
                Kind.SCREEN_OFF, Kind.SHUTDOWN -> close(e.timeMs)
            }
        }
        val open = current
        close(nowMs)
        return Result(per, per.values.sum(), open)
    }
}
