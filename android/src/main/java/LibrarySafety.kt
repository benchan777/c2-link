package app.c2link.monitor

import androidx.compose.runtime.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import kotlinx.coroutines.*

internal const val UNKNOWN_DATE="Date unavailable"
internal fun recordingDate(time:Long,format:java.text.DateFormat,prefix:String="") =
    if(time in 1L..253402300799999L)prefix+format.format(java.util.Date(time)) else UNKNOWN_DATE

internal fun File.canQueueRecording()=isFile && canRead() && length() in (Engine.HEADER.length+3L)..MAX_SYNC_BYTES.toLong()

// Follow neither a substituted symlink nor a different file at the confirmed path.
private fun File.identity():String?=try{
    val a=Files.readAttributes(toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
    if(!a.isRegularFile)null else "${a.fileKey()}:${a.size()}:${a.lastModifiedTime()}"
}catch(_:IOException){null}catch(_:SecurityException){null}

private suspend fun digest(file:File):ByteArray?=withContext(Dispatchers.IO){
    try{
        val hash=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->
            val buffer=ByteArray(65536)
            while(true){
                ensureActive()
                val n=input.read(buffer)
                if(n<0)break
                hash.update(buffer,0,n)
            }
        }
        hash.digest()
    }catch(_:IOException){null}catch(_:SecurityException){null}
}

internal class DeleteRequest(val file:File){
    private val identity=file.identity()
    private val account=Synology.target
    private var original:ByteArray?=null
    suspend fun capture(){
        if(identity!=null)original=digest(file)
    }
    fun blocked(h:Home):String?=when{
        account!=Synology.target->"Sync account changed. Reopen the confirmation."
        Synology.busy->"Wait for synchronization to finish."
        h.isOpen(file)->"Finish the active recording first."
        AutomaticCsv(file.parentFile!!).protectedName()==file.name->"This recording is protected for recovery."
        !file.exists()->"File no longer exists."
        identity==null || !file.canRead() || original==null->"File unavailable. Check storage and permissions."
        file.identity()!=identity->"Recording changed. Review it before deleting."
        else->null
    }
    suspend fun validate(h:Home):String?{
        blocked(h)?.let{return it}
        val current=digest(file)?:return "File could not be read. Nothing removed."
        return if(!current.contentEquals(original))"Recording changed. Review it before deleting." else blocked(h)
    }
}

// Prepare checksums off the UI thread. The list stays fixed through confirmation and Undo.
@Composable internal fun rememberRemoval(files:List<File>):List<DeleteRequest>?{
    val requests=remember(files){files.map{DeleteRequest(it)}}
    var ready by remember(requests){mutableStateOf(false)}
    LaunchedEffect(requests){
        for(request in requests)request.capture()
        ready=true
    }
    return if(ready)requests else null
}

internal suspend fun removeConfirmed(h:Home,requests:List<DeleteRequest>):String?{
    for(r in requests)r.validate(h)?.let{return r.file.name+" · "+it}
    // Keep the last revision check and the existing sync ledger update on the same handler.
    val errors=mutableListOf<String>()
    for(r in requests){
        val f=r.file
        val reason=r.blocked(h)?:Synology.removeRecording(f)
        if(reason!=null){errors+=f.name+" · "+reason;continue}
        val edit=h.prefs.edit()
        listOf("label:","note:","star:","meter:").forEach{edit.remove(it+f.name)}
        edit.apply()
    }
    return if(errors.isEmpty())null else "${errors.size} skipped. "+errors.take(3).joinToString("\n")
}
