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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.*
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

internal fun tooltipLeft(width:Int,box:Int,cursor:Int,gap:Int):Int{
 val right=cursor+gap
 val left=cursor-gap-box
 return (if(right+box<=width||left<0&&cursor<=width/2)right else left).coerceIn(0,max(0,width-box))
}

private val metrics=listOf("Voltage","Current","Power","Energy","Charge","Multi-trace","Signal")
private val units=listOf("V","A","W","Wh","mAh","dBm")
private fun formatValue(x:Double,k:Int)=if(x==0.0)"0 "+units[k] else if(x.isFinite())Engine.fmt(listOf("%.4f","%.4f","%.3f","%.6f","%.3f","%.0f")[k],x)+" "+units[k] else "—"

@Composable internal fun Overview(h:Home,points:List<Engine.Point>,origin:Long,live:Boolean,controls:MonitorState?=null,usb:Boolean=false,growing:Boolean=false,settings:()->Unit={}){
 val follows=live||growing
 var fit by remember{mutableStateOf<LongRange?>(null)}
 var shade by remember{mutableStateOf(h.prefs.getBoolean("shadeIdle",false))}
 val threshold=h.prefs.getString("Threshold","0.1")?.replace(',','.')?.toDoubleOrNull()?:0.1
 val active=remember(points,threshold,live,growing){
    if(follows)null else activityWindow(points,threshold)
 }
 val colors=listOf(voltageInk(),currentInk(),outputInk(),energyInk(),chargeInk(),inputInk())
 var choice by rememberSaveable{mutableIntStateOf(if(live)h.prefs.getInt("previewMetric",2) else 2)}
 var rangeVersion by remember{mutableIntStateOf(0)}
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
 var scale by rememberSaveable{mutableIntStateOf(if(live)h.prefs.getInt("monitorScale",0) else 0)}
 var large by rememberSaveable{mutableStateOf(live&&h.prefs.getBoolean("monitorLarge",false))}
 fun chooseWindow(n:Int){
   fit=null;range=n;rangeVersion++
   if(live)h.prefs.edit().putInt("previewRange",n).remove("monitorZoom").apply()
 }
 val c=MaterialTheme.colorScheme
 val windows=listOf(1,5,15,0).filter{live||it==0||it*60000L<(points.lastOrNull()?.t?:0L)}
 @Composable fun ranges(){
   Row(Modifier.border(1.dp,c.outline,androidx.compose.foundation.shape.CircleShape).padding(2.dp),verticalAlignment=Alignment.CenterVertically){
    for(n in windows){
     Surface(selected=fit==null&&n==range,onClick={chooseWindow(n)},shape=androidx.compose.foundation.shape.CircleShape,color=if(fit==null&&range==n)c.primary else Color.Transparent){
      Box(Modifier.size(40.dp),contentAlignment=Alignment.Center){Text(if(n==0)"All" else "${n}m",style=MaterialTheme.typography.labelMedium)}
     }
    }
   }
 }
 val inlineRanges=LocalConfiguration.current.screenWidthDp>=380 && LocalDensity.current.fontScale<=1.15f
 val recording=if(live)h.accepted()?.file else null
 @Composable fun graphAction(){
    if(recording!=null)IconButton({h.routes.graph(recording)}){Icon(painterResource(R.drawable.settings_auto_record),"Open recording graph")}
 }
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
  if(inlineRanges && !multi)ranges()
  if(live)IconButton({expanded=false;h.prefs.edit().putBoolean("liveChart",false).apply()}){Icon(Icons.Default.KeyboardArrowUp,"Toggle graph")}
 }
 if(!inlineRanges&&!multi)ranges()
 if(live)Line{
  Box(Modifier.weight(1f)){if(controls!=null)RecordingControl(h,controls,settings)}
  if(controls!=null){
   graphAction()
   IconButton({h.routes.show("Reset session")},enabled=!controls.recording&&(controls.count>0||controls.failed)){
    Icon(Icons.Default.Refresh,if(controls.failed)"Retry save and reset" else "Save and reset session")
   }
  }
  if(!multi){
   IconButton({large=!large;h.prefs.edit().putBoolean("monitorLarge",large).apply()}){
    Icon(painterResource(if(large)R.drawable.compact_plot else R.drawable.expand_plot),if(large)"Compact graph" else "Expand graph",Modifier.size(22.dp))
   }
  }
  if(controls!=null)SessionActions(h,controls,scale,multi,{scale=it;h.prefs.edit().putInt("monitorScale",it).apply()},range,::chooseWindow,settings)
 }
 if(live && range<0 && !multi)Small("${-range}s")
 if(live && points.isEmpty() && controls?.chip.isNullOrEmpty()){
    Column(full.heightIn(min=128.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
      if(usb){
        Text("USB meter connected",style=MaterialTheme.typography.titleSmall)
        Small("Live monitoring requires a C2 Pro.")
        FilledTonalButton({h.routes.show("USB recordings")}){Text("Import recordings")}
      }else Small("Waiting for live readings")
    }
    return
 }
 if(!expanded)return
 if(multi){LiveGraph(h);return}
 key(metric,range,large,rangeVersion){
  val incoming by rememberUpdatedState(points)
  var held by remember{mutableStateOf<List<Engine.Point>?>(null)}
  val snapshot=held?:points
  val end=snapshot.lastOrNull()?.t?:0L
  val duration=if(range==0)max(1000L,end) else if(range<0)-range*1000L else range*60000L
  var selected by remember{mutableStateOf<Engine.Point?>(null)}
  var inGap by remember{mutableStateOf(false)}
  var zoom by remember{mutableDoubleStateOf(if(live)h.prefs.getFloat("monitorZoom",1f).toDouble().coerceAtLeast(1.0) else 1.0)}
  var anchor by remember{mutableStateOf<Long?>(null)}
  LaunchedEffect(fit){
    fit?.let{window->
        zoom=max(1.0,duration.toDouble()/max(1000L,window.last-window.first))
        anchor=window.last
    }
  }
  val span=max(1000.0,duration/zoom)
  val right=min(end,anchor?:end)
  val left=right-span
  val visible=remember(snapshot,left,span){visibleSamples(snapshot,left,right.toDouble(),metric)}
  val data by rememberUpdatedState(visible)
  val last by rememberUpdatedState(end)
  val currentDuration by rememberUpdatedState(duration)
  val widthMs by rememberUpdatedState(span)
  val tint=colors[metric]
  val labels=rememberTextMeasurer()
  val clock=remember{java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault())}
  val name=if(metric==5)"Signal" else metrics[metric]
  if(!live)Text("●  "+(if(growing)"Latest " else "Final ")+name.lowercase()+" · "+formatValue(points.lastOrNull()?.v?.get(metric)?:Double.NaN,metric),style=MaterialTheme.typography.labelSmall,color=tint)
  if(metric==5&&visible.isEmpty())Small("Waiting for Bluetooth signal readings")
   val lo=visible.minOfOrNull{it.v[metric]}?:0.0
   val hi=visible.maxOfOrNull{it.v[metric]}?:0.0
   val detail=scale==2||scale==0&&(metric==5||metric==0&&lo>1)
   val pad=max(if(metric==5)1.0 else .0005,(hi-lo)*.06)
   val low=if(detail)lo-pad else min(0.0,lo)
   val high=if(detail)hi+pad else previewHigh(live,metric,scale,hi)
   val step=10.0.pow(floor(log10((high-low)/4)))
   val tick=listOf(1.0,2.0,2.5,5.0,10.0).firstOrNull{it*step*4>=high-low}?.times(step)?:10*step
   val base=floor(low/tick)*tick
   val divisions=ceil((high-base)/tick).toInt().coerceIn(1,6)
  val density=LocalDensity.current
  val labelStyle=TextStyle(color=c.onSurface,fontSize=11.sp)
  val ticks=remember(metric,base,tick,divisions){
    List(divisions+1){axisTick(metric,base+it*tick,max(abs(base),abs(base+divisions*tick)))}
  }
  val margin by rememberUpdatedState(remember(labels,ticks,labelStyle,density){
    ticks.maxOf{labels.measure(it,labelStyle,softWrap=false).size.width}+with(density){8.dp.toPx()}
  })
  var lastTap by remember{mutableLongStateOf(-1000L)}
  fun follow(){fit=null;inGap=false;anchor=null;selected=null;zoom=1.0;held=null;if(live)h.prefs.edit().remove("monitorZoom").apply()}
  val config=LocalConfiguration.current
  val normal=monitorPlotHeight(config.screenHeightDp,h.prefs.getBoolean("showDetails",false),
    h.prefs.getBoolean("showSummary",true),h.prefs.getBoolean("showSampling",false),h.prefs.getBoolean("showElectrical",false))
  if(visible.isEmpty()&&snapshot.isNotEmpty()){
    TextButton({if(metric==5){choice=2;if(live)h.prefs.edit().putInt("previewMetric",2).apply()};follow();chooseWindow(0)}){
      Text(if(metric==5)"Signal unavailable · Show power" else "No samples in range · Show all")
    }
  }
  val darkGrid=LocalDark.current
  var fingerY by remember{mutableFloatStateOf(0f)}
  Box(full.height(if(large)(config.screenHeightDp/2).coerceIn(200,540).dp else if(!live)200.dp else normal.dp)){
  Canvas(Modifier.matchParentSize().semantics{contentDescription="Inspect "+name.lowercase()+" graph"}.pointerInput(metric,range){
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
      drag=true;pinch=true;inGap=false;selected=null;held=null
      val center=fraction(event.calculateCentroid().x)
      if(center.isFinite()){
       val previous=fraction(event.calculateCentroid(useCurrent=false).x).takeIf{it.isFinite()}?:center
       val fixed=(anchor?:last)-(1-previous)*widthMs
       zoom=(zoom*event.calculateZoom()).coerceIn(1.0,currentDuration/1000.0)
       val w=currentDuration/zoom
       anchor=(fixed+(1-center)*w).toLong().coerceIn(min(last,w.toLong()),last)
      }
     }else if(!pinch&&(abs(d.x)>viewConfiguration.touchSlop||!p.pressed)){
      drag=true
      val target=(anchor?:last)-(1-fraction(p.position.x))*widthMs
      fingerY=p.position.y
      inGap=data.indices.any{i->i>0 && data[i].split && target>data[i-1].t && target<data[i].t}
      selected=if(inGap)null else data.minByOrNull{abs(it.t-target)}
      if(follows&&held==null){// Preview compaction can change split flags in the original points.
       held=incoming.map{q->Engine.Point(q.t,q.v[0],q.v[1],q.v[2],q.v[3],q.v[4],q.split).also{it.v[5]=q.v[5]}}
       anchor=anchor?:last}
      if(!p.pressed&&abs(d.x)<viewConfiguration.touchSlop){
       if(p.uptimeMillis-lastTap<viewConfiguration.doubleTapTimeoutMillis){follow();if(!follows&&range!=0)chooseWindow(0);lastTap=-1000L}
       else lastTap=p.uptimeMillis
      }
     }
     if(drag)event.changes.forEach{it.consume()}
    }while(event.changes.any{it.pressed})
    if(live&&pinch)h.prefs.edit().putFloat("monitorZoom",zoom.toFloat()).apply()
   }
  }){
   val w=size.width-margin-6.dp.toPx()
   if(w<=0)return@Canvas
   val bottom=size.height-24.dp.toPx()
   val top=10.dp.toPx()
   if(shade && active!=null){
      val a=((active.first-left)/span).toFloat().coerceIn(0f,1f)
      val b=((active.last-left)/span).toFloat().coerceIn(0f,1f)
      val dim=c.onSurface.copy(alpha=.09f)
      drawRect(dim,Offset(margin,top),Size(w*a,bottom-top))
      drawRect(dim,Offset(margin+w*b,top),Size(w*(1-b),bottom-top))
   }
   fun x(p:Engine.Point)=margin+w*((p.t-left)/span).toFloat()
   fun y(v:Double)=bottom-(bottom-top)*((v-base)/(tick*divisions)).toFloat()
   fun label(s:String,xx:Float,yy:Float,align:Float){
    val layout=labels.measure(s,labelStyle,softWrap=false)
    drawText(layout,topLeft=Offset(max(0f,xx-layout.size.width*align),yy-layout.size.height/2))
   }
   for(i in 0..divisions){
    val v=base+i*tick
    drawLine(if(darkGrid)graphGrid else c.outline.copy(alpha=.54f),Offset(margin,y(v)),Offset(margin+w,y(v)),pathEffect=gridDash(density.density))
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
    drawPath(fill,Brush.verticalGradient(listOf(tint.copy(alpha=.28f),tint.copy(alpha=.045f)),top,bottom))
    drawPath(line,tint,style=Stroke(1.6.dp.toPx()))
    val p=selected?:visible.last()
    if(selected!=null){
     drawLine(c.onSurface.copy(alpha=.9f),Offset(x(p),top),Offset(x(p),bottom),1.5.dp.toPx())
     drawCircle(c.surface,5.dp.toPx(),Offset(x(p),y(p.v[metric])))
    }
    drawCircle(tint,3.dp.toPx(),Offset(x(p),y(p.v[metric])))
   }
  }
  if(inGap)Text("No sample in gap",Modifier.align(Alignment.TopCenter)
    .background(c.surface,androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(6.dp),
    style=MaterialTheme.typography.labelMedium,color=c.onSurface)
  selected?.let{point->
   val fraction=((point.t-left)/span).toFloat().coerceIn(0f,1f)
   val shape=androidx.compose.foundation.shape.RoundedCornerShape(9.dp)
   Column(Modifier.layout{measurable,constraints->
    val box=measurable.measure(constraints.copy(minWidth=0,maxWidth=(constraints.maxWidth*.65f).toInt()))
    val width=constraints.maxWidth
    val cursor=margin+(width-margin-6.dp.toPx())*fraction
    val gap=12.dp.roundToPx()
    val x=tooltipLeft(width,box.width,cursor.roundToInt(),gap)
    val y=(fingerY.roundToInt()-box.height-32.dp.roundToPx()).coerceIn(0,max(0,constraints.maxHeight-box.height-24.dp.roundToPx()))
    layout(width,constraints.maxHeight){box.place(x,y)}
   }.background(c.surface.copy(alpha=.96f),shape).border(1.dp,c.outlineVariant,shape).padding(horizontal=9.dp,vertical=5.dp)){
     Text("Elapsed · "+Engine.duration(point.t)+Engine.fmt(".%03d",point.t%1000),style=MaterialTheme.typography.labelSmall)
     Text(name+" · "+formatValue(point.v[metric],metric),style=MaterialTheme.typography.labelMedium,color=tint)
   }
  }
  }
  if(!follows && end>1000){
    Row(full,verticalAlignment=Alignment.CenterVertically){
      TextButton({chooseWindow(0);fit=active},enabled=active!=null){Text("Fit Active")}
      Spacer(Modifier.weight(1f))
      Row(Modifier.clickable{shade=!shade;h.prefs.edit().putBoolean("shadeIdle",shade).apply()}.heightIn(min=48.dp),
          verticalAlignment=Alignment.CenterVertically){
        Checkbox(shade,null)
        Text("Shade idle",style=MaterialTheme.typography.labelMedium)
      }
    }
    if(span<end){
      val overviewPower=outputInk()
      val peak=remember(snapshot){snapshot.maxOfOrNull{abs(it.v[2])}?.coerceAtLeast(.001)?:1.0}
      Canvas(full.height(44.dp).semantics{contentDescription="Move visible recording range"}.pointerInput(end,span){
        awaitEachGesture{
          val down=awaitFirstDown()
          fun move(x:Float){
            selected=null;inGap=false
            anchor=(end*x/max(1,size.width)+span/2).toLong().coerceIn(span.toLong(),end)
          }
          move(down.position.x)
          do{
            val changes=awaitPointerEvent().changes
            changes.firstOrNull()?.let{move(it.position.x);it.consume()}
          }while(changes.any{it.pressed})
        }
      }){
        val w=size.width
        fun pos(p:Engine.Point)=Offset(w*(p.t.toDouble()/end).toFloat(),size.height*(1-abs(p.v[2]/peak).toFloat()))
        for(i in 1 until snapshot.size)if(!snapshot[i].split)drawLine(overviewPower,pos(snapshot[i-1]),pos(snapshot[i]),1.dp.toPx())
        val start=Offset(w*(left/end).toFloat(),0f)
        val box=Size(w*(span/end).toFloat(),size.height)
        drawRect(c.primary.copy(alpha=.16f),start,box)
        drawRect(c.primary,start,box,style=Stroke(1.dp.toPx()))
      }
    }
  }
  val inspecting=inGap||anchor!=null||selected!=null||zoom!=1.0
  Row(full.heightIn(min=if(!follows&&!inspecting)22.dp else 48.dp),verticalAlignment=Alignment.CenterVertically){
   Small(if(inGap||selected!=null)"Drag to inspect" else "Pinch to zoom · drag to inspect",Modifier.weight(1f))
   if(inspecting)TextButton({follow();if(!follows&&range!=0)chooseWindow(0)}){
    Text(when{follows->"Return to live";zoom!=1.0->"Reset zoom";else->"Fit all"})
   }
  }
 }
}

