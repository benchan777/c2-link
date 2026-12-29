package app.c2link.monitor

import android.app.Application
import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import org.json.*

internal object KmBridge {
    init { System.loadLibrary("kmphone") }
    external fun restore(input:ByteArray,legacy:Boolean):ByteArray
    external fun read(fd:Int,key:String,raw:Boolean,blocks:Boolean,monitor:KmProgress):ByteArray
}
internal class KmProgress {
    @Volatile var cancelled=false
    @Volatile var done=0
    @Volatile var count=0
    fun report(n:Int,total:Int):Boolean {
        done=n;count=total
        return !cancelled
    }
}
// Only read the last complete row of an already imported, immutable KM CSV.
internal fun processedWh(file:File):Double? = try{
    RandomAccessFile(file,"r").use{input->
        input.seek((input.length()-512).coerceAtLeast(0))
        val bytes=ByteArray((input.length()-input.filePointer).toInt().coerceIn(0,512))
        input.readFully(bytes)
        val fields=bytes.decodeToString().trimEnd().substringAfterLast('\n').split(',')
        fields.takeIf{it.size==7}?.get(4)?.toDoubleOrNull()?.takeIf{it.isFinite()}
    }
}catch(_:IOException){null}

internal data class KmEntry(val key:String,val name:String,val n:Int,val ms:Long,val energy:Double,val limit:Int=0)
internal fun kmDevices(context:Context):List<UsbDevice> = runCatching {
    context.getSystemService(UsbManager::class.java).deviceList.values.filter{
        it.vendorId==0x5fc9 && it.productId==0x63
    }.sortedBy{it.deviceName}
}.getOrDefault(emptyList())

