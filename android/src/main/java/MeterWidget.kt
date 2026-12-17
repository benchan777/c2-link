package app.c2link.monitor

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*
import androidx.glance.*
import androidx.glance.action.*
import androidx.glance.appwidget.*
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.*

private data class Reading(val title:String="Offline",val watts:String="— W",val summary:String="Tap to open C2 Link")
private var reading by mutableStateOf(Reading())
private class PowerWidget:GlanceAppWidget(){
    override suspend fun provideGlance(context:Context,id:GlanceId){
        provideContent{
            Column(GlanceModifier.fillMaxSize().background(Color(Home.P)).clickable(actionStartActivity<Home>()).padding(12.dp)){
                Text("C2 LINK    "+reading.title,style=TextStyle(color=ColorProvider(Color(Home.M)),fontSize=12.sp))
                Text(reading.watts,style=TextStyle(color=ColorProvider(Color(Home.O)),fontSize=24.sp))
                Text(reading.summary,style=TextStyle(color=ColorProvider(Color.White),fontSize=13.sp))
            }
        }
    }
}
class MeterWidget:GlanceAppWidgetReceiver(){
    override val glanceAppWidget:GlanceAppWidget=PowerWidget()
    companion object{
        private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
        @JvmStatic fun launch(c:Context):PendingIntent=PendingIntent.getActivity(c,0,Intent(c,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @JvmStatic fun refresh(c:Context,service:Any?){
            val m=service as? Monitor
            if(AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c,MeterWidget::class.java)).isEmpty())return
            val ok=m?.fresh()==true
            val state=when{m?.gate?.failed==true->"SAVE FAILED";ok&&(m?.e?.recording==true||m?.gate?.active==true)->"REC";ok&&m?.armed()==true->"ARMED";ok->"LIVE";m?.e?.paused==true->"PAUSED";m?.running==true->"WAITING";else->"OFFLINE"}
            val v=m?.e?.latest?.v
            val title=state+"  "+SimpleDateFormat("HH:mm:ss",Locale.US).format(Date())
            reading=if(ok&&v!=null)Reading(title,Engine.fmt("%.3f W",v[2]),Engine.fmt("%.3f V   ·   %.3f A",v[0],v[1])) else Reading(title)
            val app=c.applicationContext
            scope.launch{PowerWidget().updateAll(app)}
        }
    }
}
