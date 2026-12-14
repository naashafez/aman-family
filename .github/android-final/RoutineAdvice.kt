package com.amanfamily.lab

/** Current-time advice for the built-in lab activities only. No external app or network control. */
object RoutineAdvice {
    data class Preview(val mode: String, val gameAllowed: Boolean, val browserAllowed: Boolean, val educationAllowed: Boolean, val helpAllowed: Boolean)
    fun preview(mode: String, start: Int, end: Int, day: Int, minute: Int): Preview {
        val window = Rules.Schedule((1..7).toSet(), start, end, mode)
        val policy = Rules.Policy(schedules=listOf(window))
        fun decision(activity:String)=Rules.evaluate(policy,Rules.Sample(activity,day,minute,0,0))
        val game=decision("puzzle")
        return Preview(game.mode,game.allowed,decision("browser_demo").allowed,decision("education_demo").allowed,decision("family_help").allowed)
    }
}
