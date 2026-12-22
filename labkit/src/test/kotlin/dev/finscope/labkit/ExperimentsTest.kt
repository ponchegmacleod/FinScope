package dev.finscope.labkit

import dev.finscope.core.*
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate

class ExperimentsTest {
    private val date=LocalDate.of(2028,1,31)
    private val start=date.day()
    private val ledger by lazy { Generator.generate(Scenario.OWNER.config(start)) }
    @Test fun elapsedMonthAndReplay() {
        val next=Simulation.month(ledger,start)
        val end=next.settings.virtualDay!!
        assertEquals(LocalDate.of(2028,2,29),end.date())
        val recent=next.transactions.filter { it.day>start }
        assertTrue(recent.all { it.day<=end })
        assertTrue(recent.map { it.categoryId }.containsAll(listOf("rent","food","fuel","salary","credit")))
        assertNotNull(next.forecasts.last().actualBalance)
        val again=Simulation.month(next.copy(settings=next.settings.copy(virtualDay=start)),start)
        assertEquals(next.transactions.size,again.transactions.size)
        assertEquals(ledger.transactions.size,AnalyticsEngine(next,start).transactions.size)
    }
    @Test fun templates() {
        val tests=TestNotices.all.map { t -> BankNoticeParser.parse(t.bank,t.text,date.atTime(19,5),t.text).event }
        for(i in listOf(0,1,2,3,4,5,6,8)) assertNotNull("template $i",tests[i])
        assertNull(tests[7]);assertNull(tests[9])
        assertEquals(-40500L,tests[4]!!.amount)
        assertEquals(tests[0],tests[8])
        assertEquals(Kind.VOID,tests[5]!!.kind)
        val recorded=BankNoticeParser.apply(ledger,tests.first()!!).state
        assertEquals(ledger.transactions.size+1,recorded.transactions.size)
        val duplicate=BankNoticeParser.apply(recorded,tests[8]!!).state
        assertEquals(recorded,duplicate)
        val cancelled=BankNoticeParser.apply(duplicate,tests[5]!!).state
        assertEquals(1,cancelled.transactions.count { it.kind==Kind.VOID })
    }
}
