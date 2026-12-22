package dev.finscope.core

import org.junit.Assert.*
import org.junit.Test

class PricingAndAuditTest {
    @Test fun bankQuoteBeforePublicRateWhenDebitIsMissing() {
        val x=parsed("""
            date;amount;currency;merchant;rate
            21.12.2026;-100;USD;Shop;4.05
        """)
        val t=x.transactions.single()
        assertTrue(t.approximate)
        assertEquals("Банк",t.rateSource)
        val fx=Rates(base())
        assertEquals(-40500L,fx.movement(t))
        assertEquals(-32400L,fx.value(t,"BYN"))
        assertEquals(-40500L,Rates(Ledger()).movement(t))
        assertEquals(-40000L,fx.movement(t.copy(rateSource="NBP")))
    }

    @Test fun numericalStabilityAcrossCyclesAndMissingPrices() {
        val price=ExchangeRate("EUR","PLN",refDay,"4.12579091",source="NBP")
        val ledger=base().copy(rates=base().rates+price).record(Movement(pln,refDay,900,"Amazon",10000L,
            "USD",Kind.EXPENSE,charged=40500L,fee=125L))
        val snapshot=ledger.transactions
        val expected=listOf("BYN","PLN","EUR").associateWith { code ->
            AnalyticsEngine(ledger.copy(settings=UserSettings(currency=code)),refDay).month.spent
        }
        assertEquals(40625L,expected["PLN"])
        assertEquals(32500L,expected["BYN"])
        repeat(30) {
            for(code in listOf("BYN","PLN","EUR","BYN")) {
                val frame=AnalyticsEngine(ledger.copy(settings=UserSettings(currency=code)),refDay)
                assertEquals(expected[code],frame.month.spent)
                assertEquals(snapshot,frame.state.transactions)
            }
        }
        val missing=AnalyticsEngine(ledger.copy(settings=UserSettings(currency="EUR",missingRates=true)),refDay)
        assertEquals(0L,missing.month.spent)
        assertEquals(2,missing.month.missing)
        assertTrue(ForecastEngine(missing).budget.incomplete)
    }

    @Test fun statementWinsOverQuoteAndSeparateCommissionSurvivesReimport() {
        val input=parsed("""
            date;amount;currency;merchant;originalamount;originalcurrency;rate;fee;id
            21.12.2026;-405;PLN;Amazon;100;USD;4.01;2.50;X01
        """)
        val first=Reconciler.import(base(),listOf(input),pln,refDay)
        val cost=first.added.single { it.kind==Kind.EXPENSE }
        assertEquals("4.05",cost.rate)
        assertFalse(cost.approximate)
        assertEquals(2,first.added.size)
        assertEquals(cost.id,first.added.single { it.kind==Kind.FEE }.relatedId)
        assertEquals(40750L,AnalyticsEngine(first.ledger,refDay).month.spent)
        assertEquals(0,Reconciler.import(first.ledger,listOf(input),pln,refDay).report.inserted)
        assertTrue(Reconciler.undoLast(first.ledger).transactions.isEmpty())
    }

    @Test fun movementAfterStatementUsesPendingBalanceAndSameDayIncome() {
        val l=base().copy(balances=listOf(BalanceSnapshot(accountId=pln.id,day=refDay-1,balance=90000L)),
            transactions=listOf(buy("old",-1400L,refDay-1),buy("one",-3000L).copy(pending=true,minute=90,balanceAfter=87000),
                buy("two",5500L).copy(pending=true,minute=130),buy("void",-1000L).copy(kind=Kind.VOID)))
        val a=AnalyticsEngine(l,refDay)
        val anchor=a.balanceBase(pln)
        assertTrue(anchor.notice)
        assertTrue(anchor.covered(l.transactions[1]))
        assertFalse(anchor.covered(l.transactions[2]))
        assertEquals(92500L,a.portfolio.accounts.first().balance)
        assertEquals(5500L,a.month.income)
        assertEquals(4400L,a.month.spent)
    }

    @Test fun refundUsesItsOwnRate() {
        val l=base().copy(rates=base().rates+ExchangeRate("PLN","BYN",refDay,"0.82",source="НБРБ"),
            settings=UserSettings(currency="BYN"))
            .record(Movement(pln,refDay-1,860,"Shop",10000,"USD",Kind.EXPENSE,charged=40500))
            .record(Movement(pln,refDay,460,"Shop",10000,"USD",Kind.REFUND,charged=39000))
        val a=AnalyticsEngine(l,refDay)
        assertEquals(420L,a.month.spent)
        assertEquals(31980L,a.month.refunds)
        assertEquals(0L,a.month.income)
    }

    @Test fun russianForms() {
        assertEquals("1 операция",1.operationsText())
        assertEquals("11 операций",11.operationsText())
        assertEquals("22 операции",22.operationsText())
        assertEquals("101 операция",101.operationsText())
        assertEquals("114 операций",114.operationsText())
    }
}
