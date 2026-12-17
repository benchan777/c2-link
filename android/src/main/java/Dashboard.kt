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

import kotlinx.coroutines.*
import java.io.File
import androidx.lifecycle.compose.collectAsStateWithLifecycle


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
      RoutesContent(h)
      if(h.routes.graphPath.isNotEmpty()) return@MaterialTheme
      BoxWithConstraints(Modifier.fillMaxSize()){
        val rail=maxWidth>=600.dp
        val names=listOf("Monitor","Recordings","Device")
        val icons=listOf(Icons.Default.Home,Icons.Default.List,Icons.Default.Settings)
        Scaffold(bottomBar={
          if(!rail)NavigationBar(containerColor=MaterialTheme.colorScheme.surfaceContainer) { names.forEachIndexed { i,n ->
             NavigationBarItem(page==i,{page=i},{Icon(icons[i],null)},label={Text(n)})
          }}
        }){pad->
          Row(Modifier.padding(pad)){
            if(rail) NavigationRail { names.forEachIndexed { i,n ->
                NavigationRailItem(page==i,{page=i},{Icon(icons[i],null)},label={Text(n)})
            }}
            Column(Modifier.fillMaxSize().padding(horizontal=16.dp)){
              Row(verticalAlignment=Alignment.CenterVertically){
                Text(if(page==0)"Monitor" else names[page],Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                IconButton({more=true}){Icon(Icons.Default.MoreVert,"Options")}
                DropdownMenu(more,{more=false}){
                  fun action(f:()->Unit){more=false;f()}
                  DropdownMenuItem({Text("Settings")},{action{h.settings()}})
                  DropdownMenuItem({Text("Theme · "+listOf("System","Light","Dark")[theme])},{action{theme=(theme+1)%3;h.prefs.edit().putInt("theme",theme).apply()}})
                  DropdownMenuItem({Text("Export session")},{action{h.s?.session?.file?.let{h.fileMenu(it)}?:h.say("No samples yet")}})
                  DropdownMenuItem({Text("Reset session")},{action{
                    h.routes.show("Reset session")
                  }})
                  DropdownMenuItem({Text("Quit")},{action{h.quit()}})
                }
              }
              when(page){
                0->MonitorPage(h,dark)
                1->Library(h)
                else->Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                  ElevatedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                  Text("Alientek C2 Pro",style=MaterialTheme.typography.titleLarge)
                  Text("Connect the PC port with a USB data cable to read both offline slots. Importing keeps the original on your meter.")
                  Button({h.routes.show("USB recordings")}){Text("USB recordings & diagnostics")}
                  }}
                  Text("Bluetooth",style=MaterialTheme.typography.titleMedium)
                  OutlinedButton({h.s?.let{h.routes.show("Bluetooth experiment")}}){Text("Bluetooth experiment")}
                  Text("For live measurements, scan from Monitor.")
                  HorizontalDivider()
                  FilledTonalButton({h.settings()}){Text("Monitoring settings")}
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
 val ui by h.model.state.collectAsStateWithLifecycle()
 val readings=ui.readings
 val ink=if(dark)h.colors.map{Color(it)} else listOf(Color(0xff006854),Color(0xff17559b),Color(0xff8e4800))
 var main by rememberSaveable{mutableIntStateOf(2)}
 var details by rememberSaveable{mutableStateOf(false)}
 Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
   Row(verticalAlignment=Alignment.CenterVertically){
     Column(Modifier.weight(1f)){Text(ui.status);Text(ui.signal,style=MaterialTheme.typography.bodySmall)}
     Button({h.s?.let{if(it.running)h.disconnect() else h.scan()}},enabled=ui.connectEnabled){Text(ui.connect)}
   }
   if(ui.warning.isNotBlank())Text(ui.warning,color=MaterialTheme.colorScheme.error)
   Card(Modifier.fillMaxWidth()){
     Column(Modifier.fillMaxWidth().padding(14.dp),horizontalAlignment=Alignment.CenterHorizontally){
       Text(h.names[main])
       Text(readings[main]+" "+h.units[main],fontWeight=FontWeight.SemiBold,fontSize=38.sp,color=ink[main],fontFamily=FontFamily.Monospace)
       Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
         for(i in 0..2)if(i!=main)Surface(onClick={main=i},modifier=Modifier.weight(1f),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
           Column(Modifier.padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
             Text(h.names[i],style=MaterialTheme.typography.labelMedium)
             Text(readings[i]+" "+h.units[i],color=ink[i],fontSize=21.sp,fontWeight=FontWeight.SemiBold)
           }
         }
       }
     }
   }
   Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
     Button({h.s?.toggleRecord();h.refresh()},Modifier.weight(1f),enabled=ui.recordEnabled,contentPadding=PaddingValues(4.dp)){Text(ui.record)}
     FilledTonalButton({h.s?.pause();h.refresh()},Modifier.weight(1f),enabled=ui.pauseEnabled,contentPadding=PaddingValues(4.dp)){Text(ui.pause)}
     TextButton({if(h.s!=null)h.chooseRate()},Modifier.weight(1f),contentPadding=PaddingValues(0.dp)){Text(ui.rate)}
   }
   Text(ui.session,style=MaterialTheme.typography.titleSmall)
   if(ui.recording)Text(ui.recTitle+"\n"+ui.rec,color=MaterialTheme.colorScheme.primary)
   Card(colors=CardDefaults.cardColors(containerColor=Color(Home.P),contentColor=Color.White)){
     LiveGraph(h)
   }
   OutlinedButton({details=!details}){Text(if(details)"Hide details" else "Statistics & USB Power Delivery")}
   if(details){
     Row{ for(i in 0..2)Text(h.names[i]+"\n"+ui.stats[i],Modifier.weight(1f),color=ink[i],fontSize=12.sp) }
     Text(ui.details)
     Text(ui.recTitle+"\n"+ui.rec)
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
     Card(onClick={h.routes.graph(f)},modifier=Modifier.fillMaxWidth()){
       Column(Modifier.padding(horizontal=14.dp,vertical=8.dp)){
         Row(verticalAlignment=Alignment.CenterVertically){
           Text(e.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
           IconButton({h.prefs.edit().putBoolean("star:"+f.name,!e.favorite).apply();version++}){Text(if(e.favorite)"★" else "☆",fontSize=24.sp)}
           IconButton({h.fileMenu(f)}){Icon(Icons.Default.MoreVert,"Export, rename or delete")}
         }
         Text(h.stamp(f),style=MaterialTheme.typography.bodySmall)
         val a=marked
         Canvas(Modifier.padding(vertical=8.dp).fillMaxWidth().height(82.dp).background(Color(Home.P),MaterialTheme.shapes.medium).padding(10.dp)){
           val max=maxOf(1f,e.watts.maxOrNull()?:0f,a?.watts?.maxOrNull()?:0f)
           fun trace(v:List<Float>,color:Color){
             fun p(i:Int)=androidx.compose.ui.geometry.Offset(size.width*i/(v.size-1),size.height*(1-v[i]/max))
             for(i in 1 until v.size)drawLine(color,p(i-1),p(i),2.dp.toPx())
           }
           if(a!=null)trace(a.watts,Color(Home.B))
           trace(e.watts,Color(Home.O))
         }
         Text(e.summary,style=MaterialTheme.typography.titleSmall)
         if(a!=null && a!=e)Text(Engine.fmt("Δ %+.6f Wh · blue reference · relative time",e.wh-a.wh))
         if(e.note.isNotBlank())Text(e.note)
         Row(verticalAlignment=Alignment.CenterVertically){
           TextButton({note=e}){Text("Notes")}
           TextButton({marked=if(a==e)null else e}){Text(if(a==e)"Clear" else "Compare")}
           Spacer(Modifier.weight(1f))
           FilledTonalButton({h.routes.graph(f)}){Text("Open graph")}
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
