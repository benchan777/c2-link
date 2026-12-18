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

@Composable private fun palette()=listOf(voltageInk(),currentInk(),outputInk(),energyInk(),chargeInk(),inputInk())
private val plotInk=listOf(0xff76ed91,0xffff974a,0xff38dce6,0xffd5b4ff,0xffffa5cd,0xff81afff).map{Color(it)}
private val night=Color(0xff111924)
private val panel=Color(0xff192330)
private val mesh=Color(0xff3a485a)
private val pale=Color(0xffe8eef7)
// Display precision follows tick spacing. Cursor values still use the raw sample.
internal fun axisLabel(value:Double,step:Double):String {
    if(!value.isFinite())return "—"
    val decimals=if(step>0)ceil(-log10(step)).toInt().coerceIn(0,10) else 0
    return java.math.BigDecimal.valueOf(value)
        .setScale(decimals+1,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

private fun time(t:Long)=Engine.duration(t)+Engine.fmt(".%03d",t%1000)
private fun DrawScope.tick(m:TextMeasurer,s:String,x:Float,y:Float,color:Color){
    drawText(m,s,Offset(x,y),style=TextStyle(fontSize=12.sp,color=color),maxLines=1,softWrap=false)
}

@Composable fun LiveGraph(h:Home){
    val tint=plotInk
    val paper=panel
    val grid=mesh
    val guide=MaterialTheme.colorScheme.onSurface
    var frozen by remember{mutableStateOf<Review?>(null)}
    var change by remember{mutableIntStateOf(0)}
    LaunchedEffect(h){while(true){delay(240);if(frozen?.owner!==h.s?.e)frozen=null; change++}}
    var range by rememberSaveable{mutableIntStateOf(h.prefs.getInt("rangeSec",60))}
    fun current(e:Engine)=Review(e).apply{zoom(60.0/range,1.0,1.0)}
    val v=remember(change,frozen,range){frozen?:h.s?.e?.let{current(it)}}
    val measure=rememberTextMeasurer()
    Column(Modifier.fillMaxWidth()){
        if(frozen!=null)Line{
            Small(Engine.fmt("Inspecting · %.1f s",(v?.span?:60000.0)/1000.0),Modifier.weight(1f))
            TextButton({frozen=null}){Text("Go live")}
        }else{
            Line{
                for(n in listOf(15,30,60)){
                    FilterChip(range==n,{range=n;h.prefs.edit().putInt("rangeSec",n).apply()},{Text("${n}s")},Modifier.weight(1f))
                }
            }
            if(h.s?.fresh()==true)Small(Engine.fmt("%.2f SPS received",h.s.e.sps()))
        }
        Canvas(Modifier.fillMaxWidth().height(168.dp).pointerInput(range){
            fun freeze():Review? {
                val e=h.s?.e?:return null
                if(e.graph.isEmpty())return null
                return frozen?:current(e).also{frozen=it}
            }
            fun pos(x:Float)=((x-72.dp.toPx())/max(1f,size.width-72.dp.toPx())).coerceIn(0f,1f).toDouble()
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
            }
        }){
            val l=72.dp.toPx()
            val w=size.width-l
            for(k in 0..2){
                val y=size.height*k/3+6.dp.toPx()
                val height=size.height/3-14.dp.toPx()
                for(i in 0..2)drawLine(grid,Offset(l,y+i*height/2),Offset(size.width,y+i*height/2))
                val maxY=max(.001,(v?.points?.filter{it.time>=v.left&&it.time<=v.left+v.span}?.maxOfOrNull{it.v[k]}?:0.0)*1.06)
                tick(measure,if(v==null||v.points.isEmpty())"— "+Focus.units[k] else Engine.fmt("%.3f %s",maxY,Focus.units[k]),0f,y,tint[k])
                if(v!=null&&w>0)clipRect(l,y,size.width,y+height){
                    var prev:Offset?=null
                    for(a in v.points){
                        val p=Offset(l+((a.time-v.left)/v.span*w).toFloat(),y+height*(1-(a.v[k]/maxY).toFloat()))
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
private class Render(val data:Series,val frame:Focus.Frame,val lanes:Boolean,val smooth:Boolean,val width:Int,val height:Int,val margin:Float,val inset:Float){
    val traces=mutableListOf<Trace>()
    init {
        val lane=height.toFloat()/if(lanes)frame.mask.countOneBits() else 1
        for(k in 0..5){
            val axis=frame.axes[k]?:continue
            val top=inset+if(lanes)lane*traces.size else 0f
            val h=max(1f,lane-2*inset)
            val line=Path();val marks=Path()
            val len=(width-margin).coerceAtLeast(1f)
            Focus.path(data,k,axis,frame.l,frame.r,frame.left,frame.span,len.toInt(),smooth){_,start,side,x,y->
                val px=margin+len*x.toFloat();val py=top+h*y.toFloat()
                if(start){line.moveTo(px,py);line.lineTo(px+.5f,py)}else line.lineTo(px,py)
                if(side!=0){marks.moveTo(px-5,py+side*8);marks.lineTo(px,py);marks.lineTo(px+5,py+side*8)}
            }
            traces.add(Trace(k,line,marks,top,h))
        }
    }
}

@Composable private fun Chart(data:Series,window:Window,index:Int,ref:Int,mask:Int,style:Int,pins:DoubleArray,stack:Boolean,smooth:Boolean,nav:Boolean,height:Dp,noticeHeight:(Int)->Unit={},fit:()->Unit,move:(Int,Window)->Unit){
    val tint=plotInk
    val paper=panel
    val grid=mesh
    val guide=pale
    val margin=with(LocalDensity.current){if(nav||!stack)0f else 70.dp.toPx()}
    val inset=with(LocalDensity.current){if(nav)4.dp.toPx() else 24.dp.toPx()}
    val viewport=if(nav)Window(data.first.toDouble(),data.durationMs()) else window
    var size by remember{mutableStateOf(IntSize.Zero)}
    val current by rememberUpdatedState(window)
    val pointer by rememberUpdatedState(index)
    val send by rememberUpdatedState(move)
    val haptics=LocalHapticFeedback.current
    val labels=rememberTextMeasurer()
    val divisions=((height.value-52)/54).toInt().coerceIn(3,8)
    val model by produceState<Render?>(null,data,viewport,size,mask,style,pins,stack,smooth){
        if(size.width>margin && size.height>0)value=withContext(Dispatchers.Default){
            val f=Focus.Frame(data,mask,viewport.left,viewport.span,style,pins,if(nav)8 else divisions)
            Render(data,f,stack,smooth,size.width,size.height,margin,inset)
        }
    }
    val ids=(0..5).filter{mask and (1 shl it)!=0}
    val count=(ids.size+1)/2
    val width=min(52f,LocalConfiguration.current.screenWidthDp*.42f/ids.size).dp
    @Composable fun axes(group:List<Int>){
        if(!nav&&!stack) for(k in group){
            val axis=model?.frame?.axes?.get(k)
            val align=if(group.first()==ids.first())androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Start
            Column(Modifier.width(width).height(height).padding(horizontal=3.dp)){
                Reading(Focus.units[k],Modifier.fillMaxWidth(),MaterialTheme.typography.labelSmall,tint[k],align)
                Column(Modifier.weight(1f).padding(bottom=16.dp),verticalArrangement=Arrangement.SpaceBetween){
                    for(i in 0..divisions){
                        val v=if(axis?.present==true)axisLabel(axis.top-(axis.top-axis.bottom)*i/divisions,(axis.top-axis.bottom)/divisions) else "—"
                        Reading(v,Modifier.fillMaxWidth(),MaterialTheme.typography.labelSmall.copy(fontSize=min(11f,(width.value-6)/(.59f*v.length)).sp),tint[k],align)
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().background(if(nav)panel else night,RoundedCornerShape(6.dp))){
    axes(ids.take(count))
    Canvas(Modifier.weight(1f).height(height).onSizeChanged{size=it}
        .pointerInput(data,nav,margin){
            fun pos(x:Float)=((x-margin)/max(1f,size.width-margin)).coerceIn(0f,1f).toDouble()
            var lastTap=-1000L;var lastX=0.0;var lastTick=-1000L
            awaitEachGesture{
                val down=awaitFirstDown()
                if(!nav)down.consume()
                val base=current
                val total=data.durationMs()
                val anchor=data.first+pos(down.position.x)*total
                val tolerance=if(base.span/total*size.width>36.dp.toPx()) min(24.dp.toPx()/size.width*total,.28*base.span) else -1.0
                val end=base.left+base.span
                val action=when{
                    base.span>=total->0
                    abs(anchor-base.left)<tolerance&&abs(anchor-base.left)<=abs(anchor-end)->1
                    abs(anchor-end)<tolerance->2
                    anchor in base.left..end->3
                    else->0
                }
                var drag=false;var pinch=false
                data.left=base.left;data.span=base.span;data.at=pointer
                val before=pointer
                if(!nav){data.pick(base.left+pos(down.position.x)*base.span);send(data.at,base)}
                do{
                    val event=awaitPointerEvent()
                    val p=event.changes.first()
                    val delta=p.position-down.position
                    if(!nav&&!pinch&&event.changes.size==1&&abs(delta.y)>viewConfiguration.touchSlop&&abs(delta.x)<2.dp.toPx())break
                    if(abs(delta.x)>(if(nav)4.dp.toPx() else 0f)||event.changes.size>1)drag=true
                    val x=pos(p.position.x)
                    if(nav){
                        val t=data.first+x*total
                        if(!drag&&!p.pressed){data.move(t-base.span/2);data.pick(t)}
                        else if(drag)when(action){
                            1->data.section(min(t,end-data.minStep),end)
                            2->data.section(base.left,max(t,base.left+data.minStep))
                            3->data.move(base.left+t-anchor)
                            else->data.section(anchor,t)
                        }
                    }else if(event.changes.size>=2){
                        pinch=true
                        val center=event.calculateCentroid()
                        if(center.x.isFinite()){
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
            }
        }){
        val r=model?:return@Canvas
        val w=this.size.width-margin
        for(trace in r.traces){
            val k=trace.k
            val a=r.frame.axes[k]
            if(!nav&&(stack||trace==r.traces.first())){
                val divisions=if(stack) (if(trace.height<90.dp.toPx())1 else 4) else divisions
                for(i in 0..divisions){
                    val y=trace.top+trace.height*i/divisions
                    drawLine(grid,Offset(margin,y),Offset(this.size.width,y),pathEffect=PathEffect.dashPathEffect(floatArrayOf(5f,6f)))
                    if(stack)tick(labels,if(a.present)axisLabel(a.top-(a.top-a.bottom)*i/divisions,(a.top-a.bottom)/divisions)+" "+Focus.units[k] else "—",0f,y-6.dp.toPx(),tint[k])
                }
                val labelWidth=if(r.frame.span<1000)90.dp.toPx() else 72.dp.toPx()
                val ticks=min((w/labelWidth).toInt().coerceIn(1,9),max(1,(r.frame.span/1000).toInt()))
                for(i in 0..ticks){
                    val x=margin+w*i/ticks
                    drawLine(grid,Offset(x,trace.top),Offset(x,trace.top+trace.height))
                    if(!stack||trace==r.traces.last()){
                        val t=(r.frame.left+r.frame.span*i/ticks).toLong()
                        val label=if(r.frame.span<1000)time(t).removePrefix("00:00:") else Engine.duration(t).removePrefix("00:")
                        val style=TextStyle(fontSize=10.dp.toSp(),color=guide.copy(alpha=.8f))
                        val measured=labels.measure(label,style)
                        drawText(measured,topLeft=Offset((x-measured.size.width/2).coerceIn(0f,max(0f,this.size.width-measured.size.width)),this.size.height-17.dp.toPx()))
                    }
                }
            }
            drawPath(trace.line,tint[k],style=Stroke((if(nav).85f else if(k==3)2f else if(ids.size==1)1.65f else 1.18f).dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
            drawPath(trace.marks,tint[k],style=Stroke(2.dp.toPx()))
        }
        if(nav){
            val x=((window.left-data.first)/viewport.span*w).toFloat()
            val dx=(window.span/viewport.span*w).toFloat()
            val shade=paper.copy(alpha=.76f)
            drawRect(shade,size=Size(x,this.size.height))
            drawRect(shade,Offset(x+dx,0f),Size(max(0f,w-x-dx),this.size.height))
            drawRect(guide.copy(alpha=.9f),Offset(x,0f),Size(dx,this.size.height),style=Stroke(1.dp.toPx()))
        }
        if(ref>=0){
            val fx=margin+w*((data.time(ref)-r.frame.left)/r.frame.span).toFloat()
            if(fx in margin..this.size.width)drawLine(tint[0],Offset(fx,0f),Offset(fx,this.size.height),1.5.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(),4.dp.toPx())))
        }
        val frac=if(data.size==1).5 else (data.time(index)-r.frame.left)/r.frame.span
        if(frac in 0.0..1.0){
            val x=margin+w*frac.toFloat()
            drawLine(if(nav)guide else Color(0xffffc56b),Offset(x,0f),Offset(x,this.size.height),1.dp.toPx())
            if(!nav)for(t in r.traces){
                val v=data.value(index,t.k)
                if(v.isFinite()){
                    val point=Offset(x,t.top+r.frame.axes[t.k].y(v,v).toFloat()*t.height)
                    drawCircle(paper,6.dp.toPx(),point)
                    drawCircle(tint[t.k],4.dp.toPx(),point)
                }
            }
        }
    }
    axes(ids.drop(count))
    }
    if(!nav)Box(Modifier.onSizeChanged{noticeHeight(it.height)}){model?.frame?.let{f->
        if(!f.present||f.clipped>0)Text(if(!f.present)"No readings" else "${f.clipped} outside scale · Fit all",modifier=Modifier.clickable(enabled=f.clipped>0,onClick=fit),color=outputInk(),fontSize=12.sp)
    }}
}

@Composable internal fun Viewer(h:Home,file:File,back:()->Unit){
    val length=rememberSaveable(file){file.length()}
    var data by remember(file){mutableStateOf<Series?>(null)}
    var failed by remember{mutableStateOf(false)}
    LaunchedEffect(file){
        try{ data=withContext(Dispatchers.IO){runInterruptible{Series.load(file,h.cacheDir,length)}} }
        catch(e:java.io.IOException){failed=true}
    }
    Scaffold{padding->
        Column(Modifier.padding(padding).padding(horizontal=12.dp).fillMaxSize()){
            val s=data
            if(s==null){
                TextButton(back){Text("Back")}
                Text(if(failed)"Could not read this recording." else "Loading samples…")
            }else RecordingGraph(h,file,s,back)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalFoundationApi::class)
@Composable private fun ColumnScope.RecordingGraph(h:Home,file:File,s:Series,back:()->Unit){
    val tint=plotInk
    val paper=panel
    val guide=MaterialTheme.colorScheme.onSurface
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
    val landscape=config.screenWidthDp>config.screenHeightDp
    var full by rememberSaveable{mutableStateOf(false)}
    val layer=rememberGraphicsLayer()
    val scope=rememberCoroutineScope()
    fun move(i:Int,w:Window){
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
                val image=layer.toImageBitmap().asAndroidBitmap()
                withContext(Dispatchers.IO){File(h.cacheDir,"chart.png").outputStream().use{check(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}}
                h.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("image/png").putExtra(Intent.EXTRA_TITLE,"C2-Link.png"),17)
            }catch(e:Exception){h.say("Could not export graph")}
        }
    }
    val columns=if(config.screenWidthDp>=660)6 else 3
    val compact=columns==6 && config.screenHeightDp<540
    val inline=!compact && config.screenWidthDp>=370 && LocalDensity.current.fontScale<=1.15f
    var more by remember{mutableStateOf(false)}
    Row(verticalAlignment=Alignment.CenterVertically){
        IconButton(back){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Back")}
        Column(Modifier.weight(1f)){
            Text(h.title(file),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall.copy(fontSize=15.sp))
            Reading(java.text.SimpleDateFormat("MMM d · h:mm a",java.util.Locale.getDefault()).format(java.util.Date(h.prefs.recorded(file))),Modifier.fillMaxWidth(),MaterialTheme.typography.labelSmall,align=androidx.compose.ui.text.style.TextAlign.Start)
        }
        if(inline&&!settings)SingleChoiceSegmentedButtonRow(Modifier.width(156.dp)){
            listOf("Raw","Smooth").forEachIndexed{i,label->
                SegmentedButton(selected=smooth==(i==1),onClick={smoothing(i==1)},shape=SegmentedButtonDefaults.itemShape(i,2),icon={}){Text(label)}
            }
        }
        Box{
            IconButton({more=true}){Icon(Icons.Default.MoreVert,"Viewer options")}
            DropdownMenu(more,{more=false}){
                DropdownMenuItem({Text("Chart")},{more=false;settings=true})
                DropdownMenuItem({Text(if(full)"Restore" else "Expand")},{more=false;full=!full})
                DropdownMenuItem({Text("Peak")},{more=false;step(s.peak)})
                DropdownMenuItem({Text("Export image")},{more=false;export()})
            }
        }
    }
    val total=s.value(s.size-1,3)
    val part=s.value(index,3)
    val w=Window(left,span)
    val progress=if(total>0&&part.isFinite())(part/total).coerceIn(0.0,1.0).toFloat() else 0f
    val navPins=remember{DoubleArray(12)}
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
      val viewport=maxHeight
      val density=LocalDensity.current
      var controlsPx by remember{mutableIntStateOf(0)}
      var noticePx by remember{mutableIntStateOf(0)}
      var footerPx by remember{mutableIntStateOf(0)}
      Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.fillMaxWidth().onSizeChanged{controlsPx=it.height},verticalArrangement=Arrangement.spacedBy(6.dp)){
        if(!full){
            for(row in 0 until 6/columns)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                for(k in row*columns until (row+1)*columns){
                    val bit=1 shl k
                    val on=mask and bit!=0
                    fun change(n:Int){mask=n;h.prefs.edit().putInt("graphMask",mask).apply()}
                    val shape=RoundedCornerShape(11.dp)
                    Column(Modifier.weight(1f).height(if(compact)52.dp else 64.dp)
                        .semantics{selected=on}
                        .border(1.dp,if(on)tint[k].copy(alpha=.74f) else mesh,shape)
                        .background(if(on)tint[k].copy(alpha=.12f).compositeOver(paper) else paper,shape)
                        .combinedClickable(onClick={if(mask!=bit){solo=0;change(mask xor bit)}},onLongClick={if(mask==bit){mask=if(solo!=0)solo else 63;solo=0}else{if(solo==0)solo=mask;mask=bit}}).padding(horizontal=7.dp),verticalArrangement=Arrangement.Center){
                        val ink=if(on)tint[k] else Color(0xffb2c0d2)
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(on,null,Modifier.size(14.dp).graphicsLayer{scaleX=.65f;scaleY=.65f},colors=CheckboxDefaults.colors(checkedColor=ink,uncheckedColor=ink,checkmarkColor=night))
                            Spacer(Modifier.width(4.dp))
                            Reading(Focus.names[k],Modifier.weight(1f),MaterialTheme.typography.labelMedium,ink,androidx.compose.ui.text.style.TextAlign.Start)
                        }
                        val v=s.value(index,k)
                        val formatted=if(!v.isFinite())"—" else Engine.fmt(listOf("%.4f","%.4f","%.4f","%.6f","%.3f","%.4f")[k],v)+" "+Focus.units[k]
                        val size=min(if(compact)15f else 18f,(config.screenWidthDp-24f-20*columns)/columns/(.60f*formatted.length))
                        Reading(formatted,Modifier.fillMaxWidth(),MaterialTheme.typography.titleMedium.copy(fontSize=with(LocalDensity.current){size.dp.toSp()}),ink,androidx.compose.ui.text.style.TextAlign.Start)
                    }
                }
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.horizontalScroll(rememberScrollState())){
            Column{
                Text(time(s.raw(index)),style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
                Small("Sample "+(index+1)+" of "+s.size)
            }
            var menu by remember{mutableStateOf(false)}
            Box{
                TextButton({menu=true}){Text(Focus.modes[mode]+" ▾")}
                DropdownMenu(menu,{menu=false}){Focus.modes.forEachIndexed{i,label->
                    DropdownMenuItem(text={Text(label)},onClick={mode=i;menu=false})
                }}
            }
            Row(Modifier.background(panel,RoundedCornerShape(12.dp)),verticalAlignment=Alignment.CenterVertically){
            CompositionLocalProvider(LocalContentColor provides pale){
            IconButton({zoom(.5)},enabled=span<s.durationMs()){Text("−",fontSize=22.sp,color=if(span<s.durationMs())pale else mesh)}
            IconButton({zoom(2.0)}){Text("+",fontSize=22.sp,color=plotInk[2])}
            TextButton({zoom(0.0)}){Text("Reset",color=pale)}
            }
            }

        }
        if(smooth)Small("Smoothed trace · raw readings")
        }
        // Reserve the actual measured controls and navigator before sizing the plot.
        // Stacked traces and short windows can still scroll to preserve readable lanes.
        val reserved=with(density){(controlsPx+footerPx+noticePx).toDp()}
        val minimum=if(stack)(mask.countOneBits()*100).dp else if(compact)120.dp else 160.dp
        val height=(viewport-reserved-12.dp).coerceAtLeast(minimum)
        Column(Modifier.fillMaxWidth().drawWithContent{layer.record{this@drawWithContent.drawContent()};drawLayer(layer)}.background(MaterialTheme.colorScheme.surface).padding(horizontal=1.dp)){
            Chart(s,w,index,ref,mask,mode,pins,stack,smooth,false,height,{noticePx=it},{mode=1},::move)
            Column(Modifier.fillMaxWidth().onSizeChanged{footerPx=it.height}){
                Spacer(Modifier.height(2.dp))
                Chart(s,w,index,ref,mask,Focus.NAV,navPins,false,false,true,if(compact||full&&landscape)36.dp else 56.dp,fit={},move=::move)
                val start=left.toLong()
                val end=min(s.end,(left+span).toLong())
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf("Start" to start,"End" to end,"Width" to end-start).forEachIndexed{i,(label,t)->
                        val align=when(i){
                            0->androidx.compose.ui.text.style.TextAlign.Start
                            1->androidx.compose.ui.text.style.TextAlign.Center
                            else->androidx.compose.ui.text.style.TextAlign.End
                        }
                        Column(Modifier.weight(1f)){
                            Text(label,Modifier.fillMaxWidth(),textAlign=align,style=MaterialTheme.typography.labelSmall)
                            Reading(time(t),Modifier.fillMaxWidth(),MaterialTheme.typography.labelMedium,align=align)
                        }
                    }
                }
                if(full)Text(time(s.raw(index))+Engine.fmt("   %.4f V   %.4f A   %.4f W",s.value(index,0),s.value(index,1),s.value(index,2)),fontSize=12.sp)
                if(full)Text(s.wh(index)+" · "+s.share(index),color=energyInk(),fontSize=14.sp)
            }
        }
        val first=s.lower(left).coerceAtMost(s.size-1)
        val last=(s.lower(floor(left+span)+1)-1).coerceAtMost(s.size-1)
        if(last>first)Small(Engine.fmt("Visible · %,d samples · %.6f Wh · %.3f mAh",last-first+1,s.value(last,3)-s.value(first,3),s.value(last,4)-s.value(first,4)))
        Slider(((s.time(index)-s.first)/s.durationMs()).toFloat().coerceIn(0f,1f),{s.pick(s.first+it*s.durationMs());step(s.at)})
        h.prefs.getString("meter:"+file.name,null)?.let{Text("Meter    "+it)}
        TextButton({export()}){Text("Export PNG")}
        Text("Calculated    "+s.wh(s.size-1)+if(s.finalMicroAh>=0)Engine.fmt(" · %.3f mAh",s.finalMicroAh/1000.0) else "")
        var tips by remember{mutableStateOf(h.prefs.getBoolean("graphTips",true))}
        if(tips&&!compact)Line{
            Text("Tap a tile to toggle. Hold to isolate or restore.\nDrag to inspect. Pinch to zoom. Slide two fingers to pan. Double-tap to reset.",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
            TextButton({tips=false;h.prefs.edit().putBoolean("graphTips",false).apply()}){Text("Hide")}
        }
    }
    }
    LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth())
    Row(verticalAlignment=Alignment.CenterVertically){
        TextButton({step(index-1)},enabled=index>0){Text("‹",fontSize=23.sp)}
        Column(Modifier.weight(1f)){
            Reading(time(s.raw(index))+" · #"+(index+1),Modifier.fillMaxWidth(),MaterialTheme.typography.labelMedium,guide,androidx.compose.ui.text.style.TextAlign.Start)
            Reading(s.wh(index)+" · "+s.share(index),Modifier.fillMaxWidth(),MaterialTheme.typography.titleSmall,energyInk(),androidx.compose.ui.text.style.TextAlign.Start)
        }
        TextButton({ref=if(ref<0)index else -1}){Text(if(ref<0)"Ref" else "Clear")}
        TextButton({step(index+1)},enabled=index<s.size-1){Text("›",fontSize=23.sp)}
    }
    if(ref>=0)Text(Engine.fmt("Δ %+.3f s   %+.6f Wh   %+.4f W",(s.raw(index)-s.raw(ref))/1000.0,part-s.value(ref,3),s.value(index,2)-s.value(ref,2)),fontSize=13.sp)
    if(settings){
        var choice by remember{mutableIntStateOf(mode)}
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
                    Button({mode=choice;pins=limits;settings=false},enabled=(0..5).all{Focus.valid(limits[2*it],limits[2*it+1])}){Text("Apply")}
                }
            }
        }
    }
}
