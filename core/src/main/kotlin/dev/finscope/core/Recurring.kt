package dev.finscope.core

import java.time.*
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

fun paymentKey(accountId: String, name: String, income: Boolean) = "$accountId|${if (income) "+" else "-"}|${canonicalName(name)}"
fun Transaction.payeeKey() = paymentKey(accountId,merchant,(amount ?: originalAmount ?: 0L)>0L)
fun RecurringPayment.seriesKey() = key.ifBlank { paymentKey(accountId,name,level == Level.INCOME) }
fun RecurringPayment.due(index: Long): Long {
    if (cadence == Cadence.WEEK) return firstDay + 7L * index
    val original=firstDay.date()
    val m=YearMonth.from(original).plusMonths(cadence.months*index)
    return m.atDay(minOf(original.dayOfMonth,m.lengthOfMonth())).day()
}
fun RecurringPayment.daysIn(from: Long,to: Long): List<Long> {
    if (from > to || firstDay > to || level == Level.DISABLED) return emptyList()
    var i = (if (cadence==Cadence.WEEK) (from-firstDay)/7 else
        ChronoUnit.MONTHS.between(firstDay.month(),from.month())/cadence.months).coerceAtLeast(0)
    val limit=minOf(endDay ?: to,to)
    return buildList {
        while (true) {
            val day=due(i++)
            if (day > limit) break
            if (day >= from) add(day)
            if (size > 5000) break
        }
    }
}

data class Series(val payment: RecurringPayment, val history: List<Transaction>, val increasedBy: Long? = null)
class RecurringPaymentDetector {
    private val essential = setOf("rent","utilities","credit","insurance","phone","tax")
    private val casual = setOf("food","cafe","car","fuel","travel","clothes","taxi","health","pharmacy","online","fun",
        "transit","gift","family","tobacco","fees")
    private data class Pattern(val cadence: Cadence,val hits: Int,val missed: Int,val goodness: Int)
    private fun cadence(days: List<Long>): Pattern? {
        val n=days.size
        val gaps=days.zipWithNext { a,b -> b-a }
        return Cadence.entries.mapNotNull { period ->
            val tolerance=if(period==Cadence.WEEK) 1L else 4L
            var hits=0
            var direct=0
            var missing=0
            for ((i,gap) in gaps.withIndex()) {
                val d1=days[i].date()
                val d2=days[i+1].date()
                val steps=when (period) {
                    Cadence.WEEK -> (gap + 3L)/7L
                    else -> ChronoUnit.MONTHS.between(YearMonth.from(d1),YearMonth.from(d2)) / period.months
                }
                if (steps !in 1..3) continue
                val expected=if (period==Cadence.WEEK) d1.plusDays(7L*steps) else d1.plusMonths(steps*period.months)
                if (abs(expected.day()-d2.day()) <= tolerance) {
                    hits++
                    if (steps == 1L) direct++ else missing += (steps-1).toInt()
                }
            }
            if (direct == 0 || hits*100 < (n-1)*65 || period==Cadence.WEEK && n<4) null
            else Pattern(period,hits,missing,(hits*100)/(n-1)-missing*4+direct)
        }.maxByOrNull { it.goodness }
    }

