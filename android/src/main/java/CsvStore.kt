package app.c2link.monitor

import android.content.SharedPreferences
import java.io.File
import java.util.UUID
import java.security.MessageDigest
import kotlin.math.roundToLong
import kotlinx.coroutines.*

internal data class Packet(val usb:Boolean,val time:Long,val csv:ByteArray)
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
        val key=validate(p.csv,p.usb)
        require(!p.usb || key==id)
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
    fun locked(id:String)=busy(file(id))
    var skipped=0
    fun index():Set<String>{
        skipped=0
        files.clear()
        val protected=AutomaticCsv(dir).protectedName()
        val snapshots=dir.listFiles()?.filter{it.extension=="csv" && it.name!=protected && it.length()>Engine.HEADER.length+2}?:error("Cannot read history")
        val available=runBlocking(Dispatchers.Main.immediate){snapshots.filterNot(busy)}
        for(f in available) {
            if(f.length()>MAX_SYNC_BYTES){skipped++;continue}
            val key="sync:"+f.name
            val stamp=stamp(f)
            var id=prefs.getString(key,null)
            if(id==null || prefs.getString("stamp:$key",null)!=stamp){
                val usb=prefs.contains("meter:"+f.name) || prefs.getBoolean("usb:$key",false)
                if(usb && f.length()>MAX_SYNC_BYTES)throw NasError("USB recording exceeds 16 MiB.")
                id=if(usb)CsvWire.validate(f.readBytes(),true)!! else UUID.randomUUID().toString()
                check(prefs.edit().putString(key,id).putString("stamp:$key",stamp).putBoolean("usb:$key",usb)
                    .putLong("time:$key",f.lastModified()).commit())
            }
            if(prefs.getBoolean("usb:$key",false) && prefs.getString("usbMatch:$id",null)!=f.name)
                prefs.edit().putString("usbMatch:$id",f.name).apply()
            files.putIfAbsent(id,f)
        }
        return files.keys.toSet()
    }
    fun encode(id:String,f:File):ByteArray {
        val key="sync:"+f.name
        return CsvWire.encode(id,Packet(prefs.getBoolean("usb:$key",false),prefs.getLong("time:$key",0),f.readBytes()))
    }
    fun install(id:String,tmp:File,p:Packet){
        val f=file(id)
        if(p.time>0)check(tmp.setLastModified(p.time))
        val key="sync:"+f.name
        check(prefs.edit().putString(key,id).putBoolean("usb:$key",p.usb).putLong("time:$key",p.time)
            .putString("stamp:$key",stamp(tmp)).commit())
        check(!f.exists() && tmp.renameTo(f))
        if(p.usb)prefs.edit().putString("usbMatch:$id",f.name).apply()
        files[id]=f
    }
    fun recordingName(id:String)=prefs.getString("label:"+file(id).name,"").orEmpty()
    fun setTitle(id:String,name:String){prefs.edit().putString("label:"+file(id).name,name.ifEmpty{null}).apply()}
}
