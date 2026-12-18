package app.c2link.monitor

import android.app.Application
import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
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
internal data class KmEntry(val key:String,val name:String,val n:Int,val ms:Long)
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
    private var generation=0
    internal var devices by mutableStateOf(kmDevices(app))
    internal var catalog by mutableStateOf(emptyList<KmEntry>())
    internal var progress by mutableStateOf<KmProgress?>(null)
    internal var status by mutableStateOf("Connect the HID/PC port with a USB data cable.")
    internal var reports by mutableStateOf(emptyList<String>())
    internal var files by mutableStateOf(emptyList<File>())
    internal var export:File?=null
    private fun log(s:String){
        status=s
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
                if(detached){generation++;progress?.cancelled=true;selected=null;catalog=emptyList();awaiting=null;log("USB disconnected")}
                scan()
            }
        }
    }
    init {
        app.registerReceiver(receiver,IntentFilter(action).apply{
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        },Context.RECEIVER_NOT_EXPORTED)
        reload()
    }
    override fun onCleared(){generation++;progress?.cancelled=true;app.unregisterReceiver(receiver)}
    fun reload(){
        files=folder.listFiles()?.filter{it.isDirectory && it.name.matches(Regex("[0-9a-f]{64}"))}
            ?.sortedByDescending{it.lastModified()}.orEmpty()
    }
    fun scan(){
        devices=kmDevices(app)
        val d=devices.singleOrNull()
        if(d!=null && selected==null && progress==null && usb.hasPermission(d))choose(d)
    }
    fun choose(d:UsbDevice){
        if(progress!=null || awaiting!=null || !attached(d))return
        selected=d;catalog=emptyList();generation++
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
    internal fun read(e:KmEntry?){
        val d=selected ?: return
        if(progress!=null || (e!=null && e !in catalog))return
        val token=generation
        val p=KmProgress()
        progress=p
        val started=SystemClock.elapsedRealtime()
        log(if(e==null)"Checking catalog" else "Downloading")
        viewModelScope.launch{
            try{
                val bytes=try{withContext(Dispatchers.IO){attempt(d,e,p,e!=null)}}
                catch(ex:IOException){
                    if(e==null || p.cancelled || listOf("KM_TIMEOUT|","KM_REFUSED|").none{ex.message.orEmpty().contains(it)})throw ex
                    log("Retrying once from the beginning")
                    delay(1000)
                    withContext(Dispatchers.IO){attempt(d,e,p,false)}
                }
                if(token!=generation || p.cancelled || !attached(d))throw IOException()
                if(e==null){
                    val list=JSONArray(String(bytes,Charsets.UTF_8))
                    catalog=List(list.length()){
                        val m=list.getJSONObject(it)
                        KmEntry(m.getString("key"),m.getString("name"),m.getInt("count"),m.getLong("ms"))
                    }
                    log(if(catalog.isEmpty())"No recordings on meter" else "${catalog.size} recordings on meter")
                }else{
                    log("Checking recording")
                    val tmp=File(folder,"."+UUID.randomUUID())
                    try{
                        val dest=withContext(Dispatchers.IO){
                            val data=JSONObject(String(bytes,Charsets.UTF_8))
                            require(e.key==data.getString("key"))
                            val signed=data.getString("signed").toByteArray()
                            val id=MessageDigest.getInstance("SHA-256").digest(signed).joinToString(""){"%02x".format(it)}
                            check(tmp.mkdirs())
                            File(tmp,"KM003C.json").writeBytes(signed)
                            File(tmp,"name").writeText(e.name)
                            if(e.ms>0){
                                File(tmp,"Processed.csv").writeText(data.getString("csv"))
                                File(tmp,"Original.csv").writeText(data.getString("original"))
                                for(k in listOf("events","uncertain"))File(tmp,k).writeText(data.getJSONArray(k).toString())
                            }
                            File(folder,id)
                        }
                        if(token!=generation || p.cancelled || !attached(d))throw IOException()
                        if(!dest.exists())check(tmp.renameTo(dest))
                        reload()
                        log("Saved locally · ${e.n} samples · ${SystemClock.elapsedRealtime()-started} ms")
                    }finally{tmp.deleteRecursively()}
                }
            }catch(ex:CancellationException){throw ex}
            catch(ex:LinkageError){log("Native USB support unavailable on this device")}
            catch(ex:Exception){
                if(token==generation){
                    catalog=emptyList()
                    val tag=listOf("KM_TIMEOUT","KM_REFUSED","KM_STALE").firstOrNull{ex.message.orEmpty().contains(it)} ?: ex.javaClass.simpleName
                    log(if(p.cancelled)"Cancelled" else "$tag · Check USB access, close other meter apps and refresh.")
                }
            }finally{progress=null}
        }
    }
}

