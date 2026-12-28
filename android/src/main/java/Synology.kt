package app.c2link.monitor

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import org.json.JSONArray

private object Vault {
    private const val alias="app.c2link.monitor.synology.v1"
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun seal(scope:String,password:String,did:String?):String{
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(scope.toByteArray())
        return Base64.encodeToString(cipher.iv+cipher.doFinal(JSONArray().put(password).put(did?:"").toString().toByteArray()),Base64.NO_WRAP)
    }
    fun read(scope:String,text:String):JSONArray{
        val bytes=Base64.decode(text,Base64.NO_WRAP)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(scope.toByteArray())
        return JSONArray(cipher.doFinal(bytes,12,bytes.size-12).decodeToString())
    }
}
private fun NasTarget.json()=JSONArray(listOf(ip,port,user,folder,pin)).toString()
private fun NasTarget.identity()=copy(pin="").json().toByteArray().digest()

internal object Synology {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private lateinit var context:Context
    private val prefs get()=context.getSharedPreferences("c2nas",0)
    private val labels get()=context.getSharedPreferences("c2",0)
    private fun ledger(d:NasTarget)=context.getSharedPreferences("c2nas."+d.identity(),0)
    var target by mutableStateOf<NasTarget?>(null)
        private set
    var recent by mutableStateOf(emptyList<String>())
        private set
    private var checking by mutableStateOf<String?>(null)
    fun checkingFile(f:File)=checking!=null && checking==labels.getString("sync:"+f.name,null)
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
    var status by mutableStateOf("Sync off")
    var automatic by mutableStateOf(false)
        private set
    var last by mutableLongStateOf(0)
    private var visible=false
    private var plan=SyncSchedule(android.os.SystemClock::elapsedRealtime)
    private var timer:Job?=null
    private var recordings=false
    private var probing=false
    private var runNumber=0L
    private var generation=0L
    private var cached:FileStation?=null
    private var manualQueued=false
    private var editing=false
    private var recount:Job?=null
    var pending by mutableIntStateOf(0)
        private set
    private var cleanUntil=0L
    private fun retire(){
        cleanUntil=0L
        generation++
        val old=cached
        cached=null
        if(old!=null)scope.launch(Dispatchers.IO){runCatching{old.close()}}
    }
    private fun interval()=revisionInterval(visible,recordings,
        Monitor.live?.running==true && labels.getBoolean("background",true))
    private fun schedule(){
        timer?.cancel()
        if(!::context.isInitialized || target==null || !automatic)return
        plan.visibility(interval())
        if(plan.interval==0L){if(cached!=null || probing)retire();return}
        if(busy || probing || editing)return
        val wait=plan.waitMillis()?:return
        timer=scope.launch{
            if(wait>0)delay(wait)
            timer=null
            if(interval()!=plan.interval || plan.waitMillis()!=0L)schedule()
            else run(scheduled=true)
        }
    }
    fun library(value:Boolean){if(recordings!=value){recordings=value;schedule()}}
    fun serviceChanged(){schedule()}
    fun editing(value:Boolean){editing=value;schedule()}
    private fun wake(){cleanUntil=0L;plan.wake();schedule()}
    private fun protected(f:File)=Monitor.live?.let{s-> f==s.archive.file || f.name==s.protectedRecording ||
        s.session.out!=null && s.session.file==f || s.record.out!=null && s.record.file==f}?:false

