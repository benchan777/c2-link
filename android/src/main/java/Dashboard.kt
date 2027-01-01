package app.c2link.monitor

import android.content.Intent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.service.quicksettings.TileService
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
    var palette by remember { mutableStateOf(MeterPalette.saved(h.prefs.getString("meterPalette",null))) }
    var wallpaper by remember { mutableStateOf(h.prefs.getBoolean("wallpaper",false)) }
    val dark=theme==2 || (theme==0 && isSystemInDarkTheme())
    val drawerScroll=rememberScrollState(h.prefs.getInt("settingsOffset",0))
    fun recordingHint()=if(!h.prefs.getBoolean("ActivityEnabled",true))"Continuous recording" else h.prefs.getString("Threshold","0.1")+" W · "+h.prefs.getInt("Timeout",120)+" s idle"
    var activityHint by remember{mutableStateOf(recordingHint())}
    var autoConnect by remember{mutableStateOf(h.prefs.getBoolean("auto",false))}
    DisposableEffect(h){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{prefs,key->
            when(key){
                "ActivityEnabled","Threshold","Timeout"->activityHint=recordingHint()
                "auto"->autoConnect=prefs.getBoolean("auto",false)
            }
        }
        h.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{h.prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    var search by rememberSaveable{mutableStateOf("")}
    val resultsScroll=rememberScrollState()
    LaunchedEffect(search){resultsScroll.scrollTo(0)}
    val expandedCard=rememberSaveable{mutableStateOf(h.prefs.getString("settingsSection","").orEmpty())}
    LaunchedEffect(expandedCard.value){h.prefs.edit().putString("settingsSection",expandedCard.value).apply()}
    LaunchedEffect(drawerScroll.isScrollInProgress){
        if(!drawerScroll.isScrollInProgress)h.prefs.edit().putInt("settingsOffset",drawerScroll.value).apply()
    }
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
    MeterTheme(dark,wallpaper,palette){
      val c=MaterialTheme.colorScheme
      BackHandler { if(drawer.isOpen)scope.launch{drawer.close()} else if(page!=0)page=0 else h.quit() }
      val km=remember(h){androidx.lifecycle.ViewModelProvider(h)[KmModel::class.java]}
      val listVisible=page==1 && drawer.isClosed && drawer.targetValue==DrawerValue.Closed &&
          h.routes.title.isEmpty() && h.routes.graphPath.isEmpty()
      DisposableEffect(listVisible){
          Synology.library(listVisible)
          onDispose{Synology.library(false)}
      }
      RoutesContent(h)
      if(h.routes.graphPath.isNotEmpty()) return@MeterTheme
      ModalNavigationDrawer(drawerState=drawer,drawerContent={
        ModalDrawerSheet(Modifier.widthIn(max=440.dp).fillMaxWidth(.90f)){
          Column(Modifier.padding(horizontal=12.dp)){
            fun action(f:()->Unit){scope.launch{drawer.close();f()}}
            var menu by remember{mutableStateOf(false)}
            BackHandler(drawer.isOpen && search.isNotEmpty()){search=""}
            LaunchedEffect(drawer.currentValue){if(drawer.isClosed)search=""}
            Line{
              OutlinedTextField(search,{search=it},Modifier.weight(1f),singleLine=true,placeholder={Text("Search settings")},
                trailingIcon={if(search.isNotEmpty())IconButton({search=""}){Icon(Icons.Default.Close,"Clear settings search")}})
              Box{
                IconButton({menu=true},enabled=search.isBlank()){Icon(Icons.Default.MoreVert,"Settings actions")}
                DropdownMenu(menu,{menu=false}){
                    DropdownMenuItem({Text("Expand all")},{expandedCard.value=settingsIndex.keys.drop(1).joinToString("|");menu=false})
                    DropdownMenuItem({Text("Collapse all")},{expandedCard.value="";menu=false})
                }
              }
              IconButton({action{}}){Icon(Icons.Default.Close,"Close settings")}}
           CompositionLocalProvider(SearchQuery provides search.trim()){
           Column(Modifier.imePadding().verticalScroll(if(search.isBlank())drawerScroll else resultsScroll).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(listOf("Recording activity","Recording sync","Background recording").any{settingsMatches(search,it)}){
            DrawerHeading("Recording")
            var background by remember{mutableStateOf(h.prefs.getBoolean("background",true))}
            var confirm by rememberSaveable{mutableStateOf(false)}
            fun changeBackground(value:Boolean){
                background=value
                h.prefs.edit().putBoolean("background",value).apply();Synology.serviceChanged()
            }
            if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Turn off background recording?")},
                text={Text("Leaving C2 Link or locking your phone will save the recording and disconnect Bluetooth.")},
                confirmButton={TextButton({changeBackground(false);confirm=false}){Text("Turn off")}},
                dismissButton={TextButton({confirm=false}){Text("Cancel")}})
            if(settingsMatches(search,"Background recording"))Panel(c.surfaceContainerHigh){
              SettingSwitch("Background recording",background){
                  if(!it&&h.s?.running==true)confirm=true else changeBackground(it)
              }
              Small(if(!background)"Leaving saves the recording and disconnects Bluetooth." else if(ui.recording)ui.recTitle else ui.activity.ifBlank{ui.status})
              if(h.s?.running==true){
                Button({h.disconnect();h.refresh()},full,colors=ButtonDefaults.buttonColors(containerColor=c.errorContainer,contentColor=c.onErrorContainer)){Text("Save and disconnect")}
                Small("Saves and disconnects. Charging continues.")
              }
              if(ui.failed)Text(ui.warning.ifBlank{ui.activity},color=c.error)
            }
            DrawerGroup{
            DrawerCard(expandedCard,"Recording activity",Icons.Default.PlayArrow,activityHint){
              key(drawer.isOpen){InlineSettings(h,"Settings")}
            }
            if(search.isBlank())HorizontalDivider()
            DrawerCard(expandedCard,"Recording sync",Icons.Default.Refresh,Synology.status){
              if(Synology.target!=null){
                if(Synology.last>0)LastSync(Synology.last,"Last sync")
                SettingSwitch("Automatic sync",Synology.automatic){Synology.auto(it)}
                Small("Share completed recordings, names and deletions.")
                DrawerAction(if(Synology.busy)"Syncing…" else "Sync now",Icons.Default.Refresh,!Synology.busy){Synology.run()}
              }
              DrawerAction(if(Synology.target==null)"Set up Synology" else "Manage Synology",Icons.Default.Settings){h.routes.show("Recording sync")}
            }
            }
            }
            if(listOf("Appearance","Storage","Connection","Device","Alerts","Battery settings").any{settingsMatches(search,it)}){
            DrawerHeading("Preferences")
            DrawerGroup{
            DrawerCard(expandedCard,"Appearance",Icons.Default.Settings,listOf("System","Light","Dark")[theme]+" · "+palette.title+if(wallpaper)" · Wallpaper colors" else ""){
              SingleChoiceSegmentedButtonRow(full){
                listOf("System","Light","Dark").forEachIndexed{i,t->
                  SegmentedButton(selected=theme==i,onClick={theme=i;h.prefs.edit().putInt("theme",i).apply()},shape=SegmentedButtonDefaults.itemShape(i,3),icon={}){Text(t)}
                }
              }
              ThemeChoices(palette){palette=it;h.prefs.edit().putString("meterPalette",it.name).apply()}
              HorizontalDivider(Modifier.padding(vertical=10.dp))
              SettingSwitch("Wallpaper colors",wallpaper){wallpaper=it;h.prefs.edit().putBoolean("wallpaper",it).apply()}
              Small("Use wallpaper colors for controls and tabs. Reading colors stay the same.")
            }
            if(search.isBlank())HorizontalDivider()
            DrawerCard(expandedCard,"Storage",Icons.Default.List,"Local recordings"){
              var cached by remember(drawer.isOpen){mutableStateOf(cacheSummary(h))}
              var local by remember{mutableStateOf("Checking local recordings…")}
              LaunchedEffect(drawer.isOpen){
                while(drawer.isOpen){
                  local=withContext(Dispatchers.IO){
                    val files=Exports.folder(h).listFiles()?.filter{it.extension=="csv" && it.isFile}
                    if(files==null)"Storage unavailable" else files.size.toString()+" local recordings · "+android.text.format.Formatter.formatShortFileSize(h,files.sumOf{it.length()})
                  }
                  cached=cacheSummary(h)
                  delay(2500)
                }
              }
              Small(local)
              Small(cached?:"No cached previews")
              DrawerAction("Clear preview cache",Icons.Default.Delete,cached!=null){clearPreviews();h.model.graphs.clear();cached=cacheSummary(h);h.say("Preview cache cleared. Recordings are unchanged.")}
              DrawerAction("View recordings",Icons.Default.List){action{recordings()}}
              DrawerAction("Open CSV",Icons.Default.Add){action{h.routes.csvChoices=true}}
            }
            if(search.isBlank())HorizontalDivider()
            DrawerCard(expandedCard,"Connection",Icons.Default.Refresh,if(autoConnect)"Auto-connect on" else "Auto-connect off"){InlineSettings(h,"Connection")}
            if(search.isBlank())HorizontalDivider()
            DrawerCard(expandedCard,"Device",Icons.Default.Phone,"Alientek C2 Pro · "+ui.rate){
              Small(ui.signal)
              Small(ui.lastOutput)
              if(h.prefs.contains("last")&&h.s?.running==false)TextButton({
                  h.prefs.edit().remove("last").putBoolean("auto",false).apply()
                  action{h.refresh()}
              }){Text("Forget saved meter")}
              Small(ui.rate+" requested · "+if(ui.fresh)Engine.fmt("%.2f SPS received",h.s?.e?.sps()?:0.0) else if(ui.chip in listOf("Initializing","Connected","Delayed","Paused"))"Waiting for readings" else "Waiting for connection")
              RateMenu(h,ui.rate,true)
            }
            if(search.isBlank())HorizontalDivider()
            DrawerCard(expandedCard,"Alerts",Icons.Default.Notifications,"Power, current and battery"){InlineSettings(h,"Alerts")}
            if(search.isBlank())HorizontalDivider()
            DrawerCard(expandedCard,"Battery settings",Icons.Default.Settings,"Background access and permissions"){
              InlineSettings(h,"Background recording")
            }
            }
            }
            if(settingsMatches(search,"USB meters")){
            DrawerHeading("Hardware")
            DrawerGroup{
            DrawerCard(expandedCard,"USB meters",Icons.Default.Build,"Import meter recordings and check USB diagnostics"){UsbRows(h,km,true)}
            }
            }
            if(listOf("Diagnostics","About").any{settingsMatches(search,it)}){
            DrawerHeading("Help")
            DrawerGroup{
            DrawerCard(expandedCard,"Diagnostics",Icons.Default.Info,"Bluetooth reports and checks"){
              DrawerAction("Bluetooth diagnostics",Icons.Default.Info){h.routes.show("Bluetooth diagnostics")}
              DrawerAction("Experimental slot retrieval",Icons.Default.Info){h.s?.let{h.routes.show("Bluetooth experiment")}}
            }
            if(search.isBlank())HorizontalDivider()
            DrawerCard(expandedCard,"About",Icons.Default.Info,"C2 Link · "+h.packageManager.getPackageInfo(h.packageName,0).versionName){
              Small("Alientek C2 Pro · Bluetooth and USB · POWER-Z KM003C · USB")
            }
            }
            }
            if(search.isBlank())TextButton({action{h.quit()}}){Text("Quit")}
            if(settingsIndex.keys.none{settingsMatches(search,it)})Small("No matching settings")
           }
           }
          }
        }
      }){
        Scaffold(containerColor=c.surface,topBar={
          Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
            val largeText=LocalDensity.current.fontScale>1.2f
            val separateUsb=km.hasUsb && (largeText || LocalConfiguration.current.screenWidthDp<360)
            TopAppBar(expandedHeight=if(largeText)72.dp else 56.dp,navigationIcon={IconButton({scope.launch{drawer.open()}}){Icon(Icons.Default.Menu,"Settings")}},
              title={Column{
                 Text("C2 Link",fontWeight=FontWeight.Bold,maxLines=1)
                 if(km.hasUsb&&!separateUsb)UsbMenu(h,km)
              }},
              actions={if(!separateUsb)ConnectionActions(h,ui,km.hasUsb)})
            if(separateUsb)Row(full.padding(horizontal=12.dp).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
                UsbMenu(h,km)
                ConnectionActions(h,ui,true)
            }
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
              state.SaveableStateProvider(page){ if(page==0)MonitorPage(h,ui,km){
                 expandedCard.value="Recording activity";scope.launch{drawer.open()}
              } else Library(h) }
            }
          }
        }
      }
    }
 }
}

