package app.c2link.monitor

import android.content.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

private val zeroCounts=Regex("""(?<![\d.])0 (?:failed|checksum failures|link errors|errors|excluded intervals|link losses|retries)\b""")
internal fun eventLevel(line:String):Int{
    val text=line.lowercase().replace(zeroCounts,"")
    return when{
        listOf("failed","error","timeout","timed out","unavailable","checksum failure","mismatch","could not").any{text.contains(it)}->2
        listOf("retry","retries","link losses","disconnect","cancel","excluded","slow","warning","interrupted","dropped").any{text.contains(it)}->1
        else->0
    }
}

@Composable internal fun DiagnosticLog(h:Home,report:String,busy:Boolean=false,clear:()->Unit){
    var frozen by remember{mutableStateOf<String?>(null)}
    var filter by remember{mutableIntStateOf(0)}
    var wrap by remember{mutableStateOf(true)}
    val snapshot=frozen?:report
    val lines=remember(snapshot,filter){
        if(filter==0)snapshot else snapshot.lineSequence().filter{eventLevel(it)==filter}.joinToString("\n")
    }
    Column(Modifier.fillMaxWidth()){
        Row(Modifier.horizontalScroll(rememberScrollState())){
            listOf("All","Warnings","Errors").forEachIndexed{i,label->
                FilterChip(filter==i,{filter=i},{Text(label)},Modifier.padding(end=6.dp))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
            TextButton({frozen=if(frozen==null)report else null}){Text(if(frozen==null)"Freeze view" else "Resume")}
            TextButton({wrap=!wrap}){Text(if(wrap)"Wrap lines ✓" else "Wrap lines")}
            TextButton({clear();frozen=null},enabled=!busy){Text("Clear log")}
        }
        Row(Modifier.horizontalScroll(rememberScrollState())){
            val ready=!busy&&snapshot.isNotBlank()
            TextButton({h.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("C2 Link",snapshot))},enabled=ready){Text("Copy report")}
            TextButton({h.saveReport(snapshot)},enabled=ready){Text("Save report")}
            TextButton({h.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,snapshot),"Share diagnostics"))},enabled=ready){Text("Share")}
        }
        if(filter!=0)Small("Copy, save and share include the full report.")
        Text(lines.ifBlank{if(snapshot.isBlank())"No events yet." else "No matching events."},
            modifier=if(wrap)Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState()),
            style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace,softWrap=wrap)
    }
}
