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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.alpha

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

@OptIn(ExperimentalMaterial3Api::class)
fun mount(h:Home){
 h.setContent {
    var theme by rememberSaveable { mutableIntStateOf(h.prefs.getInt("theme",0)) }
    var wallpaper by rememberSaveable { mutableStateOf(h.prefs.getBoolean("wallpaper",true)) }
    val dark=theme==2 || (theme==0 && isSystemInDarkTheme())
    val drawer=rememberDrawerState(DrawerValue.Closed)
    val scope=rememberCoroutineScope()
    val state=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val ui by h.model.state.collectAsStateWithLifecycle()
    DisposableEffect(dark){
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(h.window,false)
        androidx.core.view.WindowCompat.getInsetsController(h.window,h.window.decorView).apply{
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
        onDispose{}
    }
    MeterTheme(dark,wallpaper){
      val c=MaterialTheme.colorScheme
      BackHandler { if(drawer.isOpen)scope.launch{drawer.close()} else if(page!=0)page=0 else h.quit() }
      RoutesContent(h)
      if(h.routes.graphPath.isNotEmpty()) return@MeterTheme
      ModalNavigationDrawer(drawerState=drawer,drawerContent={
        ModalDrawerSheet{
          Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            fun action(f:()->Unit){scope.launch{drawer.close();f()}}
            Line{Text("Settings",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge);IconButton({action{}}){Icon(Icons.Default.Close,"Close settings")}}
            Title("Recording")
            Panel{
                Line{Column(Modifier.weight(1f)){Text("Recording activity");Small(if(ui.recording)ui.recTitle else ui.status)}
                    TextButton({action{try{h.s?.exportSession()?.let{h.fileMenu(it)}?:h.say("No samples yet")}catch(ex:java.io.IOException){h.say("Session export failed. Check storage.")}}}){Text("Export session")}}
                TextButton({action{h.routes.show("Reset session")}}){Text("Reset session")}
            }
            Title("Preferences")
            Panel{
              Line{Text("Appearance",Modifier.weight(1f));TextButton({theme=(theme+1)%3;h.prefs.edit().putInt("theme",theme).apply()}){Text(listOf("System","Light","Dark")[theme])}}
              Row(full.clickable{wallpaper=!wallpaper;h.prefs.edit().putBoolean("wallpaper",wallpaper).apply()}.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){Text("Wallpaper colors",Modifier.weight(1f));Switch(wallpaper,null)}
              HorizontalDivider()
              TextButton({action{h.settings()}}){Text("Monitoring settings")}
              Small("Automatic recording, Bluetooth and alerts")
            }
            Title("Alientek C2 Pro")
            Panel{
              TextButton({action{h.routes.show("USB recordings")}}){Text("USB recordings & diagnostics")}
              Small("Connect the meter’s PC port to read its two offline slots.")
              TextButton({action{h.s?.let{h.routes.show("Bluetooth experiment")}}}){Text("Bluetooth experiment")}
            }
            TextButton({action{h.quit()}}){Text("Quit")}
          }
        }
      }){
        Scaffold(containerColor=c.surface,topBar={
          Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
            TopAppBar(expandedHeight=56.dp,navigationIcon={IconButton({scope.launch{drawer.open()}}){Icon(Icons.Default.Menu,"Settings")}},
              title={Column{Text("C2 Link",fontWeight=FontWeight.Bold);Text(ui.status,style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)}},
              actions={ConnectionActions(h,ui)})
            Row(Modifier.widthIn(max=840.dp).fillMaxWidth().padding(horizontal=14.dp,vertical=4.dp).background(c.surfaceContainerHigh,androidx.compose.foundation.shape.CircleShape),verticalAlignment=Alignment.CenterVertically){
              listOf("Monitor","Recordings").forEachIndexed{i,label->
                val selected=i==page
                Surface(selected=selected,onClick={page=i},modifier=Modifier.weight(1f).heightIn(min=48.dp),shape=androidx.compose.foundation.shape.CircleShape,color=if(selected)c.primary else Color.Transparent,contentColor=if(selected)c.onPrimary else c.onSurface){
                  Row(horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                    TabSymbol(i);Spacer(Modifier.width(6.dp));Text(label,style=MaterialTheme.typography.labelLarge)
                  }
                }
              }
            }
          }
        }){pad->
          Box(Modifier.fillMaxSize().padding(pad).imePadding(),contentAlignment=Alignment.TopCenter){
            Column(Modifier.widthIn(max=840.dp).fillMaxSize()){
              state.SaveableStateProvider(page){ if(page==0)MonitorPage(h,ui) else Library(h) }
            }
          }
        }
      }
    }
 }
}

