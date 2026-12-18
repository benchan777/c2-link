package app.c2link.monitor

import android.content.Intent
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.text.style.TextAlign

private val metrics=listOf("Voltage","Current","Power","Energy","Charge","Multi-trace","Signal")
private val units=listOf("V","A","W","Wh","mAh","dBm")
private fun formatValue(x:Double,k:Int)=if(x.isFinite())Engine.fmt(listOf("%.4f","%.4f","%.3f","%.6f","%.3f","%.0f")[k],x)+" "+units[k] else "—"

@Composable internal fun Overview(h:Home,points:List<Engine.Point>,origin:Long,live:Boolean,controls:MonitorState?=null,usb:Boolean=false,settings:()->Unit={}){
 val colors=listOf(voltageInk(),currentInk(),outputInk(),energyInk(),chargeInk(),inputInk())
 var choice by rememberSaveable{mutableIntStateOf(if(live)h.prefs.getInt("previewMetric",2) else 2)}
 var range by rememberSaveable{mutableIntStateOf(if(live)h.prefs.getInt("previewRange",1) else 0)}
 var menu by remember{mutableStateOf(false)}
 var expanded by rememberSaveable{mutableStateOf(!live||h.prefs.getBoolean("liveChart",true))}
 if(live&&!expanded){
   Row(full.heightIn(min=48.dp).clickable{expanded=true;h.prefs.edit().putBoolean("liveChart",true).apply()},verticalAlignment=Alignment.CenterVertically){
      Text("Live graph",Modifier.weight(1f),color=MaterialTheme.colorScheme.primary)
      if(controls!=null)RecordingControl(h,controls,settings)
      Icon(Icons.Default.KeyboardArrowDown,"Toggle graph")
   }
   return
 }
 val multi=choice==5&&live
 val metric=if(choice==6)5 else choice
 var scale by rememberSaveable{mutableIntStateOf(0)}
 var large by rememberSaveable{mutableStateOf(false)}
 fun chooseWindow(n:Int){
   range=n
   if(live)h.prefs.edit().putInt("previewRange",n).apply()
 }
 val c=MaterialTheme.colorScheme
 Line{
  Box{
   TextButton({menu=true},contentPadding=PaddingValues(2.dp)){
    Text(metrics[choice]);Icon(Icons.Default.ArrowDropDown,null)
   }
   DropdownMenu(menu,{menu=false}){
    for(k in listOf(2,0,1,3,4,5,6))if(live||k<5)
     DropdownMenuItem(text={Text(metrics[k])},onClick={choice=k;menu=false;if(live)h.prefs.edit().putInt("previewMetric",k).apply()})
   }
  }
  Spacer(Modifier.weight(1f))
  if(live&&controls!=null){
   IconButton({h.routes.show("Reset session")},enabled=!controls.recording&&(controls.count>0||controls.failed)){
    Icon(Icons.Default.Refresh,if(controls.failed)"Retry save and reset" else "Save and reset session")
   }
  }
  if(live&&!multi){
   FilledTonalIconButton({large=!large},shape=androidx.compose.foundation.shape.RoundedCornerShape(14.dp)){
    Icon(painterResource(if(large)R.drawable.compact_plot else R.drawable.expand_plot),if(large)"Compact graph" else "Expand graph",Modifier.size(22.dp))
   }
  }
  if(live){
   if(controls!=null)SessionActions(h,controls,scale,multi,{scale=it},range,::chooseWindow,settings)
   IconButton({expanded=false;h.prefs.edit().putBoolean("liveChart",false).apply()}){Icon(Icons.Default.KeyboardArrowUp,"Toggle graph")}
  }
 }
 val windows=listOf(1,5,15,0).filter{live||it==0||it*60000L<(points.lastOrNull()?.t?:0L)}
 @Composable fun ranges(){
   Row(Modifier.background(c.surfaceContainerHigh,androidx.compose.foundation.shape.CircleShape),verticalAlignment=Alignment.CenterVertically){
    for(n in windows){
     Surface(selected=n==range,onClick={chooseWindow(n)},shape=androidx.compose.foundation.shape.CircleShape,color=if(range==n)c.primary else Color.Transparent){
      Box(Modifier.size(40.dp),contentAlignment=Alignment.Center){Text(if(n==0)"All" else "${n}m",style=MaterialTheme.typography.labelMedium)}
     }
    }
   }
 }
 BoxWithConstraints(full){
   if(maxWidth<scaled(345) && controls!=null){
      Column{RecordingControl(h,controls,settings);if(!multi)ranges()}
   }else Line{if(controls!=null)RecordingControl(h,controls,settings);Spacer(Modifier.weight(1f));if(!multi)ranges()}
 }
 if(live && range<0 && !multi)Small("${-range}s")
 if(live && points.isEmpty() && controls?.chip.isNullOrEmpty()){
    Column(full.heightIn(min=128.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
      if(usb){
        Text("KM003C connected via USB",style=MaterialTheme.typography.titleSmall)
        Small("Live monitoring requires a C2 Pro.")
        FilledTonalButton({h.routes.show("KM003C")}){Text("Import recordings")}
      }else Small("Waiting for live readings")
    }
    return
 }
 if(!expanded)return
 if(multi){LiveGraph(h);return}
 key(metric,range,large){
  val incoming by rememberUpdatedState(points)
  var held by remember{mutableStateOf<List<Engine.Point>?>(null)}
  val snapshot=held?:points
  val end=snapshot.lastOrNull()?.t?:0L
  val duration=if(range==0)max(1000L,end) else if(range<0)-range*1000L else range*60000L
  var selected by remember{mutableStateOf<Engine.Point?>(null)}
  var zoom by remember{mutableDoubleStateOf(1.0)}
  var anchor by remember{mutableStateOf<Long?>(null)}
  val span=duration/zoom
  val right=min(end,anchor?:end)
  val left=right-span
  val visible=remember(snapshot,left,span){snapshot.filter{it.t>=left&&it.t<=right&&it.v[metric].isFinite()}}
  val data by rememberUpdatedState(visible)
  val last by rememberUpdatedState(end)
  val currentDuration by rememberUpdatedState(duration)
  val widthMs by rememberUpdatedState(span)
  val tint=colors[metric]
  val labels=rememberTextMeasurer()
  val clock=remember{java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault())}
  if(!live)Text("●  "+metrics[metric]+" · "+formatValue(points.lastOrNull()?.v?.get(metric)?:Double.NaN,metric),style=MaterialTheme.typography.labelSmall,color=tint)
  if(metric==5&&visible.isEmpty())Small("Waiting for Bluetooth signal readings")
   val lo=visible.minOfOrNull{it.v[metric]}?:0.0
   val hi=visible.maxOfOrNull{it.v[metric]}?:0.0
   val detail=scale==2||scale==0&&(metric==5||metric==0&&lo>1)
   val pad=max(if(metric==5)1.0 else .0005,(hi-lo)*.06)
   val low=if(detail)lo-pad else min(0.0,lo)
   val high=if(detail)hi+pad else max(.001,hi)
   val step=10.0.pow(floor(log10((high-low)/4)))
   val tick=listOf(1.0,2.0,2.5,5.0,10.0).firstOrNull{it*step*4>=high-low}?.times(step)?:10*step
   val base=floor(low/tick)*tick
   val divisions=ceil((high-base)/tick).toInt().coerceIn(1,6)
  val density=LocalDensity.current
  val labelStyle=TextStyle(color=c.onSurface,fontSize=11.sp)
  val ticks=remember(base,tick,divisions){List(divisions+1){Engine.num(base+it*tick)}}
  val margin by rememberUpdatedState(remember(labels,ticks,labelStyle,density){
    ticks.maxOf{labels.measure(it,labelStyle,softWrap=false).size.width}+with(density){8.dp.toPx()}
  })
  var lastTap by remember{mutableLongStateOf(-1000L)}
  fun follow(){anchor=null;selected=null;zoom=1.0;held=null}
  Canvas(full.height(if(large)320.dp else if(LocalConfiguration.current.screenHeightDp<820)164.dp else 200.dp).pointerInput(metric,range){
   fun fraction(x:Float)=((x-margin)/max(1f,size.width-margin-6.dp.toPx())).coerceIn(0f,1f)
   awaitEachGesture{
    val down=awaitFirstDown()
    var drag=false
    var pinch=false
    do{
     val event=awaitPointerEvent()
     val p=event.changes.first()
     val d=p.position-down.position
     if(!drag&&event.changes.size==1&&abs(d.y)>max(abs(d.x),viewConfiguration.touchSlop))break
     if(event.changes.size>1){
      drag=true;pinch=true;selected=null;held=null
      val center=fraction(event.calculateCentroid().x)
      if(center.isFinite()){
       val fixed=(anchor?:last)-(1-center)*widthMs
       zoom=(zoom*event.calculateZoom()).coerceIn(1.0,currentDuration/1000.0)
       val w=currentDuration/zoom
       anchor=(fixed+(1-center)*w).toLong().coerceIn(min(last,w.toLong()),last)
      }
     }else if(!pinch&&(abs(d.x)>viewConfiguration.touchSlop||!p.pressed)){
      drag=true
      val target=(anchor?:last)-(1-fraction(p.position.x))*widthMs
      selected=data.minByOrNull{abs(it.t-target)}
      if(live&&held==null){// Preview compaction can change split flags in the original points.
       held=incoming.map{q->Engine.Point(q.t,q.v[0],q.v[1],q.v[2],q.v[3],q.v[4],q.split).also{it.v[5]=q.v[5]}}
       anchor=anchor?:last}
      if(!p.pressed&&abs(d.x)<viewConfiguration.touchSlop){
       if(p.uptimeMillis-lastTap<viewConfiguration.doubleTapTimeoutMillis){follow();lastTap=-1000L}
       else lastTap=p.uptimeMillis
      }
     }
     if(drag)event.changes.forEach{it.consume()}
    }while(event.changes.any{it.pressed})
   }
  }){
   val w=size.width-margin-6.dp.toPx()
   if(w<=0)return@Canvas
   val bottom=size.height-24.dp.toPx()
   val top=10.dp.toPx()
   fun x(p:Engine.Point)=margin+w*((p.t-left)/span).toFloat()
   fun y(v:Double)=bottom-(bottom-top)*((v-base)/(tick*divisions)).toFloat()
   fun label(s:String,xx:Float,yy:Float,align:Float){
    val layout=labels.measure(s,labelStyle,softWrap=false)
    drawText(layout,topLeft=Offset(max(0f,xx-layout.size.width*align),yy-layout.size.height/2))
   }
   for(i in 0..divisions){
    val v=base+i*tick
    drawLine(c.outline.copy(alpha=.54f),Offset(margin,y(v)),Offset(margin+w,y(v)),pathEffect=PathEffect.dashPathEffect(floatArrayOf(5f,7f)))
    label(ticks[i],margin-6.dp.toPx(),y(v),1f)
   }
   for(i in 0..2){
    val t=(left+span*i/2).toLong()
    label(if(origin>0)clock.format(java.util.Date(origin+t)) else Engine.duration(max(0L,t)),margin+w*i/2,bottom+14.dp.toPx(),i/2f)
   }
   val line=Path()
   val fill=Path()
   var start=0f
   var prev=0f
   for((i,p) in visible.withIndex()){
    val px=x(p);val py=y(p.v[metric])
    if(i==0||p.split){
     if(i>0){
      drawRect(c.error.copy(alpha=.12f),Offset(prev,top),Size(max(2.dp.toPx(),px-prev),bottom-top))
      if(px-prev>42.dp.toPx())label("Gap",(px+prev)/2,top+10.dp.toPx(),.5f)
      fill.lineTo(prev,bottom);fill.lineTo(start,bottom);fill.close()}
     start=px;line.moveTo(px,py);fill.moveTo(px,bottom)
    }else line.lineTo(px,py)
    fill.lineTo(px,py);prev=px
   }
   if(visible.isNotEmpty()){
    fill.lineTo(prev,bottom);fill.lineTo(start,bottom);fill.close()
    drawPath(fill,Brush.verticalGradient(listOf(tint.copy(alpha=.24f),Color.Transparent),top,bottom))
    drawPath(line,tint,style=Stroke(1.6.dp.toPx()))
    val p=selected?:visible.last()
    if(selected!=null)drawLine(tint,Offset(x(p),top),Offset(x(p),bottom))
    drawCircle(tint,3.dp.toPx(),Offset(x(p),y(p.v[metric])))
   }
  }
  if(anchor!=null||selected!=null||zoom!=1.0)Line{
   Small(selected?.let{Engine.duration(it.t)+" · "+formatValue(it.v[metric],metric)}?:"Pinch to zoom · drag to inspect",Modifier.weight(1f))
   TextButton({follow()}){Text(if(live)"Latest" else "Fit")}
  }
 }
}

