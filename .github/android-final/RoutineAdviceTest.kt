import com.amanfamily.lab.RoutineAdvice
fun main(){
    fun p(mode:String,start:Int,end:Int,day:Int,minute:Int)=RoutineAdvice.preview(mode,start,end,day,minute)
    check(p("sleep",1320,420,7,1320)==RoutineAdvice.Preview("sleep",false,false,false,true))
    check(p("sleep",1320,420,1,0).mode=="sleep")
    check(p("sleep",1320,420,1,419).mode=="sleep")
    check(p("sleep",1320,420,1,420)==RoutineAdvice.Preview("normal",true,true,true,true))
    check(p("study",540,660,3,540)==RoutineAdvice.Preview("study",false,false,true,true))
    check(p("study",540,660,3,539).mode=="normal")
    check(p("exam",540,660,3,659)==RoutineAdvice.Preview("exam",false,false,true,true))
    check(p("exam",540,660,3,660).mode=="normal")
    check(runCatching{p("sleep",0,0,1,0)}.isFailure)
    check(runCatching{p("normal",0,1,1,0)}.isFailure)
    check(runCatching{p("study",-1,1,1,0)}.isFailure)
    check(runCatching{p("study",0,1,8,0)}.isFailure)
    println("PASS: 12 current-time routine advice cases, boundary/overnight and protected help")
}