@Composable private fun ConnectionActions(h:Home,ui:MonitorState){
 var expanded by remember{mutableStateOf(false)}
 if(ui.chip.isEmpty()){
   TextButton({page=0;h.s?.let{if(it.running)h.disconnect() else h.scan()}},enabled=ui.connectEnabled){Text(ui.connect)}
   return
 }
 val wide=LocalConfiguration.current.screenWidthDp>=390 && LocalDensity.current.fontScale<=1.2f
 Box{
   OutlinedButton({expanded=true},contentPadding=PaddingValues(horizontal=12.dp)){
     Box(Modifier.size(9.dp).background(if(ui.fresh)voltageInk() else currentInk(),androidx.compose.foundation.shape.CircleShape))
     Spacer(Modifier.width(8.dp))
     Box{
       Text("Connected",Modifier.alpha(0f).clearAndSetSemantics{})
       Text(ui.chip)
     }
     if(wide&&ui.signal.contains("dBm"))Reading(ui.signal.substringBefore(" ·"),Modifier.width(scaled(56)))
     Text(" ⌄")
   }
   DropdownMenu(expanded,onDismissRequest={expanded=false}){
     Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)){
       Text("Alientek C2 Pro",style=MaterialTheme.typography.titleMedium)
       Small(ui.signal);Small(ui.lastOutput)
       if(ui.fresh)Text(ui.readings[2]+" W")
     }
     HorizontalDivider()
     DropdownMenuItem(text={Text("Refresh power")},enabled=h.s?.refreshable()==true,onClick={h.s?.refreshPower();expanded=false})
     DropdownMenuItem(text={Text("Disconnect")},onClick={expanded=false;h.disconnect()})
   }
 }
}