@Composable private fun ConnectionActions(h:Home,ui:MonitorState,usb:Boolean){
 var expanded by remember{mutableStateOf(false)}
 if(ui.chip.isEmpty()){
   val address=h.prefs.getString("last","").orEmpty()
   if(address.isNotEmpty()&&h.s?.running==false&&ui.connect=="Scan"){
     if(usb){
       IconButton({if(h.allowed())h.start(address) else h.permissions()}){Icon(Icons.Default.Refresh,"Reconnect C2 Pro over Bluetooth")}
     }else TextButton({if(h.allowed())h.start(address) else h.permissions()}){Text("Reconnect")}
   }
   TextButton({page=0;h.s?.let{if(it.running)h.disconnect() else h.scan()}},enabled=ui.connectEnabled){Text(if(usb && ui.connect=="Scan")"Scan C2 Pro" else ui.connect)}
   return
 }
 val wide=LocalConfiguration.current.screenWidthDp>=390 && LocalDensity.current.fontScale<=1.2f
 val compact=!wide && (usb || LocalDensity.current.fontScale>1.2f)
 val named=ui.chip=="Connected" && !usb && wide &&
    LocalConfiguration.current.screenWidthDp>=390*LocalDensity.current.fontScale
 Box{
   OutlinedButton({expanded=true},modifier=Modifier.semantics{contentDescription="C2 Pro Bluetooth · "+ui.chip},contentPadding=PaddingValues(horizontal=if(compact)6.dp else 12.dp)){
     Box(Modifier.size(9.dp).background(if(ui.fresh)voltageInk() else currentInk(),androidx.compose.foundation.shape.CircleShape))
     Spacer(Modifier.width(8.dp))
     Box{
       if(!compact)Text("Connected",Modifier.alpha(0f).clearAndSetSemantics{})
       Text(when{compact&&ui.chip=="Connected"->"BT";usb&&!compact->"BT · "+ui.chip;named->"C2 Pro · Connected";else->ui.chip},maxLines=1)
     }
     if(wide&&!usb&&ui.signal.contains("dBm"))Reading(ui.signal.substringBefore(" ·"),Modifier.width(scaled(56)))
     else if(ui.signal.contains("dBm")){
        val db=ui.signal.substringBefore(" dBm").toIntOrNull()
        val bars=when{db==null->0;db>=-60->4;db>=-70->3;db>=-80->2;else->1}
        val color=LocalContentColor.current
        Canvas(Modifier.padding(start=6.dp).size(18.dp,14.dp).semantics{contentDescription=ui.signal}){
            repeat(4){i->
                val height=size.height*(i+1)/4
                drawRect(color.copy(alpha=if(i<bars)1f else .24f),Offset(i*size.width/4,size.height-height),androidx.compose.ui.geometry.Size(size.width/6,height))
            }
        }
     }
     Icon(Icons.Default.KeyboardArrowDown,null)
   }
   DropdownMenu(expanded,onDismissRequest={expanded=false}){
     Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)){
       Text("C2 Pro · Bluetooth · "+ui.chip,style=MaterialTheme.typography.titleMedium)
       if(usb)Small("USB imports work independently of Bluetooth.")
       if(ui.chip=="Connecting" || ui.chip=="Reconnecting"){
         Small(ui.rate+" requested")
         if(ui.warning.isNotBlank())Small(ui.warning)
         Small(ui.status)
       }else{
         if(ui.fresh)Small(Engine.fmt("Live · %.2f SPS received",h.s?.e?.sps()?:0.0)) else Small(ui.status)
         if(ui.signal.contains("dBm"))Small("Signal · "+ui.signal)
         h.s?.let{s->
           if(s.lastReading>0 && s.lastReadingWall>0)
             Small("Last reading · "+java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(s.lastReadingWall)))
         }
         Small(ui.lastOutput)
       }
     }
     HorizontalDivider()
     if(ui.chip=="Connecting" || ui.chip=="Reconnecting")
       DropdownMenuItem(text={Text("Cancel connection")},onClick={expanded=false;h.disconnect()})
     else{
       DropdownMenuItem(text={Text("Refresh")},enabled=h.s?.refreshable()==true,onClick={h.s?.refreshPower();expanded=false})
       DropdownMenuItem(text={Text("Disconnect")},onClick={expanded=false;h.disconnect()})
     }
   }
 }
}

@Composable private fun MeterHistory(h:Home,km:KmModel,isKm:Boolean,count:Int?){
 val catalog=if(isKm)km.catalog.filter{it.n>0} else emptyList()
 val imported=remember(catalog,km.version,Synology.last){catalog.count{km.saved(it)!=null}}
 Small(when{
    count==null->"Originals stay on the meter."
    isKm && count>0->"$count stored · ${count-imported} new · $imported imported"
    else->usbStatus(count)
 })
 val recent by produceState<List<Entry>>(emptyList(),km.version,Synology.last,h.routes.title){
    value=withContext(Dispatchers.IO){
        Exports.folder(h).listFiles()?.asSequence()?.filter{f->
            f.extension=="csv" && !f.jsonOnly &&
                (h.prefs.capture(f)?.kind?:h.prefs.localKind(f))==(if(isKm)"KM003C" else "USB")
        }?.sortedByDescending{it.lastModified()}?.take(3)?.map{entry(h,it)}?.filter{it.samples>0}?.toList().orEmpty()
    }
 }
 if(isKm && count!=null && count>imported){
    Button({
      val pending=catalog.filter{km.saved(it)==null}
      h.routes.show("KM003C")
      if(pending.isNotEmpty())km.read(pending)
    },full,enabled=km.progress==null){Text("Import new ("+(count-imported)+")")}
 }
 recent.forEachIndexed{i,r->
    HorizontalDivider()
    Row(full.clickable{h.routes.graph(r.file)}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
      Column(Modifier.weight(1f)){
        Text(r.name,style=MaterialTheme.typography.titleSmall,maxLines=2)
        Small(Engine.duration(r.duration)+Engine.fmt(" · %.3f Wh",r.wh))
      }
      Spark(r,null,outputInk(),energyInk(),Modifier.width(100.dp).height(42.dp).padding(4.dp))
    }
    if(i==0)TextButton({h.routes.graph(r.file)}){Text("View latest")}
 }
}

