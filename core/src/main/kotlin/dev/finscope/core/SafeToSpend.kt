package dev.finscope.core

import java.time.*
import kotlin.math.*

data class CashDay(val day: Long,val balance: Long,val afterReserve: Long,val required: Long,
                   val probable: Long,val variableCost: Long,val income: Long)
data class Shortfall(val account: Account, val due: Due, val missing: Long, val uncertain: Boolean)
data class SpendingPlan(
    val available: Long, val endDay: Long, val days: Long, val required: Long,val probable: Long,
    val reserve: Long, val necessary: Long,val dailyNecessary: Long,val free: Long,val freeConfirmed: Long,
    val daily: Long,val dailyConfirmed: Long,val weekly: Long,val deficit: Long, val deficitDay: Long?,
    val expectedIncome: Long, val withIncome: Boolean, val calendar: List<CashDay>, val shortfalls: List<Shortfall>,
    val incomplete: Boolean, val stale: Boolean, val missing: Int,val afterPurchase: Long,
    val usedPayments: List<Due>, val purchase: Long, val projectedBalance: Long
)
object SafeToSpendCalculator {
    fun endDate(s: UserSettings,today: Long): Long {
        val date=today.date()
        val ym=YearMonth.from(date)
        return when(s.horizon) {
            Horizon.MONTH -> ym.last()
            Horizon.THIRTY -> today+29
            Horizon.CUSTOM -> (s.customEnd ?: ym.last()).coerceIn(today,today+3660)
            Horizon.PAYDAY -> {
                fun payday(m: YearMonth) = m.atDay(s.payday.coerceIn(1,m.lengthOfMonth())).day()
                val pay=payday(ym)
                (if (pay <= today) payday(ym.plusMonths(1)) else pay)-1
            }
        }
    }

    fun compute(engine: ForecastEngine, end: Long=engine.horizon, purchase: Long=0L, includeIncome: Boolean=false,
                purchaseAccount: String? = null): SpendingPlan {
        require(purchase >= 0)
        val a=engine.analysis
        val s=a.state.settings
        val start=a.today
        val until=end.coerceIn(start,start+3660)
        val days=until-start+1
        val portfolio=a.portfolio
        val spendable=portfolio.available
        val reserve=a.rates.convert(s.reserve,s.planCurrency,a.code,start)
        val perDay = s.dailyEssentials?.let { a.rates.convert(it,s.planCurrency,a.code,start) }
            ?: if (s.dailyEssentials == null) engine.essentials.amount else null
        val variable=(perDay ?: 0L)*days
        val items=engine.upcoming.filter { it.day<=until && it.payment.level != Level.OPTIONAL }
        val missing=items.count { it.equivalent == null && (!it.income || includeIncome) } + portfolio.missing +
            listOf(reserve,perDay).count { it==null }
        val byDay=items.groupBy { it.day }
        val balances=portfolio.accounts.associate { it.account.id to it.balance }.toMutableMap()
        if (purchaseAccount!=null && purchase>0) {
            val ac=a.accountMap[purchaseAccount]
            if (ac!=null) balances[purchaseAccount]=balances.getValue(purchaseAccount)-
                (a.rates.convert(purchase,a.code,ac.currency,start) ?: 0L)
        }
        val warnings=mutableListOf<Shortfall>()
        val rows=mutableListOf<CashDay>()
        var balance=spendable-purchase
        var required=0L
        var probable=0L
        var income=0L
        for (day in start..until) {
            val dayItems=byDay[day].orEmpty()
            fun total(level: Level)=dayItems.filter { it.payment.level==level }.sumOf { it.equivalent ?: 0L }
            val due=total(Level.REQUIRED)
            val likely=total(Level.PROBABLE)
            val added=total(Level.INCOME)
            required+=due
            probable+=likely
            income+=added
            balance+=(if (includeIncome) added else 0L)-due-likely-(perDay ?: 0)
            rows+=CashDay(day,balance,balance-(reserve ?: 0L),due,likely,perDay ?: 0,if (includeIncome) added else 0)
            for (event in dayItems.sortedByDescending { it.income }) {
                if (event.income && !includeIncome) continue
                val ac=a.accountMap[event.payment.accountId] ?: continue
                val amount=a.rates.convert(event.payment.amount,event.payment.currency,ac.currency,start) ?: continue
                val remaining=balances.getValue(ac.id)+(if (event.income) amount else -amount)
                balances[ac.id]=remaining
                if (remaining < 0 && !event.income) {
                    val info=portfolio.accounts.first { it.account.id == ac.id }
                    warnings+=Shortfall(ac,event,-remaining,info.incomplete || info.stale)
                }
            }
        }
        val availableAtEnd=rows.last().afterReserve
        val low=rows.minOf { it.afterReserve }
        val confirmedOnly=availableAtEnd+probable
        // Cap discretionary spending by every prefix, not just month-end income.
        fun limit(confirmed: Boolean): Long {
            var skipped=0L
            return rows.minOf {
                if (confirmed) skipped+=it.probable
                ((it.afterReserve+skipped)/(it.day-start+1)).coerceAtLeast(0)
            }
        }
        val daily=limit(false)
        return SpendingPlan(spendable,until,days,required,probable,reserve ?: 0L,variable,perDay ?: 0,
            availableAtEnd,confirmedOnly,daily,limit(true),daily*minOf(7,days),(-low).coerceAtLeast(0),
            rows.firstOrNull { it.afterReserve<0 }?.day,income,includeIncome,rows,warnings,missing>0,
            portfolio.stale,missing,spendable-purchase,items,purchase,rows.last().balance)
    }
}
data class Backtest(val month: YearMonth,val predicted: Long,val actual: Long,val expected: Int,val hits: Int,
                    val missed: Int,val extra: Int,val dateError: Long,val amountError: Long,val missing: Int)
