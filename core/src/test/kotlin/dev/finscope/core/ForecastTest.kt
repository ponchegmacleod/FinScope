package dev.finscope.core

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ForecastTest {
    private val today=LocalDate.of(2026,12,22).day()
    private fun budgetState() = base().copy(accounts=listOf(pln.copy(opening=150000),byn.copy(opening=120000)),
        settings=UserSettings(dailyEssentials=0),
        recurring=listOf(RecurringPayment("rent","Аренда","a",180000,"PLN",today+1,categoryId="rent"),
            RecurringPayment("extra","Интернет","b",24000,"BYN",today+2,level=Level.PROBABLE,categoryId="phone")))
    private fun forecast(s: Ledger) = ForecastEngine(AnalyticsEngine(s,today))
    @Test fun bothBudgetsAndAccountWarning() {
        val b=forecast(budgetState()).budget
        assertEquals(300000L,b.available)
        assertEquals(9000L,b.daily)
        assertEquals(12000L,b.dailyConfirmed)
        assertEquals(63000L,b.weekly)
        assertEquals(30000L,b.shortfalls.single().missing)
        assertEquals("a",b.shortfalls.single().account.id)
        assertNull(b.deficitDay)
    }
    @Test fun approvalAndDismissal() {
        val s=budgetState()
        for (lvl in listOf(Level.REQUIRED,Level.DISABLED)) {
            val b=forecast(s.copy(recurring=s.recurring.map { if(it.id=="extra") it.copy(level=lvl) else it })).budget
            assertEquals(b.daily,b.dailyConfirmed)
            assertEquals(if(lvl==Level.REQUIRED) 9000L else 12000L,b.daily)
        }
    }
    @Test fun purchaseAndPendingIncome() {
        val s=budgetState()
        val time=today.date().atTime(10,0)
        val p=BankNoticeParser.parse(PKO,"Blokada 100 PLN, karta *1234, sklep: Żabka",time,"p").event!!
        val interim=BankNoticeParser.apply(s,p).state
        assertEquals(8000L,forecast(interim).budget.daily)
        assertEquals(11000L,forecast(interim).budget.dailyConfirmed)
        val confirmed=Reconciler.import(interim,listOf(parsed("date;amount;merchant\n2026-12-22;-95;Żabka")),pln,today).ledger
        assertEquals(8050L,forecast(confirmed).budget.daily)
        assertEquals(11050L,forecast(confirmed).budget.dailyConfirmed)
        val n=BankNoticeParser.parse(PKO,"Wynagrodzenie +500 PLN *1234",time,"salary").event!!
        assertEquals(13050L,forecast(BankNoticeParser.apply(confirmed,n).state).budget.daily)
    }
    @Test fun noDoubleCountAfterBalance() {
        val p=BankNoticeParser.parse(PKO,"Blokada 100 PLN, karta *1234, sklep: Żabka; saldo 1400 PLN",
            today.date().atTime(10,0),"p").event!!
        val state=BankNoticeParser.apply(budgetState(),p).state
        assertEquals(140000L,forecast(state).analysis.portfolio.accounts.first().balance)
        assertEquals(8000L,forecast(state).budget.daily)
    }
    @Test fun simulatedPurchaseAndGap() {
        val s=budgetState()
        val f=forecast(s.copy(recurring=s.recurring+RecurringPayment("salary","Зарплата","a",450000,"PLN",today+5,level=Level.INCOME)))
        assertEquals(9000L,f.budget.daily)
        val whatIf=SafeToSpendCalculator.compute(f,purchase=150000,includeIncome=true)
        assertEquals(today+1,whatIf.deficitDay)
        assertEquals(60000L,whatIf.deficit)
        assertTrue(whatIf.projectedBalance>0)
        assertEquals(0L,whatIf.daily)
    }
    @Test fun netBalanceIgnoresAvailableCreditAndLinkedTransfers() {
        val s=base().copy(accounts=listOf(pln.copy(type=AccountType.CREDIT,creditLimit=1000000,opening=-25000),byn),
            transactions=listOf(buy("d",-10000,today),buy("c",8000,today,account=byn),
                buy("fee",-100,today,"Комиссия","fees").copy(kind=Kind.FEE))).link("d","c")
        val a=AnalyticsEngine(s,today)
        assertEquals(37400L,a.portfolio.available)
        assertEquals(100L,a.month.spent)
        assertEquals(0L,a.month.income)
        assertEquals(100L,a.month.fees)
    }
    @Test fun partialRefundAndSplit() {
        val s=base().copy(transactions=listOf(buy(),buy("2",2000).copy(kind=Kind.REFUND,relatedId="1")),
            splits=listOf(TransactionSplit(transactionId="1",categoryId="food",amount=7000),
                TransactionSplit(transactionId="1",categoryId="gift",amount=3000)))
        val stats=AnalyticsEngine(s,today).month
        assertEquals(8000L,stats.spent)
        assertEquals(0L,stats.income)
        assertEquals(8000L,stats.categories.sumOf { it.amount })
        assertEquals(2000L,stats.refunds)
    }
    @Test fun monthEndsAndLeapYear() {
        val p=RecurringPayment(name="Дом",accountId="a",amount=1000,currency="PLN",firstDay=LocalDate.of(2023,12,31).day())
        assertEquals(LocalDate.of(2024,2,29),p.due(2).date())
        assertEquals(LocalDate.of(2024,3,31),p.due(3).date())
        assertEquals(LocalDate.of(2025,2,28),p.due(14).date())
        assertEquals(LocalDate.of(2027,1,9),SafeToSpendCalculator.endDate(UserSettings(horizon=Horizon.PAYDAY),today).date())
    }
    @Test fun periodDetectionSkipsNoise() {
        val list=(1L..11).filterNot { it==4L }.map {
            buy("r$it",if(it==6L) -999900L else -180000L, LocalDate.of(2026,it.toInt(),5).day(),"Аренда","rent")
        } + (1L..16).map { buy("s$it",-2000,today-it*7,"Евроопт","food") }
        val f=forecast(base().copy(transactions=list))
        val r=f.active.single().payment
        assertEquals(Cadence.MONTH,r.cadence)
        assertEquals(Level.PROBABLE,r.level)
        assertEquals(180000L,r.amount)
        assertEquals(180000L,f.nextProbable)
        assertTrue(f.active.none { it.payment.categoryId=="food" })
        val closed=forecast(base().copy(transactions=list,recurring=listOf(r.copy(level=Level.DISABLED))))
        assertTrue(closed.active.isEmpty())
    }
    @Test fun cadenceAndCostIncrease() {
        for (period in Cadence.entries) {
            val list=(1L..6).map {
                val d=if(period==Cadence.WEEK) today.date().minusWeeks(it) else today.date().minusMonths(it*period.months)
                buy("$it",if(it<=2) -5000 else -4000,d.day(),"Spotify","subs")
            }
            val s=forecast(base().copy(transactions=list)).active.single()
            assertEquals(period,s.payment.cadence)
            assertEquals(5000L,s.payment.amount)
            assertEquals(25L,s.increasedBy)
        }
    }
    @Test fun matchingPaidOnlyOnce() {
        val s=budgetState().copy(transactions=listOf(buy(day=today,name="Аренда",category="rent",amount=-180000)))
        val b=forecast(s).budget
        assertEquals(0L,b.required)
        assertEquals(9000L,b.daily)
        assertTrue(forecast(s).dues.any { it.paid && it.match!=null })
    }
    @Test fun emptyMissingRatesNegative() {
        assertTrue(forecast(Ledger()).historyInsufficient)
        val state=budgetState().copy(rates=emptyList())
        val b=forecast(state).budget
        assertTrue(b.incomplete)
        assertTrue(b.deficit>0)
        assertEquals(0L,b.daily)
        assertEquals(0L,forecast(Ledger()).budget.daily)
    }
}
