package app.c2link.monitor

import android.content.*
import androidx.compose.ui.semantics.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import android.os.PowerManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@Composable internal fun SettingsPage(title:String,close:()->Unit,actions:@Composable ()->Unit={},body:@Composable ()->Unit){
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.safeDrawingPadding(),horizontalAlignment=Alignment.CenterHorizontally){
                Line{
                    IconButton(close){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Back")}
                    Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    actions()
                    IconButton(close){Icon(Icons.Default.Close,"Close settings")}
                }
                body()
            }
        }
    }
}

class Routes {
    var title by mutableStateOf("")
    var message by mutableStateOf("")
    var csvChoices by mutableStateOf(false)
    var graphPath by mutableStateOf("")
    var transferring=false
    var current:File?=null
    val ranks=mutableStateMapOf<String,Int>()
    val devices=mutableStateMapOf<String,String>()
    var scan by mutableStateOf("")
    fun notice(s:String){message=s}
    fun show(s:String){title=s}
    var focusRecording by mutableStateOf<String?>(null)
    var counterIndex:Int?=null
    @JvmOverloads fun graph(f:File,sample:Int?=null){counterIndex=sample;if(f.jsonOnly){file(f);return};title="";graphPath=f.name}
    fun file(f:File){current=f;show("Recording")}
    fun scanStatus(s:String){scan=s}
    fun beginScan(){devices.clear();ranks.clear();scan="Scanning for C2 Pro…";show("Bluetooth")}
    fun found(id:String,label:String,rank:Int){if(rank>=(ranks[id]?:0)){ranks[id]=rank;devices[id]=label}}
    fun endScan(){scan=if(devices.isEmpty())"No meter found. Close other Bluetooth clients and retry." else "Select your C2 Pro"}
}