    fun detect(engine: AnalyticsEngine): List<Series> {
        val existing = engine.state.recurring
        val groups = engine.operations.asSequence().filter {
            it.kind !in listOf(Kind.FEE,Kind.REFUND) && it.merchant.isNotBlank() && (it.amount ?: 0L) != 0L
        }.groupBy { it.payeeKey() }
        val overrides = existing.mapTo(hashSetOf()) { it.seriesKey() }
        val result=existing.map { p ->
            val matches=groups[p.seriesKey()].orEmpty()
            Series(p,matches.sortedBy { it.day })
        }.toMutableList()
        for ((key,all) in groups) {
            if (key in overrides || all.size < 2) continue
            val list = all.sortedBy { it.day }
            val latest = list.last()
            val category = latest.categoryId
            val income = latest.amount!! > 0
            if (!income && category in casual || list.size > 2 && list.size/2 > list.distinctBy { it.day }.size) continue
            val rows = list.distinctBy { it.day }.takeLast(60)
            if (rows.size < 2) continue
            val pattern = cadence(rows.map { it.day }) ?: continue
            val period = pattern.cadence
            if (rows.size < 3 && category !in essential && category !in setOf("subs","salary") && period != Cadence.YEAR) continue
            val maxAge = when (period) {
                Cadence.WEEK -> 18L
                Cadence.MONTH -> 65L
                Cadence.QUARTER -> 192L
                Cadence.YEAR -> 420L
            }
            if (engine.today - latest.day > maxAge) continue
            val values = rows.takeLast(12).map { abs(it.amount!!) }
            val center = median(values)
            val mad = deviation(values,center)
            val filtered = values.filter { abs(it-center) <= max(4*mad,center/2) }.ifEmpty { values }
            val recent = values.takeLast(2)
            val changed = values.size >= 4 && abs(recent[0]-recent[1]) <= max(2L,recent[1]/20) &&
                abs(recent[1]-median(values.dropLast(2))) > center/12
            val estimate = if (changed) median(recent) else weightedMean(filtered.takeLast(6))
            if (estimate <= 0) continue
            val mandatory = category in essential
            val stable = mad < max(estimate/5,1L)
            if (!mandatory && !income && !stable && category!="subs") continue
            val confidence = (40 + min(30,rows.size*5) + min(20,pattern.hits*20/(rows.size-1)) +
                (if (stable) 8 else 0) - 5*pattern.missed).coerceIn(35,98)
            val level = when {
                income -> Level.INCOME
                mandatory -> Level.PROBABLE
                else -> Level.OPTIONAL
            }
            val dayOfMonth = if (rows.count { it.day.date().dayOfMonth >= it.day.date().lengthOfMonth()-1 }*2 > rows.size)
                31 else median(rows.map { it.day.date().dayOfMonth.toLong() }).toInt()
            val first = if (period==Cadence.WEEK) rows.first().day else {
                val start=rows.first().day.month()
                val base = if (start.lengthOfMonth() < dayOfMonth)
                    (1L..8L).map { start.plusMonths(period.months*it) }.firstOrNull { it.lengthOfMonth() >= dayOfMonth } ?: start else start
                base.atDay(min(dayOfMonth,base.lengthOfMonth())).day()
            }
            val width = max(mad * 2,abs(center-estimate).coerceAtMost(estimate/4))
            val reason = buildString {
                append("${rows.size.countText("платёж","платежа","платежей")} · ${period.title.lowercase()}. ")
                append("Совпало ${pattern.hits} из ${rows.size-1} интервалов. ")
                append(if (stable) "Суммы близки." else "Сумма меняется.")
                if (pattern.missed>0) append(" Пропущено периодов: ${pattern.missed}.")
                if (changed) append(" Учтена новая цена.")
            }
            val baseline = if (values.size>2) median(values.dropLast(1)) else values.first()
            val increase = if (baseline>0 && values.last()>baseline+baseline/20) percentChange(values.last(),baseline) else null
            val p = RecurringPayment(id="series-"+digest(key).take(24),name=latest.merchant,accountId=latest.accountId,
                amount=estimate,currency=latest.currency,firstDay=first,cadence=period,level=level,key=key,confidence=confidence,
                low=max(0L,estimate-width),high=estimate+width,categoryId=category,reason=reason,sampleCount=rows.size)
            result += Series(p,rows,increase)
        }
        return result.sortedByDescending { it.payment.amount }
    }
}

