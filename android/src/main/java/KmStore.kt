package app.c2link.monitor

import android.content.SharedPreferences
import java.io.File
import java.util.UUID
import org.json.JSONObject

internal val File.kmFolder get()=File(path+".km")
internal val File.isKm get()=name.startsWith("C2-Sync-") && File(kmFolder,"wire").isFile

internal val File.jsonOnly get()=isKm && File(kmFolder,"untimed").exists()

internal object KmStore {
    fun id(bytes:ByteArray):String {
        require(bytes.size>=70 && bytes.decodeToString(0,6)=="C2KM1\n")
        val count=(bytes[24].toInt() and 255)+256*(bytes[25].toInt() and 255)
        require(bytes.size==54+16*count)
        val h=bytes.digest()
        return "${h.take(8)}-${h.substring(8,12)}-${h.substring(12,16)}-${h.substring(16,20)}-${h.substring(20,32)}"
    }
    fun packet(f:File):ByteArray{
        val b=File(f.kmFolder,"wire").readBytes()
        val base=id(b)
        val name=f.name.removePrefix("C2-Sync-").removeSuffix(".csv")
        require((name=="$base-import" || UsbIdentity.matches(base,name)) && File(f.kmFolder,"csv.sha").readText()==f.readBytes().digest())
        return b
    }
    fun restore(bytes:ByteArray,legacy:Boolean=false):JSONObject{
        val result=KmBridge.restore(bytes,legacy)
        require(result.isNotEmpty())
        return JSONObject(result.decodeToString())
    }
    private fun unpack(hex:String):ByteArray{
        require(hex.length in 140..2200000 && hex.length%2==0)
        return ByteArray(hex.length/2){i->(hex[i*2].digitToInt(16)*16+hex[i*2+1].digitToInt(16)).toByte()}
    }
    fun file(dir:File,data:JSONObject)=File(dir,"C2-Sync-"+id(unpack(data.getString("wire")))+".csv")

    // Finish the immutable companion first. The CSV rename publishes the row.
    @Synchronized fun install(dir:File,prefs:SharedPreferences,data:JSONObject,expected:String?=null,
                              date:Long=0,hardware:Boolean=false,allowed:()->Boolean={true}):File {
        val wire=unpack(data.getString("wire"))
        val base=id(wire)
        val id=expected?:base
        require(UsbIdentity.matches(base,id))
        val key=data.getString("key")
        if(hardware){
            val existing=prefs.getString("km.entry:$key",null)?.let{File(dir,it)}
            if(existing!=null && existing.isFile && existing.isKm && packet(existing).contentEquals(wire))return existing
        }
        // A local import must never occupy a tombstoned UUID's download path.
        val f=File(dir,if(hardware)"C2-Sync-$base-import.csv" else "C2-Sync-$id.csv")
        val name=String(wire,6,16,Charsets.UTF_8).substringBefore('\u0000')
        val temp=File(dir,".km-"+UUID.randomUUID())
        val pending=File.createTempFile("km-",".part",dir)
        try{
            check(temp.mkdir())
            File(temp,"wire").writeBytes(wire)
            if(wire[23].toInt()==0)File(temp,"untimed").createNewFile()
            File(temp,"KM003C.json").writeText(data.getString("signed"))
            File(temp,"Original.csv").writeText(data.getString("original"))
            for(k in listOf("events","uncertain"))File(temp,k).writeText(data.getJSONArray(k).toString())
            val csv=data.getString("csv").toByteArray()
            File(temp,"csv.sha").writeText(csv.digest())
            pending.writeBytes(csv)
            if(date>0)pending.setLastModified(date)
            check(allowed())
            if(f.exists())require(f.isKm && packet(f).contentEquals(wire))
            else {
                if(f.kmFolder.exists())check(f.kmFolder.deleteRecursively())
                check(temp.renameTo(f.kmFolder))
                check(pending.renameTo(f))
            }
            val pref="sync:"+f.name
            check(prefs.edit().putString("imported:$pref",if(hardware)f.revision() else null).putString(pref,id).putString("stamp:$pref",f.revision())
                .putBoolean("usb:$pref",false).putString("km.name:"+f.name,name)
                .putString("km.entry:$key",f.name).commit())
            return f
        }finally{temp.deleteRecursively();pending.delete()}
    }
}
