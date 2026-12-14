package com.amanfamily.lab

import android.app.Activity
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.os.Build
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*
import java.util.Locale
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Local foreground advice. No usage history stored, sent or read in the background. */
class WellbeingActivity: Activity() {
    private val handler=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private var task:Future<*>?=null
    private var generation=0L
    private var active=false
    private var deadline:Long=0
    private lateinit var timer:TextView
    private lateinit var usage:TextView
    private lateinit var goal:EditText
    private lateinit var refresh:Button
    private lateinit var routineResult:TextView
    private val tick=object:Runnable { override fun run(){renderTimer();if(deadline>0)handler.postDelayed(this,250)} }
    override fun attachBaseContext(base:Context){val code=base.getSharedPreferences("lab_ui",MODE_PRIVATE).getString("language",null);if(code==null){super.attachBaseContext(base);return};val cfg=Configuration(base.resources.configuration);val l=Locale.forLanguageTag(code);cfg.setLocale(l);cfg.setLayoutDirection(l);super.attachBaseContext(base.createConfigurationContext(cfg))}
    private fun label(id:Int,size:Float=16f)=TextView(this).apply{setText(id);textSize=size;setPadding(0,12,0,12)}
    private fun button(id:Int,action:()->Unit)=Button(this).apply{setText(id);setOnClickListener{action()}}
    private fun number(h:Int,initial:String)=EditText(this).apply{hint=getString(h);inputType=InputType.TYPE_CLASS_NUMBER;setSingleLine(true);setText(initial)}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        deadline=savedInstanceState?.getLong("deadline")?:0L
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,48,24,48);layoutDirection=View.LAYOUT_DIRECTION_INHERIT}
        val scroll=ScrollView(this);scroll.addView(root);installTrialContent(scroll)
        root.addView(label(R.string.wb_title,24f));root.addView(label(R.string.wb_notice))
        root.addView(label(R.string.wb_focus,20f));timer=label(R.string.wb_idle,32f);root.addView(timer)
        root.addView(button(R.string.wb_start15){start(15)});root.addView(button(R.string.wb_start25){start(25)});root.addView(button(R.string.wb_start45){start(45)})
        root.addView(button(R.string.wb_stop){deadline=0;handler.removeCallbacks(tick);renderTimer()})
        root.addView(label(R.string.wb_usage,20f));root.addView(label(R.string.wb_usage_notice))
        root.addView(label(R.string.wb_goal));goal=number(R.string.wb_goal,"180");root.addView(goal)
        usage=label(R.string.wb_not_read);root.addView(usage)
        root.addView(button(R.string.wb_permission){try{cancelUsage();startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}catch(_:Exception){usage.setText(R.string.wb_unavailable)}})
        refresh=button(R.string.wb_refresh){readUsage()};root.addView(refresh)
        root.addView(button(R.string.wb_clear){cancelUsage()})
        root.addView(label(R.string.wb_routine_title,20f));root.addView(label(R.string.wb_routine_notice))
        val modes=resources.getStringArray(R.array.modes)
        val mode=Spinner(this).apply{adapter=ArrayAdapter(this@WellbeingActivity,android.R.layout.simple_spinner_dropdown_item,modes.drop(1));contentDescription=getString(R.string.wb_routine_title)}
        root.addView(mode)
        root.addView(label(R.string.wb_routine_start));val begin=number(R.string.wb_routine_start,"1320");root.addView(begin)
        root.addView(label(R.string.wb_routine_end));val end=number(R.string.wb_routine_end,"420");root.addView(end)
        routineResult=label(R.string.wb_not_read);root.addView(routineResult)
        root.addView(button(R.string.wb_routine_review){
            try{
                val now=Calendar.getInstance()
                val day=(now.get(Calendar.DAY_OF_WEEK)+5)%7+1
                val minute=now.get(Calendar.HOUR_OF_DAY)*60+now.get(Calendar.MINUTE)
                val p=RoutineAdvice.preview(listOf("study","exam","sleep")[mode.selectedItemPosition],begin.text.toString().toInt(),end.text.toString().toInt(),day,minute)
                fun state(v:Boolean)=getString(if(v)R.string.allowed else R.string.denied)
                routineResult.text=getString(R.string.wb_routine_result,modes[listOf("normal","study","exam","sleep").indexOf(p.mode)],state(p.gameAllowed),state(p.browserAllowed),state(p.educationAllowed),state(p.helpAllowed))
            }catch(_:Exception){routineResult.setText(R.string.invalid)}
        })
        root.addView(button(R.string.wb_settings){try{startActivity(Intent(Settings.ACTION_SETTINGS))}catch(_:Exception){usage.setText(R.string.wb_unavailable)}})
        root.addView(button(R.string.wb_back){finish()});renderTimer()
    }
    override fun onResume(){super.onResume();active=true;handler.removeCallbacks(tick);tick.run()}
    override fun onPause(){active=false;handler.removeCallbacks(tick);cancelUsage();routineResult.setText(R.string.wb_not_read);super.onPause()}
    override fun onDestroy(){active=false;generation++;task?.cancel(true);worker.shutdownNow();handler.removeCallbacks(tick);super.onDestroy()}
    override fun onSaveInstanceState(out:Bundle){out.putLong("deadline",deadline);super.onSaveInstanceState(out)}
    private fun start(minutes:Int){deadline=Focus.end(SystemClock.elapsedRealtime(),minutes);handler.removeCallbacks(tick);tick.run()}
    private fun renderTimer(){if(deadline==0L){timer.setText(R.string.wb_idle);return};val s=Focus.secondsLeft(deadline,SystemClock.elapsedRealtime());if(s==0L){deadline=0;timer.setText(R.string.wb_done)}else timer.text=String.format(Locale.ROOT,"%02d:%02d",s/60,s%60)}
    private fun allowed():Boolean=try{
        val ops=getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION") val mode=ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),packageName)
        mode==AppOpsManager.MODE_ALLOWED
    }catch(_:Exception){false}
    private fun cancelUsage(){generation++;task?.cancel(true);task=null;refresh.isEnabled=true;usage.setText(R.string.wb_not_read)}
    private fun today():Long=Calendar.getInstance().apply{set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)}.timeInMillis
    private fun readUsage(){
        cancelUsage()
        val minutes=goal.text.toString().toIntOrNull()
        if(minutes==null||minutes !in 1..1440){usage.setText(R.string.wb_goal_invalid);return}
        if(!allowed()){usage.setText(R.string.wb_permission_needed);return}
        if(Build.VERSION.SDK_INT<28){usage.setText(R.string.wb_unavailable);return}
        if(!active)return
        val token=generation
        refresh.isEnabled=false
        usage.setText(R.string.wb_calculating)
        task=worker.submit{
            var error=R.string.wb_unavailable
            var total:ScreenTime.Total?=null
            val start=today()
            try{
                if(!allowed())error=R.string.wb_permission_needed
                else{
                    val now=System.currentTimeMillis()
                    val manager=getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                    val events=manager.queryEvents((start-48L*60*60*1000).coerceAtLeast(0),now)
                    if(events==null)error=R.string.wb_no_data
                    else{
                        val transitions=sequence{
                            val item=UsageEvents.Event();var count=0
                            while(events.hasNextEvent()){
                                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                                require(++count<=200000)
                                events.getNextEvent(item)
                                when(item.eventType){
                                    UsageEvents.Event.SCREEN_INTERACTIVE -> yield(ScreenTime.Event(item.timeStamp,true))
                                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> yield(ScreenTime.Event(item.timeStamp,false))
                                    UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> yield(ScreenTime.Event(item.timeStamp,null))
                                }
                            }
                        }
                        total=ScreenTime.summarize(start,now,transitions)
                        if(total?.observedMs==0L){total=null;error=R.string.wb_no_data}
                    }
                }
            }catch(_:Exception){total=null}
            val measured=total
            runOnUiThread{
                if(!active||isDestroyed||generation!=token)return@runOnUiThread
                task=null;refresh.isEnabled=true
                if(!allowed()){usage.setText(R.string.wb_permission_needed);return@runOnUiThread}
                if(today()!=start){usage.setText(R.string.wb_not_read);return@runOnUiThread}
                if(measured==null){usage.setText(error);return@runOnUiThread}
                val b=ScreenBudget.assess(measured,minutes)
                val coverage=if(measured.windowMs==0L)0 else (measured.observedMs*100/measured.windowMs).toInt()
                val state=when(b.state){ScreenBudget.State.REACHED->R.string.wb_goal_reached;ScreenBudget.State.BELOW->R.string.wb_goal_below;ScreenBudget.State.UNCERTAIN->R.string.wb_goal_uncertain}
                usage.text=getString(R.string.wb_screen_estimate,measured.screenOnMs/60_000L,coverage)+"\n"+getString(R.string.wb_goal_bounds,minutes,b.minimumMs/60_000L,ScreenBudget.ceilMinutes(b.maximumMs),getString(state))
            }
        }
    }
}