@Composable internal fun RowScope.cell(label:String,value:String,tint:Color=MaterialTheme.colorScheme.onSurface){
 Column(Modifier.weight(1f)){
  Small(label)
  Reading(value,full,MaterialTheme.typography.labelLarge,tint,TextAlign.Start)
 }
}

@Composable internal fun Summary(points:List<Engine.Point>,count:Long,active:Long,peak:Double,live:Boolean,interruptions:Long=0,linkGap:Long=0,prefs:android.content.SharedPreferences?=null,extra:@Composable ()->Unit={}){
 var open by rememberSaveable{mutableStateOf(prefs?.getBoolean("showSummary",true)?:true)}
 var sampling by rememberSaveable{mutableStateOf(prefs?.getBoolean("showSampling",false)?:false)}
 val last=points.lastOrNull()
 val elapsed=last?.t?:0L
 val wh=last?.v?.get(3)?:0.0
 val mah=last?.v?.get(4)?:0.0
 Line{
  Text("Session summary",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
  IconButton({open=!open;prefs?.edit()?.putBoolean("showSummary",open)?.apply()}){Icon(if(open)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,"Toggle summary")}
 }
 if(!open)return
 val recent=mutableListOf<Engine.Point>()
 for(i in points.indices.reversed()){
  val p=points[i]
  if(elapsed-p.t>5000)break
  recent.add(p)
  if(p.split)break
 }
 if(live)Panel(MaterialTheme.colorScheme.surfaceContainerHigh){
  Text("Live · 5 s average",style=MaterialTheme.typography.labelLarge)
  Line{for(k in listOf(2,0,1))cell(metrics[k],formatValue(recent.map{it.v[k]}.average(),k),listOf(voltageInk(),currentInk(),outputInk())[k])}
 }
 Panel(MaterialTheme.colorScheme.surfaceContainerHigh){
  Text("Session totals",style=MaterialTheme.typography.labelLarge)
  Line{
   cell("Energy",formatValue(wh,3),energyInk())
   cell("Average power",if(active>0)formatValue(wh*3600000/active,2) else "—",outputInk())
   cell("Peak power",if(count>0)formatValue(peak,2) else "—",outputInk())
  }
  HorizontalDivider()
  Line{
   cell("Active",Engine.duration(active));cell("Elapsed",Engine.duration(elapsed))
   cell("Coverage",if(elapsed>0)Engine.fmt("%.1f%%",100.0*active/elapsed) else "—")
  }
  if(interruptions>0)Text("Bluetooth interruptions · $interruptions · "+Engine.duration(linkGap),color=currentInk(),style=MaterialTheme.typography.labelLarge)
  if(elapsed>active)Small("Excluded time · "+Engine.fmt("%.3f s",(elapsed-active)/1000.0))
 }
 TextButton({sampling=!sampling;prefs?.edit()?.putBoolean("showSampling",sampling)?.apply()}){Text("Sampling");Icon(if(sampling)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)}
 if(sampling){
  Line{cell("Charge",formatValue(mah,4),chargeInk());cell("Samples",count.toString())}
  if(elapsed>0)Small(Engine.fmt("%.2f SPS overall",(count-1)*1000.0/elapsed))
  extra()
 }
}