@Composable private fun MonitorPage(h:Home,ui:MonitorState){
 val ink=listOf(voltageInk(),currentInk(),outputInk())
 var main by rememberSaveable{mutableIntStateOf(2)}
 var details by rememberSaveable{mutableStateOf(h.prefs.getBoolean("showDetails",false))}
 var graph by rememberSaveable{mutableStateOf(h.prefs.getBoolean("liveChart",true))}
 var stats by rememberSaveable{mutableStateOf(h.prefs.getBoolean("showStats",false))}
 val live=ui.readings[2]!="—"
 Column(Modifier.verticalScroll(rememberScrollState()).padding(start=14.dp,end=14.dp,top=4.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
   if(ui.warning.isNotBlank())Text(ui.warning,color=MaterialTheme.colorScheme.error)
   Panel{
     Line{
       Small(if(live)"Alientek C2 Pro" else if(ui.count>0)"Last session · no live data" else "Alientek C2 Pro",Modifier.weight(1f))
       if(ui.signal.contains("dBm"))Small(ui.signal) else Small("Bluetooth")
     }
     Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
       Column(Modifier.weight(1.1f)){
         Small(h.names[main])
         Reading(ui.readings[main]+" "+h.units[main],full,MaterialTheme.typography.headlineMedium,ink[main],androidx.compose.ui.text.style.TextAlign.Start)
         Small("Session energy")
         Reading(ui.energy,full,MaterialTheme.typography.titleMedium,energyInk(),androidx.compose.ui.text.style.TextAlign.Start)
       }
       Column(Modifier.weight(1f)){
         for(i in 0..2)if(i!=main)Column(full.clickable{main=i}.heightIn(min=48.dp),horizontalAlignment=Alignment.End){
           Small(h.names[i])
           Reading(ui.readings[i]+" "+h.units[i],full,MaterialTheme.typography.titleLarge,ink[i])
         }
       }
     }
     if(ui.activity.isNotEmpty())Line{
         Text("●  "+ui.activity,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium.copy(fontFeatureSettings="tnum"),
             color=if(ui.failed)MaterialTheme.colorScheme.error else if(ui.receiving)voltageInk() else MaterialTheme.colorScheme.onSurfaceVariant)
         TextButton({h.s?.arm(false);h.refresh()}){Text(if(ui.failed)"Retry and stop" else "Stop automatic")}
     }
     if(ui.recording)Text(ui.recTitle+"\n"+ui.rec,color=if(LocalDark.current)Color(0xff51e6ad) else Color(0xff197344))
   }
   Panel{
     Line{
       TextButton({graph=!graph;h.prefs.edit().putBoolean("liveChart",graph).apply()},Modifier.weight(1f)){Text((if(graph)"⌃ " else "⌄ ")+(if(live)"Live graph" else "Session graph"))}
       TextButton({h.routes.show("Reset session")}){Text("Reset session")}
     }
     if(graph)LiveGraph(h)
   }
   Line{
     Button({h.s?.toggleRecord();h.refresh()},Modifier.weight(1.15f),enabled=ui.recordEnabled,contentPadding=PaddingValues(4.dp)){Text(ui.record)}
     FilledTonalButton({h.s?.pause();h.refresh()},Modifier.weight(1f),enabled=ui.pauseEnabled,contentPadding=PaddingValues(4.dp)){Text(ui.pause)}
     TextButton({if(h.s!=null)h.chooseRate()},Modifier.weight(1f),contentPadding=PaddingValues(0.dp)){Text(ui.rate)}
   }
   Panel{
     TextButton({details=!details;h.prefs.edit().putBoolean("showDetails",details).apply()},full){Text("USB Power Delivery",Modifier.weight(1f));Text(if(details)"⌃" else "⌄")}
     if(details)Text(ui.details)
   }
   Panel{
     TextButton({stats=!stats;h.prefs.edit().putBoolean("showStats",stats).apply()},full){Text("Session statistics",Modifier.weight(1f));Text(if(stats)"⌃" else "⌄")}
     if(ui.count>0)Text(ui.session,style=MaterialTheme.typography.bodyMedium)
     if(stats){
       for(i in 0..2)Text(h.names[i]+" · "+ui.stats[i].replace("\n","   "),color=ink[i],style=MaterialTheme.typography.bodySmall)
       if(!ui.recording)Text(ui.recTitle+"\n"+ui.rec)
     }
   }
 }
}
private data class Entry(val file:File,val name:String,val note:String,val favorite:Boolean,val watts:List<Float>,val wh:Double,val duration:Long,val mah:Double)
private fun entry(h:Home,f:File):Entry {
 val samples=mutableListOf<Float>()
 var wh=0.0
 var mah=0.0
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
     wh=c[4].toDouble();mah=c[5].toDouble()*1000;duration=c[6].toLong()
   }
 }
 return Entry(f,h.title(f),h.prefs.getString("note:"+f.name,"").orEmpty(),h.prefs.getBoolean("star:"+f.name,false),samples,wh,duration,mah)
}

