package app.c2link.monitor

import android.content.SharedPreferences
import java.io.File
import java.io.IOException

internal object ImportLibrary {
    @JvmStatic fun fingerprint(file:File):String{
        require(file.canQueueRecording())
        return file.readBytes().digest()
    }
    // Compare all seven fields. Matching measured channels alone cannot establish
    // equivalence of derived totals. Stream external CSVs, which can exceed 16 MiB.
    fun equivalent(a:File,b:File):Boolean {
        a.bufferedReader().use { left -> b.bufferedReader().use { right ->
            if(left.readLine()?.removePrefix("\uFEFF")!=right.readLine()?.removePrefix("\uFEFF"))return false
            var any=false
            while(true){
                val x=left.readLine()
                val y=right.readLine()
                if(x==null || y==null)return any && x==y
                any=true
                if(x==y)continue
                val l=x.split(',');val r=y.split(',')
                if(l.size!=7 || r.size!=7 || l[6].toLongOrNull()==null || l[6].toLongOrNull()!=r[6].toLongOrNull())return false
                for(i in 0..5){
                    val v=l[i].toDoubleOrNull()?:return false
                    if(!v.isFinite() || v!=r[i].toDoubleOrNull())return false
                }
            }
        }}
    }

    @JvmStatic fun find(tmp:File,p:SharedPreferences,base:String?,hint:String?):File?{
        val dir=tmp.parentFile!!
        val recovery=AutomaticCsv(dir).protectedName()
        val files=dir.listFiles()?:throw IOException("Cannot check local recordings")
        var match:File?=null
        for(f in files.sortedByDescending{it.name==hint}){
            if(f.extension!="csv" || f.name==recovery || f.isKm || f==tmp)continue
            val service=Monitor.live
            if(service!=null && (f==service.archive.file || f.name==service.protectedRecording ||
                    service.record.out!=null && f==service.record.file || service.session.out!=null && f==service.session.file))continue
            val key="sync:"+f.name
            val usb=p.getBoolean("usb:$key",false)||p.contains("meter:"+f.name)
            val id=p.getString(key,null)
            val known=base!=null && id!=null && UsbIdentity.matches(base,id)
            if(base!=null && !known && !usb && !f.name.startsWith("C2-Import-") && f.name!=hint)continue
            val revision=f.revision()
            if(base!=null && usb && !known && id!=null && p.getString("stamp:$key",null)==revision && f.name!=hint)continue
            val same=try{equivalent(tmp,f)}catch(e:IOException){if(known)throw e else false}
            if(revision!=f.revision())throw IOException("Recording changed during import")
            if(same){
                if(base==null)return f
                if(match==null || known)match=f
            }else if(known || base!=null && usb && f.canQueueRecording() && runCatching{CsvWire.validate(f.readBytes(),true)}.getOrNull()==base){
                throw IOException("Matching samples differ. Export CSV to compare before importing.")
            }
        }
        return match
    }
}