    private var unavailable=emptyMap<File,String>()
    fun libraryIssues(issues:Map<File,String>){
        if(unavailable==issues)return
        unavailable=issues
        recountSoon()
    }
    // A census reads file revisions, never the active stream or recording contents.
    private suspend fun countWork(d:NasTarget)=withContext(Dispatchers.IO){
        val dir=Exports.folder(context)
        val recovery=AutomaticCsv(dir).protectedName()
        val excluded=unavailable
        val files=checkNotNull(dir.listFiles()).filter{it.extension=="csv" && it.name!=recovery &&
            it.canQueueRecording() && excluded[it]!=it.revision()}
        val complete=withContext(Dispatchers.Main){files.filterNot(::protected)}
        val state=ledger(d)
        val deletes=state.all.filter{it.key.startsWith("delete.") && it.value==false}.keys
        deletes.size+complete.count{f->
            val id=labels.getString("sync:"+f.name,null)
            "delete.$id" !in deletes && !verified(f,state)
        }
    }
    private fun recountSoon(){
        cleanUntil=0L
        val d=target?:return
        recount?.cancel()
        recount=scope.launch{
            delay(300)
            val n=runCatching{countWork(d)}.getOrNull()?:return@launch
            if(isActive && target==d){
                if(n==0&&!busy&&!failed&&status=="$pending pending")status="Ready"
                pending=n
                if(!busy && !failed && n>0)status="$n pending"
            }
        }
    }
    fun committed(){
        scope.launch{
            if(target!=null){
                plan.edit()
                if(!busy && !failed)status="Changes pending"
                recountSoon()
                schedule()
            }
        }
    }
    fun start(c:Context){
        if(::context.isInitialized && context===c.applicationContext)return
        context=c.applicationContext
        restoreAccount(prefs)
        runCatching{
            context.getSystemService(android.net.ConnectivityManager::class.java)
                .registerDefaultNetworkCallback(object:android.net.ConnectivityManager.NetworkCallback(){
                    override fun onAvailable(network:android.net.Network){scope.launch{wake()}}
                })
        }
        recountSoon()
        schedule()
    }
    internal fun restoreAccount(saved:android.content.SharedPreferences){
        cleanUntil=0L
        timer?.cancel();manualQueued=false;pending=0;failed=false
        retire();plan=SyncSchedule(android.os.SystemClock::elapsedRealtime)
        target=saved.getString("target",null)?.let{
            val j=JSONArray(it)
            NasTarget(j.getString(0),j.getString(1),j.getString(2),j.getString(3),j.getString(4))
        }
        status=if(target==null)"Sync off" else if(saved.getLong("last",0)==0L)"Awaiting first sync" else "Ready"
        last=saved.getLong("last",0)
        automatic=saved.getBoolean("auto",false)
    }
    fun foreground(value:Boolean){visible=value;if(value)wake() else schedule()}
    fun auto(value:Boolean){automatic=value;prefs.edit().putBoolean("auto",value).apply();if(!value)retire();wake()}
    fun off(){
        if(busy)return
        manualQueued=false
        auto(false)
        prefs.edit().clear().apply()
        recent=emptyList();pending=0;failed=false;target=null;status="Sync off";last=0
    }
    private fun store()=CsvStore(Exports.folder(context),labels,::protected)
    fun synced(f:File):Boolean=target?.let{verified(f,ledger(it))}?:false
    private fun verified(f:File,l:android.content.SharedPreferences):Boolean{
        val id=labels.getString("sync:"+f.name,null)?:return false
        val stamp=f.revision()
        return f.isFile && labels.getString("stamp:sync:"+f.name,null)==stamp &&
            l.getString("stamp.$id",null)==stamp && l.contains("data.$id") && !l.contains("dirty.$id") && !l.contains("delete.$id")
    }
    fun renamed(f:File){
        val d=target?:return
        labels.getString("sync:"+f.name,null)?.let{RecordingSync(store(),ledger(d)).rename(it)}
        committed()
    }
    // A null result means the CSV was removed successfully.
    fun recordingId(f:File)=labels.getString("sync:"+f.name,null)
    fun peers(f:File):List<File>{
        val id=recordingId(f)?:return emptyList()
        return f.parentFile!!.listFiles()?.filter{it!=f && it.extension=="csv" && recordingId(it)==id}
            ?:throw java.io.IOException("Library unavailable")
    }
    fun removeRecording(f:File,remote:Boolean,peer:File?,peerRevision:String?):String?{
        if(busy || editing)return "Library busy. Retry after sync or editing finishes."
        if(protected(f))return "Active recording. Finish recording first."
        val d=target
        val id=labels.getString("sync:"+f.name,null)
        val others=runCatching{peers(f)}.getOrNull()?:return "Library unavailable."
        if(others.isNotEmpty() || peer!=null){
            if(remote || peer==null || peer !in others || protected(peer) || !peer.isFile ||
                !peer.canRead() || peer.revision()!=peerRevision || peer.name==AutomaticCsv(peer.parentFile!!).protectedName())
                return "Shared recording changed. Keep one verified copy."
            val edit=labels.edit()
            for(prefix in listOf("note:","label:","meter:")){
                val from=labels.getString(prefix+f.name,null).orEmpty()
                val to=labels.getString(prefix+peer.name,null).orEmpty()
                if(from.isNotBlank() && to.isNotBlank() && from!=to)return "Resolve different labels, notes or meter totals first."
                if(from.isNotBlank())edit.putString(prefix+peer.name,from)
            }
            if(labels.getBoolean("star:"+f.name,false))edit.putBoolean("star:"+peer.name,true)
            if(!edit.commit())return "Could not preserve recording details."
            // Keep the source outside the scanned library. Never issue a tombstone here.
            val backup=File(context.filesDir,"removed-duplicates")
            if(!backup.isDirectory && !backup.mkdirs())return "Could not retain original."
            if(!f.renameTo(File(backup,java.util.UUID.randomUUID().toString()+".csv")))return "Could not remove duplicate."
            return null
        }
        if(remote && (d==null || id==null))return "Sync and review before deleting."
        if(remote && labels.getBoolean("usb:sync:"+f.name,false)){
            val files=f.parentFile!!.listFiles()?:return "Library unavailable."
            if(files.any{it!=f && it.extension=="csv" &&
                (labels.contains("meter:"+it.name)||labels.getBoolean("usb:sync:"+it.name,false)) &&
                (recordingId(it)==null || labels.getString("stamp:sync:"+it.name,null)!=it.revision())})
                return "Sync to check other USB copies first."
        }
        val state=if(remote && d!=null && id!=null)ledger(d) else null
        if(state!=null){
            if(labels.getString("stamp:sync:"+f.name,null)!=f.revision())
                return "File differs from its synced revision. Sync and review before deleting."
            if(!state.edit().putBoolean("delete.$id",false).commit()){
                state.edit().remove("delete.$id").apply()
                return "Could not save the sync deletion. Check free space."
            }
        }
        if(!f.delete()){
            state?.edit()?.remove("delete.$id")?.apply()
            return "Could not remove local file. Check storage access."
        }
        if(state!=null)committed()
        if(f.isKm)f.kmFolder.deleteRecursively()
        File(f.path+".joins").delete()
        return null
    }
    private fun signInRequired(){
        val notify=automatic
        auto(false)
        failed=true
        status="Sign-in required. Open sync settings and sign in again."
        val nm=context.getSystemService(android.app.NotificationManager::class.java)
        if(!notify || !nm.areNotificationsEnabled())return
        runCatching{
            nm.createNotificationChannel(android.app.NotificationChannel("sync","Recording sync",android.app.NotificationManager.IMPORTANCE_DEFAULT))
            val intent=android.content.Intent(context,Home::class.java).setAction("app.c2link.monitor.SYNC_SETTINGS")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val action=android.app.PendingIntent.getActivity(context,225,intent,android.app.PendingIntent.FLAG_IMMUTABLE)
            nm.notify(225,android.app.Notification.Builder(context,"sync").setSmallIcon(R.drawable.bolt)
                .setContentTitle("Recording sync needs sign-in").setContentText("Open sync settings to reconnect.")
                .setContentIntent(action).setAutoCancel(true).build())
        }
    }
    fun run(setup:NasTarget?=null,password:String="",otp:String="",cleanup:Boolean=false,scheduled:Boolean=false){
        if(busy || editing)return
        val raw=setup?:target?:return
        if(probing){
            if(setup==null && !cleanup){if(!scheduled)manualQueued=true;return}
            retire()
        }
        timer?.cancel()
        if(setup!=null){manualQueued=false;retire();plan.wake()}
        val number=++runNumber
        val token=generation
        val pooled=cached
        cached=null
        val quiet=scheduled && pooled!=null && !plan.pending
        if(setup==null)plan.begin()
        probing=quiet
        if(!quiet){failed=false;busy=true;status="Connecting…"}
        scope.launch{
            var station:FileStation?=pooled
            var success=false
            var skipped=false
            try{
                if(quiet){
                    // Only reuse a clean local census. Always check remote revisions.
                    val now=android.os.SystemClock.elapsedRealtime()
                    val reuse=pending==0 && !plan.pending && now<cleanUntil
                    val work=if(reuse)0 else countWork(raw)
                    if(generation!=token)return@launch
                    if(!reuse)cleanUntil=if(work==0 && !plan.pending)now+30000L else 0L
                    pending=work
                    val skip=work==0 && !plan.pending && withContext(Dispatchers.IO){!pooled!!.needsSync()}
                    if(generation!=token)return@launch
                    if(editing){plan.wake();skipped=true;success=true;return@launch}
                    if(skip){success=true;skipped=true;return@launch}
                    probing=false;busy=true;failed=false
                }
                val result=withContext(Dispatchers.IO){
                    val d=raw.validated()
                    val client=pooled ?: FileStation(d,NasHttps(d)).also{station=it}
                    var report="Up to date"
                    if(setup!=null){
                        if(password.isEmpty() || otp.isNotEmpty() && !otp.matches(Regex("[0-9]{6}")))throw NasError("Enter password and optional six-digit code.")
                        val did=client.open(password,otp,null,true){}
                        client.names()
                        val name="c2link-test-${UUID.randomUUID()}.txt"
                        val data=UUID.randomUUID().toString().toByteArray()
                        client.put(name,data)
                        try{if(!client.fetch(name).contentEquals(data))throw NasError("Test download mismatch.")}
                        finally{client.remove(name)}
                        val encrypted=Vault.seal(d.json(),password,did)
                        check(prefs.edit().putString("target",d.json()).putString("secret",encrypted).commit())
                        report="Connection verified. Choose Sync now to begin."
                    }else{
                        if(pooled==null){
                            val saved=Vault.read(d.json(),prefs.getString("secret","")!!)
                            client.open(saved.getString(0),"",saved.getString(1).ifBlank{null},false){}
                        }
                        val local=store()
                        val state=ledger(d)
                        val sync=RecordingSync(local,state)
                        withContext(Dispatchers.Main){status="Syncing recordings…"}
                        // A previous attempt may have committed files before publishing its marker.
                        val repair=state.getBoolean("exchangeOpen",false)
                        check(state.edit().putBoolean("exchangeOpen",true).commit())
                        client.exchange(repair){folder->
                            var checked=0
                            sync.run(folder,deferCompaction=cleanup,progress={ id->
                                checking=id
                                if(id!=null)status="Checking recording "+(++checked)+"…"
                            })
                            if(sync.uploads>0)report+=" · "+sync.uploads+" uploaded"
                            if(sync.downloads>0)report+=" · "+sync.downloads+" downloaded"
                            if(cleanup)report=sync.cleanup(folder).summary()
                            if(local.skipped>0)report+=" · ${local.skipped} over 16 MiB kept local"
                        }
                        check(state.edit().remove("exchangeOpen").commit())
                    }
                    d to report
                }
                if(setup!=null){
                    if(target!=result.first){last=0;prefs.edit().remove("last").apply()}
                    target=result.first
                    plan=SyncSchedule(android.os.SystemClock::elapsedRealtime)
                }else{
                    last=System.currentTimeMillis()
                    prefs.edit().putLong("last",last).apply()
                }
                success=true
                status=if(plan.pending)"Changes pending" else result.second
                recountSoon()
            }catch(e:Exception){
                if(number!=runNumber || probing && token!=generation)return@launch
                failed=true
                checking?.let{ledger(raw).edit().remove("stamp.$it").apply()}
                recountSoon()
                when {
                    e is NasError && e.authFailure && setup==null -> signInRequired()
                    e is NasError -> status=e.detail
                    e is java.security.GeneralSecurityException -> {auto(false);status="Unlock the phone or sign in again."}
                    e is javax.net.ssl.SSLException -> status="Check the HTTPS certificate and SHA-256 fingerprint."
                    e is java.io.IOException -> status="Check the NAS connection and storage. Changes are pending."
                    else -> status="Could not verify recording or NAS response. Check files and retry."
                }
            }finally{
                val stale=number!=runNumber || probing && token!=generation
                if(!stale){
                    if(setup==null && !skipped){
                        val stamp=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.MEDIUM).format(java.util.Date())
                        recent=(listOf("$stamp · "+if(failed)"Failed" else status)+recent).take(5)
                    }else if(setup!=null && success)recent=emptyList()
                    if(setup==null)plan.finish(success)
                    checking=null;busy=false;probing=false
                }
                val used=station
                if(success && token==generation && automatic && interval()>0 && setup==null)cached=used
                else if(used!=null)scope.launch(Dispatchers.IO){runCatching{used.close()}}
                if(stale && number==runNumber){probing=false;plan.wake()}
                if(number==runNumber && !busy){
                    if(manualQueued){manualQueued=false;run()}else schedule()
                }
            }
        }
    }
}

