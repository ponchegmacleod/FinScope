package dev.finscope.core

import java.math.BigDecimal
import kotlin.math.abs

data class Movement(
    val account: Account,val day: Long,val minute: Int,val name: String,val original: Long,val originalCode: String,
    val kind: Kind,val category: String?=null,val charged: Long?=null,val bankRate: BigDecimal?=null,
    val card: String="",val mcc: String="",val description: String="",val note: String="",val fee: Long?=null,
    val balance: Long?=null,val destination: Account?=null,val credited: Long?=null,val cadence: Cadence?=null,
    val edit: Transaction?=null,val related: String?=null,val saveRule: Boolean=false,val source: Source=Source.MANUAL
)
fun Ledger.record(m: Movement): Ledger {
    val a=m.account
    require(account(a.id)?.currency==a.currency && m.original>0 && isCurrency(m.originalCode))
    require(m.minute in -1..1439 && (m.card.isBlank() || m.card.matches(Regex("[0-9]{4}"))))
    val sign=if (m.kind==Kind.INCOME || m.kind==Kind.REFUND) 1L else -1L
    val fx=Rates(this)
    val cross=m.originalCode!=a.currency
    val price=m.bankRate?.takeIf { it.signum()>0 }
    val actual=if(!cross) m.original else m.charged ?: price?.let { m.original.major(m.originalCode).multiply(it).minor(a.currency) }
    val approximate=cross && m.charged==null
    val charged=actual ?: fx.convert(m.original,m.originalCode,a.currency,m.day)
    require(charged==null || charged>0)
    val old=m.edit
    val name=clean(m.name,120).ifBlank { m.kind.title }
    val desc=clean(m.description,400)
    val cat=m.category ?: Categorizer(this).category(name,desc,m.mcc,m.kind)
    val quote=if(approximate && price==null) fx.rate(m.originalCode,a.currency,m.day) else null
    val rate=if(cross && charged!=null) (if(approximate) price?.storedPrice() ?: quote?.factor?.storedPrice() else null) ?: absoluteRate(m.original,m.originalCode,charged,a.currency) else null
    val unchanged=old!=null && old.amount==charged?.times(sign) && old.originalCurrency==m.originalCode &&
        old.originalAmount==sign*m.original && old.accountId==a.id && old.day==m.day && old.approximate==approximate
    val tx=Transaction(id=old?.id ?: uid(),accountId=a.id,day=m.day,minute=m.minute,
        merchant=name,amount=charged?.times(sign),currency=a.currency,categoryId=cat,kind=m.kind,
        source=old?.source ?: m.source,pending=old?.pending==true,originalAmount=m.original*sign,originalCurrency=m.originalCode,
        rate=if(unchanged) old.rate else rate,rateDay=if(unchanged) old.rateDay else if(rate!=null) quote?.day ?: m.day else null,
        rateSource=if(unchanged) old.rateSource else if(rate!=null) quote?.source ?: "Вручную" else null,
        approximate=approximate,description=desc,mcc=m.mcc,
        cardLast4=m.card,externalId=old?.externalId,noticeId=old?.noticeId,sessionId=old?.sessionId,
        balanceAfter=m.balance,note=clean(m.note,500),manualCategory=m.category!=null || old?.manualCategory==true,
        relatedId=m.related ?: old?.relatedId,bookingDay=old?.bookingDay,confidence=old?.confidence ?: 100)
    var rows=transactions.put(tx,Transaction::id)
    var relations=transfers
    val to=m.destination
    if (m.kind==Kind.TRANSFER && to!=null) {
        require(to.id!=a.id && to.currency==account(to.id)?.currency && charged!=null)
        val income=m.credited ?: fx.convert(charged,a.currency,to.currency,m.day)
        require(income!=null && income>0)
        val credit=Transaction(accountId=to.id,day=m.day,minute=m.minute,merchant=name,amount=income,currency=to.currency,
            categoryId="transfer",kind=Kind.TRANSFER,source=m.source,originalAmount=charged,originalCurrency=a.currency,
            rate=if(a.currency!=to.currency) absoluteRate(charged,a.currency,income,to.currency) else null,
            rateDay=m.day,rateSource="Вручную",note=clean(m.note))
        rows=rows+credit
        relations=relations+TransferLink(debitId=tx.id,creditId=credit.id,confirmed=true)
    }
    val priorFee=if(old==null) null else transactions.singleOrNull { it.relatedId==old.id && it.kind==Kind.FEE }
    val feeAmount=m.fee ?: abs(priorFee?.amount ?: 0L)
    require(feeAmount>=0)
    if(priorFee!=null) rows=rows.filterNot { it.id==priorFee.id }
    if(feeAmount>0 && m.kind!=Kind.VOID && m.kind!=Kind.FEE) {
        val fee=priorFee?.copy(day=m.day,minute=m.minute,merchant="Комиссия · $name",amount=-feeAmount,
            originalAmount=-feeAmount,originalCurrency=a.currency)
            ?: Transaction(accountId=a.id,day=m.day,minute=m.minute,merchant="Комиссия · $name",amount=-feeAmount,currency=a.currency,
                categoryId="fees",kind=Kind.FEE,source=m.source,originalAmount=-feeAmount,relatedId=tx.id)
        rows=rows+fee
    }
    var snapshots=balances
    if (old!=null && old.balanceAfter!=m.balance) snapshots=snapshots.filterNot { it.transactionId==tx.id }
    if (m.balance!=null && (old==null || m.balance!=old.balanceAfter || old.day!=m.day || old.minute!=m.minute))
        snapshots=snapshots.filterNot { it.transactionId==tx.id }+BalanceSnapshot(accountId=a.id,day=m.day,
            balance=m.balance,minute=m.minute.takeIf { it>=0 } ?: 1439,transactionId=tx.id)
    var result=copy(transactions=rows.sortedWith(transactionOrder),transfers=relations,balances=snapshots,
        splits=splits.filterNot { old!=null && (old.amount!=tx.amount || old.categoryId!=cat) && it.transactionId==tx.id ||
            priorFee!=null && it.transactionId==priorFee.id && (feeAmount!=abs(priorFee.amount ?: 0L) || m.kind==Kind.VOID || m.kind==Kind.FEE) })
    if(m.saveRule) result=result.categorize(setOf(tx.id),cat,true)
    if (m.cadence!=null && charged!=null) {
        val p=RecurringPayment(name=name,accountId=a.id,amount=charged,currency=a.currency,
            firstDay=m.day,cadence=m.cadence,level=if(sign>0) Level.INCOME else Level.REQUIRED,categoryId=cat)
        result=result.copy(recurring=result.recurring.filterNot { it.seriesKey()==p.seriesKey() }+p)
    }
    return result
}
internal fun Transaction.localForBalance() = noticeId!=null || sessionId==null &&
    (pending || source==Source.MANUAL || source==Source.NOTICE || source==Source.TEST || source==Source.DEMO)

