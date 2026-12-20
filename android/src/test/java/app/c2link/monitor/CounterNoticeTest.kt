package app.c2link.monitor

import org.junit.Test
import org.junit.Assert.*

class CounterNoticeTest {
    @Test fun counterSeverity(){
        assertNull(counterNotice(emptySet(),emptySet(),5339){true})
        assertEquals(CounterLevel.Tracked,counterNotice(setOf(2),emptySet(),4){false}?.level)
        assertEquals(CounterLevel.Review,counterNotice(emptySet(),setOf(3),4){false}?.level)
        assertEquals(CounterLevel.Missing,counterNotice(setOf(4),emptySet(),4){error("Invalid index") }?.level)
        val a16=counterNotice(setOf(3,5337),emptySet(),5339){
            it==5337 && possibleConversion(21.493610-0.018773,(4.309956-0.014988)*1000)
        }
        assertEquals(CounterNotice(CounterLevel.Review,5337),a16)
    }
}