@Composable fun RoutesContent(h:Home){
    val r=h.routes
    if(r.csvChoices){
        fun pick(mode:Int){r.csvChoices=false;h.pickCsv(mode)}
        AlertDialog(onDismissRequest={r.csvChoices=false},title={Text("CSV files")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Button({pick(Home.CSV_PREVIEW)},Modifier.fillMaxWidth()){Text("Open CSV (Preview)…")}
                Text("Preview without saving or syncing.")
                HorizontalDivider()
                Text("Save a copy in Recordings and include it in optional sync. Matching recordings are reused.")
                FilledTonalButton({pick(Home.CSV_IMPORT)},Modifier.fillMaxWidth()){Text("Import CSV…")}
                FilledTonalButton({pick(Home.CSV_OPEN)},Modifier.fillMaxWidth()){Text("Import & Open…")}
            }
        },confirmButton={TextButton({r.csvChoices=false}){Text("Cancel")}})
    }
    if(r.graphPath.isNotEmpty()){
        BackHandler {r.graphPath=""}
        val preview=r.graphPath.startsWith("C2-Preview-")
        val file=File(if(preview)h.cacheDir else Exports.folder(h),r.graphPath)
        key(file){
            if(preview)DisposableEffect(file){
                onDispose{if(!h.isChangingConfigurations)file.delete()}
            }
            Viewer(h,file){r.graphPath=""}
        }
    }
    if(r.message.isNotEmpty())AlertDialog(onDismissRequest={r.message=""},text={Text(r.message)},confirmButton={TextButton({r.message=""}){Text("OK")}})
    val scope=rememberCoroutineScope()
    val title=r.title
    val resetTarget=remember(title){if(title=="Reset session")h.s?.e else null}
    if(title.isEmpty())return
    fun close(){if(title=="Bluetooth")h.stopScan();r.show("")}
    if(title=="Recording sync"){SyncSheet(h,::close);return}
    if(title=="Bluetooth diagnostics"){BluetoothReport(h,::close);return}
    if(title=="KM diagnostics"){KmDiagnostics(h,::close);return}
    if(title=="C2 diagnostics"){Transfer(h,true,::close,true);return}
    if(title=="C2 slots"){Transfer(h,true,::close);return}
    if(title=="USB recordings" && !r.transferring && androidx.lifecycle.ViewModelProvider(h)[KmModel::class.java].devices.isNotEmpty()){
        LaunchedEffect(h){r.show("KM003C")}
        return
    }
    if(title=="KM003C"){KmScreen(h,::close);return}
    if(title=="USB recordings"||title=="Bluetooth experiment"){
        Transfer(h,title=="USB recordings",::close);return
    }
    val file=r.current
    var remoteRemoval by remember(title,file){mutableStateOf(false)}
    val requests=if(title=="Delete" && file!=null)rememberRemoval(listOf(file)) else null
    val fallback by produceState<String?>(null,file,title,Synology.last){
        if(file!=null && (title=="Recording" || title=="Edit label")){
            value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){libraryDefault(h,file)}
        }
    }
    var label by remember(title,file){mutableStateOf(h.prefs.getString("label:"+file?.name,"").orEmpty())}
    AlertDialog(onDismissRequest=::close,title={Text(title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            when(title){
                "Quit"->Text("Quitting ends monitoring and closes the CSV.")
                "Disconnect"->Text("Disconnect and finish recording?")
                "Reset session"->Text("Close the current CSV and clear the graph and totals? Pending idle time and unconfirmed activity may be omitted. Monitoring continues on the same connection.")
                "Bluetooth"->{
                    LinearProgressIndicator(Modifier.fillMaxWidth());Text(r.scan);Small("Enable Bluetooth on the meter and close other meter apps.")
                    r.devices.entries.sortedByDescending{r.ranks[it.key]?:0}.forEach{(id,name)->Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.heightIn(min=52.dp)){
                        Column(Modifier.weight(1f)){Text(name);Small("ID · "+id.takeLast(5))}
                        TextButton({close();h.start(id)}){Text("Connect")}
                    }}
                }
                "Recording"->file?.let{f->
                    Text(recordingTitle(h,f,fallback ?: Review.name(f)))
                    if(f.jsonOnly)KmExport(h,f) else {
                    TextButton({r.graph(f)}){Text("Open graph")}
                    TextButton({close();h.saveCSV(f)}){Text("Save CSV copy")}
                    TextButton({close();h.shareCSV(f)}){Text("Share CSV")}
                    }
                    TextButton({r.show("Edit label")}){Text("Edit label")}
                    if(!h.isOpen(f) && !Synology.busy)TextButton({r.show("Delete")}){Text("Delete",color=MaterialTheme.colorScheme.error)}
                }
                "Edit label"->OutlinedTextField(label,{label=it.take(64)},singleLine=true,placeholder={Text("Default name")})
                "Delete"->RemovalOptions(requests,remoteRemoval){remoteRemoval=it}
            }
        }
    },dismissButton={TextButton(::close){Text(if(title=="Bluetooth")"Stop" else "Cancel")}},confirmButton={
        Row{
            if(title=="Quit"&&h.prefs.getBoolean("background",true))TextButton({close();h.moveTaskToBack(true)}){Text("Background")}
            if(title !in listOf("Bluetooth","Recording"))Button({
                close()
                when(title){
                    "Quit"->{h.s?.stop("Disconnected");if(h.s?.gate?.failed!=true)h.finishAndRemoveTask()}
                    "Disconnect"->h.s?.stop("Disconnected")
                    "Reset session"->h.s?.let{service->
                        when{
                            service.e!==resetTarget->h.say("The session changed. Review the current session before resetting.")
                            service.testing||service.e.recording->h.say("Finish the meter test or manual recording first.")
                            else->{service.reset();h.refresh();if(service.e===resetTarget)h.say("Save failed. Check storage and retry.")}
                        }
                    }
                    "Edit label"->file?.let{f->saveRecordingLabel(h,f,label,fallback)}
                    "Delete"->if(requests!=null)scope.launch {
                        removeConfirmed(h,requests,remoteRemoval)?.let{r.notice(it)}
                    }
                }
            },enabled=title!="Delete"||requests!=null){Text(if(title=="Edit label")"Save" else if(title=="Reset session")"Save and Reset" else if(title=="Delete" && !remoteRemoval)"Remove locally" else title)}
        }
    })
}

@Composable internal fun SettingSwitch(label:String,checked:Boolean,enabled:Boolean=true,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=checked,enabled=enabled,role=Role.Switch,onValueChange=change),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Text(settingLabel(label),Modifier.weight(1f));Switch(checked,null,enabled=enabled)
    }
}
private val activityKeys=listOf("Threshold","Confirm","Timeout","Before","After")
private val activityDefaults=listOf("0.1","3","120","5","5")
private val activityLabels=listOf("Activity threshold (W)","Start confirmation","Idle timeout","Before activity","After activity")
private val choices=listOf("0 .01 .05 .1 .2 .5 1","0 1 2 3 5 10 30","1 15 30 60 120 300 600","0 2 5 10 15","0 2 5 10 15")

private fun parseSetting(i:Int,raw:String):Double?{
    val text=raw.trim().replace(',','.')
    if(i==0)return text.takeIf{it.matches(Regex("(?:[0-9]+(?:[.][0-9]{1,3})?|[.][0-9]{1,3})"))}
        ?.toDoubleOrNull()?.takeIf{it in 0.0..30000.0}
    if(!text.matches(Regex("[0-9]+(:[0-5][0-9])?")))return null
    val n=text.substringBefore(':').toIntOrNull()?.takeIf{it<=3600}?:return null
    val sec=if(':' in text)n*60+text.takeLast(2).toInt() else n
    return sec.takeIf{it in (if(i==2)1 else 0)..listOf(0,300,3600,600,600)[i]}?.toDouble()
}

