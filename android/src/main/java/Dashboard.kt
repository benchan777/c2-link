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
          Column(Modifier.padding(horizontal=12.dp)){
            fun action(f:()->Unit){scope.launch{drawer.close();f()}}
            Line{Text("Settings",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge);IconButton({action{}}){Icon(Icons.Default.Close,"Close settings")}}
           Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            DrawerHeading("Recording")
            Panel{
              Line{
                Column(Modifier.weight(1f)){
                  Text("Background recording")
                  Small(if(ui.recording)ui.recTitle else ui.activity.ifBlank{ui.status})
                }
                TextButton({action{h.routes.show("Background recording")}}){Text("Battery")}
              }
              if(ui.recording||h.s?.gate?.active==true)
                Button({if(ui.recording)h.s?.toggleRecord() else h.s?.arm(false);h.refresh()},full,colors=ButtonDefaults.buttonColors(containerColor=c.error,contentColor=c.onError)){Text("Stop recording")}
              Line{
                TextButton({action{try{h.s?.exportSession()?.let{h.fileMenu(it)}?:h.say("No samples yet")}catch(ex:java.io.IOException){h.say("Session export failed. Check storage.")}}}){Text("Export session")}
                TextButton({action{h.routes.show("Reset session")}}){Text("Reset session")}
              }
            }
            DrawerCard("Recording activity",Icons.Default.PlayArrow,h.prefs.getString("Threshold","0.1")+" W · "+h.prefs.getInt("Timeout",120)+" s idle",{action{h.settings()}})
            DrawerCard("Recording sync",Icons.Default.Refresh,Synology.status,{action{h.routes.show("Recording sync")}})
            DrawerHeading("Preferences")
            DrawerCard("Appearance",Icons.Default.Settings,listOf("System","Light","Dark")[theme]+if(wallpaper)" · Wallpaper colors" else ""){
              SingleChoiceSegmentedButtonRow(full){
                listOf("System","Light","Dark").forEachIndexed{i,t->
                  SegmentedButton(selected=theme==i,onClick={theme=i;h.prefs.edit().putInt("theme",i).apply()},shape=SegmentedButtonDefaults.itemShape(i,3),icon={}){Text(t)}
                }
              }
              SettingSwitch("Wallpaper colors",wallpaper){wallpaper=it;h.prefs.edit().putBoolean("wallpaper",it).apply()}
              Small("Wallpaper colors apply to controls. Readings keep their own colors.")
            }
            DrawerCard("Connection",Icons.Default.Refresh,if(h.prefs.getBoolean("auto",false))"Auto-connect on" else "Auto-connect off",{action{h.routes.show("Connection")}})
            DrawerCard("Device",Icons.Default.Phone,"Alientek C2 Pro · "+ui.rate.removeSuffix(" ▾")){
              Small(ui.signal)
              TextButton({action{h.chooseRate()}}){Text("Sample rate")}
            }
            DrawerCard("Alerts",Icons.Default.Notifications,"Power, current and battery",{action{h.routes.show("Alerts")}})
            DrawerCard("Storage",Icons.Default.List,"Local recordings"){
              TextButton({previews.evictAll();cards.evictAll();h.say("Preview cache cleared. Recordings are unchanged.")}){Text("Clear preview cache")}
              TextButton({action{recordings()}}){Text("View recordings")}
              TextButton({action{h.openCsv()}}){Text("Open CSV")}
            }
            DrawerHeading("Hardware")
            DrawerCard("USB recordings",Icons.Default.Build,"Retrieve locally recorded data from meter storage",{action{h.routes.show("USB recordings")}})
            DrawerHeading("Help")
            DrawerCard("Diagnostics",Icons.Default.Info,"Bluetooth and USB reports"){
              TextButton({action{h.routes.show("USB recordings")}}){Text("USB diagnostics")}
              TextButton({action{h.s?.let{h.routes.show("Bluetooth experiment")}}}){Text("Bluetooth experiment")}
            }
            DrawerCard("About",Icons.Default.Info,"C2 Link · "+h.packageManager.getPackageInfo(h.packageName,0).versionName){
              Small("Alientek C2 Pro · Bluetooth monitoring and USB recordings")
            }
            TextButton({action{h.quit()}}){Text("Quit")}
           }
          }
        }
      }){
        Scaffold(containerColor=c.surface,topBar={
          Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
            TopAppBar(expandedHeight=56.dp,navigationIcon={IconButton({scope.launch{drawer.open()}}){Icon(Icons.Default.Menu,"Settings")}},
              title={Text("C2 Link",fontWeight=FontWeight.Bold,maxLines=1)},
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
   val address=h.prefs.getString("last","").orEmpty()
   if(address.isNotEmpty()&&h.s?.running==false&&ui.connect=="Scan"){
     TextButton({if(h.allowed())h.start(address) else h.permissions()}){Text("Reconnect")}
   }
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
     Icon(Icons.Default.KeyboardArrowDown,null)
   }
   DropdownMenu(expanded,onDismissRequest={expanded=false}){
     Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)){
       Text("Alientek C2 Pro",style=MaterialTheme.typography.titleMedium)
       h.s?.let{s->
         if(s.rssi in -126..-81)Small("Weak Bluetooth signal")
         Small("Reply "+(if(s.replyMs<0)"—" else s.replyMs.toString()+" ms")+" · "+s.pollRetries+" retries")
       }
       Small(ui.signal);Small(ui.lastOutput)
       HorizontalDivider(Modifier.padding(vertical=6.dp))
       Small("Sampling · "+ui.rate.removeSuffix(" ▾"))
       if(ui.fresh)Text(ui.readings[2]+" W") else Small(ui.status)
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

 val engine=h.s?.e
 val points=remember(engine,ui.count){engine?.preview?.snapshot(true).orEmpty()}
 val origin=remember(engine,ui.count){System.currentTimeMillis()-(engine?.all?.elapsed?:0L)}
 val live=ui.readings[2]!="—"
 Column(Modifier.verticalScroll(rememberScrollState()).padding(start=14.dp,end=14.dp,top=4.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
   if(ui.warning.isNotBlank())Text(ui.warning,color=MaterialTheme.colorScheme.error)
   Panel{
     Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
       Column(Modifier.weight(1.1f)){
         Small(h.names[main])
         Reading(ui.readings[main]+" "+h.units[main],full,MaterialTheme.typography.headlineMedium,ink[main],androidx.compose.ui.text.style.TextAlign.Start)
         Small("Session energy")
         Reading(ui.energy,full,MaterialTheme.typography.titleLarge,energyInk(),androidx.compose.ui.text.style.TextAlign.Start)
       }
       Column(Modifier.weight(1f)){
         for(i in 0..2)if(i!=main)Column(full.clickable{main=i}.heightIn(min=48.dp),horizontalAlignment=Alignment.End){
           Small(h.names[i])
           Reading(ui.readings[i]+" "+h.units[i],full,MaterialTheme.typography.titleLarge,ink[i])
         }
       }
     }
     Line{
        Small("Accumulated charge")
        Spacer(Modifier.weight(1f))
        Text(Engine.fmt("%.3f mAh",engine?.all?.mah?:0.0),color=currentInk(),style=MaterialTheme.typography.titleMedium)
     }
     if(ui.activity.isNotEmpty())Line{
         Text("●  "+ui.activity,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium.copy(fontFeatureSettings="tnum"),
             color=if(ui.failed)MaterialTheme.colorScheme.error else if(ui.receiving)voltageInk() else MaterialTheme.colorScheme.onSurfaceVariant)
         TextButton({h.s?.arm(false);h.refresh()}){Text(if(ui.failed)"Retry and stop" else "Stop automatic")}
     }
     if(ui.recording)Text(ui.recTitle+"\n"+ui.rec,color=if(LocalDark.current)Color(0xff51e6ad) else Color(0xff197344))
   }
   Panel(outputInk().copy(alpha=.08f).compositeOver(MaterialTheme.colorScheme.surfaceContainer)){
     Line{Text("Alientek C2 Pro",Modifier.weight(1f),color=outputInk(),style=MaterialTheme.typography.titleSmall)
       Small(if(live&&engine!=null)Engine.fmt("%.2f SPS received",engine.sps()) else ui.status)}
     if(live)Small(ui.details.substringBefore("\n"))
     TextButton({h.routes.show("USB recordings")}){Text("Retrieve recordings from meter storage via USB")}
   }
   Panel{
     key(engine){
      Overview(h,points,origin,true,when{
       ui.recording->ui.recTitle.removePrefix("● ")+" · "+Engine.duration(engine?.rec?.elapsed?:0L)
       ui.activity.isNotEmpty()->ui.activity.substringBefore(" · Saved")
       else->ui.status
      },ui.receiving||ui.recording&&live)
     }
   }
   Line{
     Button({h.s?.toggleRecord();h.refresh()},Modifier.weight(1.15f),enabled=ui.recordEnabled,contentPadding=PaddingValues(4.dp)){Text(ui.record)}
     FilledTonalButton({h.s?.pause();h.refresh()},Modifier.weight(1f),enabled=ui.pauseEnabled,contentPadding=PaddingValues(4.dp)){Text(ui.pause)}
     TextButton({if(h.s!=null)h.chooseRate()},Modifier.weight(1f),contentPadding=PaddingValues(0.dp)){Text(ui.rate)}
   }
   Panel{
     Row(full.clickable{details=!details;h.prefs.edit().putBoolean("showDetails",details).apply()}.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
       Text("USB Power Delivery",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
       Icon(if(details)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
     }
     if(details)Text(ui.details)
   }
   Panel{
     Summary(points,ui.count.toLong(),engine?.all?.active?:0L,engine?.high?.get(2)?:0.0,live){
       engine?.let{e->
         Small("Bluetooth interruptions · "+e.breaks+" · "+Engine.duration(e.linkGap))
         Small("Other excluded time · "+Engine.duration((e.all.elapsed-e.all.active-e.linkGap).coerceAtLeast(0)))
       }
       for(i in 0..2)Text(h.names[i]+" · "+ui.stats[i].replace("\n","   "),color=ink[i],style=MaterialTheme.typography.bodySmall)
       if(!ui.recording)Small(ui.recTitle+"\n"+ui.rec)
     }
   }
 }
}
private data class Entry(val file:File,val bytes:Long,val name:String,val note:String,val favorite:Boolean,val watts:List<Float>,val wh:Double,val duration:Long,val mah:Double)
private val cards=android.util.LruCache<String,Entry>(256)
private fun entry(h:Home,f:File):Entry {
 val key=f.path+":"+f.revision()
 val title=h.title(f)
 val note=h.prefs.getString("note:"+f.name,"").orEmpty()
 val favorite=h.prefs.getBoolean("star:"+f.name,false)
 cards.get(key)?.let{return it.copy(name=title,note=note,favorite=favorite)}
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
 return Entry(f,f.length(),title,note,favorite,samples,wh,duration,mah).also{
   if(samples.isNotEmpty())cards.put(key,it)
 }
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
 var manage by remember{mutableStateOf<Pair<String,List<Entry>>?>(null)}
 val chosenEntries=entries.filter{it.file.name in selected}.sortedBy{Review.start(it.file)}
 fun clear(){selecting=false;selected=emptyList()}
 manage?.let{(action,files)->Manage(h,action,files,{manage=null},{manage=null;clear();version++})}
 BackHandler(selecting){clear()}
 val rows=entries.filter{(!stars||it.favorite)&&("${it.name} ${it.note} ${h.stamp(it.file)}").contains(query,true)}
   .sortedByDescending{when(order){1->it.wh;2->it.duration.toDouble();3->it.watts.maxOrNull()?.toDouble()?:0.0;else->Review.start(it.file).time.toDouble()}}
 val c=MaterialTheme.colorScheme
 val power=outputInk()
 val blue=inputInk()
 Column(Modifier.padding(horizontal=16.dp)){
   if(Synology.busy)LinearProgressIndicator(full)
   if(Synology.target!=null)Line{Text(Synology.status,Modifier.weight(1f));TextButton({Synology.run()},enabled=!Synology.busy){Text("Sync now")}}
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
      TextButton({h.openCsv()},contentPadding=PaddingValues(2.dp)){Text("Open CSV")}
      IconButton({h.routes.show("USB recordings")}){Icon(Icons.Default.Refresh,"USB recordings & diagnostics",Modifier.size(18.dp))}
      IconButton({search=!search}){Icon(Icons.Default.Search,"Search and sort")}
      FilledTonalButton({selecting=true}){Text("Select")}
   }
   if(selecting)Line{
     for(action in listOf("Merge","Compare","Delete")){
       TextButton({manage=action to chosenEntries},Modifier.weight(1f),
          enabled=chosenEntries.size==selected.size && selected.size>=(if(action=="Delete")1 else 2)
          && chosenEntries.none{h.isOpen(it.file)} && (!Synology.busy||action=="Compare")){Text(action)}
     }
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
        border=if(open||chosen)BorderStroke(1.5.dp,power.copy(alpha=.55f)) else null){
        Column(Modifier.padding(horizontal=12.dp,vertical=10.dp)){
          Row(verticalAlignment=Alignment.CenterVertically){
            if(selecting)Checkbox(chosen,null,enabled=!active)
            Column(Modifier.weight(1f)){
              val title=when{
                h.prefs.contains("label:"+f.name)->e.name
                f.name.startsWith("C2-Sync-")->if(h.prefs.getBoolean("usb:sync:"+f.name,false))"Synced USB recording" else "Synced recording"
                f.name.startsWith("C2-Import-")->"Imported CSV"
                e.name=="Session"->"C2 Pro session"
                e.name=="Automatic"->"Automatic recording"
                else->e.name
              }
              Text(title,style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
              Row(verticalAlignment=Alignment.CenterVertically){
                val origin=source(h,f)
                OriginIcon(origin)
                Small(" "+origin)
              }
              Small(java.text.SimpleDateFormat("MMM d · h:mm a",java.util.Locale.getDefault()).format(Review.start(f)))
              if(!active && Synology.target!=null){
                Small(if(e.bytes>MAX_SYNC_BYTES)"Local only · over 16 MiB" else if(Synology.synced(f))"Synced" else "Pending sync")
              }
              if(active)Line{
                val writing=h.s?.let{(it.e.recording&&it.record.file==f)||(it.gate.active&&it.archive.file==f)}==true
                val color=if(writing)voltageInk() else c.onSurfaceVariant
                Icon(Icons.Default.Lock,null,Modifier.size(14.dp),tint=color)
                Text(if(writing)"Recording" else "Session",color=color,style=MaterialTheme.typography.labelSmall)
              }
            }
            if(!selecting)Spark(e,a,power,blue,Modifier.weight(.68f).height(36.dp).padding(horizontal=5.dp))
            Column(horizontalAlignment=Alignment.End){
              Text(Engine.fmt("%.6f Wh",e.wh),style=MaterialTheme.typography.labelLarge,color=energyInk())
              Text(Engine.fmt("%.3f mAh",e.mah),style=MaterialTheme.typography.labelSmall,color=chargeInk())
              Small(Engine.duration(e.duration)+(if(e.favorite)"★  " else "")+if(open)"⌃" else "⌄")
            }
          }
          if(open){
            HorizontalDivider()
            Line{
              Button({h.routes.graph(f)},contentPadding=PaddingValues(8.dp)){Text("Open graph")}
              FilledTonalButton({h.saveCSV(f)},contentPadding=PaddingValues(4.dp)){Text("Export CSV")}
              TextButton({h.routes.current=f;h.routes.show("Edit label")},contentPadding=PaddingValues(4.dp)){Text("Rename")}
            }
            RecordingPreview(h,f,e.bytes)
            if(a!=null&&a!=e)Spark(e,a,power,blue,full.height(110.dp))
            Small(h.stamp(f))
            if(a!=null&&a!=e)Small(Engine.fmt("Δ %+.6f Wh · blue reference · relative time",e.wh-a.wh))
            if(e.note.isNotBlank())Text(e.note)
            Line{
              IconButton({h.fileMenu(f)}){Icon(Icons.Default.MoreVert,"Share, rename or delete")}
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

@Composable private fun DrawerHeading(label:String){
 Text(label,Modifier.padding(start=12.dp,top=6.dp),color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelLarge)
}

@Composable private fun DrawerCard(title:String,icon:androidx.compose.ui.graphics.vector.ImageVector,subtitle:String,go:(()->Unit)?=null,body:@Composable ColumnScope.()->Unit={}){
 var open by rememberSaveable{mutableStateOf(false)}
 Surface(shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceContainerHigh){
  Column(full){
   Row(full.clickable{if(go!=null)go() else open=!open}.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
    Icon(icon,null,tint=MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.bodyLarge);Small(subtitle)}
    Icon(if(go!=null)Icons.Default.KeyboardArrowRight else if(open)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
   }
   if(open)Column(full.padding(horizontal=14.dp,vertical=6.dp),content=body)
  }
 }
}

private class Snapshot(val preview:Engine.Preview,val count:Int,val active:Long,val peak:Double,val stats:List<String>)
private fun loadSummary(f:File,h:Home,length:Long):Snapshot{
 val s=Series.load(f,h.cacheDir,length)
 val preview=Engine.Preview()
 var active=0L
 val min=DoubleArray(3){Double.POSITIVE_INFINITY}
 val max=DoubleArray(3){Double.NEGATIVE_INFINITY}
 val sum=DoubleArray(3)
 for(i in 0 until s.size){
  if(i%1024==0&&Thread.currentThread().isInterrupted)throw java.io.InterruptedIOException()
  val dt=if(i==0)0L else s.raw(i)-s.raw(i-1)
  if(dt in 1..1500&&!s.gap(i))active+=dt
  for(k in 0..2){
   val v=s.value(i,k)
   min[k]=minOf(min[k],v);max[k]=maxOf(max[k],v);sum[k]+=v
  }
  preview.add(Engine.Point(s.raw(i)-s.first,s.value(i,0),s.value(i,1),s.value(i,2),s.value(i,3),s.value(i,4),s.gap(i)||dt>1500))
 }
 return Snapshot(preview,s.size,active,s.maxPower,List(3){k->h.names[k]+Engine.fmt(" · Min %.4f   Avg %.4f   Max %.4f",min[k],sum[k]/s.size,max[k])})
}

@Composable private fun RecordingPreview(h:Home,f:File,length:Long){
 var snapshot by remember(f){mutableStateOf<Snapshot?>(null)}
 var failed by remember(f){mutableStateOf(false)}
 LaunchedEffect(f,length){
  try{snapshot=runInterruptible(Dispatchers.IO){val key=f.path+":"+f.revision()
    previews.get(key)?:loadSummary(f,h,length).also{if(length==f.length())previews.put(key,it)}
  };failed=false}
  catch(ex:java.io.IOException){failed=true}
 }
 val s=snapshot
 if(failed)Small("Could not read samples.")
 else if(s==null)LinearProgressIndicator(full)
 else{
  val points=remember(s){s.preview.snapshot(true)}
  Overview(h,points,if(h.prefs.contains("meter:"+f.name)||f.name.startsWith("C2-Import"))0L else Review.start(f).time,false)
  Summary(points,s.count.toLong(),s.active,s.peak,false){
   s.stats.forEach{Small(it)}
   Small("Coverage uses CSV intervals up to 1.5 s. Short interruptions cannot always be identified in a CSV.")
  }
 }
}

private val previews=android.util.LruCache<String,Snapshot>(4)
private fun source(h:Home,f:File)=when{
 h.prefs.contains("meter:"+f.name)||h.prefs.getBoolean("usb:sync:"+f.name,false)->"USB · meter storage"
 f.name.startsWith("C2-Import-")->"CSV"
 f.name.startsWith("C2-Merged-")->"Merged"
 f.name.startsWith("C2-Sync-")->"Synology"
 else->"Bluetooth"
}

@Composable private fun Manage(h:Home,action:String,items:List<Entry>,close:()->Unit,done:()->Unit){
 val fmt=remember{java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",java.util.Locale.US).apply{isLenient=false}}
 val inputs=remember{items.map{Part(it.file,Review.start(it.file).time)}}
 var dates by remember{mutableStateOf(inputs.map{fmt.format(java.util.Date(it.start))})}
 var compact by remember{mutableStateOf(false)}
 var plan by remember{mutableStateOf<MergePlan?>(null)}
 var busy by remember{mutableStateOf(false)}
 var error by remember{mutableStateOf("")}
 var undo by remember{mutableStateOf(false)}
 val scope=rememberCoroutineScope()
 fun available()=!Synology.busy && inputs.none{h.isOpen(it.file)||it.stamp!=it.file.revision()||it.file.name==AutomaticCsv(it.file.parentFile!!).protectedName()}
 LaunchedEffect(undo){
   if(undo){
    delay(6000)
    if(!available()){error="Recordings changed or sync is busy.";undo=false;return@LaunchedEffect}
    val failed=items.count{e->
      val f=e.file
      if(!Synology.delete(f))true else{
        val edit=h.prefs.edit()
        listOf("label:","note:","star:","meter:").forEach{edit.remove(it+f.name)}
        edit.apply();false
      }
    }
    if(failed>0)h.say("$failed could not be deleted")
    done()
   }
 }
 AlertDialog(onDismissRequest={if(!busy)close()},title={Text(if(undo)"Deleting in 6 seconds…" else action)},text={
   Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
    if(action=="Merge")Small("Check local start times. USB and imported dates may reflect import time. Originals are kept.")
    if(action=="Delete")Text(if(Synology.target==null)"Remove from this phone? Meter storage is unchanged." else "Remove from this phone and synced libraries? Meter storage is unchanged.")
    items.forEachIndexed{i,e->
      Text(e.name+" · "+source(h,e.file),style=MaterialTheme.typography.titleSmall)
      Small(Engine.duration(e.duration)+Engine.fmt(" · %.6f Wh · %.3f mAh",e.wh,e.mah))
      if(action=="Merge")OutlinedTextField(dates[i],{dates=dates.toMutableList().apply{set(i,it)};plan=null;error=""},full,enabled=!busy,label={Text("Start · yyyy-MM-dd HH:mm:ss.SSS")})
      if(action=="Compare"){
       Spark(e,items.first(),outputInk(),inputInk(),full.height(70.dp))
       Small(Engine.fmt("Δ %+.6f Wh · %+.3f mAh vs first",e.wh-items.first().wh,e.mah-items.first().mah))
      }
    }
    if(action=="Merge"){
     if(!busy)SettingSwitch("Remove gaps between recordings",compact){compact=it;plan=null}
     plan?.let{p->
       Text("Chronological order")
       p.parts.forEach{Small(fmt.format(java.util.Date(it.start))+" · "+h.title(it.file))}
       Text(Engine.duration(p.elapsed)+" · "+p.rows+" samples")
       Text(p.wh.toPlainString()+" Wh · "+p.ah.movePointRight(3).toPlainString()+" mAh")
     }
    }
    if(busy)LinearProgressIndicator(full)
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
   }
 },dismissButton={if(action!="Compare")TextButton(close,enabled=!busy){Text(if(undo)"Undo" else "Cancel")}},confirmButton={
   if(!undo)TextButton({
     if(action=="Compare")close()
     else if(action=="Delete")undo=true
     else scope.launch{
       busy=true;error=""
       try{
        check(available()){"Recording changed, active or syncing."}
        val current=plan
        if(current==null){
         val parts=inputs.mapIndexed{i,p->
           val date=fmt.parse(dates[i])
           require(date!=null&&fmt.format(date)==dates[i]){"Check start times."}
           p.copy(start=date.time)
         }
         plan=runInterruptible(Dispatchers.IO){Merge.prepare(parts,compact)}
        }else{
         val file=withContext(Dispatchers.IO){Merge.save(current)}
         h.prefs.edit().putString("label:"+file.name,"Merged · C2 Pro").apply()
         done()
        }
       }catch(ex:CancellationException){throw ex}
       catch(ex:Exception){error=ex.message?:"Could not merge recordings."}
       finally{busy=false}
     }
   },enabled=!busy){Text(when(action){"Compare"->"Done";"Merge"->if(plan==null)"Preview" else "Save merge";else->"Delete selected"})}
 })
}

@Composable private fun OriginIcon(origin:String){
 val ink=if(origin.startsWith("USB"))currentInk() else outputInk()
 Canvas(Modifier.size(16.dp)){
  val u=size.width/24f
  fun line(a:Int,b:Int,c:Int,d:Int)=drawLine(ink,androidx.compose.ui.geometry.Offset(a*u,b*u),androidx.compose.ui.geometry.Offset(c*u,d*u),2*u,androidx.compose.ui.graphics.StrokeCap.Round)
  when(origin){
   "Bluetooth"->{line(6,6,17,17);line(17,17,12,22);line(12,22,12,2);line(12,2,17,7);line(17,7,6,18)}
   "Merged"->{line(5,20,12,13);line(19,20,12,13);line(12,13,12,3);line(7,8,12,3);line(12,3,17,8)}
   "USB · meter storage"->{line(12,21,12,3);line(9,6,12,3);line(15,6,12,3);line(6,10,6,14);line(6,14,12,18);line(18,8,18,12);line(18,12,12,16)}
   else->{line(4,6,20,6);line(4,12,20,12);line(4,18,20,18)}
  }
 }
}
