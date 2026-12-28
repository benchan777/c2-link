package app.c2link.monitor

import android.content.SharedPreferences
import java.io.File
import java.util.UUID
import java.security.MessageDigest
import kotlin.math.roundToLong
import kotlinx.coroutines.*

internal data class Packet(val usb:Boolean,val time:Long,val csv:ByteArray){
    val captureId by lazy { CsvWire.validate(csv,usb) }
    fun extension(id:String)=if(usb && captureId!=id)".rusb" else ".bin"
}
// Generation zero keeps the original content ID. Verify restored IDs from
// the content and their four-digit generation, independently of local state.
internal object UsbIdentity {
    fun restored(base:String,generation:Int):String{
        require(generation in 1..65535)
        val hex=generation.toString(16).padStart(4,'0')+"C2Restore1 $base $generation".toByteArray().digest().take(28)
        return "${hex.take(8)}-${hex.substring(8,12)}-${hex.substring(12,16)}-${hex.substring(16,20)}-${hex.substring(20)}"
    }
    fun matches(base:String,id:String):Boolean{
        if(id==base)return true
        val n=id.take(4).toIntOrNull(16)?:return false
        return n>0 && restored(base,n)==id
    }
}

internal object CsvWire {
    fun validate(csv:ByteArray,usb:Boolean):String? {
        require(csv.size<=MAX_SYNC_BYTES)
        val hash=MessageDigest.getInstance("SHA-256")
        hash.update("C2USB1\n".toByteArray())
        var last=-1L
        csv.inputStream().bufferedReader().use { input->
            require(input.readLine()?.removePrefix("\uFEFF")==Engine.HEADER.trim())
            while(true){
                val line=input.readLine()?:break
                require(line.length<512)
                val fields=line.split(',')
                require(fields.size==7)
                val t=fields[6].toLong()
                require(t>=0 && t>=last)
                last=t
                for(i in 0..5){
                    val v=fields[i].toDouble()
                    require(v.isFinite())
                    if(usb && i<2){
                        require(kotlin.math.abs(v)<1000)
                        hash.update("${(v*1e9).roundToLong()},".toByteArray())
                    }
                }
                if(usb)hash.update("$t\n".toByteArray())
            }
        }
        require(last>=0)
        if(!usb)return null
        val h=hash.digest().hex()
        return listOf(h.take(8),h.substring(8,12),h.substring(12,16),h.substring(16,20),h.substring(20,32)).joinToString("-")
    }
    fun encode(id:String,p:Packet):ByteArray {
        val key=p.captureId
        require(!p.usb || UsbIdentity.matches(key!!,id))
        val header=if(p.usb)"C2LINK1 usb 0\n" else "C2LINK1 capture ${p.time}\n"
        return (header.toByteArray()+p.csv).also{require(it.size<=MAX_SYNC_BYTES)}
    }
    fun decode(id:String,bytes:ByteArray):Packet {
        val n=bytes.indexOf(10)
        require(n in 1..63 && bytes.size<=MAX_SYNC_BYTES)
        val fields=bytes.decodeToString(0,n).split(' ')
        val p=Packet(fields[1]=="usb",fields[2].toLong(),bytes.copyOfRange(n+1,bytes.size))
        require(p.time>=0 && encode(id,p).contentEquals(bytes))
        return p
    }
    fun equivalent(id:String,a:ByteArray,b:ByteArray)=a.contentEquals(b) || decode(id,a).usb && decode(id,b).usb
}

