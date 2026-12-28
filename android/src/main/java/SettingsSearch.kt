package app.c2link.monitor

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight

internal val settingsIndex=linkedMapOf(
 "Background recording" to "screen lock disconnect save service",
 "Recording activity" to "idle detection threshold power watts timeout start confirmation buffers before after discard short sessions advanced manual pause csv export",
 "Recording sync" to "synology nas file station automatic sync now backup deletions history",
 "Appearance" to "theme mode system dark light wallpaper colors neutral white ivory high contrast original",
 "Storage" to "preview cache clear local recordings csv files space usage",
 "Connection" to "bluetooth ble auto connect reconnect disconnect notification keep screen awake",
 "Device" to "bluetooth ble alientek c2 pro sampling sample rate sps signal forget meter",
 "Alerts" to "battery low high power current threshold watts amps limits notifications",
 "Battery settings" to "permissions background exemption optimization",
 "USB meters" to "hardware alientek c2 pro power z km003c import slots diagnostics",
 "Diagnostics" to "bluetooth ble log reports warnings errors experimental slot retrieval",
 "About" to "version c2 link"
)
internal fun settingsMatches(query:String,title:String):Boolean {
 val text=title+" "+settingsIndex[title].orEmpty()
 return query.trim().split(Regex("\\s+")).all{text.contains(it,true)}
}
internal val SearchQuery=compositionLocalOf{""}
@Composable internal fun settingLabel(label:String):AnnotatedString{
 val terms=SearchQuery.current.trim().split(" ").filter{it.isNotBlank()}
 val color=MaterialTheme.colorScheme.primary
 return buildAnnotatedString{
    append(label)
    for(term in terms){
        val start=label.indexOf(term,ignoreCase=true)
        if(start>=0)addStyle(SpanStyle(color=color,fontWeight=FontWeight.Bold),start,start+term.length)
    }
 }
}
