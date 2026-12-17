package app.c2link.monitor

import android.content.Intent
import android.service.quicksettings.TileService
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import java.io.File

private var page by mutableIntStateOf(0)
fun recordings(){page=1}

class MeterTile:TileService(){
 override fun onClick(){
    val tap=MeterWidget.launch(this)
    if(android.os.Build.VERSION.SDK_INT>=34)startActivityAndCollapse(tap)
    else startActivityAndCollapse(Intent(this,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
 }
}

fun mount(h:Home){
 h.setContent {
    var theme by rememberSaveable { mutableIntStateOf(h.prefs.getInt("theme",0)) }
    val dark=theme==2 || (theme==0 && isSystemInDarkTheme())
    val colors=if(dark) dynamicDarkColorScheme(h) else dynamicLightColorScheme(h)
    MaterialTheme(colorScheme=colors){
      var more by remember { mutableStateOf(false) }
      BackHandler { if(page!=0)page=0 else h.quit() }
      BoxWithConstraints(Modifier.fillMaxSize()){
        val rail=maxWidth>=600.dp
        val names=listOf("Monitor","Recordings","Device")
        val icons=listOf(Icons.Default.Home,Icons.Default.List,Icons.Default.Settings)
        Scaffold(bottomBar={
          if(!rail)NavigationBar { names.forEachIndexed { i,n ->
             NavigationBarItem(page==i,{page=i},{Icon(icons[i],null)},label={Text(n)})
          }}
        }){pad->
          Row(Modifier.padding(pad)){
            if(rail) NavigationRail { names.forEachIndexed { i,n ->
                NavigationRailItem(page==i,{page=i},{Icon(icons[i],null)},label={Text(n)})
            }}
            Column(Modifier.fillMaxSize().padding(horizontal=16.dp)){
              Row(verticalAlignment=Alignment.CenterVertically){
                Text(if(page==0)"C2 Link" else names[page],Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                IconButton({more=true}){Icon(Icons.Default.MoreVert,"Options")}
                DropdownMenu(more,{more=false}){
                  fun action(f:()->Unit){more=false;f()}
                  DropdownMenuItem({Text("Settings")},{action{h.settings()}})
                  DropdownMenuItem({Text("Theme · "+listOf("System","Light","Dark")[theme])},{action{theme=(theme+1)%3;h.prefs.edit().putInt("theme",theme).apply()}})
                  DropdownMenuItem({Text("Export session")},{action{h.s?.session?.file?.let{h.fileMenu(it)}?:h.say("No samples yet")}})
                  DropdownMenuItem({Text("Reset session")},{action{
                    h.dialog("Reset session?").setMessage("This closes the current recording. The next session stays paused until you resume.").setPositiveButton("Reset"){_,_->if(h.s?.testing==false){h.s.reset();h.refresh()}}.show()
                  }})
                  DropdownMenuItem({Text("Quit")},{action{h.quit()}})
                }
              }
              when(page){
                0->MonitorPage(h,dark)
                1->Library(h)
                else->Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                  Text("Alientek C2 Pro",style=MaterialTheme.typography.titleLarge)
                  Text("Connect the PC port with a USB data cable to read both offline slots. Importing keeps the original on your meter.")
                  Button({h.usbPanel=UsbRecords(h);h.usbPanel.show()}){Text("USB recordings & diagnostics")}
                  OutlinedButton({h.s?.let{DeviceRecords(h,it).show()}}){Text("Bluetooth experiment")}
                  Text("For live measurements, scan from Monitor.")
                }
              }
            }
          }
        }
      }
    }
 }
}

@Composable private fun MonitorPage(h:Home,dark:Boolean){
 var tick by remember { mutableIntStateOf(0) }
 LaunchedEffect(h){while(true){delay(300);tick++}}
 val readings=remember(tick){h.values.map{it.text.toString()}}
 val ink=if(dark)h.colors.map{Color(it)} else listOf(Color(0xff006854),Color(0xff17559b),Color(0xff8e4800))
 var main by rememberSaveable{mutableIntStateOf(2)}
 var details by rememberSaveable{mutableStateOf(false)}
 Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
   Row(verticalAlignment=Alignment.CenterVertically){
     Column(Modifier.weight(1f)){Text(h.status.text.toString());Text(h.signal.text.toString(),style=MaterialTheme.typography.bodySmall)}
     Button({h.connect.performClick()},enabled=h.connect.isEnabled){Text(h.connect.text.toString())}
   }
   if(h.warning.text.isNotBlank())Text(h.warning.text.toString(),color=MaterialTheme.colorScheme.error)
   Card(Modifier.fillMaxWidth()){
     Column(Modifier.fillMaxWidth().padding(14.dp),horizontalAlignment=Alignment.CenterHorizontally){
       Text(h.names[main])
       Text(readings[main]+" "+h.units[main],fontSize=34.sp,color=ink[main],fontFamily=FontFamily.Monospace)
       Row{ for(i in 0..2)if(i!=main)TextButton({main=i},Modifier.weight(1f)){Text(readings[i]+" "+h.units[i],color=ink[i],fontSize=17.sp)} }
     }
   }
   Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
     Button({h.record.performClick()},Modifier.weight(1f),enabled=h.record.isEnabled,contentPadding=PaddingValues(4.dp)){Text(h.record.text.toString())}
     FilledTonalButton({h.pause.performClick()},Modifier.weight(1f),enabled=h.pause.isEnabled,contentPadding=PaddingValues(4.dp)){Text(h.pause.text.toString())}
     TextButton({h.rate.performClick()},Modifier.weight(1f),contentPadding=PaddingValues(0.dp)){Text(h.rate.text.toString())}
   }
   Text(h.session.text.toString(),style=MaterialTheme.typography.bodyMedium)
   if(h.s?.e?.recording==true)Text(h.recTitle.text.toString()+"\n"+h.rec.text,color=MaterialTheme.colorScheme.primary)
   Card(colors=CardDefaults.cardColors(containerColor=Color(Home.P),contentColor=Color.White)){
     Column(Modifier.padding(12.dp)){
       Row(verticalAlignment=Alignment.CenterVertically){
         Text(h.meter.text.toString(),Modifier.weight(1f))
         if(h.followBtn.visibility==0)TextButton({h.chart.follow()}){Text("Go live",color=Color(Home.M))}
       }
       AndroidView({h.chart},Modifier.fillMaxWidth().height(190.dp))
       Text(h.readout.text.toString(),style=MaterialTheme.typography.labelSmall)
     }
   }
   OutlinedButton({details=!details}){Text(if(details)"Hide details" else "Statistics & USB Power Delivery")}
   if(details){
     Row{ for(i in 0..2)Text(h.names[i]+"\n"+h.stats[i].text,Modifier.weight(1f),color=ink[i],fontSize=12.sp) }
     Text(h.details.text.toString())
     Text(h.recTitle.text.toString()+"\n"+h.rec.text)
   }
   Spacer(Modifier.height(8.dp))
 }
}

