package dev.finscope.labkit

import dev.finscope.core.*

/** A trace is built on demand in LAB. It reads the same engine, bases and quotes as the visible figure. */
data class AuditLine(val movement: Transaction, val excluded: String?=null)
data class AuditTrail(
    val included: List<AuditLine>, val excluded: List<AuditLine>,
    val bases: Map<String,AnalyticsEngine.BalanceBase>, val matches: List<Series>
)
fun trace(
    f: ForecastEngine, range: LongRange?=null, ids: Set<String>?=null, accountId: String?=null,
    balance: Boolean=false, plan: SpendingPlan?=null, events: List<Due>?=null,
    seriesId: String?=null, preview: List<Transaction>?=null, categoryId: String?=null
): AuditTrail {
    val a=f.analysis
    val isBalance=balance || plan!=null
    val bases=if(isBalance) a.state.accounts.filter { accountId==null || accountId==it.id }
        .associate { it.id to a.balanceBase(it) } else emptyMap()
    val scheduled=events ?: plan?.usedPayments
    val keys=scheduled?.mapTo(hashSetOf()) { it.payment.id }.orEmpty()
    val series=f.series.filter { it.payment.id in keys || it.payment.id==seriesId }
    val expected=ids ?: if(!isBalance && (seriesId!=null || events!=null))
        series.flatMapTo(hashSetOf()) { s->s.history.map { it.id } } else null
    val included=ArrayList<AuditLine>()
    val excluded=ArrayList<AuditLine>()
    if(!isBalance && preview==null && expected==null && range==null) return AuditTrail(included,excluded,bases,series)
    fun reason(t: Transaction): String? {
        val acct=a.accountMap[t.accountId]
        val base=bases[t.accountId]
        return when {
            preview==null && t.day>a.today -> "Позже даты анализа"
            range!=null && t.day !in range -> "За пределами выбранного периода"
            t.kind==Kind.VOID -> "Операция отменена"
            accountId!=null && t.accountId!=accountId -> "Другой счёт"
            plan!=null && acct?.included!=true -> "Счёт исключён из доступных средств"
            isBalance && base?.covered(t)==true -> "Уже учтена в начальном остатке расчёта"
            isBalance && a.rates.movement(t)==null -> "Нет курса для движения по счёту"
            isBalance && accountId==null && acct!=null && a.rates.rate(acct.currency,a.code,a.today)==null ->
                "Нет курса для переоценки остатка"
            !isBalance && preview==null && a.isInternal(t) -> "Внутренний перевод"
            !isBalance && preview==null && expected?.contains(t.id)!=true && a.value(t)==null -> "Нет курса на дату операции"
            categoryId!=null && a.categoryParts(t).none { it.first==categoryId || a.category(it.first).parentId==categoryId } -> "Другая категория"
            expected!=null && t.id !in expected -> when {
                series.isNotEmpty() -> "Другой получатель, счёт, знак или периодичность"
                t.kind==Kind.REFUND -> "Возврат уменьшает расход"
                else -> "Не соответствует типу или фильтру показателя"
            }
            !isBalance && preview==null && series.isEmpty() && a.value(t)==null -> "Нет курса на дату операции"
            else -> null
        }
    }
    for(t in preview ?: a.state.transactions) {
        val reason=reason(t)
        if(reason==null) included.add(AuditLine(t)) else excluded.add(AuditLine(t,reason))
    }
    return AuditTrail(included,excluded,bases,series)
}