@Composable internal fun KmScreen(h:Home,close:()->Unit){
    val m=remember(h){ViewModelProvider(h)[KmModel::class.java]}
    var graph by androidx.compose.runtime.saveable.rememberSaveable{mutableStateOf("")}
    var deleting by remember{mutableStateOf<File?>(null)}
    var diagnostics by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")){uri->
        val src=m.export
        m.export=null
        if(uri!=null && src!=null)scope.launch{
            try{
                withContext(Dispatchers.IO){
                    val out=h.contentResolver.openOutputStream(uri,"wt") ?: throw IOException()
                    out.use{src.inputStream().use{input->input.copyTo(it)}}
                }
                h.say("Export saved")
            }catch(ex:Exception){
                runCatching{android.provider.DocumentsContract.deleteDocument(h.contentResolver,uri)}
                h.say("Unable to save export")
            }
        }
    }
    LaunchedEffect(m){m.scan();m.reload()}
    SettingsPage("KM003C · USB",{if(graph.isEmpty())close() else graph=""}){
        if(graph.isNotEmpty()){
            Viewer(h,File(graph)){graph=""}
            return@SettingsPage
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            item{
                Text(m.status)
                val p=m.progress
                if(p!=null){
                    var done by remember(p){mutableIntStateOf(0)}
                    LaunchedEffect(p){while(true){done=p.done;delay(120)}}
                    if(p.count>0)Text("$done / ${p.count} samples")
                    TextButton({p.cancelled=true}){Text("Cancel transfer")}
                }else if(m.devices.isEmpty())TextButton({m.scan()}){Text("Scan USB")}
                else m.devices.forEach{d->
                    FilledTonalButton({m.choose(d)}){Text("Check KM003C · USB ${d.deviceId}")}
                }
            }
            items(m.catalog){e->
                Card(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(12.dp)){
                        Text(e.name)
                        Text("${e.n} samples · "+if(e.ms>0)"${e.ms/1000}s interval · "+Engine.duration(maxOf(0,e.n-1)*e.ms) else "Unknown interval · JSON only")
                        Button({m.read(e)},enabled=m.progress==null && e.n>0){Text("Import")}
                    }
                }
            }
            item{Text("Saved locally · Excluded from sync",style=MaterialTheme.typography.titleMedium)}
            items(m.files,key={it.name}){dir->
                Card(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(12.dp)){
                        Text(remember(dir){runCatching{File(dir,"name").readText()}.getOrDefault("KM003C")})
                        Text("Imported "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(dir.lastModified())))
                        Row(Modifier.horizontalScroll(rememberScrollState())){
                            val csv=File(dir,"Processed.csv")
                            if(csv.isFile){
                                Button({graph=csv.path}){Text("Graph")}
                                TextButton({m.export=csv;launcher.launch("KM003C.csv")}){Text("CSV")}
                            }
                            TextButton({m.export=File(dir,"KM003C.json");launcher.launch("KM003C.json")}){Text("JSON")}
                            TextButton({deleting=dir}){Text("Delete")}
                        }
                    }
                }
            }
            item{
                TextButton({diagnostics=!diagnostics}){Text("USB diagnostics")}
                if(diagnostics)androidx.compose.foundation.text.selection.SelectionContainer{Text(m.reports.joinToString("\n"))}
            }
        }
    }
    deleting?.let{dir->
        AlertDialog({deleting=null},title={Text("Delete local recording?")},text={Text("The meter copy stays on the device.")},
            confirmButton={TextButton({if(!dir.deleteRecursively())h.say("Could not delete recording");m.reload();deleting=null}){Text("Delete")}},
            dismissButton={TextButton({deleting=null}){Text("Cancel")}})
    }
}