private data class Entry(val file:File,val name:String,val note:String,val favorite:Boolean,val watts:List<Float>,val wh:Double,val duration:Long,val summary:String)
private fun entry(h:Home,f:File):Entry {
 val samples=mutableListOf<Float>()
 var wh=0.0
 var duration=0L
 runCatching {
   java.io.RandomAccessFile(f,"r").use { r->
     val len=r.length()
     for(i in 0..80){
       r.seek(len*i/81);r.readLine()
       val c=r.readLine()?.split(',')?:break
       c.getOrNull(2)?.toFloatOrNull()?.takeIf{it.isFinite()}?.let{samples.add(it)}
     }
     r.seek(maxOf(0L,len-1024))
     var last=""
     while(true){val line=r.readLine()?:break;if(line.isNotBlank())last=line}
     val c=last.split(',')
     wh=c[4].toDouble();duration=c[6].toLong()
   }
 }
 return Entry(f,h.title(f),h.prefs.getString("note:"+f.name,"").orEmpty(),h.prefs.getBoolean("star:"+f.name,false),samples,wh,duration,Review.summary(f).orEmpty())
}

@Composable private fun Library(h:Home){
 var query by rememberSaveable{mutableStateOf("")}
 var order by rememberSaveable{mutableIntStateOf(0)}
 var stars by rememberSaveable{mutableStateOf(false)}
 var entries by remember{mutableStateOf(listOf<Entry>())}
 var marked by remember{mutableStateOf<Entry?>(null)}
 var note by remember{mutableStateOf<Entry?>(null)}
 var version by remember{mutableIntStateOf(0)}
 LaunchedEffect(version){
    while(true){
      entries=withContext(Dispatchers.IO){Exports.folder(h).listFiles()?.filter{it.extension=="csv"}?.map{entry(h,it)}.orEmpty()}
      delay(5000)
    }
 }
 OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),placeholder={Text("Search names, dates and notes")},singleLine=true)
 Row(verticalAlignment=Alignment.CenterVertically){
    FilterChip(stars,{stars=!stars},{Text("★ Favorites")})
    TextButton({order=(order+1)%4}){Text(listOf("Newest","Energy","Duration","Peak preview")[order]+" ↓")}
 }
 val rows=entries.filter{(!stars||it.favorite)&&("${it.name} ${it.note} ${h.stamp(it.file)}").contains(query,true)}
   .sortedByDescending{when(order){1->it.wh;2->it.duration.toDouble();3->it.watts.maxOrNull()?.toDouble()?:0.0;else->Review.start(it.file).time.toDouble()}}
 if(rows.isEmpty())Text("No matching recordings. Record a session or import from Device.")
 marked?.let{a->TextButton({marked=null}){Text("Compare to "+a.name+"   ×")}}
 LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){
   items(rows,key={it.file.name}){e->
     val f=e.file
     Card(onClick={HistoryView(h,f).show()},modifier=Modifier.fillMaxWidth()){
       Column(Modifier.padding(horizontal=14.dp,vertical=8.dp)){
         Row(verticalAlignment=Alignment.CenterVertically){
           Text(e.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
           IconButton({h.prefs.edit().putBoolean("star:"+f.name,!e.favorite).apply();version++}){Text(if(e.favorite)"★" else "☆",fontSize=24.sp)}
           IconButton({h.fileMenu(f)}){Icon(Icons.Default.MoreVert,"Export, rename or delete")}
         }
         Text(h.stamp(f),style=MaterialTheme.typography.bodySmall)
         val a=marked
         Canvas(Modifier.fillMaxWidth().height(52.dp).padding(vertical=5.dp)){
           val max=maxOf(1f,e.watts.maxOrNull()?:0f,a?.watts?.maxOrNull()?:0f)
           fun trace(v:List<Float>,color:Color){
             fun p(i:Int)=androidx.compose.ui.geometry.Offset(size.width*i/(v.size-1),size.height*(1-v[i]/max))
             for(i in 1 until v.size)drawLine(color,p(i-1),p(i),2.dp.toPx())
           }
           if(a!=null)trace(a.watts,Color(Home.B))
           trace(e.watts,Color(Home.O))
         }
         Text(e.summary)
         if(a!=null && a!=e)Text(Engine.fmt("Δ %+.6f Wh · blue reference · relative time",e.wh-a.wh))
         if(e.note.isNotBlank())Text(e.note)
         Row{
           TextButton({note=e}){Text("Notes")}
           TextButton({marked=if(a==e)null else e}){Text(if(a==e)"Clear" else "Compare")}
         }
       }
     }
   }
 }
 note?.let{e->
   var text by remember{mutableStateOf(e.note)}
   AlertDialog(onDismissRequest={note=null},title={Text("Recording notes")},text={OutlinedTextField(text,{text=it})},confirmButton={TextButton({h.prefs.edit().putString("note:"+e.file.name,text).apply();version++;note=null}){Text("Save")}})
 }
}

@OptIn(ExperimentalMaterial3Api::class)
fun chartOptions(target:Any){
    val viewer=target as HistoryView
    val host=viewer.host
    val child=androidx.compose.ui.platform.ComposeView(viewer.h)
    host.addView(child,0,0)
    child.setContent {
        MaterialTheme(colorScheme=dynamicDarkColorScheme(viewer.h)){
            var selection by remember{mutableIntStateOf(viewer.mode)}
            fun close(){host.post{host.removeView(child)}}
            ModalBottomSheet(onDismissRequest={close()}){
                Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Text("Chart settings",style=MaterialTheme.typography.headlineSmall)
                    Text("Vertical scale")
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        Focus.modes.forEachIndexed{i,title->
                            FilterChip(selection==i,{selection=i;viewer.mode=i;viewer.generation++;viewer.update()},{Text(title)})
                        }
                    }
                    Text("Auto keeps typical readings in view. Fit all includes outliers. Limits apply to Auto.")
                    OutlinedButton({close();viewer.edit()}){Text("Set individual limits")}
                    Button({close()}){Text("Done")}
                }
            }
        }
    }
}