data class Due(val payment: RecurringPayment, val day: Long, val equivalent: Long?,
               val paid: Boolean, val match: Transaction? = null, val fixedByUser: Boolean = false) {
    val income get() = payment.level == Level.INCOME
    val id get() = "${payment.id}/$day"
}
class ForecastEngine(val analysis: AnalyticsEngine) {
    val state=analysis.state
    val today=analysis.today
    val series=RecurringPaymentDetector().detect(analysis)
    val active=series.filter { it.payment.level != Level.DISABLED }
    val regularIds=active.flatMapTo(hashSetOf()) { it.history.map(Transaction::id) }
    private val recorded=state.occurrences.associateBy { it.id }
    val nextMonth=today.month().plusMonths(1)
    val horizon = SafeToSpendCalculator.endDate(state.settings,today)
    private val allThrough=maxOf(today+370,horizon,nextMonth.last())
    private val earliest=today.month().first()-35
    val dues = buildList {
        val used = hashSetOf<String>()
        for ((p,history) in active) {
            val tolerance=if (p.cadence==Cadence.WEEK) 2L else 5L
            val sum=analysis.rates.convert(p.amount,p.currency,analysis.code,today)
            val pool=if (history.isNotEmpty()) history else analysis.operations.filter { t ->
                t.accountId==p.accountId && t.kind != Kind.REFUND && (p.level==Level.INCOME)==((t.amount ?: 0L)>0) &&
                    (canonicalName(p.name)==canonicalName(t.merchant) || p.categoryId!="other" && t.categoryId==p.categoryId &&
                        abs(abs(t.amount ?: 0L)-p.amount)<=p.amount/8)
            }
            for (day in p.daysIn(earliest,allThrough)) {
                val fixed=recorded["${p.id}/$day"]
                val match=pool.asSequence().filter { it.id !in used && abs(it.day-day)<=tolerance }
                    .minByOrNull { abs(it.day-day) }
                if (match != null) used += match.id
                add(Due(p,day,sum,fixed?.paid ?: (match != null),match,fixed != null))
            }
        }
    }.sortedBy { it.day }
    val upcoming = dues.filter { !it.paid && it.day >= today }
    val next = dues.filter { it.day in nextMonth.first()..nextMonth.last() }
    val nextRequired get() = next.filter { !it.paid && it.payment.level == Level.REQUIRED }.sumOf { it.equivalent ?: 0 }
    val nextProbable get() = next.filter { !it.paid && it.payment.level == Level.PROBABLE }.sumOf { it.equivalent ?: 0 }
    val nextPossible get() = next.filter { !it.paid && it.payment.level == Level.OPTIONAL }.sumOf { it.equivalent ?: 0 }
    val nextMissing get() = next.count { !it.paid && it.equivalent == null }
    val recommendedReserve get() = next.filter { !it.paid && it.payment.level in setOf(Level.REQUIRED,Level.PROBABLE) }.sumOf {
        analysis.rates.convert((it.payment.high-it.payment.amount).coerceAtLeast(0),it.payment.currency,analysis.code,today) ?: 0L
    }
    val essentials by lazy { analysis.essentials(regularIds) }
    val budget by lazy { SafeToSpendCalculator.compute(this) }
    val monthEnd by lazy { SafeToSpendCalculator.compute(this,end=today.month().last()) }
    val nextIncome get() = upcoming.firstOrNull { it.income }
    val untilPayday by lazy { SafeToSpendCalculator.compute(this,end=nextIncome?.day?.minus(1)?.coerceAtLeast(today)
        ?: SafeToSpendCalculator.endDate(state.settings.copy(horizon=Horizon.PAYDAY),today)) }
    val historyInsufficient = analysis.operations.minOfOrNull { it.day }?.let { today-it < 45L } ?: true
    val alerts by lazy { buildList {
        if (budget.deficitDay != null) add(Insight("Риск нехватки денег",
            "${budget.deficit.money(analysis.code)} · с ${budget.deficitDay!!.date()}",warning=true))
        if (historyInsufficient) add(Insight("Мало истории для прогноза","Добавьте выписки за 6–12 месяцев. Ручные платежи уже учитываются."))
        for (s in active.filter { it.increasedBy != null && it.payment.level != Level.INCOME }.take(3))
            add(Insight("${s.payment.name} · рост на ${s.increasedBy}%","Последнее списание выше прежней медианы",categoryId=s.payment.categoryId))
        val count = active.count { it.payment.categoryId == "subs" }
        if (count > 0) add(Insight("Регулярные подписки","Найдено: $count. Проверьте даты и отметьте обязательные."))
    } }
}
