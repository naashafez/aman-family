import com.amanfamily.lab.ScreenBudget
import com.amanfamily.lab.ScreenTime
fun main(){
    fun t(on:Long,seen:Long,window:Long)=ScreenTime.Total(on*60000,seen*60000,window*60000)
    val S=ScreenBudget.State.REACHED;val B=ScreenBudget.State.BELOW;val U=ScreenBudget.State.UNCERTAIN
    check(ScreenBudget.assess(t(60,90,120),60)==ScreenBudget.Estimate(3600000,5400000,S))
    check(ScreenBudget.assess(t(30,120,120),60).state==B)
    check(ScreenBudget.assess(t(30,90,120),60).state==U)
    check(ScreenBudget.assess(t(30,91,120),60).state==B)
    check(ScreenBudget.assess(t(0,0,120),60).state==U)
    check(ScreenBudget.assess(t(0,0,0),60).state==B)
    check(ScreenBudget.assess(t(120,120,120),120).state==S)
    check(runCatching{ScreenBudget.assess(t(61,60,120),60)}.isFailure)
    check(runCatching{ScreenBudget.assess(t(0,121,120),60)}.isFailure)
    check(runCatching{ScreenBudget.assess(t(0,0,120),0)}.isFailure)
    check(ScreenBudget.ceilMinutes(60001)==2L)
    check(ScreenBudget.ceilMinutes(60000)==1L)
    println("PASS: 12 local screen-budget bounds and rounding cases")
}
