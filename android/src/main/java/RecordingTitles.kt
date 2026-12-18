package app.c2link.monitor

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

// Use extrema from saved samples, independently of preview, zoom and counter mode.
internal fun sessionTitle(low:Double,high:Double,km:Boolean=false):String {
    if(!low.isFinite() || !high.isFinite())return if(km)"Recording" else "C2 Pro session"
    val magnitude=maxOf(abs(low),abs(high))
    if(magnitude==0.0)return "Idle session"
    val digits=if(magnitude<10)2 else 0
    val watts=BigDecimal.valueOf(magnitude).setScale(digits,RoundingMode.HALF_UP).toPlainString()
    return watts+if(high>0)" W charging session" else " W session"
}

internal fun defaultTitle(h:Home,file:File,low:Double,high:Double):String {
    if(file.isKm)return "KM003C · "+sessionTitle(low,high,true)
    val kind=h.prefs.capture(file)?.kind ?: h.prefs.localKind(file)
    return when {
        kind=="Merged" -> "Merged · C2 Pro"
        kind=="USB" -> "C2 Pro storage · USB"
        file.name.startsWith("C2-Import-") -> "Imported CSV"
        file.name.startsWith("C2-Sync-") || Review.name(file)!="Recording" -> sessionTitle(low,high)
        else -> Review.name(file)
    }
}

internal fun recordingTitle(h:Home,file:File,fallback:String)=
    h.prefs.getString("label:"+file.name,null)?.trim().orEmpty().ifEmpty{fallback}

internal fun saveRecordingLabel(h:Home,file:File,draft:String,fallback:String?) {
    val label=draft.trim().takeUnless{it.isEmpty() || it==fallback}
    h.prefs.edit().putString("label:"+file.name,label).apply()
    Synology.renamed(file)
}