@Composable internal fun RowScope.cell(label:String,value:String,tint:Color=MaterialTheme.colorScheme.onSurface){
 Column(Modifier.weight(1f)){
  MetricLabel(label,tint)
  Reading(value,full,MaterialTheme.typography.titleMedium,metricInk(tint),TextAlign.Start)
 }
}

@Composable internal fun Summary(points:List<Engine.Point>,count:Long,active:Long,peak:Double,live:Boolean,interruptions:Long=0,linkGap:Long=0,prefs:android.content.SharedPreferences?=null,samplingDetails:@Composable ()->Unit={},extra:@Composable ()->Unit={}){
 var open by rememberSaveable{mutableStateOf(prefs?.getBoolean("showSummary",true)?:true)}
 var sampling by rememberSaveable{mutableStateOf(prefs?.getBoolean("showSampling",false)?:false)}
 val last=points.lastOrNull()
 val elapsed=last?.t?:0L
 @Composable fun samplingRow(){
  Line{
   cell("Samples","%,d".format(count))
   cell("Overall rate",if(elapsed>0)Engine.fmt("%.2f SPS",(count-1)*1000.0/elapsed) else "—")
  }
 }
 val wh=last?.v?.get(3)?:0.0
 val mah=last?.v?.get(4)?:0.0
 if(prefs!=null){
  Disclosure("Session summary",open){open=!open;prefs.edit().putBoolean("showSummary",open).apply()}
  if(!open)return
 }
 val recent=mutableListOf<Engine.Point>()
 for(i in points.indices.reversed()){
  val p=points[i]
  if(elapsed-p.t>5000)break
  recent.add(p)
  if(p.split)break
 }
 if(live||prefs!=null&&count>0)Panel(MaterialTheme.colorScheme.surfaceContainerHigh){
  Text(if(live)"Live · 5 s average" else "Last 5 s average",style=MaterialTheme.typography.titleSmall,color=headingInk())
  Line{for(k in listOf(2,0,1))cell(metrics[k],formatValue(recent.map{it.v[k]}.average(),k),listOf(voltageInk(),currentInk(),outputInk())[k])}
 }
 Panel(MaterialTheme.colorScheme.surfaceContainerHigh,compact=prefs==null){
  val excluded=(elapsed-active).coerceAtLeast(0L)
  val gaps=excluded>0
  Line{
    Text("Session totals",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,color=headingInk())
    if(elapsed>0){
      val color=if(gaps)currentInk() else voltageInk()
      Icon(if(gaps)Icons.Default.Warning else Icons.Default.CheckCircle,null,Modifier.size(16.dp),tint=color)
      Text(if(gaps)"Gaps excluded" else "No gaps recorded",style=MaterialTheme.typography.labelMedium,color=color)
    }
  }
  Line{
   cell("Energy",formatValue(wh,3),energyInk())
   cell("Active avg power",if(active>0)formatValue(wh*3600000/active,2) else "—",outputInk())
   cell("Peak power",if(count>0)formatValue(peak,2) else "—",outputInk())
  }
  HorizontalDivider()
  Line{
   cell("Active",Engine.duration(active));cell("Elapsed",Engine.duration(elapsed))
   cell("Coverage",if(elapsed>0)Engine.fmt("%.1f%%",100.0*active/elapsed) else "—",if(elapsed>active)currentInk() else MaterialTheme.colorScheme.onSurface)
  }
  if(interruptions>0)Text("Bluetooth interruptions · $interruptions · "+Engine.duration(linkGap),color=currentInk(),style=MaterialTheme.typography.labelLarge)
  var explain by rememberSaveable{mutableStateOf(false)}
  Line{
    cell("Excluded time",Engine.duration(excluded)+Engine.fmt(".%03d",excluded%1000),if(gaps)currentInk() else MaterialTheme.colorScheme.onSurface)
    cell("Estimated energy","None")
    IconButton({explain=!explain}){Icon(Icons.Default.Info,"About timing and coverage",Modifier.size(18.dp))}
  }
  if(prefs==null)samplingRow()
  if(explain)Small("Active average power is energy divided by active time. Coverage is active time divided by elapsed time. Gaps add no energy or charge. C2 Link does not estimate missing readings, so the recorded total may be lower than the actual energy used.")
 }
 if(prefs!=null){
  Disclosure("Sampling",sampling){sampling=!sampling;prefs.edit().putBoolean("showSampling",sampling).apply()}
  if(sampling)Panel(MaterialTheme.colorScheme.surfaceContainerHigh){
   samplingRow()
   samplingDetails()
  }
 }
 var advanced by rememberSaveable{mutableStateOf(prefs?.getBoolean("showElectrical",false)?:false)}
 Disclosure("Advanced electrical statistics",advanced){
   advanced=!advanced;prefs?.edit()?.putBoolean("showElectrical",advanced)?.apply()
 }
 if(advanced)Panel(MaterialTheme.colorScheme.surfaceContainerHigh){
  Line{cell("Charge",formatValue(mah,4),chargeInk())}
  extra()
 }
}