@Composable private fun MonitorPage(h:Home,ui:MonitorState,km:KmModel,settings:()->Unit){
 val usb=km.hasUsb
 val ink=listOf(voltageInk(),currentInk(),outputInk())
 var main by rememberSaveable{mutableIntStateOf(2)}
 var rememberDetails by rememberSaveable{mutableStateOf(h.prefs.getBoolean("showDetails",false))}

 val engine=h.s?.e
 val points=remember(engine,ui.count){engine?.preview?.snapshot(true).orEmpty()}
 val origin=remember(engine,ui.count){System.currentTimeMillis()-(engine?.all?.elapsed?:0L)}
 val live=ui.readings[2]!="—"
 Column(Modifier.verticalScroll(rememberScrollState()).padding(start=14.dp,end=14.dp,top=4.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
   val importOnly=usb && ui.chip.isEmpty() && !live && points.isEmpty() && ui.count==0 && !ui.recording && !ui.failed
   if(importOnly){
     for(isKm in listOf(false,true)){
       if(if(isKm)km.devices.isEmpty() else km.c2.isEmpty())continue
       Panel{
         val name=if(isKm)"POWER-Z KM003C" else "Alientek C2 Pro"
         Text("$name · USB connected",style=MaterialTheme.typography.titleMedium,color=voltageInk())
         val count=if(isKm)km.catalog.count{it.n>0}.takeIf{km.catalogKnown&&km.devices.size==1} else km.c2Count
         key(isKm){MeterHistory(h,km,isKm,count)}
         Button({h.routes.show(if(isKm)"KM003C" else "C2 slots")},full){Text("Import recordings")}
       }
     }
     OutlinedButton({page=1},full){Text("View recordings")}
     Panel{
       Text("C2 Pro · Bluetooth",style=MaterialTheme.typography.titleMedium)
       Small("Bluetooth is only needed for live monitoring. USB imports are available.")
       TextButton({h.scan()},enabled=ui.connectEnabled){Text("Connect C2 Pro")}
       if(ui.warning.isNotBlank())Small(ui.warning)
       if(ui.status.contains("No response",true))Small("No Bluetooth response. Move the C2 Pro closer, disconnect other clients and scan again.")
       if(ui.status.isNotBlank()){
          var details by remember{mutableStateOf(false)}
          TextButton({details=!details}){Text(if(details)"Hide Bluetooth details" else "Bluetooth details")}
          if(details)Small(ui.status)
       }
     }
     return@Column
   }
   if(ui.chip=="Reconnecting" || ui.status.contains("No response",true)){
      Small("C2 Pro · "+ui.status+" · Check meter power and Bluetooth range.")
   }
   if(ui.warning.isNotBlank())Text((if(usb)"C2 Pro · Bluetooth · " else "")+ui.warning,color=MaterialTheme.colorScheme.error)
   Panel(MaterialTheme.colorScheme.surfaceContainerHigh){
     val other=(0..2).filter{it!=main}
     @Composable fun measurement(i:Int,modifier:Modifier){
       val value=if(i==3)ui.energy else ui.readings[i]+" "+h.units[i]
       val color=if(i==3)energyInk() else ink[i]
       val action=if(i==3||i==main)modifier else modifier.clickable{main=i}
       Column(action.heightIn(min=48.dp)){
         MetricLabel(if(i==3)"Session energy" else h.names[i],color)
         Reading(value,full,MaterialTheme.typography.titleLarge.copy(fontWeight=FontWeight.SemiBold),metricInk(color),androidx.compose.ui.text.style.TextAlign.Start)
       }
     }
     BoxWithConstraints(full){
       if(maxWidth<scaled(250))Column{
         for(i in listOf(main,other[0],3,other[1]))measurement(i,full)
       }else Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
         Line{measurement(main,Modifier.weight(1f));measurement(other[0],Modifier.weight(1f))}
         Line{measurement(3,Modifier.weight(1f));measurement(other[1],Modifier.weight(1f))}
       }
     }
   }
   if(!usb || ui.chip.isNotEmpty())Panel(outputInk().copy(alpha=.08f).compositeOver(MaterialTheme.colorScheme.surfaceContainer),compact=true){
     Line{
       Icon(painterResource(R.drawable.settings_cable),null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
       Text("Alientek C2 Pro",Modifier.weight(1f),color=headingInk(),style=MaterialTheme.typography.titleSmall)
       Small(if(ui.chip.isEmpty())"Bluetooth disconnected" else "Bluetooth")
       IconButton({
         rememberDetails=!rememberDetails
         h.prefs.edit().putBoolean("showDetails",rememberDetails).apply()
       }){Icon(if(rememberDetails)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,"USB Power Delivery")}
     }
     Line{
       if(rememberDetails && engine?.latest!=null && pdSummary(engine.latest.pd)!="No PD details"){
         Text("USB Power Delivery",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
         PowerHelp()
       }else Small(if(live&&engine?.latest!=null)pdSummary(engine.latest.pd) else "Waiting for readings",Modifier.weight(1f))
       TextButton({h.routes.show(if(km.c2.isNotEmpty())"C2 slots" else "USB recordings")},Modifier.semantics{contentDescription="Import meter recordings via USB"},contentPadding=PaddingValues(4.dp)){
         OriginIcon(c2UsbLabel)
         Text(" USB Import",style=MaterialTheme.typography.labelMedium)
       }
     }
     if(rememberDetails){
       HorizontalDivider()
       PowerDelivery(engine?.latest,live)
     }
   }
   Panel(compact=true){
     key(engine){
      Overview(h,points,origin,true,controls=ui,usb=usb,settings=settings)
     }
   }
   Panel(compact=true){
     Summary(points,ui.count.toLong(),engine?.all?.active?:0L,engine?.high?.get(2)?:0.0,live,engine?.breaks?.toLong()?:0L,engine?.linkGap?:0L,h.prefs,samplingDetails={
       Line{
         cell("Requested",ui.rate)
         cell("Received",if(live&&engine!=null)Engine.fmt("%.2f SPS",engine.sps()) else "—")
       }
       Line{
         cell("Excluded intervals",(engine?.excludedIntervals?:0).toString())
         cell("Link losses",(engine?.breaks?:0).toString())
       }
     }){
       val sample=engine?.latest
       if(live&&sample!=null){
          val resistance=sample.v[0]/sample.v[1]
          Small("Resistance · "+if(resistance.isFinite())Engine.fmt("%.4f Ω",resistance) else "—")
       }
       engine?.let{e->

         val other=e.all.elapsed-e.all.active-e.linkGap
         if(other>0)Small("Other excluded time · "+Engine.duration(other))
       }
       ElectricalTable(ui.stats)
       if(ui.recording||(engine?.rec?.count?:0L)>0)Small(ui.recTitle+"\n"+ui.rec)
     }
   }
 }
}
private data class Entry(val file:File,val bytes:Long,val name:String,val generated:String,val low:Double,val high:Double,val note:String,val favorite:Boolean,val trace:List<PreviewPoint>,val wh:Double,val duration:Long,val mah:Double,val samples:Int=0,val activeMs:Long=0,val issue:String?=null,val revision:String=file.revision())
internal data class PreviewPoint(val fraction:Float,val watts:Float,val split:Boolean)
internal fun sparkPoints(series:Series):List<PreviewPoint>{
    val frame=Focus.Frame(series,4,series.first.toDouble(),series.durationMs(),Focus.NAV,DoubleArray(12),8)
    val points=ArrayList<PreviewPoint>()
    Focus.path(series,2,frame.axes[2],0,series.size,frame.left,frame.span,96,false){i,start,_,x,_->
        if(points.size<=2048)points.add(PreviewPoint(x.toFloat(),series.value(i,2).toFloat(),start))
    }
    // A pathological number of breaks is safer to omit than to bridge.
    return if(points.size>2048)emptyList() else points
}
private val cards=android.util.LruCache<String,Entry>(128)
private var previewGeneration=0L
// Primitive payload only. Object headers and collection capacity vary across devices.
private fun cacheSummary(h:Home)=synchronized(cards){
 val tiles=cards.snapshot().values
 val summaries=previews.snapshot().values
 if(tiles.isEmpty()&&summaries.isEmpty())return@synchronized if(h.model.graphs.hasEntries())"Graph previews cached" else null
 val bytes=tiles.sumOf{it.trace.size*9L}+summaries.sumOf{it.points.size*57L}
 "${tiles.size+summaries.size} previews and summaries · ~"+android.text.format.Formatter.formatShortFileSize(h,bytes)+" of data"
}
private fun clearPreviews()=synchronized(cards){
    previewGeneration++
    previews.evictAll()
    cards.evictAll()
}
internal fun loadingName(h:Home,f:File):String{
    val cached=cards.get(f.path+":"+f.revision())
    return recordingTitle(h,f,cached?.generated?:h.prefs.getString("km.name:"+f.name,null)?:f.nameWithoutExtension)
}
private fun Entry.named(h:Home,note:String,favorite:Boolean):Entry {
 val fallback=defaultTitle(h,file,low,high)
 return copy(name=recordingTitle(h,file,fallback),generated=fallback,note=note,favorite=favorite)
}
internal fun libraryDefault(h:Home,file:File)=entry(h,file).generated
internal fun Series.activeDurationMs():Long{
    var activeMs=0L
    for(i in 1 until size){
        if(i%1024==0&&Thread.currentThread().isInterrupted)throw java.io.InterruptedIOException()
        val dt=raw(i)-raw(i-1)
        if(dt in 1..1500&&!gap(i))activeMs+=dt
    }
    return activeMs
}

internal fun Home.datePrefix(file:File):String{
    val origin=prefs.capture(file)
    val kind=origin?.kind?:prefs.localKind(file)
    return when{
        file.isKm || kind=="KM003C" -> "Imported "
        origin?.estimated ?: (kind=="USB" || kind=="CSV") -> "Estimated start "
        kind=="Unknown" -> "File modified "
        else -> "Started "
    }
}

private fun entry(h:Home,f:File,refresh:Boolean=false):Entry {
 val key=f.path+":"+f.revision()
 val note=h.prefs.getString("note:"+f.name,"").orEmpty()
 val favorite=h.prefs.getBoolean("star:"+f.name,false)
 if(!refresh)cards.get(key)?.let{return it.named(h,note,favorite)}
 val generation=synchronized(cards){previewGeneration}
 val size=f.length()
 fun unavailable(reason:String):Entry {
    cards.remove(key)
    val title=recordingTitle(h,f,f.nameWithoutExtension)
    return Entry(f,size,title,f.nameWithoutExtension,Double.NaN,Double.NaN,note,favorite,emptyList(),Double.NaN,0,Double.NaN,
        issue=if(f.jsonOnly)null else reason)
 }
 if(!f.isFile || !f.canRead())return unavailable("File unavailable")
 return try{
    val data=Series.load(f,h.cacheDir,size)
    val last=data.size-1
    val activeMs=data.activeDurationMs()
    Entry(f,size,"","",data.minPower,data.maxPower,note,favorite,sparkPoints(data),data.value(last,3),data.raw(last)-data.raw(0),data.value(last,4),data.size,activeMs).named(h,note,favorite).also{
        synchronized(cards){
            if(generation==previewGeneration&&key==f.path+":"+f.revision())cards.put(key,it)
        }
    }
 }catch(e:java.io.IOException){
    unavailable(if(e.message=="No complete samples")"No readable samples" else "File unavailable")
 }catch(e:SecurityException){
    unavailable("Storage access denied")
 }
}

@Composable private fun Library(h:Home){
 var filter by rememberSaveable{mutableStateOf("All sources")}
 var query by rememberSaveable{mutableStateOf("")}
 var order by rememberSaveable{mutableIntStateOf(0)}
 var stars by rememberSaveable{mutableStateOf(false)}
 var entries by remember{mutableStateOf(listOf<Entry>())}
 var reference by rememberSaveable{mutableStateOf("")}
 val marked=entries.firstOrNull{it.file.name==reference&&it.issue==null}
 LaunchedEffect(marked,entries){if(marked==null&&entries.isNotEmpty())reference=""}
 var note by remember{mutableStateOf<Entry?>(null)}
 var version by remember{mutableIntStateOf(0)}
 LaunchedEffect(Unit){h.s?.checkpoint()}
 var checking by remember{mutableStateOf(false)}
 var report by remember{mutableStateOf("")}
 var recovery by remember{mutableStateOf("")}
 LaunchedEffect(version,h.routes.title,Synology.last){
    var manual=checking
    var previous=if(manual)entries.associate{it.file to (it.revision to it)} else emptyMap<File,Pair<String,Entry>>()
    var pass=0
    while(true){
      val files=withContext(Dispatchers.IO){
        val dir=Exports.folder(h)
        AutomaticCsv(dir).protectedName() to dir.listFiles()?.filter{it.extension=="csv"}
      }
      recovery=files.first
      val paths=files.second
      if(paths==null){
        report="Could not read the recordings folder. Check storage access."
        manual=false;checking=false
        delay(5000);continue
      }
      val protected=paths.filter{h.isOpen(it)||it.name==recovery}.toSet()
      val current=withContext(Dispatchers.IO){
        val audit=pass++%6==0
        paths.filterNot{manual && it in protected && it !in previous}.associateWith{file->
          ensureActive()
          val revision=file.revision()
          val cached=previous[file]?.takeIf{!audit&&it.first==revision}
          if(manual && file in protected)previous.getValue(file)
          else cached ?: (revision to entry(h,file,manual))
        }
      }
      if(current!=previous || previous.isEmpty())entries=current.values.map{it.second}
      val issues=current.filter{(file,pair)->file !in protected && pair.second.issue!=null}.mapValues{it.value.first}
      Synology.libraryIssues(issues)
      if(manual){
        val checked=paths.size-protected.size
        report="Checked $checked · ${issues.size} unavailable · ${protected.size} active or protected skipped"
        manual=false;checking=false
      }
      previous=current
      delay(5000)
    }
 }
 var selecting by rememberSaveable{mutableStateOf(false)}
 var selected by rememberSaveable{mutableStateOf(listOf<String>())}
 var expanded by rememberSaveable{mutableStateOf("")}
 var searchOpen by rememberSaveable{mutableStateOf(false)}
 var sortOpen by remember{mutableStateOf(false)}
 var editing by rememberSaveable{mutableStateOf("")}
 var draft by rememberSaveable{mutableStateOf("")}
 fun rename(f:File){editing=f.name;draft=h.prefs.getString("label:"+editing,"").orEmpty();expanded=editing;selecting=false;selected=emptyList()}
 BackHandler(editing.isNotEmpty()){editing=""}
 var manage by remember{mutableStateOf<Pair<String,List<Entry>>?>(null)}
 val pending by produceState(0,entries,recovery,Synology.last,Synology.busy,Synology.target){
    val complete=entries.filter{it.issue==null && it.file.name!=recovery && !h.isOpen(it.file)}
    value=if(Synology.target==null||Synology.busy)0 else withContext(Dispatchers.IO){complete.count{it.file.canQueueRecording() && !Synology.synced(it.file)}}
 }
 val starts=remember(entries,Synology.last){entries.associate{it.file to h.prefs.recorded(it.file)}}
 fun clear(){selecting=false;selected=emptyList()}

 BackHandler(selecting){clear()}
 var accepted by remember{mutableStateOf(h.accepted())}
 LaunchedEffect(Unit){while(true){accepted=h.accepted();delay(800)}}
 var syncFilter by rememberSaveable{mutableIntStateOf(0)}
 val syncedFiles by produceState(emptySet<File>(),entries,Synology.last,Synology.busy,Synology.target){
    value=withContext(Dispatchers.IO){entries.filter{it.issue==null}.map{it.file}.filter{Synology.synced(it)}.toSet()}
 }
 val rows=entries.map{item->accepted?.takeIf{it.file==item.file}?.let{
   item.copy(wh=it.wh,mah=it.mah,duration=it.elapsed)
 }?:item}.filter{e->
   if(Synology.target!=null && syncFilter!=0 && ((e.file in syncedFiles && !h.isOpen(e.file))!=(syncFilter==1)))return@filter false
   val origin=source(h,e.file)
   when(filter){
     "Unavailable"->e.issue!=null && !h.isOpen(e.file) && e.file.name!=recovery
     "C2 Pro"->origin.startsWith("Bluetooth") || origin==c2UsbLabel
     "Bluetooth"->origin.startsWith("Bluetooth")
     "C2 Pro USB"->origin==c2UsbLabel
     "KM003C"->e.file.isKm
     else->true
   }
 }.filter{(!stars||it.favorite)&&(query.isEmpty()||("${it.generated} ${h.prefs.getString("km.name:"+it.file.name,"")} ${it.name} ${source(h,it.file)} ${it.note} ${h.stamp(it.file)}").contains(query,true))}
   .sortedBy{h.prefs.getString("sync:"+it.file.name,it.file.name)}
   .sortedByDescending{when(order){1->it.wh.takeIf{w->w.isFinite()}?:Double.NEGATIVE_INFINITY;2->it.duration.toDouble();4->-starts.getValue(it.file).toDouble();3->maxOf(kotlin.math.abs(it.low),kotlin.math.abs(it.high)).takeIf{v->v.isFinite()}?:0.0;else->starts.getValue(it.file).toDouble()}}
   .sortedByDescending{h.isOpen(it.file)}
 val c=MaterialTheme.colorScheme
 val power=outputInk()
 val chosenEntries=rows.filter{it.file.name in selected && !h.isOpen(it.file)}.sortedBy{starts[it.file]}
 LaunchedEffect(rows,selecting){
    if(selecting)selected=selected.filter{id->rows.any{it.file.name==id&&!h.isOpen(it.file)}}
 }
 val blue=inputInk()
 Column(Modifier.padding(horizontal=16.dp)){
   Box(full.height(4.dp)){if(Synology.busy)LinearProgressIndicator(full)}
   val quiet=Synology.target!=null && !Synology.busy && !Synology.failed && maxOf(pending,Synology.pending)==0 && Synology.status.substringBefore(" · ")=="Up to date"
   if(Synology.target!=null&&!quiet&&!selecting){
     val count=maxOf(pending,Synology.pending)
     Small(if(count>0&&!Synology.busy&&!Synology.failed)"$count pending" else Synology.status)
   }
   if(selecting)BoxWithConstraints(full){
      val eligible=rows.filterNot{h.isOpen(it.file)}.map{it.file.name}
      val all=eligible.isNotEmpty()&&selected.toSet()==eligible.toSet()
      val bulk=if(all)"Deselect all" else "Select all"
      val multi=selected.size>=2
      val pair=selected.size==2
      val showMerge=maxWidth>=132.dp+168.dp*LocalDensity.current.fontScale
      val showDelete=!pair || maxWidth>=196.dp+172.dp*LocalDensity.current.fontScale
      val ready=selected.isNotEmpty()&&chosenEntries.size==selected.size&&chosenEntries.none{h.isOpen(it.file)}
      val editable=ready&&!Synology.busy
      val readable=chosenEntries.all{it.issue==null}
      val compact=maxWidth < 144.dp + (if(multi)205 else 165).dp*LocalDensity.current.fontScale
      var menu by remember{mutableStateOf(false)}
      fun toggleAll(){selected=if(all)emptyList() else eligible}
      Row(full.heightIn(min=48.dp).background(c.secondaryContainer.copy(alpha=.55f),androidx.compose.foundation.shape.RoundedCornerShape(16.dp)),verticalAlignment=Alignment.CenterVertically){
         IconButton({clear()}){Icon(Icons.Default.Close,"Clear selection",Modifier.size(20.dp))}
         BoxWithConstraints(Modifier.weight(1f)){
            val count="${selected.size} of ${rows.size} selected"
            val measure=androidx.compose.ui.text.rememberTextMeasurer()
            val style=MaterialTheme.typography.titleSmall
            val label=listOf(count,"${selected.size} selected").firstOrNull{
               measure.measure(it,style,softWrap=false).size.width<=constraints.maxWidth
            }?:selected.size.toString()
            Text(label,if(label==count)Modifier else Modifier.clearAndSetSemantics{contentDescription=count},style=style,maxLines=1)
         }
         if(pair){
           FilledTonalButton({manage="Compare" to chosenEntries},enabled=ready&&readable,contentPadding=PaddingValues(horizontal=8.dp)){Text("Compare")}
           if(showMerge)TextButton({manage="Merge" to chosenEntries},enabled=editable&&readable,contentPadding=PaddingValues(horizontal=8.dp)){Text("Merge")}
         }else if(!compact){
           TextButton({toggleAll()},enabled=eligible.isNotEmpty(),contentPadding=PaddingValues(horizontal=8.dp)){Text(bulk)}
           if(multi)FilledTonalButton({manage="Merge" to chosenEntries},enabled=editable&&readable,contentPadding=PaddingValues(horizontal=8.dp)){Text("Merge")}
         }
         if(selected.size==1)IconButton({rename(chosenEntries.single().file)},enabled=editable){Icon(Icons.Default.Edit,"Rename",Modifier.size(20.dp))}
         if(showDelete)IconButton({manage="Delete" to chosenEntries},enabled=editable,colors=IconButtonDefaults.iconButtonColors(contentColor=c.error)){
           Icon(Icons.Default.Delete,"Delete",Modifier.size(20.dp))
         }
         Box{
           IconButton({menu=true}){Icon(Icons.Default.MoreVert,"Selection actions")}
           DropdownMenu(menu,{menu=false}){
             if(!showDelete)DropdownMenuItem({Text("Delete")},{menu=false;manage="Delete" to chosenEntries},enabled=editable)
             if(compact||pair){
               DropdownMenuItem({Text(bulk)},{menu=false;toggleAll()},enabled=eligible.isNotEmpty())
               if(multi&&(!pair||!showMerge))DropdownMenuItem({Text("Merge")},{menu=false;manage="Merge" to chosenEntries},enabled=editable&&readable)
             }
             if(multi&&!pair)DropdownMenuItem({Text("Compare")},{menu=false;manage="Compare" to chosenEntries},enabled=ready&&readable)
             val favorite=chosenEntries.any{!it.favorite}
             DropdownMenuItem({Text(if(favorite)"Add to favorites" else "Remove from favorites")},{
               menu=false
               val edit=h.prefs.edit()
               selected.forEach{edit.putBoolean("star:"+it,favorite)}
               edit.apply();version++;clear()
             },enabled=ready)
           }
         }
      }
   } else {
     val filtered=filter!="All sources"||query.isNotEmpty()||stars||syncFilter!=0||order!=0
     BoxWithConstraints(full){
       val compact=maxWidth<scaled(if(Synology.target!=null)385 else 340)
       FlowRow(full,horizontalArrangement=Arrangement.SpaceBetween,itemVerticalAlignment=Alignment.CenterVertically){
         Text(if(rows.size==1)"1 recording" else "${rows.size} recordings",style=MaterialTheme.typography.titleSmall)
         IconToggleButton(searchOpen,{searchOpen=it}){
           BadgedBox(badge={if(filtered && !searchOpen)Badge{}}){
             Icon(Icons.Default.Search,"Search and filters",tint=if(searchOpen||filtered)c.primary else c.onSurface)
           }
         }
         if(Synology.target!=null)IconButton({Synology.run()},enabled=!Synology.busy){
           Icon(painterResource(R.drawable.sync_arrows),"Sync now",Modifier.size(20.dp))
         }
         if(compact)IconButton({h.routes.csvChoices=true}){Icon(painterResource(R.drawable.open_folder),"CSV options",Modifier.size(21.dp))}
         else TextButton({h.routes.csvChoices=true},contentPadding=PaddingValues(2.dp)){Icon(painterResource(R.drawable.open_folder),null,Modifier.size(18.dp));Text(" CSV ");Icon(Icons.Default.ArrowDropDown,"CSV options",Modifier.size(18.dp))}
         IconButton({h.routes.show("USB recordings")}){Icon(painterResource(R.drawable.settings_cable),"USB recordings & diagnostics",Modifier.size(20.dp))}
         FilledTonalButton({selecting=true},contentPadding=PaddingValues(horizontal=12.dp)){Text("Select")}
       }
     }
     if(searchOpen){
      Line{
       OutlinedTextField(query,{query=it;clear()},Modifier.weight(1f),placeholder={Text("Search",maxLines=1)},singleLine=true,
         trailingIcon=if(query.isEmpty())null else {{IconButton({query=""}){Icon(Icons.Default.Close,"Clear search")}}})
       if(filtered)IconButton({filter="All sources";query="";stars=false;syncFilter=0;order=0;clear()}){
         Icon(Icons.Default.Refresh,"Clear filters")
       }
      }
      FlowRow(full,horizontalArrangement=Arrangement.SpaceBetween,itemVerticalAlignment=Alignment.CenterVertically){
       var dropdown by remember{mutableStateOf(false)}
       Box{
         TextButton({dropdown=true}){Text(filter);Icon(Icons.Default.ArrowDropDown,null)}
         DropdownMenu(dropdown,{dropdown=false}){
           for(name in listOf("All sources","C2 Pro","Bluetooth","C2 Pro USB","KM003C","Unavailable"))
             DropdownMenuItem({Text(name)},{filter=name;dropdown=false;clear()},trailingIcon={if(filter==name)Icon(Icons.Default.Check,"Selected")})
         }
       }
       Box{
         val orders=listOf("Newest","Energy","Duration","Peak preview","Oldest")
         TextButton({sortOpen=true}){Text(orders[order]);Icon(Icons.Default.ArrowDropDown,"Sort recordings")}
         DropdownMenu(sortOpen,{sortOpen=false}){
           orders.forEachIndexed{i,name->
             DropdownMenuItem({Text(name)},{order=i;sortOpen=false},trailingIcon={if(order==i)Icon(Icons.Default.Check,"Selected")})
           }
         }
       }
       if(Synology.target!=null)SyncStatusMenu(syncFilter){syncFilter=it;clear()}
       FilterChip(stars,{stars=!stars},{Text("★ Favorites")})
       TextButton({report="";checking=true;version++},enabled=!checking){Text(if(checking)"Checking…" else "Check library")}
      }
     }
   }
   if(report.isNotEmpty())Line{
       Small(report,Modifier.weight(1f))
       if(entries.any{it.issue!=null})TextButton({query="";stars=false;syncFilter=0;filter="Unavailable";searchOpen=true;clear()}){Text("Review")}
       IconButton({report=""}){Icon(Icons.Default.Close,"Dismiss library report")}
   }
   marked?.let{a->Line{Text("Reference · "+a.name,Modifier.weight(1f),maxLines=2,style=MaterialTheme.typography.labelLarge);TextButton({reference=""}){Text("Clear reference")}}}
   val state=rememberLazyListState()
   LaunchedEffect(h.routes.focusRecording,rows.map{it.file.name}){
      val name=h.routes.focusRecording?:return@LaunchedEffect
      filter="All sources";query="";stars=false;syncFilter=0;clear()
      val index=rows.indexOfFirst{it.file.name==name}
      if(index>=0){expanded=name;state.scrollToItem(index);h.routes.focusRecording=null}
   }
   LazyColumn(state=state,verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(bottom=16.dp)){
     if(rows.isEmpty())item{Small("No matching recordings. Record a session or import from USB.")}
     items(rows,key={it.file.name}){e->
       val f=e.file
       val active=h.isOpen(f)
       val current=accepted?.takeIf{active && it.file==f}
       val open=expanded==f.name&&!selecting
       val issue=e.issue?.takeUnless{active}
       val preview=if(open&&issue==null&&!f.jsonOnly)rememberPreview(h,f,e.bytes,current) else null
       val syncedPreview=preview?.snapshot?.takeIf{current!=null}
       val latest=syncedPreview?.points?.lastOrNull()
       val chosen=f.name in selected
       fun toggle(){if(!active)selected=if(chosen)selected-f.name else selected+f.name}
       val a=marked
       Surface(
        modifier=full.padding(bottom=if(open)12.dp else 0.dp).combinedClickable(
          onClick={if(selecting)toggle() else expanded=if(open)"" else f.name},
          onLongClick={if(active){if(!selecting){rename(f)}}
             else{selecting=true;toggle()}}),
        shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        color=when{chosen->c.secondaryContainer;active->voltageInk().copy(alpha=.08f).compositeOver(c.surfaceContainer);open->power.copy(alpha=.07f).compositeOver(c.surfaceContainer);else->c.surfaceContainer},
        border=if(open||chosen)BorderStroke(1.5.dp,power.copy(alpha=.55f)) else null){
        Column(Modifier.animateContentSize().padding(horizontal=12.dp,vertical=12.dp)){
          if(active){
            var explain by remember{mutableStateOf(false)}
            Row(full,verticalAlignment=Alignment.CenterVertically){
              Text(e.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
              val color=if(current!=null)voltageInk() else c.onSurfaceVariant
              Surface(onClick={explain=true},shape=RoundedCornerShape(16.dp),color=color.copy(alpha=.12f),contentColor=color){
                Row(Modifier.padding(horizontal=9.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                  if(current!=null)Box(Modifier.size(6.dp).background(color,androidx.compose.foundation.shape.CircleShape))
                  Text(if(current!=null)"Recording" else "Session",style=MaterialTheme.typography.labelMedium)
                  Icon(Icons.Default.Lock,"Why this recording is locked",Modifier.size(14.dp))
                }
              }
              if(!selecting)Icon(if(open)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null,Modifier.size(16.dp))
            }
            if(explain)AlertDialog(onDismissRequest={explain=false},title={Text("Recording locked")},
              text={Text("C2 Link is still using this file. You can inspect its graph now. Selection, merging and deletion are available once the file closes.")},
              confirmButton={TextButton({explain=false}){Text("Got it")}})
          }
          Row(verticalAlignment=Alignment.CenterVertically){
            if(selecting)Checkbox(chosen,null,Modifier.padding(end=6.dp),enabled=!active)
            if(issue!=null){
              Icon(Icons.Default.Warning,null,tint=c.error)
              Column(Modifier.weight(1f).padding(start=8.dp)){
                Text(e.name,style=MaterialTheme.typography.titleMedium)
                Text(if(f.name==recovery)"Protected for recovery" else issue,color=c.error)
                Small(h.stamp(f))
              }
              if(!selecting)Icon(if(open)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
            }else{
            Column(Modifier.weight(1f)){
              val title=if(f.isKm && e.name==e.generated && h.prefs.getString("label:"+f.name,null).isNullOrBlank())
                e.generated.removePrefix("KM003C · ") else e.name
              @Composable fun timestamp(){
                Text(recordingDate(starts.getValue(f),java.text.SimpleDateFormat("MMM d · h:mm a",java.util.Locale.getDefault()),h.datePrefix(f)),style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
              }
              Row(verticalAlignment=Alignment.CenterVertically){
                if(Synology.target!=null&&e.bytes<=MAX_SYNC_BYTES && (active || f.name!=recovery && e.bytes>Engine.HEADER.length+2)){
                    val synced=!active&&f in syncedFiles
                    val failed=!active&&!synced&&Synology.failed
                    if(!active&&Synology.checkingFile(f))CircularProgressIndicator(Modifier.size(16.dp).semantics{contentDescription="Syncing"},strokeWidth=2.dp)
                    else Icon(painterResource(when{active->R.drawable.sync_waiting;synced->R.drawable.sync_verified;failed->R.drawable.sync_error;else->R.drawable.sync_pending}),
                        when{active->"Waiting for completion";synced->"Synced";failed->"Pending · last sync failed";else->"Pending sync"},Modifier.size(16.dp),
                        tint=when{synced->voltageInk();failed->c.error;active->c.onSurfaceVariant;else->currentInk()})
                    Spacer(Modifier.width(5.dp))
                }
                if(active)timestamp() else Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium.copy(fontSize=15.sp,fontWeight=FontWeight.SemiBold),maxLines=if(open)4 else 2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if(!active&&!selecting)Icon(if(open)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null,Modifier.size(16.dp))
              }
              if(!active)timestamp()
              Row(verticalAlignment=Alignment.CenterVertically){
                val origin=source(h,f)
                OriginIcon(origin)
                val filename=if(f.isKm)h.prefs.getString("km.name:"+f.name,"").orEmpty() else ""
                Text(" "+origin+if(filename.isBlank())"" else " · "+filename,style=MaterialTheme.typography.bodySmall,color=when{f.isKm->energyInk();origin==c2UsbLabel->outputInk();origin.startsWith("Bluetooth")->blue;else->c.onSurfaceVariant})
              }
              if(!active&&Synology.target!=null&&e.bytes>MAX_SYNC_BYTES)Small("Local only · over 16 MiB")
            }
            if(!selecting && LocalConfiguration.current.screenWidthDp>=350 && LocalDensity.current.fontScale<=1.15f && e.trace.size>1)Spark(e,a,power,blue,Modifier.width((LocalConfiguration.current.screenWidthDp*.19f).coerceIn(68f,150f).dp).height(48.dp).semantics{contentDescription="Inspect graph"}.combinedClickable(onClickLabel="Inspect graph",onClick={h.routes.graph(f)},onLongClick={if(active)rename(f) else{selecting=true;toggle()}}).padding(start=4.dp,end=7.dp,top=6.dp,bottom=6.dp))
            Column(Modifier.widthIn(min=scaled(if(open||latest!=null)98 else 78)),horizontalAlignment=Alignment.End){
              Text(if(latest!=null)Engine.fmt("%.6f Wh",latest.v[3]) else if(e.wh.isFinite())Engine.fmt(if(open)"%.6f Wh" else "%.3f Wh",e.wh) else "— Wh",style=MaterialTheme.typography.labelLarge,color=metricInk(energyInk()))
              Row(verticalAlignment=Alignment.CenterVertically){
                if(!selecting && f.isKm && !f.jsonOnly)CounterWarning(h,f,e)
                Small(shortDuration(latest?.t?:e.duration)+(if(e.favorite)" ★" else ""))
              }
            }
          }
          }
          val count=syncedPreview?.count?.toLong()?:current?.count?:e.samples.toLong()
          if(!selecting && count>0){
            val peak=syncedPreview?.peak?:current?.peak?.takeIf{it.isFinite()}?:e.high
            val stats=listOfNotNull(
              if(peak.isFinite())Engine.fmt("%.2f W peak",peak) else null,
              "%,d samples".format(count),
              current?.let{Engine.fmt("%.3f mAh",latest?.v?.get(4)?:it.mah)}
            )
            Text(stats.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
          }
          if(open && issue!=null){
            Small(f.name)
            Small("Check storage access or restore the original CSV, then retry.")
            if(e.note.isNotBlank())Text(e.note)
            Line{
              TextButton({checking=true;version++},enabled=!checking){Text("Retry")}
              if(f.name!=recovery)TextButton({h.routes.file(f);h.routes.show("Delete")},enabled=!Synology.busy){Text("Delete",color=c.error)}
            }
          }else if(open){
            HorizontalDivider()
            if(a!=null&&a.file!=f){
              if(e.wh.isFinite()&&a.wh.isFinite())Small(Engine.fmt("Δ %+.6f Wh vs reference",e.wh-a.wh))
              FilledTonalButton({manage="Compare" to listOf(a,e)}){Text("Compare with reference")}
            }
            if(editing==f.name)Line{
                OutlinedTextField(draft,{draft=it.take(64)},Modifier.weight(1f),singleLine=true,placeholder={Text("Default name")})
                TextButton({editing=""}){Text("Cancel")}
                TextButton({
                    saveRecordingLabel(h,f,draft,e.generated)
                    editing="";version++
                }){Text("Save")}
            }
            Row(full.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
              if(!f.jsonOnly){
                Button({h.routes.graph(f)},contentPadding=PaddingValues(8.dp)){Text("Open graph")}
                FilledTonalButton({h.saveCSV(f)},contentPadding=PaddingValues(8.dp)){Text("CSV")}
              }
              IconButton({h.prefs.edit().putBoolean("star:"+f.name,!e.favorite).apply();version++}){Text(if(e.favorite)"★" else "☆",fontSize=24.sp,modifier=Modifier.semantics{contentDescription="Favorite"})}
              Box{
                var menu by remember{mutableStateOf(false)}
                IconButton({menu=true}){Icon(Icons.Default.MoreVert,"Recording actions")}
                DropdownMenu(menu,{menu=false}){
                  DropdownMenuItem({Text("Rename")},{menu=false;rename(f)})
                  DropdownMenuItem({Text("Edit notes")},{menu=false;note=e})
                  if(a!=null&&a.file!=f)DropdownMenuItem({Text("Compare with reference")},{menu=false;manage="Compare" to listOf(a,e)})
                  if(a?.file!=f)DropdownMenuItem({Text("Set as reference")},{menu=false;reference=f.name})
                  if(!f.jsonOnly)DropdownMenuItem({Text("Share CSV")},{menu=false;h.shareCSV(f)})
                  if(f.isKm)KmExport(h,f,true)
                  if(!active&&!Synology.busy)DropdownMenuItem({Text("Delete",color=c.error)},{menu=false;h.routes.file(f);h.routes.show("Delete")})
                }
              }
            }

            if(f.isKm&&!f.jsonOnly)CounterWarning(h,f,e,e.wh)
            if(preview!=null)RecordingPreview(h,f,preview,current!=null)
            Small(h.stamp(f))
            if(e.note.isNotBlank())Text(e.note)
            TextButton({expanded=""}){Icon(Icons.Default.KeyboardArrowUp,null);Text("Collapse recording")}
          }
        }
       }
     }
   }
 }
 manage?.let{(action,files)->Manage(h,action,files,{manage=null},{manage=null;clear();version++})}
 note?.let{e->
   var text by remember{mutableStateOf(e.note)}
   AlertDialog(onDismissRequest={note=null},title={Text("Recording notes")},text={OutlinedTextField(text,{text=it})},confirmButton={TextButton({h.prefs.edit().putString("note:"+e.file.name,text).apply();version++;note=null}){Text("Save")}})
 }
}

@Composable private fun Spark(e:Entry,a:Entry?,power:Color,reference:Color,modifier:Modifier){
 Canvas(modifier){
    val max=maxOf(.001f,e.trace.maxOfOrNull{it.watts}?:0f,a?.trace?.maxOfOrNull{it.watts}?:0f)
    val min=minOf(0f,e.trace.minOfOrNull{it.watts}?:0f,a?.trace?.minOfOrNull{it.watts}?:0f)
    fun trace(row:Entry,color:Color){
      val v=row.trace
      val width=size.width
      fun p(i:Int)=androidx.compose.ui.geometry.Offset(width*v[i].fraction,size.height*(max-v[i].watts)/(max-min))
      for(i in 1 until v.size)if(!v[i].split)drawLine(color,p(i-1),p(i),1.5.dp.toPx())
    }
    if(a!=null)trace(a,reference)
    trace(e,power)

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

@Composable private fun DrawerAction(title:String,icon:androidx.compose.ui.graphics.vector.ImageVector,enabled:Boolean=true,click:()->Unit){
 TextButton(click,full,enabled=enabled,contentPadding=PaddingValues(horizontal=4.dp)){
    Icon(icon,null,Modifier.size(18.dp))
    Spacer(Modifier.width(10.dp))
    Text(settingLabel(title),Modifier.weight(1f))
 }
}

@Composable private fun DrawerGroup(body:@Composable ColumnScope.()->Unit){
 Surface(full,shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceContainer){
   Column(Modifier.padding(horizontal=14.dp),content=body)
 }
}

@Composable private fun DrawerCard(expanded:MutableState<String>,title:String,icon:androidx.compose.ui.graphics.vector.ImageVector,subtitle:String,go:(()->Unit)?=null,body:@Composable ColumnScope.()->Unit={}){
 val query=SearchQuery.current
 if(!settingsMatches(query,title))return
 val sections=expanded.value.split('|').filter{it.isNotBlank()}.toSet()
 var hidden by remember(query){mutableStateOf(false)}
 val open=if(query.isEmpty())title in sections else !hidden
 Surface(color=Color.Transparent){
  Column(if(query.isEmpty())full.animateContentSize() else full){
   Row(full.clickable{if(go!=null)go() else if(query.isNotEmpty())hidden=!hidden else expanded.value=(if(open)sections-title else sections+title).joinToString("|")}.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
    val drawable=when(title){
        "Recording activity"->R.drawable.settings_auto_record
        "Recording sync"->R.drawable.settings_nas
        "Appearance"->R.drawable.settings_theme
        "Connection"->R.drawable.settings_bluetooth
        "Device"->R.drawable.settings_cable
        "Storage"->R.drawable.open_folder
        "Diagnostics"->R.drawable.settings_report
        "About"->R.drawable.settings_about_app
        else->null
    }
    if(drawable!=null)Icon(painterResource(drawable),null,Modifier.size(24.dp),tint=MaterialTheme.colorScheme.primary)
    else Icon(icon,null,tint=MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f)){Text(settingLabel(title),style=MaterialTheme.typography.titleMedium);Small(subtitle)}
    Icon(if(go!=null)Icons.Default.KeyboardArrowRight else if(open)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
   }
   if(open)Column(full.padding(vertical=6.dp),content=body)
  }
 }
}

private class Snapshot(val points:List<Engine.Point>,val count:Int,val active:Long,val peak:Double,val stats:List<List<String>>)
private class PreviewState(val snapshot:Snapshot?=null,val failed:Boolean=false)

// Confined to one loader. Extend only the accepted CSV prefix as a recording grows.
private class PreviewReader {
 private var series:Series?=null
 private val preview=Engine.Preview()
 private var active=0L
 private val min=DoubleArray(3){Double.POSITIVE_INFINITY}
 private val max=DoubleArray(3){Double.NEGATIVE_INFINITY}
 private val sum=DoubleArray(3)
 fun read(f:File,h:Home,length:Long):Snapshot{
 val previous=series
 val s=previous?.append(f,length)?:Series.load(f,h.cacheDir,length)
 for(i in (previous?.size?:0) until s.size){
  if(i%1024==0&&Thread.currentThread().isInterrupted)throw java.io.InterruptedIOException()
  val dt=if(i==0)0L else s.raw(i)-s.raw(i-1)
  if(dt in 1..1500&&!s.gap(i))active+=dt
  for(k in 0..2){
   val v=s.value(i,k)
   min[k]=minOf(min[k],v);max[k]=maxOf(max[k],v);sum[k]+=v
  }
  preview.add(Engine.Point(s.raw(i)-s.first,s.value(i,0),s.value(i,1),s.value(i,2),s.value(i,3),s.value(i,4),s.gap(i)||dt>1500))
 }
 series=s
 // Compaction can update split flags. Keep published frames independent.
 val points=preview.snapshot(true).map{Engine.Point(it.t,it.v[0],it.v[1],it.v[2],it.v[3],it.v[4],it.split)}
 return Snapshot(points,s.size,active,s.maxPower,List(3){k->listOf(min[k],sum[k]/s.size,max[k]).map{Engine.fmt("%.4f",it)}})
}

}
@Composable private fun rememberPreview(h:Home,f:File,length:Long,current:Accepted?):PreviewState{
 var state by remember(f){mutableStateOf(PreviewState())}
 val latest by rememberUpdatedState(current)
 val growing=current!=null
 LaunchedEffect(f,growing,if(growing)0L else length){
  if(growing){
   var reader=PreviewReader()
   snapshotFlow{latest}.collect{accepted->
    if(accepted!=null)try{
     val next=runInterruptible(Dispatchers.IO){reader.read(f,h,accepted.offset?:f.length())}
     state=PreviewState(next)
    }catch(ex:java.io.IOException){
     reader=PreviewReader()
     state=PreviewState(state.snapshot,true)
    }
   }
  }else try{
   val next=runInterruptible(Dispatchers.IO){
    val key=f.path+":"+f.revision()
    val generation=synchronized(cards){previewGeneration}
    val size=f.length()
    previews.get(key)?:PreviewReader().read(f,h,size).also{
      synchronized(cards){
       if(generation==previewGeneration&&size==f.length()&&key==f.path+":"+f.revision())previews.put(key,it)
      }
    }
   }
   state=PreviewState(next)
  }catch(ex:java.io.IOException){state=PreviewState(failed=true)}
 }
 return state
}

@Composable private fun RecordingPreview(h:Home,f:File,state:PreviewState,growing:Boolean){
 val s=state.snapshot
 if(state.failed)Small(if(s==null)"Could not read samples." else "Refresh failed · showing last saved samples")
 if(s==null){if(!state.failed)LinearProgressIndicator(full)}
 else{
  val points=s.points
  Overview(h,points,if(f.isKm||h.prefs.localKind(f)=="USB"||f.name.startsWith("C2-Import"))0L else h.prefs.recorded(f),false,growing=growing)
  Column(full){
   Summary(points,s.count.toLong(),s.active,s.peak,false){
    ElectricalTable(s.stats)
    if(f.isKm)AdvancedEnergy(f,s.count,points.last().v[3]-points.first().v[3])
    Small("Coverage uses CSV intervals up to 1.5 s. Short interruptions cannot always be identified in a CSV.")
   }
  }
 }
}

private val previews=android.util.LruCache<String,Snapshot>(4)
private const val c2UsbLabel="C2 Pro · USB"
private fun source(h:Home,f:File)=when(h.prefs.capture(f)?.kind?:h.prefs.localKind(f)){
 "KM003C"->"KM003C · USB"
 "USB"->c2UsbLabel
 "BLE"->"Bluetooth"
 "Merged"->"Merged"
 "CSV"->"CSV"
 else->"Unknown source"
}
internal fun previewWatts(trace:List<PreviewPoint>,fraction:Float):Float?{
 if(trace.isEmpty() || fraction !in 0f..1f)return null
 val i=trace.binarySearchBy(fraction){it.fraction}
 if(i>=0)return trace[i].watts
 val right=-i-1
 if(right==0 || right==trace.size || trace[right].split)return null
 val left=trace[right-1]
 return if(fraction-left.fraction<=trace[right].fraction-fraction)left.watts else trace[right].watts
}

@Composable private fun PowerComparison(h:Home,items:List<Entry>,close:()->Unit){
 var elapsed by rememberSaveable{mutableStateOf(true)}
 var cursor by rememberSaveable{mutableFloatStateOf(.5f)}
 val longest=items.maxOf{it.duration}.coerceAtLeast(1)
 val palette=LocalPalette.current
 val colors=remember(items,palette){List(items.size){i->
    when(i){
        0->palette.trace
        1->Color(0xffff9944)
        else->Color.hsv((i*137.508f)%360f,.55f,1f)
    }
 }}
 val high=items.maxOf{it.high.takeIf(Double::isFinite)?:0.0}.coerceAtLeast(.001)
 val low=items.minOf{it.low.takeIf(Double::isFinite)?:0.0}.coerceAtMost(0.0)
 fun extent(e:Entry)=if(elapsed)e.duration.toFloat()/longest else 1f
 fun time(x:Float):String{
    if(!elapsed)return Engine.fmt("%.1f%%",100*x)
    val ms=(longest*x.toDouble()).toLong()
    return if(longest<10000)Engine.fmt("%.3f s",ms/1000.0) else Engine.duration(ms)
 }
 SettingsPage("Compare power",close,actions={TextButton(close){Text("Done")}}){
   Column(full.verticalScroll(rememberScrollState()).padding(horizontal=14.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
     SettingSwitch("Align by elapsed time",elapsed){elapsed=it}
     Text((if(elapsed)"Elapsed · " else "Progress · ")+time(cursor),style=MaterialTheme.typography.titleMedium)
     Column(full.background(palette.card,RoundedCornerShape(14.dp)).padding(12.dp)){
       Text(Engine.fmt("%.3f W",high),color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
       Canvas(full.height(200.dp).semantics{contentDescription="Shared power comparison"}
         .pointerInput(Unit){detectTapGestures{cursor=(it.x/size.width).coerceIn(0f,1f)}}
         .pointerInput(Unit){detectHorizontalDragGestures{change,_->change.consume();cursor=(change.position.x/size.width).coerceIn(0f,1f)}}){
         for(i in 0..4){
           val y=size.height*i/4
           drawLine(Color.White.copy(alpha=.14f),Offset(0f,y),Offset(size.width,y))
         }
         items.forEachIndexed{i,e->
           var previous:Offset?=null
           for(p in e.trace){
             val at=Offset(p.fraction*extent(e)*size.width,((high-p.watts)/(high-low)).toFloat()*size.height)
             if(!p.split)previous?.let{drawLine(colors[i],it,at,(if(i==0)2.6.dp else 1.6.dp).toPx())}
             if(e.trace.size==1)drawCircle(colors[i],3.dp.toPx(),at)
             previous=at
           }
         }
         val x=cursor*size.width
         drawLine(Color.White,Offset(x,0f),Offset(x,size.height),1.dp.toPx())
       }
       Text(Engine.fmt("%.3f W",low),color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
       Row(full,horizontalArrangement=Arrangement.SpaceBetween){
         listOf(0f,.5f,1f).forEach{Text(time(it),color=Color.White,style=MaterialTheme.typography.labelSmall)}
       }
     }
     Slider(cursor,{cursor=it})
     Small("Drag to inspect preview samples · Deltas use the first recording")
     Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
       items.forEachIndexed{i,e->
         Column(Modifier.widthIn(min=164.dp).width(scaled(168)).background(MaterialTheme.colorScheme.surfaceContainerHigh,RoundedCornerShape(14.dp)).padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
           Row(verticalAlignment=Alignment.CenterVertically){
             Box(Modifier.size(12.dp).background(colors[i],androidx.compose.foundation.shape.CircleShape))
             Spacer(Modifier.width(6.dp))
             Text(e.name,style=MaterialTheme.typography.titleSmall)
           }
           Small(source(h,e.file))
           val watts=previewWatts(e.trace,if(cursor==0f)0f else cursor/extent(e))
           Text(watts?.let{Engine.fmt("%.3f W",it.toDouble())}?:"—",style=MaterialTheme.typography.titleLarge)
           HorizontalDivider()
           Small("Duration");Text(Engine.duration(e.duration))
           Small("Energy");Text(Engine.fmt("%.6f Wh",e.wh))
           Small("Active avg power");Text(if(e.activeMs>0)Engine.fmt("%.3f W",e.wh*3600000/e.activeMs) else "—")
           Small("Peak power");Text(Engine.fmt("%.3f W",e.high))
           Small(Engine.fmt("%.3f mAh",e.mah))
           HorizontalDivider()
           if(i==0){
             Small("Reference")
             Small("First recording")
           }else{
             Small(Engine.fmt("Δ %+.6f Wh",e.wh-items.first().wh))
             Small(Engine.fmt("Δ %+.3f mAh",e.mah-items.first().mah))
           }
         }
       }
     }
   }
 }
}

@Composable private fun Manage(h:Home,action:String,items:List<Entry>,close:()->Unit,done:()->Unit){
 if(action=="Compare"){PowerComparison(h,items,close);return}
 val fmt=remember{java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",java.util.Locale.US).apply{isLenient=false}}
 DisposableEffect(action){
    if(action=="Merge")Synology.editing(true)
    onDispose{if(action=="Merge")Synology.editing(false)}
 }
 val inputs=remember{items.map{Part(it.file,h.prefs.recorded(it.file))}}
 var dates by remember{mutableStateOf(inputs.map{fmt.format(java.util.Date(it.start))})}
 var compact by remember{mutableStateOf(false)}
 var plan by remember{mutableStateOf<MergePlan?>(null)}
 var busy by remember{mutableStateOf(false)}
 var error by remember{mutableStateOf("")}
 var undo by remember{mutableStateOf(false)}
 val scope=rememberCoroutineScope()
 fun available()=!Synology.busy && inputs.none{h.isOpen(it.file)||it.stamp!=it.file.revision()||it.file.name==AutomaticCsv(it.file.parentFile!!).protectedName()}
 var remoteRemoval by remember{mutableStateOf(false)}
 val requests=if(action=="Delete")rememberRemoval(items.map{it.file}) else null
 LaunchedEffect(undo){
   if(undo && requests!=null){
    delay(6000)
    val failure=removeConfirmed(h,requests,remoteRemoval)
    if(failure!=null)h.routes.notice(failure)
    done()
   }
 }
 if(undo){
   Box(Modifier.fillMaxSize().padding(12.dp),contentAlignment=Alignment.BottomCenter){
     Snackbar(action={TextButton(close){Text("Undo",color=MaterialTheme.colorScheme.inversePrimary)}}){
        Text("Deleting ${items.size} in 6 seconds")
     }
   }
   return
 }
 AlertDialog(onDismissRequest={if(!busy)close()},title={Text(action)},text={
   Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
    if(action=="Merge")Small("Check local start times. USB and imported dates may reflect import time. Originals are kept.")
    if(action=="Delete")RemovalOptions(requests,remoteRemoval){remoteRemoval=it}
    items.forEachIndexed{i,e->
      Text(e.name+" · "+source(h,e.file),style=MaterialTheme.typography.titleSmall)
      if(e.issue!=null)Small(e.issue) else Small(Engine.duration(e.duration)+Engine.fmt(" · %.6f Wh · %.3f mAh",e.wh,e.mah))
      if(action=="Merge")OutlinedTextField(dates[i],{dates=dates.toMutableList().apply{set(i,it)};plan=null;error=""},full,enabled=!busy,label={Text("Start · yyyy-MM-dd HH:mm:ss.SSS")})
    }
    if(action=="Merge"){
     if(!busy)SettingSwitch("Remove gaps between recordings",compact){compact=it;plan=null}
     plan?.let{p->
       Text("Chronological order")
       p.parts.forEach{Small(fmt.format(java.util.Date(it.start))+" · "+items.first{row->row.file==it.file}.name)}
       Text(Engine.duration(p.elapsed)+" · %,d samples".format(p.rows))
       Text(p.wh.toPlainString()+" Wh · "+p.ah.movePointRight(3).toPlainString()+" mAh")
     }
    }
    if(busy)LinearProgressIndicator(full)
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
   }
 },dismissButton={TextButton(close,enabled=!busy){Text(if(undo)"Undo" else "Cancel")}},confirmButton={
   if(!undo)TextButton({
     if(action=="Delete")undo=true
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
         withContext(Dispatchers.IO){Merge.save(current)};Synology.committed()
         done()
        }
       }catch(ex:CancellationException){throw ex}
       catch(ex:Exception){error=ex.message?:"Could not merge recordings."}
       finally{busy=false}
     }
   },enabled=!busy&&(action!="Delete"||requests!=null)){Text(when(action){"Merge"->if(plan==null)"Preview" else "Save merge";else->if(remoteRemoval)"Delete from all devices" else if(requests?.any{it.peer!=null}==true)"Remove duplicate reference" else "Remove from this device"})}
 })
}

@Composable private fun OriginIcon(origin:String){
 val ink=when(origin){
    "Bluetooth"->inputInk()
    "KM003C · USB"->energyInk()
    c2UsbLabel->outputInk()
    "Merged"->energyInk()
    else->MaterialTheme.colorScheme.onSurfaceVariant
 }
 Canvas(Modifier.size(16.dp)){
  val u=size.width/24f
  fun line(a:Int,b:Int,c:Int,d:Int)=drawLine(ink,androidx.compose.ui.geometry.Offset(a*u,b*u),androidx.compose.ui.geometry.Offset(c*u,d*u),2*u,androidx.compose.ui.graphics.StrokeCap.Round)
  when(origin){
   "Bluetooth"->{line(6,6,17,17);line(17,17,12,22);line(12,22,12,2);line(12,2,17,7);line(17,7,6,18)}
   "Merged"->{line(5,20,12,13);line(19,20,12,13);line(12,13,12,3);line(7,8,12,3);line(12,3,17,8)}
   "KM003C · USB",c2UsbLabel->{line(12,21,12,3);line(9,6,12,3);line(15,6,12,3);line(6,10,6,14);line(6,14,12,18);line(18,8,18,12);line(18,12,12,16)}
   "CSV"->{line(5,2,14,2);line(14,2,19,7);line(19,7,19,22);line(19,22,5,22);line(5,22,5,2);line(8,11,16,11);line(8,16,16,16)}
   else->{line(7,7,9,4);line(9,4,15,4);line(15,4,17,7);line(17,7,17,10);line(17,10,12,14);line(12,14,12,15);line(12,19,12,20)}
  }
 }
}


internal fun shortDuration(ms:Long):String{
    val seconds=ms/1000
    return buildString{
        if(seconds>=3600)append("${seconds/3600}h ")
        if(seconds>=60)append("${seconds/60%60}m ")
        append("${seconds%60}s")
    }
}

@Composable internal fun SessionActions(h:Home,ui:MonitorState,scale:Int,multi:Boolean,changeScale:(Int)->Unit,window:Int,choose:(Int)->Unit,settings:()->Unit){
 var menu by remember{mutableStateOf("")}
 Box{
   IconButton({menu="main"}){Icon(Icons.Default.MoreVert,"Graph options")}
   DropdownMenu(menu!="",{menu=""}){
     @Composable fun item(label:String,checked:Boolean=false,enabled:Boolean=true,action:()->Unit){
       DropdownMenuItem({Text(label)},{menu="";action()},enabled=enabled,trailingIcon={if(checked)Icon(Icons.Default.Check,"Selected")})
     }
     when(menu){
       "scale"->listOf("Auto","Zero-based","Detail").forEachIndexed{i,label->item(label,scale==i){changeScale(i)}}
       "range"->for(n in listOf(-15,-30,1,5,15,0))item(if(n<0)"${-n}s" else if(n==0)"All" else "${n}m",window==n){choose(n)}
       else->{
          if(!multi)item("Y-axis scale · "+listOf("Auto","Zero-based","Detail")[scale]){menu="scale"}
          if(!multi)item("Time range"){menu="range"}
          item("Recording settings",action=settings)
       }
     }
   }
 }
}

@Composable internal fun RecordingControl(h:Home,ui:MonitorState,settings:()->Unit){
 if(ui.chip.isEmpty()&&!ui.recording&&!ui.failed&&ui.activity.isEmpty())return
 val paused=ui.pause=="Resume"
 val label=when{
   ui.failed->"Save failed"
   paused->"Paused"
   ui.chip=="Delayed" && (ui.recording||h.s?.gate?.active==true)->"Recording · "+Engine.duration(h.accepted()?.elapsed?:0L)+" · Delayed"
   ui.chip in listOf("Connecting","Reconnecting","Initializing","Delayed")->ui.chip
   ui.recording->"Manual "+Engine.duration(h.s?.e?.rec?.elapsed?:0L)
   else->ui.activity.substringBefore(" · Saved").ifBlank{ui.status}
 }
 Text("● $label",style=MaterialTheme.typography.labelLarge,color=if(ui.failed)MaterialTheme.colorScheme.error else if(paused||ui.chip=="Delayed")currentInk() else if(h.s?.gate?.active==true||ui.recording)voltageInk() else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun RateMenu(h:Home,rate:String,drawer:Boolean=false,compact:Boolean=false){
 var open by remember{mutableStateOf(false)}
 Box{
   TextButton({open=true},enabled=h.s!=null,shape=RoundedCornerShape(14.dp),
     colors=if(drawer)ButtonDefaults.textButtonColors() else ButtonDefaults.filledTonalButtonColors(disabledContentColor=MaterialTheme.colorScheme.onSurface.copy(alpha=.60f)),
     contentPadding=if(drawer)PaddingValues(2.dp) else PaddingValues(start=10.dp,end=6.dp)){
     if(drawer){
       Icon(Icons.Default.Settings,null,Modifier.size(18.dp))
       Spacer(Modifier.width(10.dp))
     }
     Text(when{drawer->"Sample rate";compact->rate.removeSuffix(" SPS");else->rate},
       Modifier.semantics{if(!drawer)contentDescription="Sample rate, $rate"},maxLines=1)
     Spacer(Modifier.width(3.dp))
     Icon(Icons.Default.KeyboardArrowDown,null,Modifier.size(18.dp))
   }
   DropdownMenu(open,{open=false}){
     Engine.rates.forEachIndexed{i,v->
       DropdownMenuItem(text={Text("$v SPS")},leadingIcon={if(rate=="$v SPS")Icon(Icons.Default.Check,"Selected")},
         trailingIcon={Small("${Engine.periods[i]} ms")},onClick={
           open=false
           h.s?.rate=i
           h.prefs.edit().putInt("rate",i).apply()
           h.refresh()
         })
     }
   }
 }
}

private val fixedVoltage=Regex("""FIX:\s*([0-9]+(?:\.[0-9]+)?)\s*V""",RegexOption.IGNORE_CASE)
private val fixedCurrent=Regex("""([0-9]+(?:\.[0-9]+)?)\s*A""",RegexOption.IGNORE_CASE)
private fun Regex.amount(raw:String)=matchEntire(raw.trim())?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf{it.isFinite()&&it>0}
internal fun contractLimit(pd:Array<String>):Double?{
 val v=fixedVoltage.amount(pd[4])?:return null
 val a=fixedCurrent.amount(pd[5])?:return null
 return (v*a).takeIf{it.isFinite()}
}
internal fun pdSummary(pd:Array<String>)=listOf(
 pd[0].replace(Regex("^PD(?=[0-9])"),"PD "),
 fixedVoltage.amount(pd[4])?.let{"Fixed "+Engine.num(it)+" V"}?:pd[4],
 fixedCurrent.amount(pd[5])?.let{Engine.num(it)+" A"}?:pd[5]
).filter{it.isNotBlank()&&it!="—"}.joinToString(" · ").ifEmpty{"No PD details"}

@Composable private fun PowerHelp(){
 var show by remember{mutableStateOf(false)}
 IconButton({show=true}){Icon(Icons.Default.Info,"About PD power",Modifier.size(18.dp))}
 if(show)AlertDialog(onDismissRequest={show=false},title={Text("USB Power Delivery")},
   text={Text("Reported PD power is the wattage the meter reports for the source. The negotiated limit is the fixed voltage times the agreed current. For example, 12 V × 3 A allows up to 36 W. The Power reading shows what the device is drawing now.")},
   confirmButton={TextButton({show=false}){Text("Got it")}})
}

@Composable private fun PowerDelivery(sample:Engine.Sample?,live:Boolean){
 if(sample==null){Small("Waiting for live data");return}
 if(!live)Small("Last received values · waiting for readings")
 val pd=sample.pd
 val contract=pdSummary(pd)!="No PD details"
 if(contract){
 Line{
   cell("Protocol",pd[0].replace(Regex("^PD(?=[0-9])"),"USB PD "))
   cell("Reported PD power",pd[1].replace(Regex("(?<=[0-9])W$")," W"))
   cell("Negotiated limit",contractLimit(pd)?.let{Engine.num(it)+" W"}?:"—",outputInk())
 }
 Line{cell("PD voltage",fixedVoltage.amount(pd[4])?.let{"Fixed "+Engine.num(it)+" V"}?:pd[4],voltageInk())
      cell("PD current",fixedCurrent.amount(pd[5])?.let{Engine.fmt("%.2f A",it)}?:pd[5],currentInk())}
 HorizontalDivider()
 }
 var advanced by rememberSaveable{mutableStateOf(false)}
 Disclosure("Advanced diagnostics",advanced){advanced=!advanced}
 if(!advanced)return
 if(contract) Line{cell("Source",pd[2].removePrefix("SRC:"));cell("Profile",pd[3].removePrefix("POS:"))}
 Small("Signal voltages")
 Line{listOf("D+","D−","CC1","CC2").forEachIndexed{i,name->cell(name,Engine.fmt("%.3f V",sample.line[i]))}}
}

@Composable internal fun SyncStatusMenu(selected:Int,choose:(Int)->Unit){
 var open by remember{mutableStateOf(false)}
 val options=listOf("Any sync status","Synced","Unverified")
 Box{
  TextButton({open=true}){
   Text(options[selected])
   Icon(Icons.Default.ArrowDropDown,"Sync status")
  }
  DropdownMenu(open,{open=false}){
   options.forEachIndexed{i,label->
    DropdownMenuItem({Text(label)},{open=false;choose(i)},trailingIcon={if(selected==i)Icon(Icons.Default.Check,"Selected")})
   }
  }
 }
}
