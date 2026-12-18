package app.c2link.monitor

import android.content.Context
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
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
    var status by mutableStateOf("Sync off")
    var automatic by mutableStateOf(false)
        private set
    var last by mutableLongStateOf(0)
    private var visible=false
    private var next=0L
    fun start(c:Context){
        if(::context.isInitialized)return
        context=c.applicationContext
        prefs.getString("target",null)?.let{
            val j=JSONArray(it)
            target=NasTarget(j.getString(0),j.getString(1),j.getString(2),j.getString(3),j.getString(4))
            status="Ready"
        }
        last=prefs.getLong("last",0)
        automatic=prefs.getBoolean("auto",false)
        scope.launch{
            while(isActive){
                delay(3000)
                if(automatic && target!=null && !busy && (visible || Monitor.live?.running==true) && android.os.SystemClock.elapsedRealtime()>=next)run()
            }
        }
    }
    fun foreground(value:Boolean){visible=value}
    fun auto(value:Boolean){automatic=value;prefs.edit().putBoolean("auto",value).apply();next=0}
    fun off(){
        if(busy)return
        auto(false)
        prefs.edit().clear().apply()
        failed=false;target=null;status="Sync off";last=0
    }
    private fun store()=CsvStore(Exports.folder(context),labels){f->
        Monitor.live?.let{s-> f==s.archive.file || f.name==s.protectedRecording ||
            s.session.out!=null && s.session.file==f || s.record.out!=null && s.record.file==f}?:false
    }
    private var followUp=false
    fun synced(f:File):Boolean{
        val d=target?:return false
        val id=labels.getString("sync:"+f.name,null)?:return false
        val l=ledger(d)
        val stamp=f.revision()
        return f.isFile && labels.getString("stamp:sync:"+f.name,null)==stamp &&
            l.getString("stamp.$id",null)==stamp && l.contains("data.$id") && !l.contains("dirty.$id") && !l.contains("delete.$id")
    }
    fun renamed(f:File){
        val d=target?:return
        val id=labels.getString("sync:"+f.name,null)?:return
        RecordingSync(store(),ledger(d)).rename(id)
        if(busy)followUp=true
        next=android.os.SystemClock.elapsedRealtime()+3000
    }
    fun delete(f:File):Boolean{
        if(!deleteRecording(f))return false
        File(f.path+".joins").delete()
        return true
    }
    private fun deleteRecording(f:File):Boolean{
        if(busy)return false
        val d=target?:return f.delete()
        val id=labels.getString("sync:"+f.name,null)?:return f.delete()
        val l=ledger(d)
        if(labels.getString("stamp:sync:"+f.name,null)!=f.revision() || !l.contains("data.$id"))return f.delete()
        if(!l.edit().putBoolean("delete.$id",false).commit())return false
        if(!f.delete()){l.edit().remove("delete.$id").apply();return false}
        next=0
        return true
    }
    fun run(setup:NasTarget?=null,password:String="",otp:String="",cleanup:Boolean=false){
        if(busy)return
        val raw=setup?:target?:return
        failed=false;busy=true;status="Connecting…"
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){
                    val d=raw.validated()
                    val station=FileStation(d,NasHttps(d))
                    var report="Up to date"
                    try{
                        if(setup!=null){
                            if(password.isEmpty() || otp.isNotEmpty() && !otp.matches(Regex("[0-9]{6}")))throw NasError("Enter password and optional six-digit code.")
                            val did=station.open(password,otp,null,true){}
                            station.names()
                            val name="c2link-test-${UUID.randomUUID()}.txt"
                            val data=UUID.randomUUID().toString().toByteArray()
                            station.put(name,data)
                            try{if(!station.fetch(name).contentEquals(data))throw NasError("Test download mismatch.")}
                            finally{station.remove(name)}
                            val encrypted=Vault.seal(d.json(),password,did)
                            check(prefs.edit().putString("target",d.json()).putString("secret",encrypted).commit())
                            report="Connection verified. Choose Sync now to begin."
                        }else{
                            val saved=Vault.read(d.json(),prefs.getString("secret","")!!)
                            station.open(saved.getString(0),"",saved.getString(1).ifBlank{null},false){}
                            val local=store()
                            val sync=RecordingSync(local,ledger(d))
                            withContext(Dispatchers.Main){status="Syncing recordings…"}
                            station.exchange{folder->
                                var checked=0
                                sync.run(folder,deferCompaction=cleanup,progress={ id->
                                    if(id!=null)status="Checking recording "+(++checked)+"…"
                                })
                                report+=" · "+sync.uploads+" uploaded · "+sync.downloads+" downloaded"
                                if(cleanup)report=sync.cleanup(folder).summary()
                                if(local.skipped>0)report+=" · ${local.skipped} over 16 MiB kept local"
                            }
                        }
                        d to report
                    }finally{runCatching{station.close()}}
                }
                target=result.first;status=result.second
                if(setup==null){last=System.currentTimeMillis();prefs.edit().putLong("last",last).apply()}
            }catch(e:NasError){
                if(e.authFailure)auto(false)
                failed=true;status=e.detail
            }catch(e:java.security.GeneralSecurityException){
                auto(false);failed=true;status="Unlock the phone or turn off sync and sign in again."
            }catch(e:javax.net.ssl.SSLException){failed=true;status="Check the HTTPS certificate and SHA-256 fingerprint."}
            catch(e:java.io.IOException){failed=true;status="Could not complete transfer. Check the NAS connection and storage."}
            catch(e:Exception){failed=true;status="Could not verify recording or NAS response. Check files and retry."}
            finally{busy=false;next=android.os.SystemClock.elapsedRealtime()+if(followUp)3000 else if(visible)45000 else 120000;followUp=false}
        }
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
    var details by remember{mutableStateOf(false)}
    SettingsPage("Recording sync",close){
        Column(Modifier.widthIn(max=640.dp).fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Panel{
            Text("Synology File Station",style=MaterialTheme.typography.titleMedium)
            if(needsLan)TextButton({lan.launch("android.permission.ACCESS_LOCAL_NETWORK")}){Text("Allow local network access for LAN servers")}
            if(d==null)Text("Use a dedicated folder. Sync shares completed recordings, names and deletions. Back up first. Meter slots are never erased.")
            if(sync.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(sync.status,color=when{
                sync.failed->MaterialTheme.colorScheme.error
                sync.status.startsWith("Up to date")->voltageInk()
                else->MaterialTheme.colorScheme.primary
            })
            if(d!=null){
                if(sync.last>0)Small("Last synced · "+android.text.format.DateUtils.getRelativeTimeSpanString(sync.last))
                HorizontalDivider()
                TextButton({details=!details},full){Text(if(details)"Hide connection details" else "Connection details ⌄")}
                if(details)Text("${d.user} @ ${d.ip}:${d.port}\n${d.folder}")
            }
            }
            if(d!=null)Panel{
                SettingSwitch("Automatic sync",sync.automatic,change=sync::auto)
                Small("Sync completed recordings, names and deletions. Meter slots stay unchanged.")
                Button({sync.run()},full,enabled=!sync.busy){Text(if(sync.failed)"Retry sync" else "Sync now")}
                OutlinedButton({clean=true},full,enabled=!sync.busy){Text("Clean up NAS metadata")}
                TextButton({renew=!renew},enabled=!sync.busy){Text("Sign in again")}
                if(renew){
                    OutlinedTextField(password,{password=it},full,label={Text("Password")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                    OutlinedTextField(otp,{otp=it},full,label={Text("New one-time code (optional)")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                    Button({sync.run(d,password,otp);password="";otp="";renew=false},enabled=!sync.busy){Text("Update credentials")}
                }
                TextButton({sync.off();renew=false},enabled=!sync.busy){Text("Turn off sync")}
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