@Composable internal fun LastSync(last:Long,label:String="Last synced"){
    var now by remember(last){mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(last){
        while(isActive){
            now=System.currentTimeMillis()
            delay(DateUtils.MINUTE_IN_MILLIS - (now-last).coerceAtLeast(0L)%DateUtils.MINUTE_IN_MILLIS)
        }
    }
    val age=if(now-last<DateUtils.MINUTE_IN_MILLIS)"Just now"
        else DateUtils.getRelativeTimeSpanString(last,now,DateUtils.MINUTE_IN_MILLIS)
    Small("$label · $age")
}

@Composable private fun SyncStatus(status:String,failed:Boolean){
    if(!failed && status.substringBefore(" · ")=="Up to date"){
        Line{
            Icon(Icons.Default.CheckCircle,null,tint=voltageInk())
            Text("Up to date",color=voltageInk())
        }
        status.substringAfter(" · ","").takeIf{it.isNotBlank()}?.let{Small(it)}
    }else Text(status,color=if(failed)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}

@Composable private fun ConnectionField(label:String,value:String){
    Row(full,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Small(label,Modifier.weight(.32f))
        SelectionContainer(Modifier.weight(.68f)){Text(value,style=MaterialTheme.typography.bodyMedium)}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SyncSheet(h:Home,close:()->Unit){
    val sync=Synology
    var needsLan by remember{mutableStateOf(android.os.Build.VERSION.SDK_INT>=37 && h.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK")!=0)}
    val lan=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()){needsLan=!it}
    val d=sync.target
    var ip by remember{mutableStateOf("")}
    var port by remember{mutableStateOf("5001")}
    var user by remember{mutableStateOf("")}
    var folder by remember{mutableStateOf("/home/C2 Link")}
    var pin by remember{mutableStateOf("")}
    var password by remember{mutableStateOf("")}
    var otp by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf("")}
    var renew by remember{mutableStateOf(false)}
    var clean by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    var details by remember{mutableStateOf(!h.prefs.getBoolean("hideSyncDetails",true))}
    var menu by remember{mutableStateOf(false)}
    fun dismiss(){renew=false;password="";otp=""}
    SettingsPage(if(renew)"Sign in again" else "Recording sync",if(renew)::dismiss else close,actions={
        if(d!=null&&!renew)Box{
            IconButton({menu=true}){Icon(Icons.Default.MoreVert,"Sync options")}
            DropdownMenu(menu,{menu=false}){
                DropdownMenuItem(text={Text("Sign in again")},enabled=!sync.busy,onClick={menu=false;renew=true})
            }
        }
    }){
        Column(Modifier.widthIn(max=640.dp).fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(renew&&d!=null){
                Panel{
                    Text("${d.user} @ ${d.ip}:${d.port}")
                    OutlinedTextField(password,{password=it},full,label={Text("Password")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                    OutlinedTextField(otp,{otp=it},full,label={Text("New one-time code (optional)")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                    Button({sync.run(d,password,otp);dismiss()},full,enabled=!sync.busy&&password.isNotEmpty()){Text("Update credentials")}
                    TextButton(::dismiss,full){Text("Cancel")}
                }
                return@Column
            }
            Panel{
            Text("Synology File Station",style=MaterialTheme.typography.titleMedium)
            if(needsLan)TextButton({lan.launch("android.permission.ACCESS_LOCAL_NETWORK")}){Text("Allow local network access for LAN servers")}
            if(d==null)Text("Use a dedicated folder. Sync shares completed recordings, names and deletions. Back up first. Meter slots are never erased.")
            if(sync.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            SyncStatus(sync.status,sync.failed)
            if(d!=null){
                if(sync.last>0)LastSync(sync.last)
                HorizontalDivider()
                Row(full.heightIn(min=48.dp).toggleable(!details,role=Role.Switch,onValueChange={hide->
                    details=!hide
                    h.prefs.edit().putBoolean("hideSyncDetails",hide).apply()
                }),verticalAlignment=Alignment.CenterVertically){
                    Text("Hide connection details",Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                    Switch(!details,null)
                }
                if(details){
                    ConnectionField("Server","${d.ip}:${d.port}")
                    ConnectionField("Folder",d.folder)
                    ConnectionField("DSM account",d.user)
                    if(sync.last>0)ConnectionField("Last synced",java.text.DateFormat.getDateTimeInstance().format(java.util.Date(sync.last)))
                    if(sync.recent.isNotEmpty()){
                        Text("Recent syncs on this device",style=MaterialTheme.typography.titleSmall)
                        sync.recent.forEach{Small(it)}
                    }
                }
            }
            }
            if(d!=null)Panel{
                Row(full.toggleable(sync.automatic,role=Role.Switch,onValueChange=sync::auto),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Column(Modifier.weight(1f)){
                        Text("Automatic sync",style=MaterialTheme.typography.titleMedium)
                        Small("Sync completed recordings, names and deletions. Meter slots stay unchanged.")
                    }
                    Switch(sync.automatic,null)
                }
                Button({sync.run()},full,enabled=!sync.busy){
                    Icon(painterResource(R.drawable.sync_arrows),null,Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if(sync.failed)"Retry sync" else "Sync now")
                }
                OutlinedButton({clean=true},full,enabled=!sync.busy){
                    Icon(Icons.Default.Build,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Clean up NAS metadata")
                }
                TextButton({sync.off();renew=false},full,enabled=!sync.busy){Text("Turn off sync")}
            }else Panel{
                OutlinedTextField(ip,{ip=it},full,label={Text("DSM IPv4 address")},singleLine=true)
                OutlinedTextField(port,{port=it},full,label={Text("HTTPS port")},singleLine=true)
                OutlinedTextField(folder,{folder=it},full,label={Text("Existing folder")},singleLine=true)
                OutlinedTextField(user,{user=it},full,label={Text("DSM account")},singleLine=true)
                OutlinedTextField(password,{password=it},full,label={Text("Password")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                OutlinedTextField(otp,{otp=it},full,label={Text("One-time code (optional)")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                OutlinedTextField(pin,{pin=it},full,label={Text("SHA-256 (blank for system trust)")})
                TextButton({
                    val t=NasTarget(ip,port,user,folder,pin)
                    scope.launch{preview=try{withContext(Dispatchers.IO){retrieveCertificate(t.endpoint()).hash}}catch(e:Exception){"Cannot retrieve certificate."}}
                }){Text("Inspect certificate")}
                if(preview.isNotEmpty())SelectionContainer{Text("Verify independently before copying into SHA-256\n$preview")}
                Button({sync.run(NasTarget(ip,port,user,folder,pin),password,otp);password="";otp=""},enabled=!sync.busy){Text("Test and save account")}
            }

        }
    }
    if(clean)AlertDialog(onDismissRequest={clean=false},title={Text("Consolidate deletion history and remove obsolete titles?")},confirmButton={TextButton({clean=false;sync.run(cleanup=true)}){Text("Clean up")}},dismissButton={TextButton({clean=false}){Text("Cancel")}})
}