class KmModel(private val app:Application):AndroidViewModel(app){
    private val usb=app.getSystemService(UsbManager::class.java)
    private val action=app.packageName+".KM."+UUID.randomUUID()
    private val folder=File(app.filesDir,"km003c")
    private var awaiting:UsbDevice?=null
    private var selected:UsbDevice?=null
    @Volatile private var generation=0
    private fun c2Devices()=runCatching{
        usb.deviceList.values.filter{UsbRecords.matches(it)}.map{it.deviceName}.sorted()
    }.getOrDefault(emptyList())
    var c2 by mutableStateOf(c2Devices())
    var c2Count by mutableStateOf<Int?>(null)
    internal var catalogKnown by mutableStateOf(false)
    internal val hasUsb get()=c2.isNotEmpty()||devices.isNotEmpty()
    fun updateC2(){
        val next=c2Devices()
        if(next!=c2){c2Count=null;c2=next}
    }
    internal var devices by mutableStateOf(kmDevices(app))
    internal var catalog by mutableStateOf(emptyList<KmEntry>())
    internal var progress by mutableStateOf<KmProgress?>(null)
    internal var status by mutableStateOf("Connect the HID/PC port with a USB data cable.")
    internal var reports by mutableStateOf(emptyList<String>())
    private val prefs=app.getSharedPreferences("c2",0)
    private val dir=Exports.folder(app)
    internal var last by mutableStateOf<File?>(null)
    internal var importing by mutableStateOf<String?>(null)
    internal var batch by mutableStateOf("")
    internal var position by mutableIntStateOf(0)
    internal var total by mutableIntStateOf(0)
    internal var version by mutableIntStateOf(0)
    internal fun saved(e:KmEntry):File? {
        val name=prefs.getString("km.entry:"+e.key,null)?:return null
        return File(dir,name).takeIf{it.isFile && it.isKm}
    }
    private fun log(s:String,usbEvent:Boolean=true){
        if(usbEvent)status=s
        reports=(listOf("${SystemClock.elapsedRealtime()} ms · $s")+reports).take(100)
    }
    private fun attached(d:UsbDevice)=kmDevices(app).any{it.deviceName==d.deviceName && it.deviceId==d.deviceId}
    private val receiver=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){
            if(i.action==action){
                val d=awaiting ?: return
                awaiting=null
                if(attached(d)&&usb.hasPermission(d))choose(d) else log("USB permission denied or meter removed. Tap to retry.")
            }else{
                val detached=i.action==UsbManager.ACTION_USB_DEVICE_DETACHED &&
                    i.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice::class.java)?.deviceName==selected?.deviceName
                if(detached){generation++;progress?.cancelled=true;selected=null;catalogKnown=false;catalog=emptyList();awaiting=null;log("USB disconnected")}
                scan()
            }
        }
    }
    init {
        app.registerReceiver(receiver,IntentFilter(action).apply{
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        },Context.RECEIVER_NOT_EXPORTED)
        viewModelScope.launch {
            for(old in folder.listFiles().orEmpty().filter{it.name.matches(Regex("[0-9a-f]{64}"))}){
                val marker="km.upgraded."+old.name
                if(prefs.getBoolean(marker,false))continue
                try{
                    withContext(Dispatchers.IO){
                        val raw=File(old,"KM003C.json")
                        val data=KmStore.restore(raw.readBytes(),true)
                        KmStore.install(dir,prefs,data,date=old.lastModified())
                        prefs.edit().putBoolean(marker,true).apply()
                    }
                    version++
                }catch(ex:CancellationException){throw ex}
                catch(ex:Exception){log("Legacy recording ${old.name.take(12)} · upgrade failed (${ex.javaClass.simpleName}) · original preserved. Check KM003C.json and available storage.",false)}
                catch(ex:LinkageError){log("Legacy recording ${old.name.take(12)} · upgrade requires native KM003C support",false)}
            }
        }
    }
    override fun onCleared(){generation++;progress?.cancelled=true;app.unregisterReceiver(receiver)}
    fun scan(){
        updateC2()
        devices=kmDevices(app)
        val d=devices.singleOrNull()
        if(d!=null && selected==null && progress==null && usb.hasPermission(d))choose(d)
    }
    fun choose(d:UsbDevice){
        if(progress!=null || awaiting!=null || !attached(d))return
        selected=d;catalogKnown=false;catalog=emptyList();generation++
        if(!usb.hasPermission(d)){
            awaiting=d
            try{
                usb.requestPermission(d,PendingIntent.getBroadcast(app,0,Intent(action).setPackage(app.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            }catch(e:RuntimeException){awaiting=null;log("USB access unavailable")}
        }else read(null)
    }
    private fun attempt(d:UsbDevice,e:KmEntry?,p:KmProgress,blocks:Boolean):ByteArray{
        if(p.cancelled || !attached(d) || !usb.hasPermission(d))throw IOException()
        val connection=usb.openDevice(d) ?: throw IOException()
        try{
            return KmBridge.read(connection.fileDescriptor,e?.key.orEmpty(),true,blocks,p)
        }finally{connection.close()}
    }
    internal fun read(selection:List<KmEntry>?){
        val d=selected ?: return
        if(progress!=null || selection?.any{it !in catalog}==true)return
        val token=generation
        val p=KmProgress()
        progress=p;last=null;position=0;total=selection?.size?:0
        viewModelScope.launch{
            var imported=0
            var failed=0
            try{
                if(selection==null){
                    catalogKnown=false
                    log("Checking catalog")
                    val bytes=withContext(Dispatchers.IO){attempt(d,null,p,false)}
                    if(token!=generation || p.cancelled || !attached(d))throw IOException()
                    val list=JSONArray(bytes.decodeToString())
                    catalog=List(list.length()){
                        val m=list.getJSONObject(it)
                        val key=m.getString("key")
                        val energy=java.nio.ByteBuffer.wrap(ByteArray(4){j->key.substring(64+j*2,66+j*2).toInt(16).toByte()})
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                        KmEntry(key,m.getString("name"),m.getInt("count"),m.getLong("ms"),kotlin.math.abs(energy.toDouble())/1e6,m.optInt("limit",0))
                    }
                    catalogKnown=true
                    log(if(catalog.isEmpty())"No recordings on meter" else "${catalog.size} recordings on meter")
                    return@launch
                }
                for((i,e) in selection.withIndex()){
                    if(p.cancelled || token!=generation)break
                    if(saved(e)!=null)continue
                    importing=e.key;position=i;batch="${i+1} of $total"
                    p.done=0;p.count=e.n
                    val start=SystemClock.elapsedRealtime()
                    log("Downloading · ${e.n} samples")
                    try{
                        val bytes=try{withContext(Dispatchers.IO){attempt(d,e,p,true)}}
                        catch(ex:IOException){
                            if(p.cancelled || listOf("KM_TIMEOUT|","KM_REFUSED|").none{ex.message.orEmpty().contains(it)})throw ex
                            log("Retrying once from the beginning")
                            delay(1000)
                            withContext(Dispatchers.IO){attempt(d,e,p,false)}
                        }
                        log("Checking recording")
                        last=withContext(Dispatchers.IO){
                            val data=JSONObject(bytes.decodeToString())
                            require(data.getString("key")==e.key)
                            KmStore.install(dir,prefs,data,hardware=true){!p.cancelled && token==generation && attached(d)}
                        }
                        version++;imported++;Synology.committed()
                        val elapsed=maxOf(1,SystemClock.elapsedRealtime()-start)
                        log("Verified ${e.n} samples · $elapsed ms · ${e.n*16/elapsed} KB/s")
                    }catch(ex:CancellationException){throw ex}
                    catch(ex:Exception){
                        if(p.cancelled || token!=generation)break
                        failed++
                        val tag=listOf("KM_TIMEOUT","KM_REFUSED","KM_STALE").firstOrNull{ex.message.orEmpty().contains(it)} ?: ex.javaClass.simpleName
                        log("Transfer failed · $tag")
                        if(tag=="KM_STALE" || !attached(d)){catalogKnown=false;catalog=emptyList();break}
                    }
                }
                log((if(p.cancelled)"Cancelled · " else "")+"$imported imported · ${total-imported-failed} skipped · $failed failed"+if(failed>0)" · Refresh and reselect" else "")
            }catch(ex:CancellationException){throw ex}
            catch(ex:LinkageError){log("Native USB support unavailable")}
            catch(ex:Exception){log(if(p.cancelled)"Cancelled" else "Catalog unavailable · Check cable and close other meter apps")}
            finally{importing=null;progress=null;batch=""}
        }
    }
}

@Composable internal fun KmExport(h:Home,f:File,inMenu:Boolean=false){
    val scope=rememberCoroutineScope()
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)scope.launch{
            try{
                withContext(Dispatchers.IO){
                    val out=h.contentResolver.openOutputStream(uri,"wt") ?: throw IOException()
                    out.use{File(f.kmFolder,"KM003C.json").inputStream().use{input->input.copyTo(it)}}
                }
                h.say("JSON saved")
            }catch(ex:Exception){
                runCatching{android.provider.DocumentsContract.deleteDocument(h.contentResolver,uri)}
                h.say("Unable to save JSON")
            }
        }
    }
    if(inMenu)DropdownMenuItem({Text("Export signed JSON")},{launcher.launch("KM003C.json")})
    else TextButton({launcher.launch("KM003C.json")}){Text("Export signed JSON")}
}

