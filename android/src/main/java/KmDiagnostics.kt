package app.c2link.monitor

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.compose.runtime.*
import androidx.compose.material3.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

// Read the immutable C2KM1 payload. Never change the projection or its event list.
internal class KmDiagnostics private constructor(private val data:ByteBuffer,val count:Int){
    private fun field(i:Int,k:Int)=data.getInt(54+16*i+4*k).toDouble()
    fun volts(i:Int)=field(i,0)/1e6
    fun counter(i:Int,k:Int)=if(k==3)field(i,3)/1e6 else field(i,2)/1e3
    private fun watts(i:Int)=abs(volts(i)*field(i,1)/1e6)
    val sampleWh:Double
    init {
        var sum=0.0
        var previous=watts(0)
        for(i in 1 until count){
            val next=watts(i)
            sum+=previous+next
            previous=next
        }
        sampleWh=sum*(data.get(23).toInt() and 255)/7200
    }

    // A20 pattern. A 2^32 nWh step leaves a small increment consistent with
    // the independent charge counter at the new voltage. Diagnostic only.
    fun rollover(i:Int):Boolean {
        if(i !in 1 until count)return false
        val before=field(i-1,3)
        val after=field(i,3)
        val v=volts(i)
        val dq=field(i,2)-field(i-1,2)
        val residual=after-before+4294967.296
        return before>0 && after<0 && v>=3 && volts(i-1)-v>=3 &&
            dq in 0.0..200.0 && residual in -2.0..1000.0 && abs(residual-dq*v)<=15
    }
    companion object {
        fun read(dir:File?,size:Int):KmDiagnostics? {
            if(dir==null || size !in 2..65535)return null
            val file=File(dir,"wire")
            if(file.length()!=54L+16L*size)return null
            val bytes=try{file.readBytes()}catch(_:java.io.IOException){return null}
            if(bytes.size!=54+16*size || bytes.decodeToString(0,6)!="C2KM1\n" || bytes[23].toInt()==0)return null
            val data=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if((data.getShort(24).toInt() and 65535)!=size)return null
            return KmDiagnostics(data,size)
        }
    }
}

@Composable internal fun EnergyComparison(processed:Double,sampled:Double){
    Text("Full session · processed and sampled energy",style=MaterialTheme.typography.titleSmall)
    Text(Engine.fmt("Processed meter · %.6f Wh",processed))
    Text(Engine.fmt("Integrated samples · %.6f Wh",sampled))
    Text(Engine.fmt("Processed minus samples · %+.6f Wh",processed-sampled))
    Small("The sample estimate averages adjacent power magnitudes over each recorded interval. It excludes the starting counter reading and leaves saved totals unchanged.")
}

@Composable internal fun AdvancedEnergy(file:File,count:Int,processed:Double){
    val sampled by produceState<Double?>(null,file,count){
        value=withContext(Dispatchers.IO){KmDiagnostics.read(file.kmFolder,count)?.sampleWh}
    }
    sampled?.let{EnergyComparison(processed,it)}
}
