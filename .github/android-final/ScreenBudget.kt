package com.amanfamily.lab

/** Local self-use advisory only. Bounds are honest about unobserved time. */
object ScreenBudget {
    enum class State { REACHED, BELOW, UNCERTAIN }
    data class Estimate(val minimumMs: Long, val maximumMs: Long, val state: State)
    fun assess(total: ScreenTime.Total, goalMinutes: Int): Estimate {
        require(goalMinutes in 1..1440)
        require(total.screenOnMs >= 0 && total.screenOnMs <= total.observedMs && total.observedMs <= total.windowMs)
        val min = total.screenOnMs
        val max = min + (total.windowMs - total.observedMs)
        val goal = goalMinutes * 60_000L
        return Estimate(min, max, when {
            min >= goal -> State.REACHED
            max < goal -> State.BELOW
            else -> State.UNCERTAIN
        })
    }
    fun ceilMinutes(ms: Long): Long { require(ms >= 0); return ms / 60_000L + if(ms % 60_000L == 0L) 0 else 1 }
}
