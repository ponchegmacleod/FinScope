package dev.finscope.core

import java.time.YearMonth
import kotlin.math.abs
import java.math.RoundingMode

data class AccountBalance(val account: Account, val balance: Long, val equivalent: Long?, val updated: Long?,
                          val incomplete: Boolean, val fromSnapshot: Boolean, val stale: Boolean)
data class Portfolio(val accounts: List<AccountBalance>, val total: Long, val available: Long, val missing: Int,
                     val stale: Boolean, val pending: Int)
data class Breakdown(val id: String, val amount: Long, val count: Int)
data class PeriodStats(
    val from: Long, val through: Long, val income: Long, val spent: Long, val refunds: Long, val fees: Long,
    val count: Int, val missing: Int, val average: Long, val categories: List<Breakdown>, val stores: List<Breakdown>,
    val expensive: List<Transaction>, val days: Map<Long,Long>, val byWeekday: List<Long>,
    val incomeByDay: Map<Long,Long>, val estimated: Int, val operations: List<Transaction>
) {
    val net get() = income - spent
    val savingsPercent: Long? get() = if (income > 0) net.portion(100,income) else null
}
data class Datum(val day: Long, val value: Long?)
data class Insight(val title: String, val details: String, val transactionId: String? = null,
                   val categoryId: String? = null, val warning: Boolean = false)
fun median(values: Collection<Long>): Long {
    if (values.isEmpty()) return 0
    val sorted = values.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid-1]+sorted[mid])/2
}
fun deviation(values: Collection<Long>, center: Long = median(values)) = median(values.map { abs(it - center) })
fun weightedMean(values: List<Long>): Long {
    if (values.isEmpty()) return 0
    var acc = java.math.BigDecimal.ZERO
    var weight = 0L
    values.forEachIndexed { index, value ->
        weight += index + 1
        acc += value.toBigDecimal()*(index+1).toBigDecimal()
    }
    return acc.divide(weight.toBigDecimal(),0,RoundingMode.HALF_UP).longValueExact()
}
fun percentChange(now: Long, previous: Long): Long? =
    if (previous <= 0L) null else (now-previous).portion(100L,previous)

class AnalyticsEngine(val state: Ledger, val today: Long) {
    val code = state.settings.currency
    val rates = Rates(state)
    val linked = state.linkedIds()
    val transactions = state.transactions.filter { it.day <= today }.sortedWith(transactionOrder)
    val byAccount = transactions.groupBy { it.accountId }
    val byId = transactions.associateBy { it.id }
    val splits = state.splits.groupBy { it.transactionId }
    val accountMap = state.accounts.associateBy { it.id }
    val categories = state.categories.associateBy { it.id }
    private val snapshots = state.balances.groupBy { it.accountId }
    val values = transactions.associate { it.id to rates.value(it, code) }
    val operations = transactions.filter { isOperating(it) }
    val portfolio by lazy { portfolioAt(today) }
    val month by lazy { stats(today.month().first(),today) }
    val previous by lazy { today.month().minusMonths(1).let { stats(it.first(),minOf(it.last(),it.first()+today.date().dayOfMonth-1)) } }
    val months by lazy { (5 downTo 0).map { today.month().minusMonths(it.toLong()).let { m ->
        if (it == 0) month else stats(m.first(),m.last())
    } } }
    val balances by lazy { balanceCurve(today-29,today) }
    val insights by lazy { insights() }
    val anomalies by lazy { detectAnomalies() }
    val suggestions by lazy { TransferMatcher.candidates(state) }
    fun isInternal(t: Transaction) = t.kind == Kind.TRANSFER || t.id in linked
    fun isOperating(t: Transaction) = !isInternal(t) && t.kind != Kind.VOID
    fun value(t: Transaction): Long? = if (values.containsKey(t.id)) values[t.id] else rates.value(t,code)
    fun category(id: String) = categories[id] ?: defaultCategory
    fun categoryParts(t: Transaction): List<Pair<String,Long>> {
        val value = value(t) ?: return emptyList()
        val parts = splits[t.id]
        if (parts.isNullOrEmpty() || t.amount == null || t.amount == 0L)
            return listOf((if (t.kind == Kind.REFUND) byId[t.relatedId]?.categoryId ?: t.categoryId else t.categoryId) to value)
        var remaining = value
        return parts.mapIndexed { i, part ->
            val partValue = if (i == parts.lastIndex) remaining else value.portion(part.amount,abs(t.amount))
            remaining -= partValue
            part.categoryId to partValue
        }
    }
    fun hasCategory(t: Transaction,id: String) = t.categoryId == id || splits[t.id]?.any { it.categoryId == id } == true ||
        (t.kind == Kind.REFUND && byId[t.relatedId]?.categoryId == id)

