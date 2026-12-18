package app.c2link.monitor

import java.io.*
import java.math.BigDecimal

internal fun File.revision()="${length()}-${lastModified()}"
internal data class Part(val file:File,val start:Long,val stamp:String=file.revision())
internal data class MergePlan(val parts:List<Part>,val bytes:ByteArray,val joins:List<Int>,val end:Long,
    val elapsed:Long,val rows:Int,val wh:BigDecimal,val ah:BigDecimal,val hashes:List<String>,val compact:Boolean)

internal object Merge {
    private fun read(part:Part):ByteArray {
        val f=part.file
        require(f.isFile && f.length() in 1..MAX_SYNC_BYTES.toLong() && part.stamp==f.revision()){"Source changed or exceeds 16 MiB."}
        return f.readBytes().also{require(part.stamp==f.revision()){"Recording changed. Reopen Merge."}}
    }
    fun prepare(input:List<Part>,compact:Boolean):MergePlan {
        val parts=input.sortedBy{it.start}
        require(parts.size>=2 && parts.distinctBy{it.file}.size==parts.size){"Select distinct recordings."}
        val output=ByteArrayOutputStream()
        output.write(Engine.HEADER.toByteArray())
        var elapsed=0L
        var end=0L
        var rows=0
        var count=0
        var wh=BigDecimal.ZERO
        var ah=BigDecimal.ZERO
        var previous=emptyList<Double>()
        val joins=mutableListOf<Int>()
        val hashes=mutableListOf<String>()
        parts.forEachIndexed{index,part->
            require(part.start in 0..100000000000000L && (index==0 || part.start>parts[index-1].start && part.start>=end)){"Recordings overlap. Check start times."}
            val bytes=read(part)
            hashes+=bytes.digest()
            val meta=File(part.file.path+".joins")
            val boundaries=HashSet<Int>()
            var wallSpan=0L
            if(meta.isFile){
                DataInputStream(meta.inputStream().buffered()).use{
                    require(it.readUTF()==hashes.last()){"Merged source has changed."}
                    wallSpan=it.readLong()
                    repeat(it.readInt().also{n->require(n in 0..100000)}){_->boundaries.add(it.readInt())}
                }
            }
            val shared=index>0 && part.start==end
            if(index>0 && !compact)elapsed+=part.start-end
            var first=-1L
            var last=0L
            var prevWh=BigDecimal.ZERO
            var prevAh=BigDecimal.ZERO
            var n=0
            bytes.inputStream().bufferedReader().use{reader->
                require(reader.readLine()?.removePrefix("\uFEFF")==Engine.HEADER.trim()){"Expected a seven-column C2 CSV."}
                while(true){
                    val line=reader.readLine()?:break
                    if(Thread.interrupted())throw InterruptedIOException()
                    require(++count<=100000){"Select at most 100,000 samples."}
                    val c=line.split(',')
                    require(line.length<512 && c.size==7){"Incomplete CSV row."}
                    val t=c[6].toLong()
                    val v=c.take(6).map{it.toDouble()}
                    require(t in last..100000000000000L && v.all{k->k.isFinite() && kotlin.math.abs(k)<=1e14}){"Invalid measurement or timestamp."}
                    val w=c[4].toBigDecimal()
                    val a=c[5].toBigDecimal()
                    require(w.scale() in -14..30 && a.scale() in -14..30)
                    if(n==0){
                        first=t
                        if(shared)require(previous.take(4)==v.take(4)){"Shared endpoint readings differ."}
                        else if(index>0)joins+=rows
                    }else{
                        val dt=t-last
                        elapsed+=dt
                        require(dt!=0L || w.compareTo(prevWh)==0 && a.compareTo(prevAh)==0){"Counter changed at the same timestamp."}
                        if(dt !in 1..1500 || n in boundaries)joins+=rows
                        else{
                            require((w>=prevWh || previous[2]<0 || v[2]<0) && (a>=prevAh || previous[1]<0 || v[1]<0)){"Unexpected counter reset."}
                            wh+=w-prevWh
                            ah+=a-prevAh
                        }
                    }
                    n++;previous=v;last=t;prevWh=w;prevAh=a
                    if(n==1 && shared)continue
                    val row=c.take(4).joinToString(",")+",${wh.toPlainString()},${ah.toPlainString()},$elapsed\r\n"
                    require(row.length<512 && output.size()+row.length+64<=MAX_SYNC_BYTES && elapsed<=100000000000000L){"Merged CSV exceeds supported limits."}
                    output.write(row.toByteArray());rows++
                }
            }
            require(n>0 && (!shared || n>1)){"A source has no unique samples."}
            end=part.start+maxOf(wallSpan,last-first)
        }
        return MergePlan(parts,output.toByteArray(),joins,end,elapsed,rows,wh,ah,hashes,compact)
    }
    @Synchronized fun save(plan:MergePlan):File{
        plan.parts.forEachIndexed{i,p->require(read(p).digest()==plan.hashes[i]){"A recording changed. Reopen Merge."}}
        CsvWire.validate(plan.bytes,false)
        val dir=plan.parts.first().file.parentFile!!
        val date=java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS",java.util.Locale.US).format(java.util.Date(plan.parts.first().start))
        val buffer=ByteArrayOutputStream()
        DataOutputStream(buffer).use{out->
            out.writeUTF(plan.bytes.digest());out.writeLong(plan.end-plan.parts.first().start)
            out.writeInt(plan.joins.size);plan.joins.forEach(out::writeInt)
            plan.parts.forEachIndexed{i,p->out.writeUTF(p.file.name);out.writeLong(p.start);out.writeUTF(plan.hashes[i])}
        }
        // The sidecar includes ordered source names, times, hashes and join boundaries.
        val joins=buffer.toByteArray()
        val operation=(("C2Merge1|"+plan.compact+"|").toByteArray()+joins).digest()
        val suffix="-$operation.csv"
        // The local date in the filename can change when travelling.
        val prior=dir.listFiles()?.firstOrNull{it.name.startsWith("C2-Merged-")&&it.name.endsWith(suffix)}
        if(prior!=null){
            val index=File(prior.path+".joins")
            require(prior.length()==plan.bytes.size.toLong() && prior.readBytes().contentEquals(plan.bytes)
                && index.length()==joins.size.toLong() && index.readBytes().contentEquals(joins)){
                "A previous merge was modified. Check the existing recording."
            }
            return prior
        }
        val file=File(dir,"C2-Merged-$date$suffix")
        check(!file.exists()){"Could not verify the previous merge."}
        val tmp=File.createTempFile("merge-",".part",dir)
        val map=File(file.path+".joins")
        try{
            tmp.outputStream().use{it.write(plan.bytes);it.fd.sync()}
            check(tmp.readBytes().contentEquals(plan.bytes))
            map.outputStream().use{it.write(joins);it.fd.sync()}
            check(map.readBytes().contentEquals(joins))
            check(tmp.renameTo(file))
            return file
        }finally{
            tmp.delete()
            if(!file.exists())map.delete()
        }
    }
}