internal fun monitorPlotHeight(height:Int,details:Boolean,summary:Boolean,sampling:Boolean,electrical:Boolean):Int{
 val extra=if(summary)(if(sampling)38 else 0)+(if(electrical)60 else 0) else -70
 return (170+(height-720)/2-(if(details)50 else 0)-extra).coerceIn(190,360)
}

internal fun previewHigh(live:Boolean,metric:Int,scale:Int,peak:Double)=
 max(if(live && metric==2 && scale==0).040 else .001,peak)

internal fun axisTick(metric:Int,value:Double,extent:Double):String{
 val milli=metric in 0..3 && extent<1.0
 val unit=if(milli)listOf("mV","mA","mW","mWh")[metric] else units[metric]
 return Engine.num(if(milli)value*1000 else value)+" "+unit
}

@Composable internal fun Disclosure(label:String,open:Boolean,toggle:()->Unit){
 Row(full.clickable(onClick=toggle).heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
   Text(label,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
   Icon(if(open)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,if(open)"Collapse" else "Expand")
 }
}

@Composable internal fun ElectricalTable(stats:List<List<String>>){
 Small("Mean is the arithmetic average of the samples.")
 val colors=listOf(voltageInk(),currentInk(),outputInk())
 val scroll=rememberScrollState()
 Column(Modifier.horizontalScroll(scroll)){
   @Composable fun cells(label:String,values:List<String>,color:Color){
     Row(Modifier.padding(vertical=4.dp)){
       Text(label,Modifier.width(scaled(96)),style=MaterialTheme.typography.labelLarge,color=color)
       values.forEach{Reading(it,Modifier.width(scaled(74)).padding(start=4.dp),MaterialTheme.typography.labelLarge,align=TextAlign.End)}
     }
   }
   cells("Measure",listOf("Min","Mean","Max"),MaterialTheme.colorScheme.onSurfaceVariant)
   stats.forEachIndexed{i,row->cells(metrics[i]+" ("+units[i]+")",row,colors[i])}
 }
}

// The preview is chronological. Skip samples outside the viewport, including when zoomed.
internal fun visibleSamples(points:List<Engine.Point>,left:Double,right:Double,metric:Int):List<Engine.Point>{
    var lo=0
    var hi=points.size
    while(lo<hi){
        val mid=(lo+hi) ushr 1
        if(points[mid].t<left)lo=mid+1 else hi=mid
    }
    val result=ArrayList<Engine.Point>()
    for(i in lo until points.size){
        val p=points[i]
        if(p.t>right)break
        if(p.v[metric].isFinite())result.add(p)
    }
    return result
}


// Display range only. Use signed-power magnitude and leave the full data series intact.
internal fun activityWindow(points:List<Engine.Point>,threshold:Double):LongRange?{
    val first=points.firstOrNull{abs(it.v[2])>threshold}?.t?:return null
    val last=points.last{abs(it.v[2])>threshold}.t
    val end=points.last().t
    val pad=max(1000L,end/200)
    return max(0L,first-pad)..min(end,last+pad)
}