internal class CsvStore(val dir:File,val prefs:SharedPreferences,private val busy:(File)->Boolean) {
    private val files=mutableMapOf<String,File>()
    fun stamp(f:File)="${f.length()}-${f.lastModified()}"
    fun file(id:String)=files[id]?:File(dir,"C2-Sync-$id.csv")
    private val protectedIds=mutableSetOf<String>()
    fun locked(id:String)=id in protectedIds || busy(file(id))
    var skipped=0
    fun index():Set<String>{
        skipped=0
        files.clear()
        val protected=AutomaticCsv(dir).protectedName()
        val snapshots=dir.listFiles()?.filter{it.extension=="csv"}?:error("Cannot read history")
        val excluded=runBlocking(Dispatchers.Main.immediate){snapshots.filter{it.name==protected || busy(it)}.toSet()}
        protectedIds.clear()
        excluded.mapNotNullTo(protectedIds){prefs.getString("sync:"+it.name,null)}
        val available=snapshots.filter{it !in excluded && it.length()>Engine.HEADER.length+2}
        for(f in available) {
            if(f.length()>MAX_SYNC_BYTES){skipped++;continue}
            val key="sync:"+f.name
            val stamp=stamp(f)
            var id=prefs.getString(key,null)
            if(id==null || prefs.getString("stamp:$key",null)!=stamp){
                val usb=prefs.contains("meter:"+f.name) || prefs.getBoolean("usb:$key",false)
                if(usb && f.length()>MAX_SYNC_BYTES)throw NasError("USB recording exceeds 16 MiB.")
                val base=if(f.isKm)KmStore.id(KmStore.packet(f)) else if(usb)CsvWire.validate(f.readBytes(),true) else null
                id=if(base==null)UUID.randomUUID().toString() else id?.takeIf{UsbIdentity.matches(base,it)}?:base
                check(prefs.edit().putString(key,id).putString("stamp:$key",stamp).putBoolean("usb:$key",usb)
                    .putLong("time:$key",f.lastModified()).commit())
            }
            if(prefs.getBoolean("usb:$key",false) && prefs.getString("usbMatch:$id",null)!=f.name)
                prefs.edit().putString("usbMatch:$id",f.name).apply()
            if(files.putIfAbsent(id,f)!=null){protectedIds.add(id);skipped++}
        }
        return files.keys.toSet()
    }
    fun freshImport(id:String):Boolean {
        val f=files[id]?:return false
        val key="sync:"+f.name
        return prefs.getString("imported:$key",null)==stamp(f) &&
            prefs.getString(key,null)==id && (f.isKm || prefs.getBoolean("usb:$key",false))
    }
    fun bindImport(id:String,next:String){
        val f=files.getValue(id)
        val key="sync:"+f.name
        check(freshImport(id) && (next==id || next !in files))
        check(prefs.edit().putString(key,next).remove("imported:$key").commit())
        files.remove(id)
        files[next]=f
    }
    // Validate the packet identity and select the matching wire format in one pass.
    private fun kmExtension(id:String,bytes:ByteArray):String {
        val base=KmStore.id(bytes)
        require(UsbIdentity.matches(base,id))
        return if(base==id) ".km" else ".rkm"
    }
    fun encode(id:String,f:File):Pair<ByteArray,String> {
        val key="sync:"+f.name
        if(f.isKm){
            val bytes=KmStore.packet(f)
            return bytes to kmExtension(id,bytes)
        }
        val packet=Packet(prefs.getBoolean("usb:$key",false),prefs.getLong("time:$key",0),f.readBytes())
        return CsvWire.encode(id,packet) to packet.extension(id)
    }
    fun install(id:String,tmp:File,p:Packet){
        val f=file(id)
        if(p.time>0)check(tmp.setLastModified(p.time))
        val key="sync:"+f.name
        check(prefs.edit().putString(key,id).putBoolean("usb:$key",p.usb).putLong("time:$key",p.time)
            .putString("stamp:$key",stamp(tmp)).commit())
        check(!f.exists() && tmp.renameTo(f))
        if(p.usb){
            val base=p.captureId!!
            prefs.edit().putString("usbMatch:$base",f.name).apply()
        }
        files[id]=f
    }
    fun installKm(id:String,name:String,bytes:ByteArray,allowed:()->Boolean){
        require(name.endsWith(kmExtension(id,bytes)))
        val data=KmStore.restore(bytes)
        files[id]=KmStore.install(dir,prefs,data,id,allowed=allowed)
    }
    fun recordingName(id:String)=prefs.getString("label:"+file(id).name,"").orEmpty()
    fun setTitle(id:String,name:String){prefs.edit().putString("label:"+file(id).name,name.ifEmpty{null}).apply()}
}

// Optional, immutable metadata. Keep the C2LINK1 packet and USB content ID unchanged.
internal data class CaptureOrigin(val start:Long,val kind:String,val estimated:Boolean){
    fun bytes()="C2Origin1 $start $kind ${if(estimated)1 else 0}".toByteArray()
    companion object{
        fun decode(bytes:ByteArray):CaptureOrigin{
            require(bytes.size<=48)
            val fields=bytes.decodeToString().split(' ')
            require(fields.size==4 && fields[2] in setOf("USB","BLE","CSV","Merged","KM003C"))
            val info=CaptureOrigin(fields[1].toLong(),fields[2],fields[3]=="1")
            require(info.start in 1..253402300799999L && info.bytes().contentEquals(bytes))
            return info
        }
    }
}

internal fun SharedPreferences.capture(f:File):CaptureOrigin?{
    val key="sync:"+f.name
    val id=getString(key,null)?:return null
    val value=getString("origin:$id",null)?:return null
    if(getString("stamp:$key",null)!="${f.length()}-${f.lastModified()}")return null
    return CaptureOrigin.decode(value.toByteArray())
}

internal fun SharedPreferences.localKind(f:File):String=when{
    f.isKm->"KM003C"
    contains("meter:"+f.name)||getBoolean("usb:sync:"+f.name,false)->"USB"
    f.name.startsWith("C2-Import-")->"CSV"
    f.name.startsWith("C2-Merged-")->"Merged"
    f.name.startsWith("C2-Sync-")->"Unknown"
    else->"BLE"
}

internal fun SharedPreferences.recorded(f:File)=capture(f)?.start ?: if(f.isKm)f.lastModified() else Review.start(f).time