    data class BalanceBase(val amount: Long, val day: Long?, val minute: Int, val notice: Boolean, val snapshotId: String?,
                           val includedLocal: Set<String>?=null, val manual: Boolean=false) {
        fun provisional(t: Transaction) = t.day==day && t.pending && !notice && !manual && t.minute > -1 && minute == 1439 && t.sessionId==null
        fun covered(t: Transaction): Boolean {
            val cut=day ?: return false
            // Same-minute additions are distinguishable even when the bank sends a delayed notification.
            if (t.day==cut && includedLocal!=null && t.localForBalance()) return t.id in includedLocal
            return t.day<cut || t.day==cut && (t.minute<=minute || t.id==snapshotId) && !provisional(t)
        }
    }
    fun balanceBase(account: Account,end: Long=today): BalanceBase {
        val items = byAccount[account.id].orEmpty()
        val snapshot = snapshots[account.id].orEmpty().asReversed().filter { it.day <= end }.maxWithOrNull(
            compareBy<BalanceSnapshot> { it.day }.thenBy { it.minute }.thenBy { it.verified }
                .thenBy { it.sessionId==null && it.transactionId==null })
        val notice = items.firstOrNull { it.day <= end && it.balanceAfter != null && it.pending && it.kind != Kind.VOID }
        val noticeWins = notice != null && (snapshot == null || notice.day > snapshot.day ||
            notice.day == snapshot.day && notice.minute > snapshot.minute)
        val day = if (noticeWins) notice.day else snapshot?.day
        val minute = if (noticeWins) notice.minute else snapshot?.minute ?: -1
        val anchor=snapshot.takeUnless { noticeWins }
        return BalanceBase(if (noticeWins) notice.balanceAfter!! else snapshot?.balance ?: account.opening,
            day,minute,noticeWins,anchor?.transactionId,anchor?.includedLocal?.let { json.decodeFromString<Set<String>>(it) },
            anchor!=null && anchor.sessionId==null && anchor.transactionId==null)
    }
    private fun balance(account: Account, end: Long): AccountBalance {
        val items=byAccount[account.id].orEmpty()
        val base=balanceBase(account,end)
        val day=base.day
        var amount=base.amount
        var uncertain = day == null && !account.openingKnown
        var lastDay: Long? = day ?: account.openedDay.takeIf { it > 0L && it <= end }
        for (t in items) {
            if (t.day > end || t.kind == Kind.VOID) continue
            if (lastDay == null || t.day > lastDay) lastDay=t.day
            if (base.covered(t)) continue
            // A dated statement alone cannot establish whether a later hold was included.
            if (base.provisional(t)) uncertain=true
            val movement = rates.movement(t)
            if (movement == null) uncertain = true else amount = Math.addExact(amount,movement)
            if (t.approximate) uncertain=true
        }
        val equivalent = rates.convert(amount,account.currency,code,end)
        return AccountBalance(account,amount,equivalent,lastDay,uncertain || equivalent==null,
            day != null,lastDay == null || end-lastDay > 7)
    }
    fun portfolioAt(end: Long): Portfolio {
        val balances = state.accounts.map { balance(it,end) }
        return Portfolio(balances,balances.sumOf { it.equivalent ?: 0L },
            balances.filter { it.account.included }.sumOf { it.equivalent ?: 0L },
            balances.count { it.incomplete },balances.any { it.stale },
            transactions.count { it.pending && it.kind != Kind.VOID && it.day <= end })
    }
    fun balanceCurve(from: Long,end: Long): List<Datum> = (from..end).map { day ->
        val p = portfolioAt(day)
        Datum(day,p.total.takeIf { p.accounts.isNotEmpty() && p.accounts.any { b -> b.equivalent != null } })
    }

