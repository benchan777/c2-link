package app.c2link.monitor

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ParityTest {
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
