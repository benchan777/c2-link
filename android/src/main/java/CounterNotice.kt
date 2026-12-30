package app.c2link.monitor

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONArray

internal enum class CounterLevel(val label:String){
    Tracked("Counter recovery applied"),
    Review("Review counter change"),
    Missing("Counter sample unavailable")
}
internal data class CounterNotice(val level:CounterLevel,val index:Int)

internal fun counterNotice(events:Set<Int>,uncertain:Set<Int>,size:Int,conversion:(Int)->Boolean):CounterNotice?{
    val indices=(events+uncertain).sorted()
    if(indices.isEmpty())return null
    val valid=indices.filter{it in 1 until size}
    val review=valid.firstOrNull{it in uncertain || conversion(it)}
    if(valid.size!=indices.size)return CounterNotice(CounterLevel.Missing,review?:valid.firstOrNull()?:-1)
    return if(review!=null)CounterNotice(CounterLevel.Review,review) else CounterNotice(CounterLevel.Tracked,valid.first())
}

@Composable internal fun CounterLevel.ink()=when(this){
    CounterLevel.Tracked->voltageInk()
    CounterLevel.Review->currentInk()
    CounterLevel.Missing->MaterialTheme.colorScheme.error
}

// Use the stored events. Small differences between meter and projected totals are normal.
private data class NoticeResult(val notice:CounterNotice?)
private val notices=android.util.LruCache<String,NoticeResult>(256)
internal fun readCounterNotice(file:File):CounterNotice?{
    val key=file.path+":"+file.revision()+listOf("events","uncertain","Original.csv").joinToString(":"){File(file.kmFolder,it).revision()}
    notices.get(key)?.let{return it.notice}
    return analyzeNotice(file).also{notices.put(key,NoticeResult(it))}
}

private fun analyzeNotice(file:File):CounterNotice?{
    fun marks(key:String):Set<Int>{
        val a=JSONArray(File(file.kmFolder,key).readText())
        return (0 until a.length()).map{a.getInt(it)}.toSet()
    }
    val events=marks("events")
    val uncertain=marks("uncertain")
    if(events.isEmpty() && uncertain.isEmpty())return null
    val rows=File(file.kmFolder,"Original.csv").readLines().drop(1)
    return counterNotice(events,uncertain,rows.size){i->
        val before=rows[i-1].split(',')
        val after=rows[i].split(',')
        possibleConversion(before[4].toDouble()-after[4].toDouble(),(before[5].toDouble()-after[5].toDouble())*1000)
    }
}

@Composable internal fun CounterWarning(h:Home,file:File,revision:Any,processed:Double?=null){
    val notice by produceState<CounterNotice?>(null,file,revision){
        value=null
        value=withContext(Dispatchers.IO){
            try{readCounterNotice(file)}catch(e:Exception){if(e is CancellationException)throw e else null}
        }
    }
    val event=notice?:return
    if(processed!=null){
        val meter by produceState<Double?>(null,file,revision){
            value=withContext(Dispatchers.IO){
                processedWh(File(file.kmFolder,"Original.csv"))
            }
        }
        Column(Modifier.fillMaxWidth().padding(vertical=6.dp)){
            Text(event.level.label,color=event.level.ink(),style=MaterialTheme.typography.titleSmall)
            Small("Last meter reading · "+(meter?.let{Engine.fmt("%.6f Wh",it)}?:"Unavailable"))
            Small(Engine.fmt("Processed · %.6f Wh",processed))
            TextButton({h.routes.graph(file,event.index.takeIf{it>=0})}){
                Text(if(event.index>=0)"Inspect sample "+(event.index+1) else "Open graph")
            }
        }
        return
    }
    var details by remember(file,event){mutableStateOf(false)}
    if(details)AlertDialog(onDismissRequest={details=false},
        title={Text(event.level.label)},
        text={Text(when(event.level){
            CounterLevel.Tracked -> "The meter counter changed. C2 Link tracks the accumulated total across interruptions."
            CounterLevel.Review -> "The meter counter changed unexpectedly. Compare the original and processed readings before relying on the total."
            CounterLevel.Missing -> "Some counter events have no matching sample. Check the available readings in the graph."
        })},
        confirmButton={TextButton({details=false;h.routes.graph(file,event.index.takeIf{it>=0})}){
            Text(if(event.index>=0)"Review sample "+(event.index+1) else "Open graph")
        }},
        dismissButton={TextButton({details=false}){Text("Close")}})
    IconButton(onClick={details=true},modifier=Modifier.size(32.dp)){
        Icon(Icons.Default.Warning,event.level.label+" · Open counter event",Modifier.size(17.dp),
            tint=if(event.level==CounterLevel.Missing)MaterialTheme.colorScheme.error else currentInk())
    }
}