/** Reconciliation for a completed day includes that entire day. Today's check includes the
 * local payments and holds already visible. New ones still affect the account immediately. */
fun Ledger.reconcileBalance(accountId: String,day: Long,balance: Long,today: Long): Ledger {
    require(day<=today && account(accountId)!=null)
    val included=if(day==today) transactions.asSequence()
        .filter { it.accountId==accountId && it.day==day && it.localForBalance() }
        .map { it.id }.toSet().let { json.encodeToString(it) } else null
    require((included?.length ?: 0)<=400_000) { "Слишком много локальных операций за день" }
    val snapshot=BalanceSnapshot(accountId=accountId,day=day,balance=balance,includedLocal=included)
    return copy(balances=balances.filterNot {
        it.day==day && it.accountId==accountId && it.sessionId==null && it.transactionId==null
    }+snapshot)
}

fun Ledger.unlink(link: TransferLink): Ledger {
    val ids=setOf(link.creditId,link.debitId)
    return copy(transfers=transfers.filterNot { it.id==link.id },transactions=transactions.map {
        if (it.id in ids && it.kind==Kind.TRANSFER) {
            val credit=(it.amount ?: 0L)>0L
            it.copy(kind=if(credit) Kind.INCOME else Kind.EXPENSE,categoryId=if(credit)"income" else "other")
        } else it
    })
}
fun Ledger.split(id: String,parts: List<Pair<String,Long>>): Ledger {
    val t=transactions.first { it.id==id }
    require(t.amount!=null && parts.size>=2 && parts.all { it.second>0 } && parts.sumOf { it.second }==abs(t.amount))
    return copy(splits=splits.filterNot { it.transactionId==id }+parts.map { (category,value) ->
        TransactionSplit(transactionId=id,categoryId=category,amount=value)
    })
}
