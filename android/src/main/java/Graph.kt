package app.c2link.monitor

import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.*

@Composable private fun palette()=listOf(voltageInk(),currentInk(),outputInk(),energyInk(),chargeInk(),inputInk())
private val plotInk=listOf(0xff76ed91,0xffff974a,0xff38dce6,0xffd5b4ff,0xffffa5cd,0xff81afff).map{Color(it)}
private val mesh=Color(0xff3a485a)
private val pale=Color(0xffe8eef7)
// Display precision follows tick spacing. Cursor values still use the raw sample.
internal fun axisLabel(value:Double,step:Double):String {
    if(!value.isFinite())return "—"
    if(abs(value)<step*1e-5)return "0"
    var n=0
    var scale=step
    while(n<12&&(scale<.999999||abs(round(scale)-scale)>1e-6)){n++;scale*=10}
    if(n==12)n=(ceil(-log10(step)).toInt()+1).coerceIn(0,14)
    if(abs(value)>=1e6||n>6)return Engine.num(value)
    return java.math.BigDecimal.valueOf(value).setScale(n,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

private fun time(t:Long)=Engine.duration(t)+Engine.fmt(".%03d",t%1000)
private fun DrawScope.tick(m:TextMeasurer,s:String,x:Float,y:Float,color:Color){
    drawText(m,s,Offset(x,y),style=TextStyle(fontSize=12.sp,color=color),maxLines=1,softWrap=false)
}

@Composable fun LiveGraph(h:Home){
    val tint=palette()
    val grid=MaterialTheme.colorScheme.outlineVariant
    val guide=MaterialTheme.colorScheme.onSurface
    var frozen by remember{mutableStateOf<Review?>(null)}
    var change by remember{mutableIntStateOf(0)}
    LaunchedEffect(h){while(true){delay(240);if(frozen?.owner!==h.s?.e)frozen=null; change++}}
    var range by rememberSaveable{mutableIntStateOf(h.prefs.getInt("rangeSec",60))}
    var spanMs by rememberSaveable{mutableDoubleStateOf(h.prefs.getFloat("multiZoom",range*1000f).toDouble())}
    fun current(e:Engine)=Review(e).apply{zoom(60000.0/spanMs,1.0,1.0)}
    val v=remember(change,frozen,range,spanMs){frozen?:h.s?.e?.let{current(it)}}
    val measure=rememberTextMeasurer()
    val visible=v?.points?.filter{it.time>=v.left&&it.time<=v.left+v.span}.orEmpty()
    val lows=DoubleArray(3){k->min(0.0,(visible.minOfOrNull{it.v[k]}?:0.0)*1.06)}
    val highs=DoubleArray(3){k->max(.001,(visible.maxOfOrNull{it.v[k]}?:0.0)*1.06)}
    val axes=List(3){k->if(visible.isEmpty())"— "+Focus.units[k] else Engine.fmt("%.3f %s",highs[k],Focus.units[k])}
    val gutter by rememberUpdatedState(axes.maxOf{measure.measure(it,TextStyle(fontSize=12.sp),softWrap=false).size.width}+with(LocalDensity.current){6.dp.toPx()})
    Column(Modifier.fillMaxWidth()){
        if(frozen!=null)Line{
            Small(Engine.fmt("Inspecting · %.1f s",(v?.span?:60000.0)/1000.0),Modifier.weight(1f))
            TextButton({frozen=null}){Text("Return to live")}
        }else{
            Line{
                for(n in listOf(15,30,60)){
                    FilterChip(spanMs==n*1000.0,{range=n;spanMs=n*1000.0;h.prefs.edit().putInt("rangeSec",n).remove("multiZoom").apply()},{Text("${n}s")},Modifier.weight(1f))
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height((150+(LocalConfiguration.current.screenHeightDp-720)/4).coerceIn(110,280).dp).pointerInput(range){
            fun freeze():Review? {
                val e=h.s?.e?:return null
                if(e.graph.isEmpty())return null
                return frozen?:current(e).also{frozen=it}
            }
            fun pos(x:Float)=((x-gutter)/max(1f,size.width-gutter)).coerceIn(0f,1f).toDouble()
            awaitEachGesture{
                val down=awaitFirstDown()
                var old=pos(down.position.x)
                var moving=false
                do {
                    val event=awaitPointerEvent()
                    val p=event.changes.first()
                    val offset=p.position-down.position
                    if(!moving&&event.changes.size==1&&abs(offset.y)>max(abs(offset.x),viewConfiguration.touchSlop))break
                    if(event.changes.size>1||abs(offset.x)>viewConfiguration.touchSlop)moving=true
                    if(moving||!p.pressed){
                        val review=freeze()?:break
                        val at=pos(if(event.changes.size>1)event.changes.map{it.position.x}.average().toFloat() else p.position.x)
                        if(event.changes.size>1)review.zoom(event.calculateZoom().toDouble(),old,at)
                        review.select(at);old=at;change++;event.changes.forEach{it.consume()}
                    }
                }while(event.changes.any{it.pressed})
                frozen?.let{if(it.span!=spanMs){spanMs=it.span;h.prefs.edit().putFloat("multiZoom",it.span.toFloat()).apply()}}
            }
        }){
            val l=gutter
            val w=size.width-l
            for(k in 0..2){
                val y=size.height*k/3+6.dp.toPx()
                val height=size.height/3-14.dp.toPx()
                for(i in 0..2)drawLine(grid,Offset(l,y+i*height/2),Offset(size.width,y+i*height/2))
                tick(measure,axes[k],0f,y,tint[k])
                if(v!=null&&w>0)clipRect(l,y,size.width,y+height){
                    var prev:Offset?=null
                    for(a in v.points){
                        val p=Offset(l+((a.time-v.left)/v.span*w).toFloat(),y+height*(1-((a.v[k]-lows[k])/(highs[k]-lows[k])).toFloat()))
                        if(!a.split)prev?.let{drawLine(tint[k],it,p,1.5.dp.toPx())}
                        if(a===v.selected){drawLine(guide,Offset(p.x,y),Offset(p.x,y+height));drawCircle(tint[k],3.dp.toPx(),p)}
                        prev=p
                    }
                }
            }
        }
        val a=v?.selected
        Text(if(a==null)"Drag to inspect · Pinch to zoom" else time(a.time)+Engine.fmt("   %.4f V   %.4f A   %.3f W",a.v[0],a.v[1],a.v[2]),style=MaterialTheme.typography.bodySmall)
    }
}

private data class Window(val left:Double,val span:Double)
private data class Trace(val k:Int,val line:Path,val marks:Path,val top:Float,val height:Float)
private class Render(val data:Series,val frame:Focus.Frame,val lanes:Boolean,val smooth:Boolean,val area:PlotArea){
    val traces=mutableListOf<Trace>()
    init {
        val margin=area.left
        val inset=area.top
        val lane=area.height/if(lanes)frame.mask.countOneBits() else 1
        for(k in 0..5){
            val axis=frame.axes[k]?:continue
            val top=inset+if(lanes)lane*traces.size else 0f
            val h=if(lanes)max(1f,lane-2*inset) else area.bottom-inset
            val line=Path();val marks=Path()
            val len=area.span
            val d=area.d
            var previousSide=0
            var lastMark=Float.NEGATIVE_INFINITY
            Focus.path(data,k,axis,frame.l,frame.r,frame.left,frame.span,len.toInt(),smooth){_,start,side,x,y->
                val px=margin+len*x.toFloat();val py=top+h*y.toFloat()
                if(start||side!=0&&side==previousSide){line.moveTo(px,py);line.lineTo(px+.5f,py)}else line.lineTo(px,py)
                if(side!=0&&(start||side!=previousSide||px-lastMark>=7*d)){
                    marks.moveTo(px-3*d,py+side*2*d)
                    marks.lineTo(px,py+side*8*d)
                    marks.lineTo(px+3*d,py+side*2*d)
                    marks.close()
                    lastMark=px
                }
                previousSide=side
            }
            traces.add(Trace(k,line,marks,top,h))
        }
    }
}

// Use the same physical plot bounds as the cursor. Keep the overlay out of layout
// sizing and shrink it as a unit when the plot is short or many traces are enabled.
@Composable private fun BoxScope.InspectionTooltip(s:Series,index:Int,mask:Int,area:PlotArea,fraction:Float,tint:List<Color>){
    val shape=RoundedCornerShape(10.dp)
    val style=MaterialTheme.typography.labelMedium.copy(fontFeatureSettings="tnum",letterSpacing=0.sp)
    val gap=with(LocalDensity.current){6.dp.roundToPx()}
    val available=(area.span.roundToInt()-2*gap).coerceAtLeast(1)
    val cursor=(area.span*fraction).roundToInt()-gap
    val room=(max(cursor,available-cursor)-gap).coerceAtLeast(1)
    val compact=room<with(LocalDensity.current){188.sp.roundToPx()}
    Column(Modifier.matchParentSize().layout{measurable,constraints->
        val width=room.coerceIn(148.sp.roundToPx(),if(mask and 8!=0)212.sp.roundToPx() else 166.sp.roundToPx())
        val box=measurable.measure(Constraints.fixedWidth(width))
        val scale=minOf(1f,room.toFloat()/width,(area.bottom-area.top-2*gap).coerceAtLeast(1f)/box.height)
        val x=area.left.roundToInt()+gap+tooltipLeft(available,ceil(width*scale).toInt(),cursor,gap)
        layout(constraints.maxWidth,constraints.maxHeight){
            box.placeWithLayer(x,area.top.roundToInt()+gap){
                transformOrigin=TransformOrigin(0f,0f)
                scaleX=scale
                scaleY=scale
            }
        }
    }.background(LocalPalette.current.window.copy(alpha=.97f),shape).border(1.dp,mesh,shape).padding(7.dp)){
        @Composable fun line(label:String,value:String,color:Color,share:String?=null){
            Row(verticalAlignment=Alignment.CenterVertically){
                if(label.isNotEmpty()){
                    Text(label,style=style,color=color)
                    Spacer(Modifier.width(4.dp))
                }
                Reading(value,Modifier.weight(1f),style,color)
                if(share!=null)Text(" · "+share,style=style,color=color,fontWeight=FontWeight.Bold)
            }
        }
        line("Elapsed",time(s.raw(index)),pale)
        for(k in 0..5)if(mask and (1 shl k)!=0){
            val value=s.value(index,k)
            val number=if(!value.isFinite())"—" else Engine.fmt(when(k){3->"%.6f";4->"%.3f";else->"%.4f"},value)
            val share=if(k==3 && value.isFinite())s.share(index).takeUnless{it=="—"} else null
            line(if(compact && share!=null)"" else Focus.names[k],number+" "+Focus.units[k],tint[k],share)
        }
    }
}

@Composable private fun Chart(data:Series,window:Window,index:Int,ref:Int,mask:Int,style:Int,pins:DoubleArray,stack:Boolean,smooth:Boolean,nav:Boolean,height:Dp,noticeHeight:(Int)->Unit={},fit:(Boolean)->Unit,move:(Int,Window)->Unit,inspect:(Boolean)->Unit={},showTooltip:Boolean=false,markers:List<Int> = emptyList(),onMarker:(Int)->Unit={}){
    val theme=LocalPalette.current
    val night=theme.window
    val panel=theme.raised
    val tint=remember(theme){plotInk.toMutableList().apply{this[2]=theme.trace}}
    val paper=panel
    val grid=graphGrid
    val guide=pale
    val density=LocalDensity.current.density
    val viewport=if(nav)Window(data.first.toDouble(),data.durationMs()) else window
    var size by remember{mutableStateOf(IntSize.Zero)}
    val current by rememberUpdatedState(window)
    val pointer by rememberUpdatedState(index)
    val send by rememberUpdatedState(move)
    val inspecting by rememberUpdatedState(inspect)
    val marks by rememberUpdatedState(markers)
    val selectMark by rememberUpdatedState(onMarker)
    val haptics=LocalHapticFeedback.current
    val labels=rememberTextMeasurer()
    val divisions=when{
        height>=484.dp->8
        height>=376.dp->6
        else->((height.value-52)/54).toInt().coerceIn(3,5)
    }
    val model by produceState<Render?>(null,data,viewport,size,mask,style,pins,stack,smooth,density,divisions){
        if(size.width>0 && size.height>0)value=withContext(Dispatchers.Default){
            val f=Focus.Frame(data,mask,viewport.left,viewport.span,style,pins,if(nav)8 else divisions)
            Render(data,f,stack,smooth,PlotArea(f,size.width.toFloat(),size.height.toFloat(),density,divisions,stack,nav))
        }
    }
    val area by rememberUpdatedState(model?.area)
    val updatedData by rememberUpdatedState(data)
    Box {
    Canvas(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(6.dp)).background(if(nav)panel else night)
        .semantics{contentDescription=if(nav)"Recording timeline" else "Measurement plot"}
        .onSizeChanged{size=it}
        .pointerInput(nav){
            var lastTap=-1000L;var lastX=0.0;var lastTick=-1000L
            awaitEachGesture{
                val down=awaitFirstDown(requireUnconsumed=false)
                val coordinates=area?:return@awaitEachGesture
                val data=updatedData
                fun pos(x:Float)=coordinates.fraction(x).toDouble()
                down.consume()
                val base=current
                val total=data.durationMs()
                val anchor=data.first+pos(down.position.x)*total
                val tolerance=if(base.span/total*size.width>36.dp.toPx()) min(24.dp.toPx()/size.width*total,.28*base.span) else -1.0
                val end=base.left+base.span
                val action=when{
                    base.span>=total->0
                    abs(anchor-base.left)<tolerance&&abs(anchor-base.left)<=abs(anchor-end)->1
                    abs(anchor-end)<tolerance->2
                    anchor in base.left-.012*total..end+.012*total->3
                    else->0
                }
                var drag=false;var pinch=false
                data.left=base.left;data.span=base.span;data.at=pointer
                val before=pointer
                try {
                    if(!nav)inspecting(true)
                    if(!nav){data.pick(base.left+pos(down.position.x)*base.span);send(data.at,base)}
                    do{
                        val event=awaitPointerEvent()
                        val p=event.changes.firstOrNull{it.id==down.id}?:event.changes.first()
                        if(nav&&p.id!=down.id)break
                        val delta=p.position-down.position
                        if(!nav&&!pinch&&event.changes.size==1&&abs(delta.y)>viewConfiguration.touchSlop&&abs(delta.x)<2.dp.toPx())break
                        if(abs(delta.x)>(if(nav)4.dp.toPx() else 0f)||event.changes.size>1)drag=true
                        val x=pos(p.position.x)
                        if(nav){
                            val t=data.first+x*total
                            if(!drag&&!p.pressed){
                                val hit=marks.minByOrNull{abs(data.time(it)-anchor)}
                                if(hit!=null && abs(data.time(hit)-anchor)*size.width/total<=20.dp.toPx()){
                                    p.consume()
                                    selectMark(hit)
                                    break
                                }
                                data.pick(anchor);data.move(data.time(data.at)-base.span/2)
                            }
                            else if(drag)when(action){
                                1->data.section(min(t,end-data.minStep),end)
                                2->data.section(base.left,max(t,base.left+data.minStep))
                                3->data.move(base.left+t-anchor)
                                else->data.section(anchor,t)
                            }
                        }else if(event.changes.size>=2){
                            if(!pinch)inspecting(false)
                            pinch=true
                            val center=event.calculateCentroid()
                            if(center.x.isFinite()&&event.calculateZoom().isFinite()&&event.calculateZoom()>0){
                                val now=pos(center.x)
                                data.zoom(event.calculateZoom().toDouble(),pos(center.x-event.calculatePan().x),now)
                                data.pick(data.time(before).toDouble().coerceIn(data.left,data.left+data.span))
                            }
                        }else if(!pinch&&(drag||!p.pressed)){
                            if(!drag&&p.uptimeMillis-lastTap<280&&abs(x-lastX)<.08){data.full();lastTap=0}
                            else{data.pick(data.left+x*data.span);if(!drag){lastTap=p.uptimeMillis;lastX=x}
                                if(pointer!=data.at&&p.uptimeMillis-lastTick>80){
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    lastTick=p.uptimeMillis
                                }}
                        }
                        if(drag||nav||!p.pressed){event.changes.forEach{it.consume()};send(data.at,Window(data.left,data.span))}
                    }while(event.changes.any{it.pressed})
                } finally {
                    if(!nav)inspecting(false)
                }
            }
        }){
        val r=model?:return@Canvas
        val margin=r.area.left
        val w=r.area.span
        if(!nav&&!r.lanes)r.area.grid(this,r.frame,tint,paper)
        for(trace in r.traces){
            val k=trace.k
            val a=r.frame.axes[k]
            if(!nav&&r.lanes){
                val divisions=if(trace.height<90.dp.toPx())1 else 4
                for(i in 0..divisions){
                    val y=trace.top+trace.height*i/divisions
                    drawLine(grid,Offset(margin,y),Offset(this.size.width,y),pathEffect=gridDash(density))
                    tick(labels,if(a.present)axisLabel(a.top-(a.top-a.bottom)*i/divisions,(a.top-a.bottom)/divisions)+" "+Focus.units[k] else "—",0f,y-6.dp.toPx(),tint[k])
                }
                val labelWidth=if(r.frame.span<1000)90.dp.toPx() else 72.dp.toPx()
                val ticks=min((w/labelWidth).toInt().coerceIn(1,9),max(1,(r.frame.span/1000).toInt()))
                for(i in 0..ticks){
                    val x=margin+w*i/ticks
                    drawLine(grid,Offset(x,trace.top),Offset(x,trace.top+trace.height))
                    if(trace==r.traces.last()){
                        val t=(r.frame.left+r.frame.span*i/ticks).toLong()
                        val label=if(r.frame.span<1000)time(t).removePrefix("00:00:") else Engine.duration(t).removePrefix("00:")
                        val style=TextStyle(fontSize=10.dp.toSp(),color=guide.copy(alpha=.8f))
                        val measured=labels.measure(label,style)
                        drawText(measured,topLeft=Offset((x-measured.size.width/2).coerceIn(0f,max(0f,this.size.width-measured.size.width)),this.size.height-17.dp.toPx()))
                    }
                }
            }
            drawPath(trace.line,tint[k],style=Stroke((if(nav).85f else if(k==3)2f else if(r.traces.size==1)1.65f else 1.18f).dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
        for(trace in r.traces)drawPath(trace.marks,Color(0xffffc56b))
        if(nav){
            val x=((window.left-data.first)/viewport.span*w).toFloat()
            val dx=(window.span/viewport.span*w).toFloat()
            val shade=paper.copy(alpha=.76f)
            drawRect(shade,size=Size(x,this.size.height))
            drawRect(shade,Offset(x+dx,0f),Size(max(0f,w-x-dx),this.size.height))
            if(window.span<viewport.span)drawRect(guide.copy(alpha=.9f),Offset(x,0f),Size(dx,this.size.height),style=Stroke(1.dp.toPx()))
        }
        if(nav)for(i in markers){
            val mx=w*((data.time(i)-data.first)/data.durationMs()).toFloat()
            val amber=Color(0xffffb441)
            drawLine(amber,Offset(mx,0f),Offset(mx,this.size.height),1.5.dp.toPx())
            drawCircle(amber,4.dp.toPx(),Offset(mx,5.dp.toPx()))
        }
        if(ref>=0){
            val fx=margin+w*((data.time(ref)-r.frame.left)/r.frame.span).toFloat()
            if(fx in margin..this.size.width)drawLine(tint[0],Offset(fx,0f),Offset(fx,this.size.height),1.5.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(),4.dp.toPx())))
        }
        val frac=if(data.size==1).5 else (data.time(index)-r.frame.left)/r.frame.span
        if(frac in 0.0..1.0){
            val x=margin+w*frac.toFloat()
            drawLine(guide.copy(alpha=.95f),Offset(x,if(nav)0f else r.area.top),Offset(x,if(nav)this.size.height else r.area.bottom),(if(nav)2f else 1.5f).dp.toPx())
            if(!nav)for(t in r.traces){
                val v=data.value(index,t.k)
                if(v.isFinite()){
                    val point=Offset(x,t.top+r.frame.axes[t.k].y(v,v).toFloat()*t.height)
                    drawCircle(night,6.dp.toPx(),point)
                    drawCircle(tint[t.k],4.dp.toPx(),point)
                }
            }
        }
    }
    if(showTooltip)model?.let{render->
        val fraction=if(data.size==1).5 else (data.time(index)-render.frame.left)/render.frame.span
        InspectionTooltip(data,index,mask,render.area,fraction.toFloat(),tint)
    }
    }
    if(!nav)Box(Modifier.onSizeChanged{noticeHeight(it.height)}){model?.frame?.let{f->
        if(!f.present){
            TextButton({fit(true)}){
                Text(when{f.l==f.r->"No samples in range";mask==32->"Resistance unavailable";else->"No readings in range"}+" · Show power")
            }
        }else if(f.clipped>0){
            var explain by remember{mutableStateOf(false)}
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton({explain=true},colors=ButtonDefaults.textButtonColors(contentColor=Color(0xffffb74d))){
                    Icon(Icons.Default.Info,null,Modifier.size(16.dp))
                    Text(" ${f.clipped} off scale")
                }
                TextButton({fit(false)}){Text("Fit all")}
            }
            if(explain)AlertDialog(onDismissRequest={explain=false},title={Text("Samples outside the scale")},
                text={Column(Modifier.verticalScroll(rememberScrollState())){
                    Text("Only the vertical view is clipped. Measurements and totals are unchanged.")
                    for(k in f.axes.indices)if(f.below[k]+f.above[k]>0){
                        Text("${Focus.names[k]} · ${f.below[k]} below · ${f.above[k]} above",Modifier.padding(top=8.dp))
                    }
                }},confirmButton={TextButton({explain=false;fit(false)}){Text("Fit all")}},
                dismissButton={TextButton({explain=false}){Text("Close")}})
        }
    }}
}

// Keep a bounded set of completed indexes. Never share mutable viewer state.
internal class GraphIndexes {
    private val recent=android.util.LruCache<String,Series>(6)
    fun hasEntries()=recent.size()>0
    fun clear()=recent.evictAll()
    fun open(file:File,cache:File,length:Long):Series{
        fun key()=file.path+":"+file.revision()+":"+File(file.path+".joins").revision()
        val stamp=key()
        if(length==file.length())recent.get(stamp)?.let{return it.fork()}
        val s=Series.load(file,cache,length)
        if(s.size<=60000 && length==file.length() && key()==stamp)recent.put(stamp,s.fork())
        return s
    }
}

@Composable internal fun Viewer(h:Home,file:File,back:()->Unit){
    val km=file.isKm || file.parentFile?.parentFile==File(h.filesDir,"km003c")
    var alternate by remember(file){mutableStateOf<Series?>(null)}
    var events by remember(file){mutableStateOf(emptySet<Int>())}
    var diagnostics by remember(file){mutableStateOf<KmDiagnostics?>(null)}
    var uncertain by remember(file){mutableStateOf(emptySet<Int>())}
    var active by rememberSaveable(file){mutableStateOf(!km && h.accepted()?.file==file)}
    var data by remember(file){mutableStateOf(h.model.viewer?.takeIf{it.first==file&&!km}?.second)}
    DisposableEffect(file){onDispose{if(!h.isChangingConfigurations)h.model.viewer=null}}
    var failed by remember{mutableStateOf(false)}
    LaunchedEffect(file){
        try{
            if(km){
                val dir=if(file.isKm)file.kmFolder else file.parentFile
                alternate=withContext(Dispatchers.IO){
                    val raw=File(dir,"Original.csv")
                    h.model.graphs.open(raw,h.cacheDir,raw.length()).apply{knownCadence=true}
                }
                diagnostics=withContext(Dispatchers.IO){KmDiagnostics.read(dir,alternate!!.size)}
                fun marks(name:String):Set<Int>{
                    val list=org.json.JSONArray(File(dir,name).readText())
                    return (0 until list.length()).map{list.getInt(it)}.toSet()
                }
                events=withContext(Dispatchers.IO){marks("events")};uncertain=withContext(Dispatchers.IO){marks("uncertain")}
            }
            do {
                val accepted=h.accepted()?.takeIf{it.file==file}
                val previous=data
                val refreshed=withContext(Dispatchers.IO){runInterruptible{
                    val length=accepted?.offset?:file.length()
                    previous?.append(file,length)?:(
                        if(active || accepted!=null)Series.load(file,h.cacheDir,length)
                        else h.model.graphs.open(file,h.cacheDir,length)
                    ).apply{if(km)knownCadence=true}
                }}
                data=refreshed
                if(!km)h.model.viewer=file to refreshed
                if(!active||accepted==null && h.s!=null){active=false;break}
                delay(1000)
            }while(true)
        }
        catch(e:java.io.IOException){failed=true}
        catch(e:org.json.JSONException){failed=true}
    }
    Scaffold{padding->
        Column(Modifier.padding(padding).padding(horizontal=12.dp).fillMaxSize()){
            val s=data
            if(s==null){
                TextButton(back){Text("Back")}
                Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                    Text((if(failed)"Unavailable · " else "Opening · ")+remember(file){loadingName(h,file)},style=MaterialTheme.typography.titleMedium,maxLines=2)
                    if(!failed)CircularProgressIndicator(Modifier.padding(16.dp))
                    Text(if(failed)"No readable samples. Check the recording or import the original again." else "Loading recording…")
                }
            }else {
                if(failed)Text("Refresh failed · showing last saved samples")
                RecordingGraph(h,file,s,alternate,events,uncertain,diagnostics,back,active&&!failed)
            }
        }
    }
}

// Presentation only. Compare adjacent original magnitudes to within one source unit.
internal fun possibleConversion(whDrop:Double,mahDrop:Double):Boolean =
    abs(whDrop-21.47483648)<=0.000001 && abs(mahDrop-4294.967296)<=0.001

@Composable private fun CounterChanges(h:Home,raw:Series,processed:Series,events:Set<Int>,uncertain:Set<Int>,diagnostics:KmDiagnostics?,marker:Int?,handled:()->Unit,jump:(Int)->Unit){
    val changes=remember(raw,processed,events,uncertain){
        (events+uncertain).filter{it in 1 until min(raw.size,processed.size)}.sorted()
    }
    val notice=remember(raw,processed,events,uncertain){
        counterNotice(events,uncertain,min(raw.size,processed.size)){i->
            possibleConversion(raw.value(i-1,3)-raw.value(i,3),raw.value(i-1,4)-raw.value(i,4))
        }
    }?:return
    var open by rememberSaveable{mutableStateOf(false)}
    var focus by rememberSaveable{mutableStateOf<Int?>(null)}
    LaunchedEffect(marker){
        if(marker!=null){
            focus=marker
            open=true
            handled()
        }
    }
    LaunchedEffect(raw){
        h.routes.counterIndex?.let{
            h.routes.counterIndex=null
            if(it in changes)jump(it)
            open=true
        }
    }
    TextButton({focus=null;open=true},colors=ButtonDefaults.textButtonColors(contentColor=notice.level.ink()),contentPadding=PaddingValues(horizontal=8.dp)){
        Icon(if(notice.level==CounterLevel.Tracked)Icons.Default.CheckCircle else Icons.Default.Warning,notice.level.label,Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if(changes.size==1)"1 counter event" else "${changes.size} counter events")
        val unresolved=remember(uncertain,diagnostics){uncertain.count{diagnostics?.rollover(it)!=true}}
        if(unresolved>0)Text(" · $unresolved uncertain")
        Icon(Icons.Default.KeyboardArrowDown,null)
    }
    if(open)AlertDialog(onDismissRequest={open=false},title={Text("KM003C counter changes")},
        text={
            LazyColumn(Modifier.heightIn(max=420.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                item{
                    Text(if(diagnostics==null)"Meter values are original magnitudes." else "Meter values retain their original signs. Processed values track cumulative changes.")
                    Text(notice.level.label,color=notice.level.ink())
                    Text("Processed total · "+processed.wh(processed.size-1),fontWeight=FontWeight.Bold)
                }
                items(changes.sortedByDescending{it==focus}){i->
                    HorizontalDivider()
                    Text(time(raw.raw(i))+" · Sample %,d".format(i+1),fontWeight=FontWeight.Bold)
                    val probable=i in uncertain && diagnostics?.rollover(i)==true
                    if(i in uncertain)Text(if(probable)"Probable counter rollover" else "Uncertain counter change",color=currentInk())
                    Text(Engine.fmt("Voltage · %.3f V → %.3f V",raw.value(i-1,0),raw.value(i,0)))
                    if(probable)Text("The signed Wh counter dropped by about 4.295 Wh as voltage fell. Charge continued normally.")
                    if(processed.energy(i)==processed.energy(i-1) && raw.energy(i)!=raw.energy(i-1))
                        Text("Recovery held energy at its previous value and skipped this jump.")
                    else Text("Recovery tracks cumulative changes separately for energy and charge.")
                    if(possibleConversion(raw.value(i-1,3)-raw.value(i,3),raw.value(i-1,4)-raw.value(i,4))){
                        Text("Possible counter conversion issue. Both counters dropped by characteristic amounts. A reset is unconfirmed.",color=currentInk())
                    }
                    for(k in 3..4){
                        Text(Focus.names[k]+" ("+Focus.units[k]+")",fontWeight=FontWeight.Bold)
                        val fmt=if(k==3)"%.6f → %.6f" else "%.3f → %.3f"
                        Text("Meter · "+Engine.fmt(fmt,diagnostics?.counter(i-1,k)?:raw.value(i-1,k),diagnostics?.counter(i,k)?:raw.value(i,k)))
                        Text("Processed · "+Engine.fmt(fmt,processed.value(i-1,k),processed.value(i,k)))
                    }
                    TextButton({open=false;jump(i)}){Text("Go to sample")}
                }
            }
        },confirmButton={TextButton({open=false}){Text("Close")}})
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalFoundationApi::class)
@Composable private fun ColumnScope.RecordingGraph(h:Home,file:File,processed:Series,alternate:Series?,events:Set<Int>,uncertain:Set<Int>,diagnostics:KmDiagnostics?,back:()->Unit,active:Boolean){
    var showMarks by rememberSaveable{mutableStateOf(h.prefs.getBoolean("graphMarkers",true))}
    var marker by remember{mutableStateOf<Int?>(null)}
    val markers=remember(events,uncertain,processed,alternate){
        (events+uncertain).filter{it in 1 until min(processed.size,alternate?.size?:0)}.sorted()
    }
    var original by rememberSaveable(file){mutableStateOf(false)}
    val s=if(original && alternate!=null)alternate else processed
    val theme=LocalPalette.current
    val night=theme.window
    val panel=theme.raised
    val tint=remember(theme){plotInk.toMutableList().apply{this[2]=theme.trace}}
    val paper=panel
    val guide=MaterialTheme.colorScheme.onSurface
    var customMask by rememberSaveable{mutableIntStateOf((h.prefs.getInt("graphCustomMask",15) and 63).coerceAtLeast(1))}
    var mask by rememberSaveable{mutableIntStateOf((h.prefs.getInt("graphMask",15) and 63).coerceAtLeast(1))}
    var solo by rememberSaveable{mutableIntStateOf(0)}
    var stack by rememberSaveable{mutableStateOf(h.prefs.getBoolean("graphStack",false))}
    var smooth by rememberSaveable{mutableStateOf(h.prefs.getBoolean("graphSmooth",false))}
    fun smoothing(value:Boolean){smooth=value;h.prefs.edit().putBoolean("graphSmooth",value).apply()}
    var mode by rememberSaveable{mutableIntStateOf(0)}
    var pins by rememberSaveable{mutableStateOf(DoubleArray(12){Double.NaN})}
    var index by rememberSaveable{mutableIntStateOf(s.peak)}
    var ref by rememberSaveable{mutableIntStateOf(-1)}
    var left by rememberSaveable{mutableDoubleStateOf(s.first.toDouble())}
    var span by rememberSaveable{mutableDoubleStateOf(s.durationMs())}
    var settings by remember{mutableStateOf(false)}
    val config=LocalConfiguration.current
    var full by rememberSaveable{mutableStateOf(false)}
    val layer=rememberGraphicsLayer()
    val scope=rememberCoroutineScope()
    var following by rememberSaveable(file){mutableStateOf(active)}
    fun follow(){
        following=true
        left=s.first.toDouble();span=s.durationMs();index=s.size-1
    }
    LaunchedEffect(s.size,following){if(following)follow()}
    fun move(i:Int,w:Window){
        following=false
        span=w.span
        s.span=span
        s.move(w.left)
        s.pick(s.time(i).toDouble().coerceIn(s.left,s.left+span))
        val lo=s.lower(s.left)
        val hi=s.lower(floor(s.left+span)+1)-1
        if(lo<=hi)s.at=s.at.coerceIn(lo,hi)
        else s.move(s.time(s.at)-span/2)
        left=s.left
        index=s.at
    }
    fun step(i:Int){
        following=false
        index=i.coerceIn(0,s.size-1)
        val t=s.time(index).toDouble()
        if(t !in left..left+span){s.span=span;s.move(t-span/2);left=s.left}
    }
    fun zoom(f:Double){
        s.left=left;s.span=span
        val a=((s.time(index)-left)/span).takeIf{it in 0.0..1.0}?:.5
        if(f==0.0)s.full() else s.zoom(f,a,a)
        left=s.left;span=s.span;step(index)
    }
    fun export(){
        scope.launch{
            try{
                val plot=layer.toImageBitmap().asAndroidBitmap()
                val units=(0..5).filter{mask and (1 shl it)!=0}.joinToString(" · "){Focus.units[it]}
                val caption="C2 Link   $units   ·   "+(if(smooth)"Smooth" else "Raw")+"   ·   "+time(left.toLong())+" – "+time((left+span).toLong())
                val image=if(plot.config==android.graphics.Bitmap.Config.HARDWARE)plot.copy(android.graphics.Bitmap.Config.ARGB_8888,false) else plot
                val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
                    color=android.graphics.Color.WHITE
                    textSize=plot.width/28f
                    textSize*=minOf(1f,plot.width*.94f/measureText(caption))
                }
                val header=(paint.textSize*2).toInt()
                val output=android.graphics.Bitmap.createBitmap(image.width,image.height+header,android.graphics.Bitmap.Config.ARGB_8888)
                android.graphics.Canvas(output).apply{
                    drawColor(android.graphics.Color.rgb(20,28,39))
                    drawText(caption,width*.03f,header*.68f,paint)
                    drawBitmap(image,0f,header.toFloat(),null)
                }
                withContext(Dispatchers.IO){File(h.cacheDir,"chart.png").outputStream().use{check(output.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}}
                h.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("image/png").putExtra(Intent.EXTRA_TITLE,"C2-Link.png"),17)
            }catch(e:Exception){h.say("Could not export graph")}
        }
    }
    val presets=listOf("W/Wh" to 12,"V/A/W" to 7,"V/A/W/Wh" to 15,"All" to 63,"Capacity" to 24,"Custom" to customMask)
    fun preset(bits:Int){
        solo=0
        mask=bits
        h.prefs.edit().putInt("graphMask",bits).apply()
    }
    val columns=if(config.screenWidthDp>=660)6 else 3
    val compact=columns==6 && config.screenHeightDp<540
    val preview=file.parentFile==h.cacheDir && file.name.startsWith("C2-Preview-")
    var savingCSV by remember(file){mutableStateOf(false)}
    var receipt by rememberSaveable(file){mutableStateOf("")}
    val inline=!compact && config.screenWidthDp>=(if(preview)410 else 370) && LocalDensity.current.fontScale<=1.15f
    var more by remember{mutableStateOf(false)}
    var precision by rememberSaveable{mutableStateOf(false)}
    var compareEnergy by rememberSaveable(file){mutableStateOf(false)}
    if(compareEnergy && diagnostics!=null)AlertDialog(onDismissRequest={compareEnergy=false},
        title={Text("Energy comparison")},
        text={Column(Modifier.verticalScroll(rememberScrollState())){EnergyComparison(processed.value(processed.size-1,3)-processed.value(0,3),diagnostics.sampleWh)}},
        confirmButton={TextButton({compareEnergy=false}){Text("Close")}})
    var summary by rememberSaveable{mutableStateOf(h.prefs.getBoolean("viewerSummary",true))}
    var tips by remember{mutableStateOf(h.prefs.getBoolean("graphTips",true))}
    Row(Modifier.height(if(compact)48.dp else 56.dp),verticalAlignment=Alignment.CenterVertically){
        IconButton(back){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Back")}
        var details by remember{mutableStateOf(false)}
        Column(Modifier.weight(1f).heightIn(min=48.dp).clickable(onClickLabel="Show full title and recording details"){details=true},verticalArrangement=Arrangement.Center){
            val fallback=remember(file,processed,Synology.last){defaultTitle(h,file,processed.minPower,processed.maxPower)}
            if(details)AlertDialog(onDismissRequest={details=false},title={Text("Recording details")},
                text={Column(Modifier.verticalScroll(rememberScrollState())){
                    Text(recordingTitle(h,file,fallback))
                    Text(recordingDate(h.prefs.recorded(file),java.text.DateFormat.getDateTimeInstance(),if(preview)"Preview file · " else h.datePrefix(file)))
                    Text(h.prefs.getString("km.name:"+file.name,null)?:file.name)
                    Text("%,d samples".format(s.size)+" · "+shortDuration(s.raw(s.size-1)-s.raw(0)))
                }},confirmButton={TextButton({details=false}){Text("Done")}})
            Text(recordingTitle(h,file,fallback),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall.copy(fontSize=if(compact)15.sp else 17.sp,fontWeight=FontWeight.SemiBold))
            if(preview){
                val tint=if(receipt.isEmpty())MaterialTheme.colorScheme.primary else voltageInk()
                Text(if(receipt.isEmpty())"Preview" else "Saved",color=tint,
                    modifier=Modifier.background(tint.copy(alpha=.13f),RoundedCornerShape(10.dp)).padding(horizontal=7.dp),
                    style=MaterialTheme.typography.labelSmall,maxLines=1)
            }else if(alternate!=null && (original||compact))Text(if(original)"Original magnitudes" else "Processed counters",style=MaterialTheme.typography.labelSmall)
            else if(!compact)Reading(recordingDate(h.prefs.recorded(file),java.text.SimpleDateFormat("MMM d · h:mm a",java.util.Locale.getDefault()),h.datePrefix(file)),Modifier.fillMaxWidth(),MaterialTheme.typography.labelSmall,align=androidx.compose.ui.text.style.TextAlign.Start)
        }
        if(inline&&!settings)SingleChoiceSegmentedButtonRow(Modifier.width((132*LocalDensity.current.fontScale.coerceIn(1f,1.15f)).dp)){
            listOf("Raw","Smooth").forEachIndexed{i,label->
                SegmentedButton(selected=smooth==(i==1),onClick={smoothing(i==1)},shape=SegmentedButtonDefaults.itemShape(i,2),icon={},contentPadding=PaddingValues(horizontal=3.dp)){Text(label,style=MaterialTheme.typography.labelMedium,maxLines=1)}
            }
        }
        if(preview){
            IconButton(onClick={
                if(savingCSV || receipt.isNotEmpty())return@IconButton
                savingCSV=true
                scope.launch{
                    try{
                        val saved=withContext(Dispatchers.IO){Home.commitCSV(h,file)}
                        receipt=saved.confirmation()
                        saved.confirm(h)
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){h.say("Could not save CSV. Check free storage and try again.")}
                    finally{savingCSV=false}
                }
            },enabled=!savingCSV && receipt.isEmpty()){
                when{
                    savingCSV->CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
                    receipt.isNotEmpty()->Icon(Icons.Default.CheckCircle,receipt,tint=voltageInk())
                    else->Icon(Icons.Default.Add,"Add to Recordings",tint=MaterialTheme.colorScheme.onPrimary,
                        modifier=Modifier.background(MaterialTheme.colorScheme.primary,RoundedCornerShape(8.dp)).padding(5.dp))
                }
            }
        }
        Box{
            IconButton({more=true}){Icon(Icons.Default.MoreVert,"Viewer options")}
            DropdownMenu(more,{more=false}){
                if(markers.isNotEmpty())DropdownMenuItem({Text(if(showMarks)"Hide counter markers" else "Show counter markers")},{
                    showMarks=!showMarks;more=false;h.prefs.edit().putBoolean("graphMarkers",showMarks).apply()
                })
                if(diagnostics!=null)DropdownMenuItem({Text("Compare energy")},{more=false;compareEnergy=true})
                if(alternate!=null)DropdownMenuItem({Text(if(original)"Use processed counters" else "Show original magnitudes")},{original=!original;more=false})
                DropdownMenuItem({Text(if(summary)"Hide session statistics" else "Show session statistics")},{
                    more=false;summary=!summary;h.prefs.edit().putBoolean("viewerSummary",summary).apply()
                })
                DropdownMenuItem({Text("Chart")},{more=false;settings=true})
                DropdownMenuItem({Text(if(full)"Restore" else "Expand")},{more=false;full=!full})
                if(!inline)DropdownMenuItem({Text(if(smooth)"Use raw samples" else "Smooth traces")},{more=false;smoothing(!smooth)})
                DropdownMenuItem({Text(if(precision)"Hide precision controls" else "Precision controls")},{more=false;precision=!precision})
                DropdownMenuItem({Text(if(tips)"Hide instructions" else "Show instructions")},{more=false;tips=!tips;h.prefs.edit().putBoolean("graphTips",tips).apply()})
                DropdownMenuItem({Text(if(stack)"Overlay traces" else "Stacked traces")},{more=false;stack=!stack;h.prefs.edit().putBoolean("graphStack",stack).apply()})
                DropdownMenuItem({Text("Energy and charge")},{more=false;preset(24)})
                HorizontalDivider()
                DropdownMenuItem({Text("Jump to peak")},{more=false;step(s.peak)})
                DropdownMenuItem({Text(if(ref<0)"Set reference" else "Clear reference")},{more=false;following=false;ref=if(ref<0)index else -1})
                HorizontalDivider()
                if(!file.isKm)DropdownMenuItem({Text("Export CSV")},{more=false;h.saveCSV(file)})
                if(file.isKm){
                    DropdownMenuItem({Text("Export processed CSV")},{more=false;h.saveCSV(file)})
                    KmExport(h,file,true)
                }
                DropdownMenuItem({Text("Export image")},{more=false;export()})
            }
        }
    }
    if(alternate!=null)CounterChanges(h,alternate,processed,events,uncertain,diagnostics,marker,{marker=null},::step)
    val total=s.value(s.size-1,3)
    val part=s.value(index,3)
    var touching by remember{mutableStateOf(false)}
    val sliderSource=remember{MutableInteractionSource()}
    val sliding by sliderSource.collectIsDraggedAsState()
    val status=when{
        touching || sliding -> "Inspecting"
        following -> "Live"
        else -> "Selected"
    }
    if(active)Line{
        Text(if(following)"● Following live" else "Recording continues",Modifier.weight(1f),color=voltageInk())
        if(!following)TextButton({follow()}){Text("Return to live")}
    }

    val sampleTime=if(s.raw(index)%1000==0L)shortDuration(s.raw(index)) else graphTime(s.raw(index))
    val w=Window(left,span)
    val progress=if(total>0&&part.isFinite())(part/total).coerceIn(0.0,1.0).toFloat() else 0f
    val navPins=remember{DoubleArray(12)}
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
      val viewport=maxHeight
      val density=LocalDensity.current
      var controlsPx by remember{mutableIntStateOf(0)}
      var noticePx by remember{mutableIntStateOf(0)}
      var footerPx by remember{mutableIntStateOf(0)}
      Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())){
        Column(Modifier.fillMaxWidth().onSizeChanged{controlsPx=it.height},verticalArrangement=Arrangement.spacedBy(6.dp)){
        val tick=LocalHapticFeedback.current
        if(!full){
            if(!compact && config.screenHeightDp>=680 && config.screenWidthDp>=350 && density.fontScale<=1.15f){
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()){
                    presets.forEachIndexed{i,(name,bits)->
                        SegmentedButton(selected=mask==bits && (name!="Custom"||bits !in listOf(12,7,15,24,63)),onClick={preset(bits)},
                            shape=SegmentedButtonDefaults.itemShape(i,presets.size),icon={},contentPadding=PaddingValues(horizontal=1.dp)){
                            Reading(name,Modifier.fillMaxWidth(),MaterialTheme.typography.labelMedium,align=TextAlign.Center)
                        }
                    }
                }
            }
            for(row in 0 until 6/columns)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                for(k in row*columns until (row+1)*columns){
                    val bit=1 shl k
                    val on=mask and bit!=0
                    fun change(n:Int){
                        mask=n
                        customMask=n
                        h.prefs.edit().putInt("graphMask",n).putInt("graphCustomMask",n).apply()
                    }
                    val shape=RoundedCornerShape(11.dp)
                    Column(Modifier.weight(1f).height(if(compact)52.dp else 64.dp)
                        .semantics{selected=on}
                        .border(1.dp,if(on)tint[k].copy(alpha=.74f) else mesh,shape)
                        .background(if(on)tint[k].copy(alpha=.12f).compositeOver(paper) else paper,shape)
                        .combinedClickable(onClick={solo=0;if(mask!=bit){tick.performHapticFeedback(HapticFeedbackType.TextHandleMove);change(mask xor bit)}},onLongClick={tick.performHapticFeedback(HapticFeedbackType.LongPress);if(mask==bit){mask=if(solo!=0)solo else 63;solo=0}else{if(solo==0)solo=mask;mask=bit}}).padding(horizontal=7.dp),verticalArrangement=Arrangement.Center){
                        val ink=if(on)tint[k] else Color(0xffd1dae5)
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(on,null,Modifier.size(14.dp).graphicsLayer{scaleX=.65f;scaleY=.65f},colors=CheckboxDefaults.colors(checkedColor=ink,uncheckedColor=tint[k].copy(alpha=.7f),checkmarkColor=night))
                            Spacer(Modifier.width(4.dp))
                            Reading(Focus.names[k],Modifier.weight(1f),MaterialTheme.typography.labelMedium.copy(fontWeight=FontWeight.SemiBold),ink,androidx.compose.ui.text.style.TextAlign.Start)
                        }
                        Spacer(Modifier.height(if(compact)1.dp else 5.dp))
                        val valueInk=if(!on)Color(0xffdfe7f1) else if(theme==MeterPalette.Contrast || k==2 && theme!=MeterPalette.Original) theme.text else ink
                        val v=s.value(index,k)
                        val number=if(!v.isFinite())"—" else if(v==0.0)"0" else Engine.fmt(listOf("%.4f","%.4f","%.4f","%.6f","%.3f","%.4f")[k],v)
                        Row(verticalAlignment=Alignment.CenterVertically){
                            val available=(config.screenWidthDp-24f)/columns-20f-if(v.isFinite())32f else 0f
                            val size=min(if(compact)15f else 18f,available/(.55f*number.length)).coerceAtLeast(10f)
                            Reading(number,Modifier.weight(1f).alignByBaseline(),MaterialTheme.typography.titleMedium.copy(fontSize=with(LocalDensity.current){size.dp.toSp()},fontWeight=FontWeight.Bold),valueInk,androidx.compose.ui.text.style.TextAlign.Start)
                            if(v.isFinite())Text(Focus.units[k],Modifier.padding(start=3.dp).alignByBaseline(),style=MaterialTheme.typography.labelMedium,color=valueInk,maxLines=1)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f).padding(start=6.dp)){
                Reading("$status · $sampleTime",Modifier.fillMaxWidth().height(25.dp),MaterialTheme.typography.titleSmall.copy(fontWeight=FontWeight.SemiBold),MaterialTheme.colorScheme.primary,androidx.compose.ui.text.style.TextAlign.Start)
                Reading("Sample %,d of %,d".format(index+1,s.size),Modifier.fillMaxWidth(),MaterialTheme.typography.labelSmall,guide,androidx.compose.ui.text.style.TextAlign.Start)
            }
            var menu by remember{mutableStateOf(false)}
            Box{
                TextButton({menu=true},contentPadding=PaddingValues(horizontal=3.dp)){
                    Text(if(mode==0&&pins.any{it.isFinite()})"Y-axis •" else Focus.modes[mode],fontSize=13.sp)
                    Icon(Icons.Default.ArrowDropDown,null,Modifier.size(18.dp))
                }
                DropdownMenu(menu,{menu=false}){
                    Focus.modes.forEachIndexed{i,label->
                        DropdownMenuItem(text={Text(label+" · "+listOf("Typical values","Include outliers","Include zero")[i])},onClick={
                            mode=i;menu=false
                        })
                    }
                    DropdownMenuItem({Text("Edit limits…")},{menu=false;settings=true})
                }
            }
            Row(Modifier.background(panel.copy(alpha=.45f),RoundedCornerShape(9.dp)),verticalAlignment=Alignment.CenterVertically){
                val canReset=span<s.durationMs()
                val canZoom=span>s.minStep
                val accent=theme.action
                IconButton({zoom(.5)},enabled=canReset){Text("−",fontSize=24.sp,color=if(canReset)accent else pale.copy(alpha=.6f))}
                VerticalDivider(Modifier.height(20.dp),color=mesh)
                IconButton({zoom(2.0)},enabled=canZoom){Icon(Icons.Default.Add,"Zoom in",tint=if(canZoom)accent else pale.copy(alpha=.6f))}
                VerticalDivider(Modifier.height(20.dp),color=mesh)
                TextButton({zoom(0.0)},enabled=canReset,contentPadding=PaddingValues(horizontal=6.dp)){Text(if(compact)"Reset" else "Reset zoom",fontSize=13.sp,color=if(canReset)accent else pale.copy(alpha=.85f))}
            }
        }
        }
        // Reserve the actual measured controls and navigator before sizing the plot.
        // Stacked traces and short windows can still scroll to preserve readable lanes.
        val reserved=with(density){(controlsPx+footerPx+noticePx).toDp()}
        val minimum=if(stack)(mask.countOneBits()*100).dp else if(compact)108.dp else 160.dp
        val height=(viewport-reserved).coerceAtLeast(minimum)
        Column(Modifier.fillMaxWidth().drawWithContent{layer.record{this@drawWithContent.drawContent()};drawLayer(layer)}.background(MaterialTheme.colorScheme.surface)){
            Chart(s,w,index,ref,mask,mode,pins,stack,smooth,false,height,{noticePx=it},
                {empty->if(empty){preset(4);zoom(0.0)}else mode=1},::move,inspect={touching=it},showTooltip=touching)
            Column(Modifier.fillMaxWidth().onSizeChanged{footerPx=it.height}){
                Chart(s,w,index,ref,mask,Focus.NAV,navPins,false,false,true,if(compact)40.dp else 64.dp,fit={},move=::move,
                    markers=if(showMarks)markers else emptyList(),onMarker={step(it);marker=it})
                val start=left.toLong()
                val end=min(s.end,(left+span).toLong())
                Row(Modifier.fillMaxWidth().heightIn(min=if(compact)37.dp else 36.dp).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf("Start" to start,"End" to end,"Width" to end-start).forEachIndexed{i,(label,t)->
                        val align=when(i){
                            0->androidx.compose.ui.text.style.TextAlign.Start
                            1->androidx.compose.ui.text.style.TextAlign.Center
                            else->androidx.compose.ui.text.style.TextAlign.End
                        }
                        Column(Modifier.weight(1f)){
                            Text(label,Modifier.fillMaxWidth(),textAlign=align,style=MaterialTheme.typography.labelSmall)
                            Reading(if(precision||t%1000!=0L)time(t) else shortDuration(t),Modifier.fillMaxWidth(),MaterialTheme.typography.labelMedium.copy(fontWeight=FontWeight.SemiBold),if(i==2&&span<s.durationMs())MaterialTheme.colorScheme.primary else guide,align)
                        }
                    }
                }
                if(summary && !compact && !full)SessionLine(s)
                if(full)Reading("$status · "+time(s.raw(index))+Engine.fmt("   %.4f V   %.4f A   %.4f W",s.value(index,0),s.value(index,1),s.value(index,2)),Modifier.fillMaxWidth().height(22.dp),MaterialTheme.typography.bodySmall,align=TextAlign.Start)
                if(full)Reading(s.wh(index)+" · "+s.share(index),Modifier.fillMaxWidth().height(22.dp),MaterialTheme.typography.titleSmall,energyInk(),TextAlign.Start)
            }
        }
        if(tips){
                    Text("Tap a tile to toggle its trace. Hold to isolate or restore.\nDrag to inspect. Pinch to zoom. Slide two fingers to pan.",Modifier.fillMaxWidth().padding(bottom=8.dp),textAlign=androidx.compose.ui.text.style.TextAlign.Center,style=MaterialTheme.typography.bodySmall)
                }
        val first=s.lower(left).coerceAtMost(s.size-1)
        val last=(s.lower(floor(left+span)+1)-1).coerceAtMost(s.size-1)
        if(full && summary && !compact)SessionLine(s)
        if(summary && last>first)Small(Engine.fmt("Visible · %,d samples · %.6f Wh · %.3f mAh",last-first+1,s.value(last,3)-s.value(first,3),s.value(last,4)-s.value(first,4)))
        if(precision)Slider(((s.time(index)-s.first)/s.durationMs()).toFloat().coerceIn(0f,1f),{s.pick(s.first+it*s.durationMs());step(s.at)},interactionSource=sliderSource)
        if(summary)h.prefs.getString("meter:"+file.name,null)?.let{Text("Meter    "+it)}
        TextButton({export()}){Text("Export PNG")}
        if(summary)Text("Calculated    "+s.wh(s.size-1)+if(s.finalMicroAh>=0)Engine.fmt(" · %.3f mAh",s.finalMicroAh/1000.0) else "")
        if(smooth)Small("Smoothed trace · raw readings")
      }
    }
    if(summary || precision || ref>=0){
        LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth().height(4.dp)
            .semantics{contentDescription="Energy share"},color=energyInk(),gapSize=0.dp,drawStopIndicator={})
    }
    if(!summary && !precision && ref<0)TextButton({summary=true;h.prefs.edit().putBoolean("viewerSummary",true).apply()}){
        Text("›  Energy and session statistics")
    }else Row(verticalAlignment=Alignment.CenterVertically){
        TextButton({step(index-1)},enabled=index>0){Text("‹",fontSize=23.sp,modifier=Modifier.semantics{contentDescription="Previous sample"})}
        Column(Modifier.weight(1f).clickable{precision=!precision}.padding(vertical=3.dp)){
            if(precision)Reading(time(s.raw(index))+" · #"+(index+1),Modifier.fillMaxWidth(),MaterialTheme.typography.labelMedium,guide,androidx.compose.ui.text.style.TextAlign.Start)
            Reading(s.wh(index)+" · "+s.share(index),Modifier.fillMaxWidth().height(24.dp),MaterialTheme.typography.titleSmall.copy(fontWeight=FontWeight.Bold),energyInk(),androidx.compose.ui.text.style.TextAlign.Start)
        }
        TextButton({following=false;ref=if(ref<0)index else -1}){Text(if(ref<0 && config.screenWidthDp>=400 && LocalDensity.current.fontScale<=1.05f)"Set reference" else if(ref<0)"Ref" else "Clear")}
        TextButton({step(index+1)},enabled=index<s.size-1){Text("›",fontSize=23.sp,modifier=Modifier.semantics{contentDescription="Next sample"})}
    }

    if(ref>=0)Reading(Engine.fmt("Δ %+.3f s   %+.6f Wh   %+.4f W",(s.raw(index)-s.raw(ref))/1000.0,part-s.value(ref,3),s.value(index,2)-s.value(ref,2)),Modifier.fillMaxWidth().height(22.dp),MaterialTheme.typography.labelLarge,align=TextAlign.Start)
    if(settings){
        var choice by remember{mutableIntStateOf(mode)}
        var chosenMask by remember{mutableIntStateOf(mask)}
        val fields=remember{pins.map{if(it.isFinite())it.toString() else ""}.toMutableStateList()}
        val limits=DoubleArray(12){i->val t=fields[i].trim();if(t.isEmpty())Double.NaN else t.replace(',','.').toDoubleOrNull()?.takeIf{it.isFinite()}?:Double.POSITIVE_INFINITY}
        ModalBottomSheet(onDismissRequest={settings=false},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
            Column(Modifier.padding(horizontal=18.dp).imePadding()){
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("Chart settings",style=MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        FilterChip(stack,{stack=!stack;h.prefs.edit().putBoolean("graphStack",stack).apply()},{Text(if(stack)"Stacked" else "Overlay")})
                        FilterChip(smooth,{smoothing(!smooth)},{Text(if(smooth)"Smooth" else "Raw")})
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        Focus.modes.forEachIndexed{i,t->FilterChip(i==choice,{choice=i},{Text(t)})}
                    }
                    Text("Trace presets",style=MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        for((label,bits) in listOf("Power" to 12,"Electrical" to 7,"V/A/W/Wh" to 15,"Capacity" to 24,"All" to 63,"Custom" to customMask)){
                            FilterChip(chosenMask==bits&&(label!="Custom"||customMask !in listOf(12,7,15,24,63)),{chosenMask=bits},{Text(label)})
                        }
                    }
                    Text("Limits apply in Auto. Leave either side blank to follow the data.")
                    for(k in 0..5){
                        Text(Focus.names[k]+" · "+Focus.units[k])
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            for(i in 2*k..2*k+1)OutlinedTextField(fields[i],{fields[i]=it},Modifier.weight(1f),singleLine=true,isError=!Focus.valid(limits[2*k],limits[2*k+1]),label={Text(if(i%2==0)"Min" else "Max")})
                        }
                    }
                }
                Row{
                    TextButton({fields.indices.forEach{fields[it]=""};choice=0}){Text("Clear limits")}
                    Button({
                        if(mask!=chosenMask)preset(chosenMask)
                        mode=choice;pins=limits;settings=false
                    },enabled=(0..5).all{Focus.valid(limits[2*it],limits[2*it+1])}){Text("Apply")}
                }
            }
        }
    }
}


@Composable private fun SessionLine(s:Series){
    val active by produceState(0L,s){
        value=withContext(Dispatchers.Default){runInterruptible{s.activeDurationMs()}}
    }
    val last=s.size-1
    val energy=s.value(last,3)
    val values=listOf(
        s.wh(last),
        if(s.finalMicroAh>=0)Engine.fmt("%.3f mAh",s.finalMicroAh/1000.0) else "—",
        if(active>0 && energy.isFinite())Engine.fmt("%.3f W active avg",energy*3600000/active) else "—",
        if(s.maxPower.isFinite())Engine.fmt("%.3f W peak",s.maxPower) else "—")
    Column(Modifier.fillMaxWidth().heightIn(min=44.dp).padding(horizontal=4.dp),verticalArrangement=Arrangement.Center){
        Text("Full session · "+shortDuration(s.sourceEnd-s.raw(0)),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        for(group in values.chunked(if(LocalDensity.current.fontScale>1.15f || LocalConfiguration.current.screenWidthDp<380)2 else 4)){
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                group.forEach{Reading(it,Modifier.weight(1f),MaterialTheme.typography.labelMedium,align=TextAlign.Start)}
            }
        }
    }
}