fun evaluateHiddenMonth(state: Ledger, month: YearMonth): Backtest {
    val cutoff=month.first()-1
    val known=state.copy(transactions=state.transactions.filter { it.day<=cutoff },recurring=emptyList(),
        occurrences=emptyList(),balances=state.balances.filter { it.day<=cutoff },rates=state.rates.filter { it.day<=cutoff })
    val f=ForecastEngine(AnalyticsEngine(known,cutoff))
    val proposed=f.next.filter { !it.income && !it.paid }
    val observed=AnalyticsEngine(state.copy(recurring=emptyList(),occurrences=emptyList()),month.last())
    val actual=observed.operations.filter { it.day in month.first()..month.last() && (it.amount ?: 0L)<0 && it.kind != Kind.FEE }
    val repeatedKeys=f.series.map { it.payment.seriesKey() }.toSet() +
        RecurringPaymentDetector().detect(observed).map { it.payment.seriesKey() }
    val considered=actual.filter { it.payeeKey() in repeatedKeys || it.categoryId in setOf("rent","utilities","credit","subs","phone","insurance","tax") }
    val taken=mutableSetOf<String>()
    var sumError=0L
    var days=0L
    for (p in proposed) {
        val match=considered.filter { it.id !in taken && it.payeeKey()==p.payment.seriesKey() && abs(it.day-p.day)<=6 }
            .minByOrNull { abs(it.day-p.day) } ?: continue
        taken+=match.id
        days+=abs(match.day-p.day)
        val value=observed.value(match)
        if (value!=null && p.equivalent!=null) sumError+=abs(abs(value)-p.equivalent)
    }
    return Backtest(month,proposed.sumOf { it.equivalent ?: 0 },considered.sumOf { -(observed.value(it) ?: 0L) },
        proposed.size,taken.size,considered.size-taken.size,proposed.size-taken.size,
        if(taken.isEmpty()) 0L else days/taken.size,sumError,
        considered.count { observed.value(it)==null }+proposed.count { it.equivalent==null })
}