@Composable private fun ActivityOptions(range:IntRange,fields:List<String>,edit:(Int,String)->Unit){
    for(i in range){
        val title=activityLabels[i]
        var popup by remember{mutableStateOf(false)}
        var custom by rememberSaveable{mutableStateOf(false)}
        val unit=if(i==0)" W" else " s"
        Line{
            Column(Modifier.weight(1f)){
                Text(settingLabel(title.removeSuffix(" (W)")),style=MaterialTheme.typography.bodyMedium)
                Small(listOf("Start above this power magnitude.","Continuous activity required to start.","Shorter pauses stay in the recording.","Keep readings before activity starts.","Keep readings after activity ends.")[i])
            }
            Box{
                TextButton({popup=true}){Text(fields[i]+unit);Icon(Icons.Default.ArrowDropDown,null)}
                DropdownMenu(expanded=popup,onDismissRequest={popup=false}){
                    choices[i].split(" ").forEach{v->DropdownMenuItem(text={Text(v+unit)},trailingIcon={if(parseSetting(i,fields[i])==v.toDouble())Icon(Icons.Default.Check,"Selected")},onClick={edit(i,v);custom=false;popup=false})}
                    DropdownMenuItem(text={Text("Custom…")},onClick={custom=true;popup=false})
                }
            }
        }
        if(custom)OutlinedTextField(fields[i],{edit(i,it)},full,singleLine=true,
            label={Text(title)},isError=parseSetting(i,fields[i])==null,
            supportingText={Text(if(i==0)"Up to 3 decimals" else "Seconds or m:ss · max "+listOf(0,300,3600,600,600)[i]+" s")})
    }
    if(4 in range&&(parseSetting(4,fields[4])?:0.0)>=(parseSetting(2,fields[2])?:3601.0))
        Text("The idle timeout takes priority over the after buffer.")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun InlineSettings(h:Home,section:String){
    var armed by rememberSaveable{mutableStateOf(h.prefs.getBoolean("ActivityEnabled",false))}
    var discard by rememberSaveable{mutableStateOf(!h.prefs.getBoolean("KeepIdle",false))}
    val fields=remember{activityKeys.mapIndexed{i,k->if(i==0)h.prefs.getString(k,"0.1")!! else h.prefs.getInt(k,activityDefaults[i].toInt()).toString()}.toMutableStateList()}
    val ui=h.model.state.collectAsState().value
    val manual=ui.recording
    var advanced by remember{mutableStateOf(h.prefs.getBoolean("AdvancedRecording",false))}
    val keys=listOf("lo","hi","w","a")
    val labels=listOf("Low battery (%)","High battery (%)","High power (W)","Low current (A)")
    val enabledAlerts=remember{keys.map{h.prefs.getFloat(it,0f)>0}.toMutableStateList()}
    val values=remember{keys.map{key->
        val active=h.prefs.getFloat(key,0f)
        (if(active>0)active else h.prefs.getFloat("savedLimit."+key,0f)).takeIf{it>0}?.toString().orEmpty()
    }.toMutableStateList()}
    var auto by rememberSaveable{mutableStateOf(h.prefs.getBoolean("auto",false))}
    var alert by rememberSaveable{mutableStateOf(h.prefs.getBoolean("disconnectAlert",false))}
    var awake by rememberSaveable{mutableStateOf(h.prefs.getBoolean("awake",true))}
    val pm=h.getSystemService(PowerManager::class.java)
    val uri=Uri.parse("package:"+h.packageName)
    var undo by remember{mutableStateOf<(() -> Unit)?>(null)}
    fun setActivity(on:Boolean):Boolean{
        if(h.s?.arm(on)==false){
            h.say("Finish the current recording or retry saving first.")
            return false
        }
        if(h.s==null)h.prefs.edit().putBoolean("ActivityEnabled",on).apply()
        armed=on
        h.refresh()
        return true
    }
    fun update(i:Int,raw:String){
        fields[i]=raw
        val v=parseSetting(i,raw)?:return
        val edit=h.prefs.edit()
        if(i==0)edit.putString(activityKeys[i],java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString())
        else edit.putInt(activityKeys[i],v.toInt())
        edit.apply()
        undo=null
    }
    fun connection(a:Boolean,b:Boolean,c:Boolean){
        auto=a;awake=b;alert=c
        h.prefs.edit().putBoolean("auto",auto).putBoolean("awake",awake).putBoolean("disconnectAlert",alert).apply()
        h.refresh()
        undo=null
    }
    fun policy(list:List<String>,skip:Boolean){
        list.forEachIndexed(::update)
        discard=skip
        h.prefs.edit().putBoolean("KeepIdle",!skip).apply()
    }
    Column(full,verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(section=="Settings"){
              Column(full,verticalArrangement=Arrangement.spacedBy(6.dp)){
                SettingSwitch("Automatic idle detection",armed,!manual){if(setActivity(it))undo=null}
                Small(if(manual)"Stop manual CSV before arming." else if(!armed)"Record continuously, including idle time. Background recording is separate." else "Starts above ${fields[0]} W for ${fields[1]} s · stops after ${fields[2]} s idle.")
                if(armed)ActivityOptions(0..0,fields,::update)
              }
              if(armed)Column(full,verticalArrangement=Arrangement.spacedBy(6.dp)){
                HorizontalDivider();Title("Timing")
                Small("Keep short pauses. After timeout, save and reset live totals.")
                ActivityOptions(1..2,fields,::update)
              }
              if(armed)Column(full,verticalArrangement=Arrangement.spacedBy(6.dp)){
                HorizontalDivider();Title("Recording buffers")
                ActivityOptions(3..4,fields,::update)
                SettingSwitch("Discard idle-only recordings",discard){discard=it;h.prefs.edit().putBoolean("KeepIdle",!it).apply();undo=null}
              }
              HorizontalDivider()
              val held=h.s?.manualHold==true
              SettingSwitch("Advanced recording controls",advanced,!held&&!manual&&ui.pause!="Resume"){
                advanced=it;h.prefs.edit().putBoolean("AdvancedRecording",it).apply()
              }
              if(advanced||manual||held||ui.pause=="Resume"){
                Small("Manual recording ends the current session. Resume session recording after stopping. Pause suspends capture.")
                TextButton({h.s?.toggleRecord();h.refresh()},enabled=ui.recordEnabled){Text(if(manual)"Stop manual recording" else "Save and start manual")}
                if(held&&!manual)TextButton({h.s?.reset();h.refresh()}){Text("Resume session recording")}
                TextButton({h.s?.pause();h.refresh()},enabled=ui.pauseEnabled){Text(ui.pause)}
                TextButton({
                  try{h.s?.exportSession()?.let{h.fileMenu(it)}?:h.say("No samples yet")}catch(ex:java.io.IOException){h.say("Session export failed. Check storage.")}
                }){Text("Export session")}
              }
            }
            if(section=="Connection"){
              Column(full,verticalArrangement=Arrangement.spacedBy(6.dp)){
                SettingSwitch("Notify on unexpected disconnect",alert){connection(auto,awake,it)}
                Small("Show a notification if the Bluetooth link drops.")
                HorizontalDivider()
                SettingSwitch("Auto-connect",auto){connection(it,awake,alert)}
                Small("Connect to the last saved meter when C2 Link opens.")
                HorizontalDivider()
                SettingSwitch("Keep screen on",awake){connection(auto,it,alert)}
                Small("Keep the display awake while monitoring in the foreground.")
              }
            }
            if(section=="Background recording"){
            if(!pm.isIgnoringBatteryOptimizations(h.packageName)){
                Text("For long screen-off sessions, optionally allow unrestricted background use. This may increase battery use.")
                OutlinedButton({runCatching{h.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,uri))}.onFailure{h.say("Open App permissions & battery instead.")}}){Text("Request battery exemption")}
            }else Text("Battery exemption active")
            TextButton({h.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri))}){Text("App permissions & battery")}
            }
            val limits=values.map{if(it.isBlank())0f else it.trim().replace(',','.').toFloatOrNull()?:Float.NaN}
            fun invalid(i:Int)=!limits[i].isFinite() || limits[i]<0 || (i<2&&limits[i]>100)
            if(section=="Alerts"){
            Small("Enter a positive limit, then enable its alert. Switching off keeps the limit.")
            fun saveLimit(i:Int,v:Float,on:Boolean){
                enabledAlerts[i]=on && v>0
                val key=keys[i]
                val edit=h.prefs.edit().putFloat(key,if(enabledAlerts[i])v else 0f)
                if(v>0)edit.putFloat("savedLimit."+key,v) else edit.remove("savedLimit."+key)
                edit.apply()
                h.s?.latched?.set(i,false)
                undo=null
            }
            keys.indices.forEach{i->
                Row(full,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    OutlinedTextField(values[i],{raw->
                        values[i]=raw
                        val v=if(raw.isBlank())0f else raw.trim().replace(',','.').toFloatOrNull()
                        if(v!=null&&v.isFinite()&&v>=0&&(i>=2||v<=100))saveLimit(i,v,enabledAlerts[i])
                    },Modifier.weight(1f),label={Text(settingLabel(labels[i]))},singleLine=true,isError=invalid(i))
                    Switch(enabledAlerts[i],{saveLimit(i,if(invalid(i))h.prefs.getFloat(keys[i],0f) else limits[i],it)},
                        enabled=enabledAlerts[i]||(!invalid(i)&&limits[i]>0),
                        modifier=Modifier.semantics{contentDescription="Enable "+labels[i]})
                }
            }
            }
            if(section!="Background recording"){
                val invalidInput=when(section){
                    "Settings"->fields.indices.any{parseSetting(it,fields[it])==null}
                    "Alerts"->keys.indices.any(::invalid)
                    else->false
                }
                Small(if(invalidInput)"Invalid entries are ignored. The last valid values still apply." else "Changes save automatically.")
                if(section=="Settings"){
                    TextButton({
                        val previous=fields.toList()
                        val skip=discard
                        policy(previous.toMutableList().apply{set(1,"2");set(2,"15")},skip)
                        undo={policy(previous,skip)}
                    },enabled=!invalidInput){Text("Short sessions · 2 s start · 15 s idle")}
                }
                Line{
                    TextButton({
                        when(section){
                            "Connection"->{
                                val previous=Triple(auto,awake,alert)
                                connection(false,true,false)
                                undo={connection(previous.first,previous.second,previous.third)}
                            }
                            "Settings"->{
                                val previous=fields.toList()
                                val skip=discard
                                policy(activityDefaults,true)
                                undo={policy(previous,skip)}
                            }
                            "Alerts"->{
                                val previous=values.toList()
                                val switches=enabledAlerts.toList()
                                fun restore(items:List<String>,states:List<Boolean>){
                                    val edit=h.prefs.edit()
                                    items.forEachIndexed{i,text->
                                        val v=text.trim().replace(',','.').toFloatOrNull()?:0f
                                        values[i]=text;enabledAlerts[i]=states[i]
                                        edit.putFloat(keys[i],if(states[i])v else 0f)
                                        if(v>0)edit.putFloat("savedLimit."+keys[i],v) else edit.remove("savedLimit."+keys[i])
                                    }
                                    edit.apply();h.s?.latched?.fill(false)
                                }
                                restore(List(keys.size){""},List(keys.size){false})
                                undo={restore(previous,switches)}
                            }
                        }
                    },enabled=!invalidInput){Text("Restore defaults")}
                    if(undo!=null)TextButton({undo?.invoke();undo=null}){Text("Undo")}
                }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Transfer(h:Home,usb:Boolean,close:()->Unit,diagnostics:Boolean=false){
    val meters=remember{androidx.lifecycle.ViewModelProvider(h)[KmModel::class.java]}
    val reader=remember{if(usb)UsbRecords(h) else null}
    DisposableEffect(reader){reader?.show();onDispose{reader?.close()}}
    var tick by remember{mutableIntStateOf(0)}
    LaunchedEffect(Unit){while(true){delay(200);tick++}}
    val m=remember(tick){h.s}
    val test=m?.offline
    val busy=reader?.busy ?: (m?.testing==true || m?.saving==true)
    val ready=if(usb)!busy else m?.blocked()==""
    var confirm by remember{mutableStateOf(false)}
    val report=reader?.report ?: if(test?.details?.isNotEmpty()==true)test.report() else h.prefs.getString("testReport","").orEmpty()
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Check both slots?")},text={Text("Back up both slots over USB first. Both experimental requests briefly pause polling. The short test omits the USB payload.")},confirmButton={TextButton({confirm=false;m?.probe(-1,true)}){Text("Short test")}},dismissButton={TextButton({confirm=false;m?.probe(-1,false)}){Text("v1.4 format")}})
    val content:@Composable ()->Unit={
        Column(Modifier.padding(horizontal=20.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            // The meter workers expose plain fields. Observe the refresh clock inside the sheet too.
            val status=remember(tick){reader?.status ?: listOfNotNull(test?.message,m?.blocked()).joinToString(" ")}
            if(!usb)Text("Experimental slot retrieval",style=MaterialTheme.typography.headlineSmall)
            if(usb)MeterTabs(h,false,busy)
            val attached=meters.c2.isNotEmpty()
            val checked=attached && reader?.list!=null && meters.c2.contains(reader.source)
            if(usb){
                val empty=checked && reader?.list?.found==0 && !busy
                val message=when{
                    busy->status
                    !attached->"Connect the C2 Pro PC port with a USB data cable."
                    empty->"Originals stay on the meter."
                    status.startsWith("Connect the")||reader?.list!=null&&!checked->"Tap Check slots to read this meter."
                    else->status
                }
                val completed=reader?.completedSlot?:-1
                var receipt by remember(reader,completed,status){mutableStateOf(completed>=0)}
                LaunchedEffect(receipt,status,completed){if(receipt){delay(7000);receipt=false}}
                UsbHeader("Alientek C2 Pro",attached,if(checked && completed>=0 && !receipt)"Choose a recording." else message,empty){
                    if(busy)TextButton({reader?.cancel()},enabled=reader?.saving!=true){Text("Cancel transfer")}
                    else Button({reader?.request(-1)},enabled=ready){Text("Check slots")}
                }
                if(checked && !busy && receipt && completed>=0){
                    h.prefs.getString("slot.last.$completed",null)?.let{name->
                        TextButton({h.routes.focusRecording=name;close();h.history()}){Text("Show in Recordings")}
                    }
                }
                if(attached && ready && reader!=null && reader.failed){
                    TextButton({reader.request(-1)}){Text("Retry slot check")}
                }
            }else{
                Text("Experimental Bluetooth retrieval. Back up both slots over USB first.")
                Button({confirm=true},enabled=ready){Text("Check slots")}
                Text(status)
            }
            if(usb && reader!=null && checked && reader.list?.found==2){
                if(busy && reader.mode==UsbRecords.Mode.BATCH){
                    Text(reader.batchResult+"Slot "+(reader.active+1)+" of 2",style=MaterialTheme.typography.labelLarge)
                }else{
                    val pending=(0..1).count{i->
                        val key="slot.last.$i"
                        val name=h.prefs.getString(key,null)
                        name==null || h.prefs.getString("$key.meta",null)!=Offline.hex(reader.list.metadata[i],21) ||
                            !File(Exports.folder(h),name).isFile
                    }
                    FilledTonalButton({reader.request(0,UsbRecords.Mode.BATCH)},enabled=ready){Text("Import all new · $pending potentially new")}
                    Small("Both slots are checked. Identical readings reuse the saved copy.")
                }
            }
            if((usb||busy) && (reader?.active?:-1)<0)Box(full.heightIn(min=5.dp)){
              if(busy)Column{
                val progress=reader?.progress ?: test?.raw?.takeIf{it.isNotEmpty()}?.let{test.received.toFloat()/it.size} ?: -1f
                if(progress<0)LinearProgressIndicator() else LinearProgressIndicator(progress={progress.coerceIn(0f,1f)})
                if(!usb && m?.saving!=true)TextButton({m?.cancelProbe()}){Text("Cancel transfer")}
              }
            }
            if(!usb || checked && (reader?.list?.found?:0)>0)for(i in 0..1){
                val slot=if(usb)reader?.list?.slots?.get(i) else test?.slots?.get(i)
                if(usb && reader!=null && slot!=null){
                    SlotActions(h,reader,slot,busy,reader.progress,close)
                }else Card(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(16.dp)){
                        Text("Slot ${i+1}",style=MaterialTheme.typography.titleMedium)
                        Text(slot?.description() ?: if(usb&&reader?.list!=null)"Empty" else "No confirmed details")
                        if(slot!=null)FilledTonalButton({if(usb)reader?.request(i) else m?.probe(i)},enabled=ready){Text(if(usb)"Import and open" else "Import to Recordings")}
                    }
                }
            }
            if(usb && !busy)RecentUsbImports(h,if(checked)reader?.list else null,close)
            TextButton({close();h.history()},enabled=!busy){Text("Open Recordings")}
            var showReport by rememberSaveable{mutableStateOf(diagnostics)}
            TextButton({showReport=!showReport}){Text(if(showReport)"Hide diagnostics" else "Diagnostics")}
            if(showReport){
            Text(if(usb)"Reports include USB IDs and transfer timings. Sample values are omitted." else "Reports include phone details and raw Bluetooth data. Review before sharing.")
            if(usb)DiagnosticLog(h,report,busy){reader?.report=""}
            else Row{
                TextButton({h.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("C2 Link",report))},enabled=!busy&&report.isNotEmpty()){Text("Copy report")}
                TextButton({h.saveReport(report)},enabled=!busy&&report.isNotEmpty()){Text("Save report")}
            }
            }
            if(!usb)TextButton(close,enabled=!busy){Text("Close")}
        }
    }
    if(usb)SettingsPage("Import meter recordings",{if(reader?.busy!=true)close()},body=content)
    else ModalBottomSheet(onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){content()}
}

