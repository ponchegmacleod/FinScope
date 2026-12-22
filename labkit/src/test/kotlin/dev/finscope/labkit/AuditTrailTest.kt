package dev.finscope.labkit

import dev.finscope.core.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class AuditTrailTest {
    private val today=LocalDate.of(2026,12,22).day()
    private val owner by lazy { Generator.generate(Scenario.OWNER.config(today)) }
    private val f by lazy { ForecastEngine(AnalyticsEngine(owner,today)) }

    @Test fun tracedBalanceReproducesEveryAccount() {
        val history=trace(f,balance=true)
        assertEquals(owner.transactions.size,history.included.size+history.excluded.size)
        for(item in f.analysis.portfolio.accounts) {
            val opening=history.bases.getValue(item.account.id).amount
            val change=history.included.filter { it.movement.accountId==item.account.id }.sumOf {
                f.analysis.rates.movement(it.movement) ?: 0L
            }
            assertEquals(item.balance,opening+change)
        }
    }

    @Test fun budgetIncludesOnlySpendableBalances() {
        val excluded=owner.accounts.last().id
        val data=owner.copy(accounts=owner.accounts.map { it.copy(included=it.id!=excluded) })
        val forecast=ForecastEngine(AnalyticsEngine(data,today))
        val history=trace(forecast,plan=forecast.budget)
        assertTrue(history.included.none { it.movement.accountId==excluded })
        assertTrue(history.excluded.any { it.movement.accountId==excluded })
        assertTrue(history.excluded.all { !it.excluded.isNullOrBlank() })
        assertEquals(forecast.budget.usedPayments.map { it.payment.id }.toSet(),history.matches.map { it.payment.id }.toSet())
    }

    @Test fun exportedSeriesMatchesDetection() {
        val active=f.active.first { it.history.isNotEmpty() }
        val trace=trace(f,seriesId=active.payment.id)
        assertEquals(active.history.map { it.id }.toSet(),trace.included.map { it.movement.id }.toSet())
        assertEquals(active,trace.matches.single())
    }

    @Test fun overlapWithTwoExtraLines() {
        val account=owner.accounts.first()
        val rows=owner.transactions.filter { it.accountId==account.id }.take(101)
        val trial=StatementLab.compare(StatementLab.generate(rows,account,Format.CSV),owner,account,today)
        val output=trial.overlap!!
        assertEquals(35,trial.expectedOverlap)
        assertEquals(33,trial.expectedNew)
        assertEquals(35,output.duplicates)
        assertEquals(33,output.report.inserted)
        assertEquals(101,output.ledger.transactions.size)
    }

    @Test fun repeatableBacktestSummary() {
        val month=today.month().minusMonths(1)
        val result=evaluateHiddenMonth(owner,month)
        val before=owner.copy(transactions=owner.transactions.filter { it.day<month.first() })
        val withoutFuture=evaluateHiddenMonth(before,month)
        assertEquals(result.predicted,withoutFuture.predicted)
        assertEquals(result.expected,withoutFuture.expected)
        assertTrue(result.expected>0 && result.hits>0)
        assertEquals(0,result.missing)
        println("SYNTHETIC_2026_12_22 seed=${owner.settings.labSeed} $result")
    }
}