    fun stats(from: Long, through: Long, input: List<Transaction> = operations): PeriodStats {
        var income=0L; var expenses=0L; var refunds=0L; var fees=0L
        var count=0; var missing=0; var estimated=0
        val byCategory=mutableMapOf<String,Long>()
        val catCount=mutableMapOf<String,Int>()
        val byStore=mutableMapOf<String,Long>()
        val storeLabels=mutableMapOf<String,String>()
        val storeCount=mutableMapOf<String,Int>()
        val days=sortedMapOf<Long,Long>()
        val incomeDays=sortedMapOf<Long,Long>()
        val dow=MutableList(7) { 0L }
        val active=input.filter { it.day in from..through && isOperating(it) }
        val costly=mutableListOf<Transaction>()
        for (t in active) {
            val value=value(t)
            if (value==null) { missing++; continue }
            if (t.approximate || t.pending) estimated++
            if (value > 0 && t.kind != Kind.REFUND) {
                income += value
                incomeDays[t.day]=(incomeDays[t.day] ?: 0L)+value
            } else {
                if (t.kind == Kind.REFUND && value > 0) refunds += value else {
                    expenses -= value
                    if (value < 0L) {
                        count++
                        if (t.kind == Kind.FEE || t.categoryId == "fees") fees -= value
                        costly += t
                    }
                }
                days[t.day]=(days[t.day] ?: 0L)-value
                val di=t.day.date().dayOfWeek.value-1
                dow[di] -= value
                val name=canonicalName(t.merchant).ifBlank { t.merchant }
                byStore[name]=(byStore[name] ?: 0L)-value
                storeCount[name]=(storeCount[name] ?: 0)+1
                storeLabels.putIfAbsent(name,t.merchant)
                for ((cat,amount) in categoryParts(t)) {
                    byCategory[cat]=(byCategory[cat] ?: 0L)-amount
                    catCount[cat]=(catCount[cat] ?: 0)+1
                }
            }
        }
        val stores=byStore.map { Breakdown(storeLabels.getValue(it.key),it.value,storeCount.getValue(it.key)) }.sortedByDescending { it.amount }
        val cats=byCategory.map { Breakdown(it.key,it.value,catCount.getValue(it.key)) }.sortedByDescending { it.amount }
        return PeriodStats(from,through,income,expenses-refunds,refunds,fees,count,missing,if(count==0) 0 else expenses/count,
            cats,stores,costly.sortedBy { value(it) }.take(12),days,dow,incomeDays,estimated,active)
    }
    fun budgetSpent(b: Budget): Long {
        val related = state.categories.filter { it.parentId == b.categoryId }.map { it.id } + b.categoryId
        return month.categories.filter { it.id in related }.sumOf { it.amount }
    }
    data class EssentialEstimate(val amount: Long,val total: Long,val from: Long,val days: Long,val ids: Set<String>)
    fun dailyEssentials(regularIds: Set<String>) = essentials(regularIds).amount
    fun essentials(regularIds: Set<String>): EssentialEstimate {
        val essential = setOf("food","fuel","transit","health","pharmacy","family")
        val oldest = operations.minOfOrNull { it.day } ?: today
        val days = (today-oldest+1).coerceIn(1,90)
        val ids=hashSetOf<String>()
        var total=0L
        for (t in operations) {
            if(t.day<=today-days || t.id in regularIds || (value(t) ?: 0L)>=0L) continue
            for ((id,part) in categoryParts(t)) if (id in essential || category(id).parentId in essential) {
                total-=part
                ids+=t.id
            }
        }
        val denominator=maxOf(7,days)
        return EssentialEstimate(total/denominator,total,today-days+1,denominator,ids)
    }
    private fun detectAnomalies(): List<Transaction> {
        val past = operations.filter { it.day in (today-180)..(today-1) && (values[it.id] ?: 0)<0 }
            .groupBy { it.categoryId }.mapValues { (_,items) -> items.mapNotNull { values[it.id]?.let(::abs) } }
        val baseline = past.mapValues { (_, v) -> median(v).let { it to deviation(v,it) } }
        return operations.filter {
            val sum = -(values[it.id] ?: 0)
            val (med,mad) = baseline[it.categoryId] ?: return@filter false
            it.day >= today-30 && sum > 0 && past[it.categoryId].orEmpty().size >= 4 &&
                sum > maxOf(med * 2, med + 5*mad)
        }.sortedBy { values[it.id] }.take(10)
    }
    private fun insights(): List<Insight> = buildList {
        val cur = month
        val prev = previous
        if (cur.fees > 0) add(Insight("Комиссии за месяц",cur.fees.money(code),categoryId="fees"))
        for (top in cur.categories.filter { it.amount>0 }.take(6)) {
            val last = prev.categories.find { it.id==top.id }?.amount ?: continue
            val change = percentChange(top.amount,last) ?: continue
            if (abs(change) >= 10)
                add(Insight(category(top.id).name, "${if(change>0) "+" else ""}$change% к тому же периоду прошлого месяца · ${top.amount.money(code)}",
                    categoryId=top.id,warning=change >= 30))
        }
        val cafe=cur.categories.find { it.id=="cafe" }?.amount ?: 0
        if (cafe > 0) add(Insight("Экономия на кафе", "На 20% меньше за этот период — ${cafe.portion(1,5).money(code)} экономии",categoryId="cafe"))
        val fuel=stats(today-29,today).categories.firstOrNull { it.id=="fuel" }?.amount ?: 0
        if (fuel > 0) add(Insight("Топливо за 30 дней",fuel.money(code),categoryId="fuel"))
        anomalies.take(3).forEach { add(Insight("Необычно крупный расход","${it.merchant} · ${abs(values.getValue(it.id)!!).money(code)}",it.id,it.categoryId,true)) }
    }
}
