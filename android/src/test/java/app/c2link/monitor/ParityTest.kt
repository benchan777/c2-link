package app.c2link.monitor

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ParityTest {
    @Test fun recordingTitles(){
        assertEquals("Idle session",sessionTitle(0.0,0.0))
        assertEquals("0.00 W charging session",sessionTitle(0.0,0.001))
        assertEquals("3.50 W charging session",sessionTitle(2.0,3.5))
        assertEquals("1.01 W charging session",sessionTitle(1.0,1.005))
        assertEquals("10.00 W charging session",sessionTitle(0.0,9.999))
        assertEquals("10 W charging session",sessionTitle(0.0,10.0))
        assertEquals("27 W charging session",sessionTitle(0.0,26.5))
        assertEquals("12 W session",sessionTitle(-12.2,0.0))
        assertEquals("12 W charging session",sessionTitle(-12.2,3.0))
        assertEquals("C2 Pro session",sessionTitle(Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY))
        assertEquals("Recording",sessionTitle(Double.NaN,Double.NaN,true))
    }
    @Test fun titleKeepsFullPrecisionAcrossAppends(){
        val dir=Files.createTempDirectory("titles").toFile()
        try {
            val f=File(dir,"session.csv")
            f.writeText(Engine.HEADER+"5,1,-26.4999999,5,0,0,0\n")
            val before=Series.load(f,dir,f.length())
            assertEquals("26 W session",sessionTitle(before.minPower,before.maxPower))
            f.appendText("5,1,3,5,0,0,1000\n")
            val after=before.append(f,f.length())
            assertEquals("26 W charging session",sessionTitle(after.minPower,after.maxPower))
        }finally{dir.deleteRecursively()}
    }

    @Test fun spikeAndBreakSurviveThumbnailAndSmoothing(){
        val dir=Files.createTempDirectory("spark").toFile()
        try {
            val csv=File(dir,"plateau.csv")
            csv.writeText(buildString {
                append(Engine.HEADER)
                for(i in 0..1000){
                    val t=i*100+if(i>=500)3000 else 0
                    val w=when{ i==321->80; i>=500->10; else->5 }
                    append("5,1,$w,5,0.00000${i%10},0.00000${i%10},$t\n")
                }
            })
            val s=Series.load(csv,dir,csv.length())
            val points=sparkPoints(s)
            assertTrue(points.size in 2..390)
            assertEquals(80f,points.maxOf{it.watts})
            assertEquals(2,points.count{it.split})
            assertEquals(10.0,Focus.smooth(s,500,2),0.0)
            for(k in 3..4)assertEquals(s.value(499,k),Focus.smooth(s,499,k),0.0)
            assertEquals(0f,points.first().fraction)
            assertEquals(1f,points.last().fraction)
        }finally{dir.deleteRecursively()}
    }

    @Test fun scaleAndDurations(){
        assertEquals(.5,Focus.floorSpan(0,12.0),0.0)
        assertEquals(.4,Focus.floorSpan(1,2.0),0.0)
        assertEquals(4.0,Focus.floorSpan(2,20.0),0.0)
        assertEquals("1h 2m 3s",shortDuration(3723000))
    }
}