@Composable private fun Library(h:Home){
 var query by rememberSaveable{mutableStateOf("")}
 var order by rememberSaveable{mutableIntStateOf(0)}
 var stars by rememberSaveable{mutableStateOf(false)}
 var entries by remember{mutableStateOf(listOf<Entry>())}
 var marked by remember{mutableStateOf<Entry?>(null)}
 var note by remember{mutableStateOf<Entry?>(null)}
 var version by remember{mutableIntStateOf(0)}
 LaunchedEffect(Unit){h.s?.checkpoint()}
 LaunchedEffect(version,h.routes.title){
    while(true){
      entries=withContext(Dispatchers.IO){Exports.folder(h).listFiles()?.filter{it.extension=="csv"}?.map{entry(h,it)}.orEmpty()}
      delay(5000)
    }
 }
 var selecting by rememberSaveable{mutableStateOf(false)}
 var selected by rememberSaveable{mutableStateOf(listOf<String>())}
 var expanded by rememberSaveable{mutableStateOf("")}
 var search by rememberSaveable{mutableStateOf(false)}
 fun clear(){selecting=false;selected=emptyList()}
 BackHandler(selecting){clear()}
 val rows=entries.filter{(!stars||it.favorite)&&("${it.name} ${it.note} ${h.stamp(it.file)}").contains(query,true)}
   .sortedByDescending{when(order){1->it.wh;2->it.duration.toDouble();3->it.watts.maxOrNull()?.toDouble()?:0.0;else->Review.start(it.file).time.toDouble()}}
 val c=MaterialTheme.colorScheme
 val power=outputInk()
 val blue=inputInk()
 Column(Modifier.padding(horizontal=16.dp)){
   if(selecting)Line{
      IconButton({clear()}){Icon(Icons.Default.Close,"Clear selection")}
      Text("${selected.size} selected",Modifier.weight(1f))
      TextButton({selected=rows.filterNot{h.isOpen(it.file)}.map{it.file.name}}){Text("Select all")}
      IconButton({
        val edit=h.prefs.edit()
        val favorite=entries.any{it.file.name in selected&&!it.favorite}
        selected.forEach{edit.putBoolean("star:"+it,favorite)}
        edit.apply();version++;clear()
      },enabled=selected.isNotEmpty()){Icon(Icons.Default.Star,"Toggle favorites")}
   } else Line{
      Text(if(rows.size==1)"1 recording" else "${rows.size} recordings",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
      IconButton({h.routes.show("USB recordings")}){Icon(Icons.Default.Refresh,"USB recordings & diagnostics",Modifier.size(18.dp))}
      IconButton({search=!search}){Icon(Icons.Default.Search,"Search and sort")}
      FilledTonalButton({selecting=true}){Text("Select")}
   }
   if(search){
     OutlinedTextField(query,{query=it},full,placeholder={Text("Search names, dates and notes")},singleLine=true)
     Line{
       FilterChip(stars,{stars=!stars},{Text("★ Favorites")})
       TextButton({order=(order+1)%4}){Text(listOf("Newest","Energy","Duration","Peak preview")[order]+" ↓")}
     }
   }
   marked?.let{a->TextButton({marked=null}){Text("Compare to "+a.name+"   ×")}}
   LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(bottom=16.dp)){
     if(rows.isEmpty())item{Small("No matching recordings. Record a session or import from USB.")}
     items(rows,key={it.file.name}){e->
       val f=e.file
       val active=h.isOpen(f)
       val open=expanded==f.name&&!selecting
       val chosen=f.name in selected
       fun toggle(){if(!active)selected=if(chosen)selected-f.name else selected+f.name}
       val a=marked
       Surface(
        modifier=full.padding(bottom=if(open)12.dp else 0.dp).combinedClickable(
          onClick={if(selecting)toggle() else expanded=if(open)"" else f.name},
          onLongClick={if(active){if(!selecting){h.routes.current=f;h.routes.show("Edit label")}}
             else{selecting=true;toggle()}}),
        shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        color=when{chosen->c.secondaryContainer;open->power.copy(alpha=.07f).compositeOver(c.surfaceContainer);else->c.surfaceContainer},
        border=if(open)BorderStroke(1.5.dp,power.copy(alpha=.55f)) else null){
        Column(Modifier.padding(horizontal=12.dp,vertical=10.dp)){
          Row(verticalAlignment=Alignment.CenterVertically){
            if(selecting)Checkbox(chosen,null,enabled=!active)
            Column(Modifier.weight(1f)){
              Text(e.name,style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
              Small(java.text.SimpleDateFormat("MMM d · h:mm a",java.util.Locale.getDefault()).format(Review.start(f)))
              Small(if(active)"● Active" else Engine.duration(e.duration))
            }
            if(!selecting)Spark(e,a,power,blue,Modifier.weight(.56f).height(34.dp).padding(horizontal=5.dp))
            Column(horizontalAlignment=Alignment.End){
              Text(Engine.fmt("%.6f Wh",e.wh),style=MaterialTheme.typography.labelLarge,color=energyInk())
              if(!selecting)Small((if(e.favorite)"★  " else "")+if(open)"⌃" else "⌄")
            }
          }
          if(open){
            Text("Session summary",style=MaterialTheme.typography.titleSmall)
            Reading(Engine.fmt("%.6f Wh   ·   %.3f mAh   ·   %s",e.wh,e.mah,Engine.duration(e.duration)),full,MaterialTheme.typography.bodyMedium)
            Spark(e,a,power,blue,full.height(154.dp).padding(vertical=12.dp))
            Small(h.stamp(f))
            if(a!=null&&a!=e)Small(Engine.fmt("Δ %+.6f Wh · blue reference · relative time",e.wh-a.wh))
            if(e.note.isNotBlank())Text(e.note)
            Line{
              FilledTonalButton({h.routes.graph(f)}){Text("Open graph")}
              TextButton({h.saveCSV(f)}){Text("CSV")}
              Spacer(Modifier.weight(1f))
              IconButton({h.fileMenu(f)}){Icon(Icons.Default.MoreVert,"Share, rename or delete")}
            }
            Line{
              TextButton({note=e}){Text("Notes")}
              TextButton({marked=if(a==e)null else e}){Text(if(a==e)"Clear" else "Compare")}
              IconButton({h.prefs.edit().putBoolean("star:"+f.name,!e.favorite).apply();version++}){Text(if(e.favorite)"★" else "☆",fontSize=24.sp)}
            }
          }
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

@Composable private fun Spark(e:Entry,a:Entry?,power:Color,reference:Color,modifier:Modifier){
 Canvas(modifier){
    val max=maxOf(.001f,e.watts.maxOrNull()?:0f,a?.watts?.maxOrNull()?:0f)
    val min=minOf(0f,e.watts.minOrNull()?:0f,a?.watts?.minOrNull()?:0f)
    fun trace(v:List<Float>,color:Color){
      fun p(i:Int)=androidx.compose.ui.geometry.Offset(size.width*i/(v.size-1),size.height*(max-v[i])/(max-min))
      for(i in 1 until v.size)drawLine(color,p(i-1),p(i),1.5.dp.toPx())
    }
    if(a!=null)trace(a.watts,reference)
    trace(e.watts,power)
 }
}

@Composable private fun TabSymbol(index:Int){
    val color=LocalContentColor.current
    Canvas(Modifier.size(18.dp)){
        val u=size.width/24f
        fun point(x:Int,y:Int)=androidx.compose.ui.geometry.Offset(x*u,y*u)
        fun line(x:Int,y:Int,a:Int,b:Int)=drawLine(color,point(x,y),point(a,b),1.7f*u,androidx.compose.ui.graphics.StrokeCap.Round)
        if(index==0){
            line(2,12,7,12);line(7,12,10,4);line(10,4,14,20);line(14,20,17,12);line(17,12,22,12)
        }else{
            drawArc(color,-148f,300f,false,point(4,4),androidx.compose.ui.geometry.Size(16*u,16*u),style=androidx.compose.ui.graphics.drawscope.Stroke(1.7f*u))
            line(4,5,4,10);line(4,10,9,10);line(12,8,12,12);line(12,12,16,14)
        }
    }
}
