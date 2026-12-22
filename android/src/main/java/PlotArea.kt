package app.c2link.monitor

import android.graphics.Paint
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import kotlin.math.*

// Physical pixels throughout. The gesture inverse uses exactly the bounds used by the paths.
internal class PlotArea(frame:Focus.Frame,val width:Float,val height:Float,val d:Float,
                        val divisions:Int,val stack:Boolean=false,val nav:Boolean=false){
    private val small=width/d<500
    private val gap=(if(small)5 else 10)*d
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=(if(small)11 else 12)*d}
    private val ids=frame.axes.indices.filter{frame.axes[it]!=null && !stack && !nav}
    private val split=(ids.size+1)/2
    private val labels=ids.map{k->
        val a=frame.axes[k]
        val step=(a.top-a.bottom)/divisions
        List(divisions+1){i->if(!a.present)"—" else axisLabel(a.bottom+(divisions-i)*step,step)}
    }
    val widths=ids.mapIndexed{i,k->max(paint.measureText(Focus.units[k])+3*d,labels[i].maxOf{paint.measureText(it)}+d)}
    val squeeze=if(ids.isEmpty())1f else ((.48f*width-gap*(ids.size+1)-4*d)/widths.sum()).coerceIn(.25f,1f)
    val left=when{nav->0f;stack->min(width*.35f,70*d);else->2*d+widths.take(split).sum()*squeeze+gap*split}
    val right=if(nav||stack)width else max(left+1,width-2*d-widths.drop(split).sum()*squeeze-gap*(ids.size-split))
    val span=right-left
    val top=if(nav)4*d else 24*d
    val bottom=max(top+1,height-if(nav)4*d else 28*d)
    fun x(f:Float)=left+f*span
    fun fraction(px:Float)=((px-left)/span).coerceIn(0f,1f)
    fun grid(scope:DrawScope,frame:Focus.Frame,colors:List<Color>,paper:Color)=with(scope){
        val native=drawContext.canvas.nativeCanvas
        val pen=graphGrid
        val dash=gridDash(d)
        val bounds=Size(span,bottom-top)
        drawRect(paper,Offset(left,top),bounds)
        fun label(text:String,x:Float,y:Float,limit:Float,color:Color,align:Paint.Align){
            paint.textAlign=align
            paint.color=color.toArgb()
            paint.textScaleX=1f
            paint.textScaleX=min(1f,limit.coerceAtLeast(1f)/max(1f,paint.measureText(text)))
            native.drawText(text,x,y-(paint.ascent()+paint.descent())/2,paint)
        }
        fun y(i:Int)=top+(bottom-top)*i/divisions
        for(i in 0..divisions)drawLine(pen,Offset(left,y(i)),Offset(right,y(i)),.7f*d,pathEffect=dash)
        var pos=2*d
        ids.forEachIndexed{i,k->
            val w=widths[i]*squeeze
            if(i==split)pos=right+gap
            val anchor=if(i<split)pos+w else pos
            val align=if(i<split)Paint.Align.RIGHT else Paint.Align.LEFT
            paint.isFakeBoldText=true
            label(Focus.units[k],anchor,top-15*d,w,colors[k],align)
            paint.isFakeBoldText=false
            labels[i].forEachIndexed{j,t->label(t,anchor,y(j),w,colors[k],align)}
            pos+=w+gap
        }
        val steps=min((span/(72*d)).toInt().coerceIn(1,9),max(1,(frame.span/1000).toInt()))
        val limit=min(79*d,span/steps-d).coerceIn(1f,width)
        for(i in 0..steps){
            val x=x(i.toFloat()/steps)
            drawLine(pen,Offset(x,top),Offset(x,bottom),.7f*d,pathEffect=dash)
            val t=(frame.left+frame.span*i/steps).roundToLong()
            label(graphTime(t,frame.span<1000),x.coerceIn(limit/2,width-limit/2),bottom+17*d,limit,Color(0xffb2c0d2),Paint.Align.CENTER)
        }
        drawRect(pen,Offset(left,top),bounds,style=Stroke(.8f*d))
    }
}

internal fun graphTime(ms:Long,precise:Boolean=true):String {
    val sec=ms/1000
    val base=if(sec>=3600)Engine.fmt("%d:%02d:%02d",sec/3600,sec/60%60,sec%60) else Engine.fmt("%d:%02d",sec/60,sec%60)
    return if(precise && ms%1000!=0L)base+Engine.fmt(".%03d",ms%1000) else base
}

internal val graphGrid=Color(0xff364556)
internal fun gridDash(scale:Float)=PathEffect.dashPathEffect(floatArrayOf(3*scale,3*scale))
