package app.c2link.monitor

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import org.robolectric.annotation.GraphicsMode
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37],qualifiers="xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveNotificationTest {
    private fun render(body:View,night:Boolean) {
        val width=(272*body.resources.displayMetrics.density).toInt()
        body.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        body.layout(0,0,width,body.measuredHeight)
        for(id in listOf(R.id.live_power,R.id.live_energy,R.id.live_voltage,R.id.live_current)){
            val label=body.findViewById<TextView>(id)!!
            assertTrue(label.width>0 && label.paint.measureText(label.text.toString())<=label.width+1)
        }
        val bitmap=Bitmap.createBitmap(width+48,body.height+48,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(bitmap)
            canvas.drawColor(if(night) 0xff0e202a.toInt() else 0xfff6f8fc.toInt())
            canvas.translate(24f,24f)
            body.draw(canvas)
            val dir=java.io.File("build/compose-screens").apply{mkdirs()}
            java.io.File(dir,if(night)"notice-dark.png" else "notice-light.png").outputStream().use{
                check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        } finally {bitmap.recycle()}
    }

    private fun meter():Monitor {
        val m=Robolectric.buildService(Monitor::class.java).create().get()
        m.running=true
        m.phase=6
        m.last=Monitor.now()
        m.e.accept(Engine.Sample(12.0,1.75),m.last)
        m.gate.active=true
        m.e.all.elapsed=166000
        m.prefs.edit().putBoolean("ActivityEnabled",true).putBoolean("AdvancedRecording",false).commit()
        return m
    }

    @Test fun automaticRecording(){
        val m=meter()
        m.archive.file=java.io.File(m.cacheDir,"fixture.csv")
        m.archive.totals.wh=0.109491
        val n=m.notice()
        assertEquals("Recording · 2m46s",n.extras.getString(Notification.EXTRA_SUB_TEXT))
        assertEquals("21.000 W",n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(listOf("Disconnect"),n.actions.map{it.title})
        assertNotNull(n.contentIntent)
        val body=requireNotNull(n.bigContentView).apply(m,FrameLayout(m))
        render(body,false)
        fun text(id:Int)=body.findViewById<TextView>(id)!!.text.toString()
        assertEquals("21.000 W",text(R.id.live_power))
        assertEquals("0.109491 Wh",text(R.id.live_energy))
        assertEquals("12.0000 V",text(R.id.live_voltage))
        assertEquals("1.7500 A",text(R.id.live_current))
    }

    @Test @Config(qualifiers="night-xhdpi")
    fun manualRecordingAndPause(){
        val m=meter()
        m.prefs.edit().putBoolean("AdvancedRecording",true).commit()
        m.e.recording=true
        m.e.rec.elapsed=3601000
        m.e.rec.wh=1.23456
        val n=m.notice()
        assertEquals("Manual · 1h00m01s",n.extras.getString(Notification.EXTRA_SUB_TEXT))
        assertEquals(listOf("Pause","Disconnect"),n.actions.map{it.title})
        val body=requireNotNull(n.bigContentView).apply(m,FrameLayout(m))
        render(body,true)
        assertEquals("1.23456 Wh",body.findViewById<TextView>(R.id.live_energy)!!.text.toString())
        m.e.paused=true
        val paused=m.notice()
        assertNull(paused.bigContentView)
        assertEquals("Resume",paused.actions.first().title)
    }

    @Test fun fallbackStates(){
        val m=meter()
        m.gate.remaining=10
        assertNull(m.notice().bigContentView)
        m.gate.remaining=0
        m.gate.failed=true
        assertTrue(m.notice().extras.getString(Notification.EXTRA_TEXT)!!.contains("Save failed"))
        m.gate.failed=false
        m.last-=2000
        assertEquals("Waiting for data",m.notice().extras.getString(Notification.EXTRA_TITLE))
        assertNull(m.notice().bigContentView)
    }
}
