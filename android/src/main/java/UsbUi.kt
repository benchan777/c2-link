package app.c2link.monitor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun usbStatus(count:Int?)=when(count){
    null->"Connected"
    1->"Connected · 1 recording"
    else->"Connected · $count recordings"
}

@Composable internal fun UsbRows(h:Home,m:KmModel,settings:Boolean=false,close:()->Unit={}){
    for(km in listOf(false,true)){
        val connected=if(km)m.devices.isNotEmpty() else m.c2.isNotEmpty()
        if(!settings&&!connected)continue
        val name=if(km)"POWER-Z KM003C" else "Alientek C2 Pro"
        val count=if(km)m.catalog.count{it.n>0}.takeIf{m.catalogKnown&&m.devices.size==1} else m.c2Count
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(vertical=8.dp)){
            Text(name,style=MaterialTheme.typography.titleSmall)
            Small(if(connected)usbStatus(count) else "Disconnected")
            Row{
                TextButton({close();h.routes.show(if(km)"KM003C" else "C2 slots")}){Text("Import recordings")}
                if(settings)TextButton({h.routes.show(if(km)"KM diagnostics" else "C2 diagnostics")}){Text("Diagnostics")}
            }
        }
    }
}

@Composable internal fun UsbMenu(h:Home,m:KmModel){
    var open by remember{mutableStateOf(false)}
    Box{
        val label=when{m.devices.isEmpty()->"C2 Pro";m.c2.isEmpty()->"KM003C";else->"C2 + KM"}
        Text("$label · USB ▾",Modifier.clickable{open=true}.padding(vertical=3.dp),style=MaterialTheme.typography.labelSmall,color=voltageInk(),maxLines=1)
        DropdownMenu(open,{open=false}){
            Column(Modifier.width(270.dp).padding(horizontal=16.dp)){
                Text("USB meters",style=MaterialTheme.typography.titleMedium)
                UsbRows(h,m){open=false}
            }
        }
    }
}

@Composable internal fun UsbHeader(name:String,connected:Boolean,status:String,empty:Boolean,actions:@Composable ()->Unit){
    Surface(Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainerHigh){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Text(name+" · "+if(connected)"USB connected" else "Disconnected",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,
                color=if(connected)voltageInk() else MaterialTheme.colorScheme.onSurface)
            Column{actions()}
            }
            if(empty)Text("No recordings stored on this meter.")
            Box(Modifier.fillMaxWidth().heightIn(min=42.dp)){if(status.isNotBlank())Small(status)}
        }
    }
}
