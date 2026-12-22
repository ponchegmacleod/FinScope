package dev.finscope.labkit
import dev.finscope.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ScenarioTest {
    private val today=LocalDate.of(2026,12,21).day()
    private val config=Scenario.OWNER.config(today)
    private val owner by lazy { Generator.generate(config) }

    @Test fun deterministic() {
        assertEquals(owner,Generator.generate(config))
        assertNotEquals(owner,Generator.generate(config.copy(seed=9816)))
        assertTrue(owner.transactions.size>=1500)
        assertTrue(owner.transactions.map { it.originalCurrency }.containsAll(listOf("EUR","USD","BYN","PLN")))
        assertTrue(owner.transfers.isNotEmpty())
        assertTrue(owner.transactions.all { it.day in config.start..today })
        assertEquals(owner.transactions.size,owner.transactions.map { it.id }.toSet().size)
        assertTrue(owner.transactions.any { it.kind==Kind.REFUND && it.currency!=it.originalCurrency })
    }

    @Test fun generatedStatements() {
        for(f in Format.entries.filter { it!=Format.PDF }) for(a in owner.accounts.take(2)) {
            val txs=owner.transactions.filter { it.accountId==a.id }.take(100)
            val sample=StatementLab.generate(txs,a,f)
            val result=StatementLab.compare(sample,owner,a,today)
            assertEquals("$f ${result.parsed.problems}",100,result.first.added.size)
            assertEquals(0,result.repeat.added.size)
            assertEquals(result.expectedOverlap,result.overlap!!.duplicates)
            assertEquals(33,result.expectedNew)
            assertEquals(34,result.expectedOverlap)
            assertEquals(result.expectedNew,result.overlap!!.report.inserted)
            assertEquals(100,result.overlap!!.ledger.transactions.size)
            assertTrue("$f ${a.name} ${result.checks.firstOrNull { !it.correct }}",result.checks.all { it.correct })
        }
    }

    @Test fun badStatements() {
        val a=owner.accounts.first()
        for (sep in listOf(',',';','|','\t')) {
            val sample=StatementLab.generate(owner.transactions.take(60),a,Format.CSV,sep,Defect.entries.toSet())
            val c=StatementLab.compare(sample,owner,a,today)
            assertTrue(c.checks.any { !it.correct })
            assertTrue(c.parsed.skipped>=3)
        }
    }
    @Test fun stressAndScenarios() {
        for (scene in Scenario.entries) {
            val c=scene.config(today)
            val start=System.nanoTime()
            val state=Generator.generate(c)
            val a=AnalyticsEngine(state,today)
            val forecast=ForecastEngine(a)
            assertEquals(c.count,state.transactions.size)
            for(balance in a.portfolio.accounts)
                assertEquals(balance.account.opening+a.byAccount[balance.account.id].orEmpty().sumOf { it.amount!! },balance.balance)
            assertTrue(a.months.size==6 && forecast.budget.daily>=0)
            when(scene) {
                Scenario.LOSS -> assertTrue(a.operations.none { it.day>today-58 && it.categoryId=="salary" })
                Scenario.SUBSCRIPTIONS -> assertTrue(forecast.active.count { it.payment.categoryId=="subs" }>=10)
                Scenario.STRESS -> assertTrue(state.transactions.size>50000)
                Scenario.DEBT -> assertTrue(a.portfolio.total<0)
                Scenario.DUPLICATE -> assertEquals(1,a.portfolio.pending)
                Scenario.SHOCK -> assertTrue(a.anomalies.any { it.merchant=="Ремонт автомобиля" })
                Scenario.IDEAL -> assertTrue(a.month.net>0)
                Scenario.EMPTY -> assertEquals(0,a.portfolio.total)
                else -> Unit
            }
            println("$scene ${a.transactions.size} ${(System.nanoTime()-start)/1000000}ms ${a.portfolio.total}")
        }
    }
    @Test fun noRateDrift() {
        val totals=listOf("BYN","PLN","EUR").associateWith { code -> AnalyticsEngine(owner.copy(settings=owner.settings.copy(currency=code)),today).month.spent }
        val original=owner.transactions.toList()
        repeat(10) { for (code in listOf("BYN","PLN","EUR","BYN")) {
            val a=AnalyticsEngine(owner.copy(settings=owner.settings.copy(currency=code)),today)
            assertEquals(totals[code],a.month.spent)
            assertEquals(original,a.transactions)
        } }
    }
    @Test fun hiddenMonth() {
        val r=evaluateHiddenMonth(owner,today.month().minusMonths(1))
        assertTrue(r.hits>=5)
        assertTrue(r.expected>0 && r.missing==0)
    }
    @Test fun smallAndCustom() {
        for(n in listOf(10,100,500,1000,5000,10000,50000,79)) {
            val c=config.copy(count=n,start=today,currencies=listOf("EUR","JPY","KWD"),accounts=4,cards=7)
            val s=Generator.generate(c)
            assertEquals(n,s.transactions.size)
            assertTrue(s.transactions.all { it.day==today })
            assertEquals(7,s.cards.size)
            assertEquals(4,s.accounts.size)
        }
    }
}
