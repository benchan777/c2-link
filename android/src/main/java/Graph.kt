package app.c2link.monitor

import android.content.Intent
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
private fun number(v:Double)=if(v.isFinite())java.math.BigDecimal.valueOf(v).round(java.math.MathContext(6)).stripTrailingZeros().toPlainString() else "—"
private fun time(t:Long)=Engine.duration(t)+Engine.fmt(".%03d",t%1000)
private fun DrawScope.tick(m:TextMeasurer,s:String,x:Float,y:Float,color:Color){
    drawText(m,s,Offset(x,y),style=TextStyle(fontSize=12.sp,color=color),maxLines=1,softWrap=false)
}

@Composable fun LiveGraph(h:Home){
    val tint=palette()
    val paper=MaterialTheme.colorScheme.surfaceContainer
    val grid=MaterialTheme.colorScheme.outlineVariant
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

@Composable private fun Chart(data:Series,window:Window,index:Int,ref:Int,mask:Int,style:Int,pins:DoubleArray,stack:Boolean,smooth:Boolean,nav:Boolean,height:Dp,fit:()->Unit,move:(Int,Window)->Unit){
    val tint=palette()
    val paper=MaterialTheme.colorScheme.surfaceContainer
    val grid=MaterialTheme.colorScheme.outlineVariant
    val guide=MaterialTheme.colorScheme.onSurface
    val margin=with(LocalDensity.current){if(nav)0f else 78.dp.toPx()}
    val inset=with(LocalDensity.current){if(nav)4.dp.toPx() else 10.dp.toPx()}
    val viewport=if(nav)Window(data.first.toDouble(),data.durationMs()) else window
    var size by remember{mutableStateOf(IntSize.Zero)}
    val current by rememberUpdatedState(window)
    val pointer by rememberUpdatedState(index)
    val send by rememberUpdatedState(move)
    val haptics=LocalHapticFeedback.current
    val labels=rememberTextMeasurer()
    val model by produceState<Render?>(null,data,viewport,size,mask,style,pins,stack,smooth){
        if(size.width>margin && size.height>0)value=withContext(Dispatchers.Default){
            val f=Focus.Frame(data,mask,viewport.left,viewport.span,style,pins,4)
            Render(data,f,stack,smooth,size.width,size.height,margin,inset)
        }
    }
    Row(Modifier.fillMaxWidth()){
    Canvas(Modifier.weight(1f).height(height).onSizeChanged{size=it}
        .pointerInput(data,nav,margin){
            fun pos(x:Float)=((x-margin)/max(1f,size.width-margin)).coerceIn(0f,1f).toDouble()
            var lastTap=-1000L;var lastX=0.0
            awaitEachGesture{
                val down=awaitFirstDown()
                val base=current
                val total=data.durationMs()
                val anchor=data.first+pos(down.position.x)*total
                val tolerance=20.dp.toPx()/size.width*total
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
                do{
                    val event=awaitPointerEvent()
                    val p=event.changes.first()
                    val delta=p.position-down.position
                    if(!nav&&!drag&&event.changes.size==1&&abs(delta.y)>max(abs(delta.x),viewConfiguration.touchSlop))break
                    if(abs(delta.x)>viewConfiguration.touchSlop||event.changes.size>1)drag=true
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
                            data.pick(data.left+data.span*now)
                        }
                    }else if(!pinch&&(drag||!p.pressed)){
                        if(!drag&&p.uptimeMillis-lastTap<280&&abs(x-lastX)<.08){data.full();lastTap=0}
                        else{data.pick(data.left+x*data.span);if(!drag){lastTap=p.uptimeMillis;lastX=x;haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)}}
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
                val divisions=if(trace.height<90.dp.toPx())1 else 4
                for(i in 0..divisions){
                    val y=trace.top+trace.height*i/divisions
                    drawLine(grid,Offset(margin,y),Offset(this.size.width,y))
                    tick(labels,if(a.present)number(a.top-(a.top-a.bottom)*i/divisions)+" "+Focus.units[k] else "—",0f,y-6.dp.toPx(),tint[k])
                }
                for(i in 0..4){val x=margin+w*i/4;drawLine(grid,Offset(x,trace.top),Offset(x,trace.top+trace.height))}
            }
            drawPath(trace.line,tint[k],style=Stroke(if(nav)1.dp.toPx() else 1.5.dp.toPx()))
            drawPath(trace.marks,tint[k],style=Stroke(2.dp.toPx()))
        }
        if(nav){
            val x=((window.left-data.first)/viewport.span*w).toFloat()
            val dx=(window.span/viewport.span*w).toFloat()
            val shade=paper.copy(alpha=.76f)
            drawRect(shade,size=Size(x,this.size.height))
            drawRect(shade,Offset(x+dx,0f),Size(max(0f,w-x-dx),this.size.height))
            drawRect(tint[0],Offset(x,0f),Size(dx,this.size.height),style=Stroke(2.dp.toPx()))
        }
        if(ref>=0){
            val fx=margin+w*((data.time(ref)-r.frame.left)/r.frame.span).toFloat()
            if(fx in margin..this.size.width)drawLine(tint[0],Offset(fx,0f),Offset(fx,this.size.height),1.5.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(),4.dp.toPx())))
        }
        val frac=if(data.size==1).5 else (data.time(index)-r.frame.left)/r.frame.span
        if(frac in 0.0..1.0){
            val x=margin+w*frac.toFloat()
            drawLine(guide,Offset(x,0f),Offset(x,this.size.height),1.dp.toPx())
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
    if(!nav&&!stack&&mask.countOneBits()>1){
        val k=31-mask.countLeadingZeroBits()
        val axis=model?.frame?.axes?.get(k)
        Column(Modifier.width(58.dp).height(height).padding(vertical=2.dp),verticalArrangement=Arrangement.SpaceBetween){
            for(i in 0..4)Reading(if(axis?.present==true)number(axis.top-(axis.top-axis.bottom)*i/4)+" "+Focus.units[k] else "—",
                Modifier.fillMaxWidth(),MaterialTheme.typography.labelSmall,tint[k])
        }
    }
    }
    if(!nav)model?.frame?.let{f->
        if(!f.present||!f.active||f.clipped>0)Text(if(!f.present)"No readings" else if(!f.active)"No activity here" else "${f.clipped} outside scale · Fit all",modifier=Modifier.clickable(enabled=f.clipped>0,onClick=fit),color=tint[2],fontSize=12.sp)
        if(!stack&&mask.countOneBits()>1)Text(buildAnnotatedString{
            for(k in 0..5)f.axes[k]?.let{axis->withStyle(SpanStyle(color=tint[k])){
                append(number(axis.bottom)+"–"+number(axis.top)+" "+Focus.units[k]+"   ")
            }}
        },fontSize=12.sp)
    }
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
    val tint=palette()
    val paper=MaterialTheme.colorScheme.surfaceContainer
    val guide=MaterialTheme.colorScheme.onSurface
    var mask by rememberSaveable{mutableIntStateOf((h.prefs.getInt("graphMask",7) and 63).coerceAtLeast(1))}
    var solo by rememberSaveable{mutableIntStateOf(0)}
    var stack by rememberSaveable{mutableStateOf(h.prefs.getBoolean("graphStack",false))}
    var smooth by rememberSaveable{mutableStateOf(false)}
    var mode by rememberSaveable{mutableIntStateOf(0)}
    var pins by rememberSaveable{mutableStateOf(DoubleArray(12){Double.NaN})}
    var index by rememberSaveable{mutableIntStateOf(s.peak)}
    var ref by rememberSaveable{mutableIntStateOf(-1)}
    var left by rememberSaveable{mutableDoubleStateOf(s.first.toDouble())}
    var span by rememberSaveable{mutableDoubleStateOf(s.durationMs())}
    var settings by remember{mutableStateOf(false)}
    val config=LocalConfiguration.current
    val landscape=config.screenWidthDp>config.screenHeightDp
    var full by remember(landscape){mutableStateOf(landscape)}
    val layer=rememberGraphicsLayer()
    val scope=rememberCoroutineScope()
    fun move(i:Int,w:Window){
        left=w.left;span=w.span
        s.pick(s.time(i).toDouble().coerceIn(left,left+span))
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
    Row(verticalAlignment=Alignment.CenterVertically){
        TextButton(back){Text("Back")}
        Text(h.title(file),Modifier.weight(1f),maxLines=1,style=MaterialTheme.typography.titleMedium)

        TextButton({settings=true}){Text("Chart")}
        TextButton({full=!full}){Text(if(full)"Restore" else "Expand")}
    }
    val total=s.value(s.size-1,3)
    val part=s.value(index,3)
    val w=Window(left,span)
    val progress=if(total>0&&part.isFinite())(part/total).coerceIn(0.0,1.0).toFloat() else 0f
    val navPins=remember{DoubleArray(12)}
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(!full){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(h.stamp(file)+" · "+time(s.end-s.first),Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                if(!settings)SingleChoiceSegmentedButtonRow{
                    listOf("Raw","Smooth").forEachIndexed{i,label->
                        SegmentedButton(selected=smooth==(i==1),onClick={smooth=i==1},shape=SegmentedButtonDefaults.itemShape(i,2)){Text(label)}
                    }
                }
            }
            for(row in 0..1)Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                for(k in row*3 until row*3+3){
                    val bit=1 shl k
                    val on=mask and bit!=0
                    fun change(n:Int){mask=n;h.prefs.edit().putInt("graphMask",mask).apply()}
                    Column(Modifier.weight(1f).heightIn(min=60.dp).border(1.dp,if(on)tint[k] else MaterialTheme.colorScheme.outlineVariant,MaterialTheme.shapes.medium).background(if(on)tint[k].copy(alpha=.09f).compositeOver(paper) else paper,MaterialTheme.shapes.medium)
                        .combinedClickable(onClick={if(mask!=bit){solo=0;change(mask xor bit)}},onLongClick={if(mask==bit&&solo!=0){change(solo);solo=0}else if(mask!=bit){if(solo==0)solo=mask;change(bit)}}).padding(9.dp)){
                        val ink=if(on)tint[k] else MaterialTheme.colorScheme.onSurfaceVariant
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(on,null,Modifier.size(20.dp),colors=CheckboxDefaults.colors(checkedColor=ink))
                            Spacer(Modifier.width(4.dp))
                            Reading(Focus.names[k],Modifier.weight(1f),MaterialTheme.typography.labelMedium,ink,androidx.compose.ui.text.style.TextAlign.Start)
                        }
                        Reading(number(s.value(index,k))+" "+Focus.units[k],Modifier.fillMaxWidth(),MaterialTheme.typography.titleSmall,ink,androidx.compose.ui.text.style.TextAlign.Start)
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
            IconButton({zoom(.5)},enabled=span<s.durationMs()){Text("−",fontSize=22.sp)}
            IconButton({zoom(2.0)}){Text("+",fontSize=22.sp)}
            TextButton({zoom(0.0)}){Text("Reset")}
            TextButton({step(s.peak)}){Text("Peak")}
        }
        CompositionLocalProvider(LocalContentColor provides guide){
            Column(Modifier.fillMaxWidth().drawWithContent{layer.record{this@drawWithContent.drawContent()};drawLayer(layer)}.background(paper,MaterialTheme.shapes.medium).padding(9.dp)){
                if(smooth)Small("Smoothed trace · raw readings")
                val available=if(full)(config.screenHeightDp-if(landscape)224 else 320).coerceAtLeast(142) else (config.screenHeightDp-565).coerceIn(210,470)
                val height=if(stack)max(available,mask.countOneBits()*92) else available
                Chart(s,w,index,ref,mask,mode,pins,stack,smooth,false,height.dp,{mode=1},::move)
                Chart(s,w,index,ref,mask,Focus.NAV,navPins,false,false,true,if(full&&landscape)36.dp else 58.dp,{},::move)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Small("Start\n"+time(left.toLong()))
                    Small("End\n"+time(min(s.end,(left+span).toLong())))
                    Small("Width\n"+time(min(span.toLong(),s.end-s.first)))
                }
                if(full)Text(time(s.raw(index))+Engine.fmt("   %.4f V   %.4f A   %.4f W",s.value(index,0),s.value(index,1),s.value(index,2)),fontSize=12.sp)
                if(full)Text(s.wh(index)+" · "+s.share(index),color=tint[3],fontSize=14.sp)
            }
        }
        val first=s.lower(left).coerceAtMost(s.size-1)
        val last=(s.lower(floor(left+span)+1)-1).coerceAtMost(s.size-1)
        if(last>first)Small(Engine.fmt("Visible · %,d samples · %.6f Wh · %.3f mAh",last-first+1,s.value(last,3)-s.value(first,3),s.value(last,4)-s.value(first,4)))
        Slider(((s.time(index)-s.first)/s.durationMs()).toFloat().coerceIn(0f,1f),{s.pick(s.first+it*s.durationMs());step(s.at)})
        h.prefs.getString("meter:"+file.name,null)?.let{Text("Meter    "+it)}
        TextButton({export()}){Text("Export PNG")}
        Text("Calculated    "+s.wh(s.size-1)+if(s.finalMicroAh>=0)Engine.fmt(" · %.3f mAh",s.finalMicroAh/1000.0) else "")
        Text("Percentage uses calculated energy. Drag to inspect, pinch to zoom or double-tap to reset. Drag the overview to select or move a range. Hold a trace to isolate it.",style=MaterialTheme.typography.bodySmall)
    }
    LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth())
    Row(verticalAlignment=Alignment.CenterVertically){
        TextButton({step(index-1)},enabled=index>0){Text("‹",fontSize=23.sp)}
        Column(Modifier.weight(1f)){
            Reading(time(s.raw(index))+" · #"+(index+1),Modifier.fillMaxWidth(),MaterialTheme.typography.labelMedium,guide,androidx.compose.ui.text.style.TextAlign.Start)
            Reading(s.wh(index)+" · "+s.share(index),Modifier.fillMaxWidth(),MaterialTheme.typography.titleSmall,tint[3],androidx.compose.ui.text.style.TextAlign.Start)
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
                        FilterChip(smooth,{smooth=!smooth},{Text(if(smooth)"Smooth" else "Raw")})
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
