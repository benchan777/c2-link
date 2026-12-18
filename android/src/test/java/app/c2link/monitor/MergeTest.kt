package app.c2link.monitor

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MergeTest {
 @Test fun preservesCountersBoundariesAndSources(){
  val dir=Files.createTempDirectory("merge-test").toFile()
  try{
   val csv=Engine.HEADER+"5,1,5,5,1.000000,0.100000,0\r\n5,1,5,5,1.001389,0.100278,1000\r\n"
   fun part(name:String,t:Long)=Part(File(dir,name).apply{writeText(csv)},t)
   val a=part("a.csv",10000)
   val b=part("b.csv",12000)
   val plan=Merge.prepare(listOf(b,a),false)
   assertEquals(3000L,plan.elapsed)
   assertEquals("0.002778",plan.wh.toPlainString())
   assertEquals("0.000556",plan.ah.toPlainString())
   val result=Merge.save(plan)
   assertEquals(result,Merge.save(Merge.prepare(listOf(a,b),false)))
   assertNotEquals(result,Merge.save(Merge.prepare(listOf(a,b),true)))
   val series=Series.load(result,dir,result.length())
   assertTrue(series.gap(2))
   assertFalse(series.gap(1))
   assertEquals(4,series.size)
   assertEquals(csv,a.file.readText())
   assertEquals(2000L,Merge.prepare(listOf(a,b),true).elapsed)
   assertTrue(runCatching{Merge.prepare(listOf(a,b.copy(start=10500)),false)}.isFailure)
   result.appendText("changed")
   assertTrue(runCatching{Merge.save(plan)}.isFailure)
   assertTrue(result.readText().endsWith("changed"))
   result.writeBytes(plan.bytes)
   b.file.appendText("bad")
   assertTrue(runCatching{Merge.save(plan)}.isFailure)
  }finally{dir.deleteRecursively()}
 }
}