@Composable internal fun MeterTabs(h:Home,km:Boolean,busy:Boolean){
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()){
        listOf("C2 Pro","KM003C").forEachIndexed{i,label->
            SegmentedButton(selected=km==(i==1),enabled=!busy,onClick={
                if(km!=(i==1))h.routes.show(if(km)"C2 slots" else "KM003C")
            },shape=SegmentedButtonDefaults.itemShape(i,2)){Text(label)}
        }
    }
}

@Composable private fun BluetoothReport(h:Home,close:()->Unit){
    var report by remember{mutableStateOf("")}
    LaunchedEffect(h){
        while(true){
            report=h.s?.diagnostics().orEmpty()
            delay(1000)
        }
    }
    SettingsPage("Bluetooth diagnostics",close){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)){
            Small("Local only · latest 600 events. Device IDs, payloads and electrical readings are omitted.")
            DiagnosticLog(h,report){h.s?.clearEvents();report=h.s?.diagnostics().orEmpty()}
        }
    }
}

@Composable private fun RecentUsbImports(h:Home,inventory:UsbProtocol?,close:()->Unit){
    var all by remember{mutableStateOf(false)}
    val recent by produceState<List<File>>(emptyList(),h){
        value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
            val dir=Exports.folder(h)
            dir.listFiles().orEmpty().filter{f->
                f.name.startsWith("C2-Recording-") && f.extension=="csv" && f.isFile &&
                    (h.prefs.contains("usbTime:"+f.name) || (0..1).any{h.prefs.getString("slot.last.$it",null)==f.name} ||
                     h.prefs.getString("label:"+f.name,"").orEmpty().endsWith(" · USB"))
            }.sortedByDescending{h.prefs.getLong("usbTime:"+it.name,it.lastModified())}
        }
    }
    if(recent.isEmpty())return
    Row(verticalAlignment=Alignment.CenterVertically){
        Text("Recent imports",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        if(recent.size>3)TextButton({all=!all}){Text(if(all)"Show less" else "View all")}
        else TextButton({close();h.history()}){Text("All recordings")}
    }
    (if(all)recent else recent.take(3)).forEach{f->
        val slot=h.prefs.getInt("usbSlot:"+f.name,0).takeIf{it in 1..2}
            ?: (1..2).find{h.prefs.getString("slot.last."+ (it-1),null)==f.name || h.title(f)=="Meter slot $it · USB"}
        val time=h.prefs.getLong("usbTime:"+f.name,0)
        val date=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT)
        Card(onClick={if(f.isFile){close();h.routes.graph(f)}else h.say("Recording unavailable")},modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(12.dp)){
                Text(h.title(f),style=MaterialTheme.typography.titleSmall)
                Small((slot?.let{"Slot $it"}?:"USB")+" · "+(if(time>0)"Imported "+date.format(java.util.Date(time)) else "Modified "+date.format(java.util.Date(f.lastModified()))))
                Row(verticalAlignment=Alignment.CenterVertically){
                    if(Synology.synced(f)){
                        Icon(androidx.compose.ui.res.painterResource(R.drawable.sync_verified),null,Modifier.size(16.dp),tint=voltageInk())
                        Text(" Synced",color=voltageInk(),style=MaterialTheme.typography.bodySmall)
                    }else Small("Local copy")
                    for(i in 0..1){
                        val key="slot.last.$i"
                        val meta=inventory?.metadata?.get(i)
                        if(meta!=null && h.prefs.getString(key,null)==f.name && h.prefs.getString("$key.meta",null)!=Offline.hex(meta,21))
                            Text(" · Previous · Slot ${i+1}",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun Offline.Slot.comparisonValues()=listOf(
    "%.6f Wh".format(mwh/1000.0),"%.3f mAh".format(mah),Engine.duration((n-1L)*ms),
    "%,d".format(n),"%.3g SPS".format(1000.0/ms))

@Composable private fun SlotComparison(previous:Offline.Slot,current:Offline.Slot){
    val before=previous.comparisonValues()
    val after=current.comparisonValues()
    Column(Modifier.horizontalScroll(rememberScrollState())){
        val width=scaled(104)
        for(i in -1..4){
            Row{
                val style=MaterialTheme.typography.bodySmall
                Text(if(i<0)"Measurement" else listOf("Meter energy","Meter charge","Duration","Samples","Sample rate")[i],Modifier.width(width),style=style)
                Text(if(i<0)"Previous" else before[i],Modifier.width(width),style=style)
                Text(if(i<0)"Current" else after[i],Modifier.width(width),style=style,
                    color=if(i>=0 && before[i]!=after[i])MaterialTheme.colorScheme.primary else LocalContentColor.current)
            }
        }
    }
}

@Composable private fun SlotActions(h:Home,reader:UsbRecords,slot:Offline.Slot,busy:Boolean,progress:Float,close:()->Unit){
    val i=slot.id
    val key="slot.last.$i"
    val name=h.prefs.getString(key,null)
    val file=name?.let{File(Exports.folder(h),it)}
    val same=h.prefs.getString("$key.meta",null)==Offline.hex(reader.list.metadata[i],21)
    val available=file?.isFile==true
    val expected=h.prefs.getString("$key.digest",null)
    var revision by remember(slot){mutableIntStateOf(0)}
    val verified by produceState<Boolean?>(null,slot,expected,revision,busy){
        value=null
        if(!busy && available)value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
            runCatching{ImportLibrary.fingerprint(file)==expected}.getOrDefault(false)
        }
    }
    val previous=Offline.Slot.previous(h.prefs.getString("$key.meta",null))
    val restarted=slot.restarted(previous)
    val possible=!same && available && previous?.id==i && previous.n==slot.n && previous.ms==slot.ms && previous.mah==slot.mah && previous.mwh==slot.mwh
    fun showSaved(){h.routes.focusRecording=file!!.name;close();h.history()}
    var compare by remember(slot){mutableStateOf(false)}
    val mismatch=reader.failed && reader.mode==UsbRecords.Mode.VERIFY && reader.selection?.contentEquals(reader.list.metadata[i])==true
    val saved=same && available && verified==true && !mismatch
    val working=busy && reader.active==i
    var more by remember(slot){mutableStateOf(false)}
    var details by remember(slot){mutableStateOf(false)}
    val status=when{
        working->"Transferring"
        mismatch->"Verification failed"
        saved->"Imported · Verified"
        same && !available->"Local copy missing"
        same && verified==null->"Checking copy…"
        same->"Local verification failed"
        possible->"Possible match"
        restarted->"Likely new recording"
        name!=null->"Recording changed"
        else->"Ready to import"
    }
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("Slot ${i+1}",style=MaterialTheme.typography.titleMedium)
                Text(status,color=when{
                    saved->voltageInk()
                    mismatch || same && (!available || verified==false)->MaterialTheme.colorScheme.error
                    possible->inputInk()
                    restarted->outputInk()
                    !working && (same && verified==false || !same && name!=null && !restarted)->currentInk()
                    else->MaterialTheme.colorScheme.primary
                })
            }
            Row{
                cell("Meter energy","%.6f Wh".format(slot.mwh/1000.0),energyInk())
                cell("Meter charge","%.3f mAh".format(slot.mah),chargeInk())
            }
            Row{
                cell("Duration",Engine.duration((slot.n-1L)*slot.ms))
                cell("Samples","%,d · %.3g SPS".format(slot.n,1000.0/slot.ms))
            }
            if(!same && name!=null){
                TextButton({compare=!compare}){Text(if(compare)"Hide comparison" else "Compare with previous recording")}
                if(compare){
                    Small(if(available)h.title(file)+(if(Synology.synced(file))" · Synced" else " · Local copy") else "Previous copy unavailable")
                    if(previous?.id==i)SlotComparison(previous,slot)
                    if(available){
                        Row{
                            TextButton({showSaved()},enabled=!busy){Text("Show in Recordings")}
                            TextButton({revision++},enabled=!busy){Text("Verify local copy")}
                        }
                        Small(when(verified){true->"Previous copy verified";false->"Previous copy verification failed";null->"Checking previous copy…"})
                    }
                    Small("Previous recordings are kept. Matching samples reuse the saved copy.")
                }
            }else if(available){
                Small(h.title(file))
                if(saved)Small("Local copy verified"+if(Synology.synced(file))" · Synced" else "")
            }
            if(working){
                if(progress<0)LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress={progress.coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton({reader.request(i,UsbRecords.Mode.EXPORT)},enabled=!busy){Text("Export CSV…")}
                Spacer(Modifier.weight(1f))
                Box{
                    IconButton({more=true},enabled=!busy){Icon(Icons.Default.MoreVert,"Slot actions")}
                    DropdownMenu(more,{more=false}){
                        if(same && available){
                            DropdownMenuItem({Text("Show in Recordings")},{more=false;showSaved()})
                            DropdownMenuItem({Text("Verify local copy")},{more=false;revision++})
                        }
                        if(saved)DropdownMenuItem({Text("Download again")},{more=false;reader.request(i,UsbRecords.Mode.IMPORT)})
                        DropdownMenuItem({Text("Export CSV…")},{more=false;reader.request(i,UsbRecords.Mode.EXPORT)})
                        DropdownMenuItem({Text("Verify against saved recordings")},{more=false;reader.request(i,UsbRecords.Mode.VERIFY)})
                        DropdownMenuItem({Text("Meter recording details")},{more=false;details=true})
                    }
                }
            }
            if(saved){
                Button({h.routes.graph(file)},Modifier.fillMaxWidth(),enabled=!busy){Text("Open recording")}
            }else{
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    FilledTonalButton({reader.request(i,UsbRecords.Mode.IMPORT)},Modifier.weight(1f),enabled=!busy){Text("Import only")}
                    Button({reader.request(i)},Modifier.weight(1f),enabled=!busy){Text(if(same && !available)"Restore" else "Import & open")}
                }
            }
        }
    }
    if(details)AlertDialog(onDismissRequest={details=false},title={Text("Slot ${i+1} · $status")},
        text={Text(slot.description()+"\n\nMeter totals may differ from sample totals. Export leaves the library and meter unchanged.")},
        confirmButton={TextButton({details=false}){Text("OK")}})
}
