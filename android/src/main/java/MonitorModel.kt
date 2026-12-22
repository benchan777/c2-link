package app.c2link.monitor

import android.app.NotificationManager
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow

data class MonitorState(
    val chip:String="",val lastOutput:String="",val fresh:Boolean=false,val receiving:Boolean=false,
    val activity:String="",val failed:Boolean=false,
    val readings:List<String> = List(3){"—"},val stats:List<List<String>> = List(3){List(3){"—"}},
    val status:String="Preparing Bluetooth…",val signal:String="C2 Pro",val warning:String="",
    val connect:String="Scan",val rate:String="1 SPS",val pause:String="Pause",val record:String="Start manual recording",
    val energy:String="—",val count:Int=0,val session:String="",val rec:String="",val recTitle:String="",
    val meter:String="Live",val readout:String="",val inspecting:Boolean=false,val recording:Boolean=false,
    val connectEnabled:Boolean=false,val rateEnabled:Boolean=false,val pauseEnabled:Boolean=false,val recordEnabled:Boolean=false
)

class MonitorModel:ViewModel(){
    internal val graphs=GraphIndexes()
    internal var viewer:Pair<java.io.File,Series>?=null
    val state=MutableStateFlow(MonitorState())
    fun refresh(h:Home){
        val s=h.s ?: run{state.value=MonitorState();return}
        val e=s.e
        val a=e.latest
        val active=s.running && !s.testing
        val fresh=s.fresh()
        val sign=when{
            s.rssi==0->"C2 Pro  ·  BLE"
            else->s.rssi.toString()+" dBm · "+when{ s.rssi>=-60->"Strong";s.rssi>=-70->"Good";s.rssi>=-80->"Fair";else->"Weak" }
        }
        val note=when{
            !h.allowed()->"Allow Nearby Devices to connect."
            !h.getSystemService(NotificationManager::class.java).areNotificationsEnabled()->"Enable notifications for live readings and alerts."
            else->s.error.orEmpty()
        }
        fun number(i:Int,n:Double)=if(n==0.0)"0" else Engine.fmt(if(i==2)"%.3f" else "%.4f",n)
        state.value=MonitorState(
            chip=when{!s.running->"";s.phase!=6->if(s.retry>0)"Reconnecting" else "Connecting";e.paused->"Paused";fresh->"Connected";s.lastReading==0L||e.cut->"Initializing";else->"Delayed"},
            fresh=fresh,receiving=s.gate.active&&s.gate.remaining==0L&&fresh&&!s.gate.failed,
            lastOutput=if(s.lastReading==0L)"No reading yet" else "Last response · "+((Monitor.now()-s.lastReading)/1000)+" s ago",
            activity=s.activityStatus(),failed=s.gate.failed,
            readings=List(3){i->if(fresh && a!=null)number(i,a.v[i]) else "—"},
            stats=List(3){i->if(a==null)List(3){"—"} else listOf(e.low[i],e.mean[i],e.high[i]).map{number(i,it)}},
            status=when{!s.running && s.state.startsWith("Scan for")->"Ready to scan";e.paused->"Paused · "+s.status();else->s.status()},
            signal=sign,warning=note,connect=if(s.running)"Disconnect" else "Scan",rate=Engine.rates[s.rate]+" SPS",
            record=if(e.recording)"Stop manual recording" else "Start manual recording",pause=if(e.paused)"Resume" else "Pause",
            energy=if(e.all.count>0)Engine.fmt("%.6f Wh",e.all.wh) else "—",count=e.all.count.toInt(),session=h.totals(e.all),rec=h.totals(e.rec),recTitle=when{!e.recording->"Last recording";e.paused->"Recording paused";else->"● Manual CSV"},
            recording=e.recording,
            connectEnabled=true,rateEnabled=true,pauseEnabled=active,recordEnabled=active && !s.restorePending && !s.gate.failed && (!e.paused||e.recording)
        )
    }
}

// Read on the service owner thread. Never use the provisional Monitor totals.
internal data class Accepted(val file:java.io.File,val count:Long,val elapsed:Long,val wh:Double,val mah:Double,val offset:Long?,val peak:Double)
internal fun Home.accepted():Accepted? {
    val service=s?:return null
    val manual=service.e.recording
    val file=when{
        manual->service.record.file
        service.gate.active->service.archive.file
        else->null
    }?:return null
    val t=if(manual)service.e.rec else service.archive.totals
    return Accepted(file,t.count,t.elapsed,t.wh,t.mah,if(manual)null else service.archive.offset,
        if(manual)service.e.recordingPeak else service.archive.recordingPeak)
}