@Composable internal fun KmDiagnostics(h:Home,close:()->Unit){
    val m=remember(h){ViewModelProvider(h)[KmModel::class.java]}
    val report=m.reports.joinToString("\n")
    SettingsPage("KM003C diagnostics",close){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)){
            Small("Newest first · Latest 100 events. Times are milliseconds since boot.")
            m.reports.firstOrNull{it.contains(" · Verified ")}?.let{Text(it.substringAfter(" · "))}
            m.reports.firstOrNull{it.contains(" imported · ")}?.let{Text(it.substringAfter(" · "))}
            DiagnosticLog(h,report){m.reports=emptyList()}
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun KmScreen(h:Home,close:()->Unit){
    val m=remember(h){ViewModelProvider(h)[KmModel::class.java]}
    var sort by rememberSaveable{mutableIntStateOf(0)}
    var selected by rememberSaveable{mutableStateOf(listOf<String>())}
    val scroll=rememberLazyListState()
    val entries=remember(m.catalog,sort){
        val list=m.catalog.filter{it.n>0}
        when(sort){
            1->list.sortedByDescending{(it.n-1)*it.ms}
            2->list.sortedByDescending{it.energy}
            else->list.sortedBy{it.name}
        }
    }
    val busy=m.progress!=null
    var newOnly by rememberSaveable{mutableStateOf(false)}
    var info by remember{mutableStateOf(false)}
    val savedFiles=remember(entries,m.version,Synology.last){entries.associate{it.key to m.saved(it)}}
    val fresh=entries.filter{savedFiles[it.key]==null}
    val visible=if(newOnly)fresh else entries
    val chosen=selected.intersect(visible.map{it.key}.toSet())
    if(info)AlertDialog(onDismissRequest={info=false},title={Text("Meter and processed energy")},
        text={Text("Meter shows the final reading. Processed includes counter recovery after import. Open the graph to inspect counter changes.")},
        confirmButton={TextButton({info=false}){Text("Done")}})
    var dismissed by remember(m.status,m.version){mutableStateOf(false)}
    LaunchedEffect(m.status,m.version){
        if(m.status.endsWith(" · 0 failed")&&!m.status.startsWith("Cancelled")){
            delay(6000);dismissed=true
        }
    }
    LaunchedEffect(m){m.scan()}
    LaunchedEffect(chosen){selected=chosen.toList()}
    SettingsPage("Import meter recordings",{if(!busy)close()}){
        Column(Modifier.fillMaxSize().padding(horizontal=14.dp)){
            MeterTabs(h,true,busy)
            val empty=m.catalogKnown && entries.isEmpty() && !busy
            val message=when{
                m.devices.isEmpty()->"Connect the HID/PC port using a USB data cable."
                dismissed || m.status.endsWith("recordings on meter")->""
                empty->"Originals stay on the meter."
                m.devices.isNotEmpty() && m.status.startsWith("Connect the")->"Check recordings to read the meter."
                else->m.status
            }
            UsbHeader("POWER-Z KM003C",m.devices.isNotEmpty(),message,empty){
            if(busy)TextButton({m.progress?.cancelled=true}){Text("Cancel transfer")}
            else{
                if(m.devices.isEmpty())TextButton({m.scan()}){Text("Scan USB")}
                else m.devices.forEachIndexed{i,d->
                    TextButton({selected=emptyList();m.choose(d)}){
                        Text(if(m.devices.size>1)"Check meter ${i+1}" else if(entries.isEmpty())"Check recordings" else "Refresh")
                    }
                }
            }
            }
            if(entries.isNotEmpty()){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    val total=if(entries.size==1)"1 recording" else "${entries.size} recordings"
                    Small("$total · ${fresh.size} new · ${entries.size-fresh.size} imported",Modifier.weight(1f))
                    IconButton({info=true}){Icon(Icons.Default.Info,"Meter and processed energy")}
                    FilterChip(newOnly,{newOnly=!newOnly;selected=emptyList()},{Text("Show new only")},enabled=!busy)
                }
                if(visible.isEmpty())Small("All recordings have been imported.")
            }
            val p=m.progress
            var done by remember(p,m.importing){mutableIntStateOf(0)}
            Box(Modifier.fillMaxWidth().heightIn(min=52.dp),contentAlignment=Alignment.CenterStart){
            if(p!=null){
                Column{
                LaunchedEffect(p,m.importing){while(true){done=p.done;delay(120)}}
                if(m.batch.isNotEmpty()){
                    Text("${m.batch} · $done / ${p.count} samples")
                    LinearProgressIndicator(progress={((m.position+done.toFloat()/maxOf(1,p.count))/maxOf(1,m.total)).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
                }
                }
            }else{
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    if(visible.isNotEmpty()){
                        val pending=fresh.filter{chosen.isEmpty() || it.key in chosen}
                        var sorting by remember{mutableStateOf(false)}
                        Box{
                            val labels=listOf("Name","Duration","Meter Wh")
                            TextButton({sorting=true}){Text(labels[sort]+" ▾")}
                            DropdownMenu(sorting,{sorting=false}){
                                labels.forEachIndexed{i,label->DropdownMenuItem({Text(label)},{sort=i;sorting=false},trailingIcon={if(sort==i)Text("✓")})}
                            }
                        }
                        TextButton({selected=if(chosen.size==visible.size)emptyList() else visible.map{it.key}}){Text(if(chosen.size==visible.size)"Clear" else "Select all")}
                        FilledTonalButton({m.read(pending);selected=emptyList()},enabled=pending.isNotEmpty()){
                            Text(if(chosen.isEmpty())"Import all new" else "Import (${pending.size})")
                        }
                    }
                }
            }
            }
            LazyColumn(Modifier.weight(1f),state=scroll,verticalArrangement=Arrangement.spacedBy(6.dp)){
                items(visible,key={it.key}){e->
                    val saved=savedFiles[e.key]
                    val checked=e.key in selected
                    fun toggle(){selected=if(checked)selected-e.key else selected+e.key}
                    Card(Modifier.fillMaxWidth().combinedClickable(enabled=!busy,onLongClick={toggle()},onClick={
                        if(selected.isNotEmpty())toggle() else if(saved!=null)h.routes.graph(saved) else toggle()
                    }),colors=CardDefaults.cardColors(containerColor=when{
                        checked->MaterialTheme.colorScheme.secondaryContainer
                        saved!=null->androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surfaceContainer,voltageInk(),.09f)
                        else->MaterialTheme.colorScheme.surfaceContainer
                    })){
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                            if(selected.isNotEmpty())Checkbox(checked,{toggle()},enabled=!busy)
                            Column(Modifier.weight(1f)){
                                Text((if(saved!=null)"✓ Imported · " else "")+e.name,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text("%,d samples · %ds · %s".format(e.n,e.ms/1000,if(e.ms>0)Engine.duration((e.n-1)*e.ms) else "JSON only"),style=MaterialTheme.typography.bodySmall)
                                if(e.limit>0 && e.n in 1..e.limit){
                                    LinearProgressIndicator(progress={e.n.toFloat()/e.limit},modifier=Modifier.fillMaxWidth())
                                    Text("Capacity · %,d samples".format(e.limit),style=MaterialTheme.typography.labelSmall)
                                }
                                Text("Meter · %.6f Wh".format(e.energy),color=energyInk(),style=MaterialTheme.typography.labelMedium)
                                if(saved!=null && e.ms>0){
                                    if(selected.isEmpty()){
                                        Row(Modifier.horizontalScroll(rememberScrollState())){
                                            TextButton({h.routes.focusRecording=saved.name;close();h.history()},enabled=!busy){Text("Show in Recordings")}
                                            TextButton({h.saveCSV(saved)},enabled=!busy){Text("Export CSV…")}
                                        }
                                    }
                                    val wh by produceState<Double?>(null,saved,m.version){
                                        value=null
                                        value=withContext(Dispatchers.IO){processedWh(saved)}
                                    }
                                    Row(Modifier.heightIn(min=32.dp),verticalAlignment=Alignment.CenterVertically){
                                        if(selected.isEmpty())CounterWarning(h,saved,m.version)

                                        Text(wh?.let{"Processed · %.6f Wh".format(it)}?:"Processed · —",style=MaterialTheme.typography.labelMedium)
                                    }
                                }else if(e.ms>0){
                                    Box(Modifier.fillMaxWidth().heightIn(min=32.dp),contentAlignment=Alignment.CenterStart){
                                        if(m.importing==e.key)LinearProgressIndicator(progress={ (done.toFloat()/maxOf(1,e.n)).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
                                        else Small("Processed · —")
                                    }
                                }
                            }
                            if(selected.isEmpty())FilledTonalButton({if(saved==null)m.read(listOf(e)) else h.routes.graph(saved)},enabled=!busy){Text(if(saved!=null)"Open" else "Import")}
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())){
                TextButton({close();h.history()},enabled=!busy){Text("Open Recordings")}
                m.last?.takeIf{!busy && it.exists()}?.let{file->
                    TextButton({h.routes.graph(file)}){Text(if(file.jsonOnly)"Export JSON" else "Open graph")}
                }
            }
        }
    }
}
