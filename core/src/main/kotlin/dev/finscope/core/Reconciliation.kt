package dev.finscope.core

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
private data class UndoImport(val previous: List<Transaction>, val snapshotIds: List<String>, val links: List<TransferLink>,
                              val changedIds: Set<String>, val priorSplits: List<TransactionSplit> = emptyList(),
                              val sessions: Set<String> = emptySet())
data class BatchResult(val ledger: Ledger,val reports: List<ImportSession>,val duplicates: Int,val missing: Int) {
    val added get()=reports.sumOf { it.inserted }
    val matched get()=reports.sumOf { it.matched }
}
data class ImportResult(val ledger: Ledger, val report: ImportSession, val added: List<Transaction>, val matched: List<Transaction>,
                        val duplicates: Int, val missing: Int)
private data class Key(val account: String,val day: Long,val amount: Long?,val currency: String,val minute: Int,val merchant: String,val memo: String)
private fun Transaction.key() = Key(accountId,day,amount ?: originalAmount,if (amount == null) originalCurrency else currency,
    minute,canonicalName(merchant),normalize(description))
private fun Transaction.external() = externalId?.takeIf(String::isNotBlank)?.let { accountId to it }
private fun similarName(a: String,b: String): Boolean {
    val x = canonicalName(a)
    val y = canonicalName(b)
    return x.isNotBlank() && y.isNotBlank() && (x == y || minOf(x.length,y.length) >= 4 &&
        (x.startsWith("$y ") || y.startsWith("$x ") || " $x " in " $y " || " $y " in " $x "))
}
private fun similarAuthorization(old: Transaction, tx: Transaction): Boolean {
    if (old.accountId != tx.accountId || old.currency != tx.currency || abs(old.day - tx.day) > 5) return false
    if (old.cardLast4.isNotBlank() && tx.cardLast4.isNotBlank() && old.cardLast4 != tx.cardLast4) return false
    if (old.externalId != null && tx.externalId != null && old.externalId != tx.externalId) return false
    val before = old.amount ?: old.originalAmount ?: return false
    val after = tx.amount ?: tx.originalAmount ?: return false
    if (before == 0L || (before < 0) != (after < 0) && tx.kind != Kind.VOID) return false
    if (!similarName(old.merchant,tx.merchant)) return false
    val timeClose = old.minute >= 0 && tx.minute >= 0 && abs(old.minute - tx.minute) <= 10
    if (abs(before) == abs(after)) return old.day != tx.day || timeClose || old.minute == -1 || tx.minute == -1
    val sameOriginal = old.originalAmount != null && old.originalAmount == tx.originalAmount && old.originalCurrency == tx.originalCurrency
    return sameOriginal || abs(abs(before) - abs(after)) <= abs(before) / 8 &&
        (timeClose || old.day == tx.day && (tx.minute == -1 || old.minute == -1))
}

/** A posting can omit the original price, and some statement exports contain only that price. */
private fun Transaction.withPriceEvidence(other: Transaction): Transaction {
    if(kind==Kind.VOID || other.kind==Kind.VOID || currency!=other.currency) return this
    val takeDebit=(approximate || amount==null) && !other.approximate && other.amount!=null
    val takeOriginal=(originalAmount==null || originalCurrency==currency) &&
        other.originalCurrency!=currency && other.originalAmount!=null
    if(!takeDebit && !takeOriginal) return this
    val paid=if(takeDebit) other.amount else amount
    val original=if(takeOriginal) other.originalAmount else originalAmount
    val code=if(takeOriginal) other.originalCurrency else originalCurrency
    val confirmed=paid!=null && (takeDebit || !approximate)
    val ratio=if(confirmed && original!=null && code!=currency) absoluteRate(original,code,paid,currency) else null
    return copy(amount=paid,approximate=!confirmed,originalAmount=original,originalCurrency=code,
        rate=if(confirmed) ratio else rate,rateDay=if(ratio!=null) day else if(confirmed) null else rateDay,
        rateSource=if(ratio!=null) (if(takeDebit && other.source==Source.MANUAL) "Вручную" else "Банк")
            else if(confirmed) null else rateSource)
}

object Reconciler {
    fun import(state: Ledger, files: List<ParsedFile>, account: Account, today: Long): ImportResult {
        require(files.isNotEmpty())
        val session = uid()
        val byId = state.transactions.associateByTo(linkedMapOf()) { it.id }
        val external = hashMapOf<Pair<String,String>,String>()
        val pending = hashMapOf<Long,MutableList<String>>()
        val exact = hashMapOf<Key,MutableList<String>>()
        fun index(t: Transaction) {
            if (t.accountId != account.id) return
            t.external()?.let { external[it] = t.id }
            exact.getOrPut(t.key()) { mutableListOf() } += t.id
            if (t.pending) pending.getOrPut(t.day) { mutableListOf() } += t.id
        }
        state.transactions.forEach(::index)
        val newIds = linkedSetOf<String>()
        val matchedIds = linkedSetOf<String>()
        val before = linkedMapOf<String,Transaction>()
        val snapshots = mutableListOf<BalanceSnapshot>()
        val existingHashes = state.sessions.filter { !it.undone && it.accountId == account.id }
            .flatMap { it.hashes.lines() }.filter(String::isNotBlank).toMutableSet()
        val errors = mutableListOf<String>()
        val hashes = linkedSetOf<String>()
        var missing = 0
        var duplicates = 0
        for (file in files) {
            missing += file.skipped
            errors += file.problems.take(50).map { "${file.table.name} · $it" }
            val hash = file.table.hash
            if (hash.isNotEmpty() && !existingHashes.add(hash)) { duplicates += file.transactions.size; continue }
            if (file.transactions.isEmpty()) continue
            if (hash.isNotEmpty()) hashes += hash
            val used = hashSetOf<String>()
            val sourceIds = mutableMapOf<String,String>()
            val counters = hashMapOf<Key,Int>()
            val newIndex = mutableListOf<Transaction>()
            for (row in file.transactions) {
                require(row.accountId == account.id && row.currency == account.currency)
                val tx = row.copy(sessionId = session, relatedId = sourceIds[row.relatedId] ?: row.relatedId)
                val ref = tx.external()
                val referred = ref?.let { external[it] }
                val key = tx.key()
                val candidates = exact[key].orEmpty()
                var k = counters[key] ?: 0
                var same: String? = null
                while (k < candidates.size) {
                    val id = candidates[k++]
                    val stored = byId[id] ?: continue
                    if (id in used || stored.key() != key) continue
                    if (ref != null && stored.externalId != null && stored.externalId != tx.externalId) continue
                    same = id
                    break
                }
                counters[key] = k
                val authorizations = if (referred == null && same == null && !tx.pending) {
                    (tx.day-5..tx.day+5).asSequence().flatMap { pending[it].orEmpty().asSequence() }
                        .filter { it !in used }.mapNotNull { byId[it] }
                        .filter { it.pending && similarAuthorization(it,tx) }.distinctBy { it.id }.take(2).toList()
                } else emptyList()
                if (authorizations.size > 1) errors += "Несколько похожих предварительных операций · ${tx.day.date()}. Проверьте вручную"
                val previous = byId[referred ?: same ?: authorizations.singleOrNull()?.id]
                val id = previous?.id ?: tx.id
                sourceIds[row.id] = id
                used += id
                when {
                    previous == null -> {
                        byId[id] = tx
                        newIds += id
                        newIndex += tx
                        ref?.let { external[it] = id }
                    }
                    previous.pending && !tx.pending || previous.kind != Kind.VOID && tx.kind == Kind.VOID ||
                        previous.approximate && !tx.approximate && !tx.pending -> {
                        if (id !in newIds) before.putIfAbsent(id,previous)
                        val keep = previous.manualCategory
                        val confirmed = tx.withPriceEvidence(previous).copy(id=id, pending=false, noticeId=previous.noticeId,
                            note=previous.note, cardLast4=tx.cardLast4.ifBlank { previous.cardLast4 },
                            categoryId=if (keep) previous.categoryId else tx.categoryId,
                            manualCategory=keep, externalId=tx.externalId ?: previous.externalId)
                        byId[id] = confirmed
                        matchedIds += id
                        newIndex += confirmed
                        ref?.let { external[it] = id }
                    }
                    else -> duplicates++
                }
            }
            // Index once per file. Identical real purchases without IDs inside one file stay separate.
            newIndex.forEach(::index)
            val first = file.table.periodFrom ?: file.transactions.minOf { it.day }
            val last = file.table.periodTo ?: file.transactions.maxOf { it.day }
            file.opening?.let { snapshots += BalanceSnapshot(accountId=account.id,day=first-1,balance=it,sessionId=session) }
            file.closing?.let { snapshots += BalanceSnapshot(accountId=account.id,day=last,balance=it,sessionId=session) }
            if (file.closing == null) {
                val ordered = if (file.transactions.first().day > file.transactions.last().day) file.transactions.asReversed() else file.transactions
                val lastWithBalance = ordered.filter { it.balanceAfter != null }.maxOfOrNull { it.day }
                ordered.lastOrNull { it.day == lastWithBalance && it.balanceAfter != null }?.let {
                    snapshots += BalanceSnapshot(accountId=account.id, day=it.day,balance=it.balanceAfter!!,
                        minute=it.minute.takeIf { m -> m >= 0 } ?: 1439, sessionId=session,transactionId=sourceIds[it.id])
                }
            }
        }
        val changed = matchedIds + newIds
        val report = ImportSession(session,account.id,today,files.joinToString("\n") { clean(it.table.name,120) },
            newIds.size, matchedIds.size, missing+duplicates, errors.take(100).joinToString("\n"),hashes.joinToString("\n"))
        if (changed.isEmpty() && snapshots.isEmpty())
            return ImportResult(state,report,emptyList(),emptyList(),duplicates,missing)
        val validSplits = state.splits.groupBy { it.transactionId }.filter { (id, parts) ->
            id !in matchedIds || parts.sumOf { it.amount } == abs(byId[id]?.amount ?: 0)
        }.values.flatten()
        var next = state.copy(transactions=byId.values.sortedWith(transactionOrder),sessions=listOf(report)+state.sessions,
            balances=state.balances + snapshots,splits=validSplits)
        if (matchedIds.isNotEmpty()) next=next.copy(transfers=next.transfers.filterNot {
            byId[it.debitId]?.kind==Kind.VOID || byId[it.creditId]?.kind==Kind.VOID
        })
        val linked = TransferMatcher.autoLink(next,changed)
        val undo = UndoImport(before.values.toList(),snapshots.map { it.id },state.transfers.filter { it.debitId in changed || it.creditId in changed },
            changed,state.splits.filter { it.transactionId in matchedIds })
        next = linked.copy(undo=ImportUndo(session,json.encodeToString(undo)))
        return ImportResult(next,report,newIds.mapNotNull(byId::get),matchedIds.mapNotNull(byId::get),duplicates,missing)
    }

    fun batch(state: Ledger,files: List<Pair<Account,ParsedFile>>,today: Long): BatchResult {
        require(files.isNotEmpty())
        val changes=linkedSetOf<String>()
        val sessions=linkedSetOf<String>()
        var next=state
        var duplicates=0
        var skipped=0
        val reports=files.groupBy({it.first},{it.second}).map { (account,inputs) ->
            val part=import(next,inputs,account,today)
            next=part.ledger
            if (next.undo?.sessionId==part.report.id) {
                sessions+=part.report.id
                changes+=part.added.map { it.id }
                changes+=part.matched.map { it.id }
            }
            duplicates+=part.duplicates
            skipped+=part.missing
            part.report
        }
        if (sessions.size>1) {
            val undo=UndoImport(state.transactions.filter { it.id in changes },emptyList(),
                state.transfers.filter { it.debitId in changes || it.creditId in changes },changes,
                state.splits.filter { it.transactionId in changes },sessions)
            next=next.copy(undo=ImportUndo(sessions.last(),json.encodeToString(undo)))
        }
        return BatchResult(next,reports,duplicates,skipped)
    }
    fun undoLast(state: Ledger): Ledger {
        val raw = state.undo ?: return state
        val undo = json.decodeFromString<UndoImport>(raw.data)
        val changed = undo.changedIds
        val sessions=undo.sessions+raw.sessionId
        val old = undo.previous.associateBy { it.id }
        val restored = state.transactions.mapNotNull { tx ->
            if (tx.id !in changed) tx else old[tx.id]?.let { previous ->
                previous.copy(note=tx.note, categoryId=if (tx.manualCategory) tx.categoryId else previous.categoryId,
                    manualCategory=tx.manualCategory || previous.manualCategory)
            }
        }
        val ids = restored.mapTo(hashSetOf()) { it.id }
        return state.copy(transactions=restored.sortedWith(transactionOrder),
            balances=state.balances.filterNot { it.sessionId in sessions || it.transactionId != null && it.transactionId !in ids },
            sessions=state.sessions.map { if (it.id in sessions) it.copy(undone=true) else it },
            transfers=state.transfers.filterNot { it.debitId in changed || it.creditId in changed } + undo.links.filter { it.creditId in ids && it.debitId in ids },
            splits=state.splits.filterNot { it.transactionId in changed } + undo.priorSplits.filter { it.transactionId in ids },
            undo=null)
    }

    fun notice(state: Ledger, item: Transaction): Pair<Ledger,String> {
        require(item.noticeId != null)
        if (state.transactions.any { it.noticeId == item.noticeId }) return state to "Повтор уведомления"
        val same = state.transactions.filter { old ->
            old.accountId == item.accountId && abs(old.day-item.day) <= 5 && similarAuthorization(old,item)
        }
        if (item.kind == Kind.VOID) {
            val previous = same.filter { it.pending && it.kind != Kind.VOID && abs(it.amount ?: 0L) == abs(item.amount ?: 0L) }.singleOrNull()
            if (previous != null) {
                return state.copy(transactions=state.transactions.map {
                    if (it.id == previous.id) it.copy(kind=Kind.VOID,pending=false,balanceAfter=item.balanceAfter) else it
                },transfers=state.transfers.filterNot { it.debitId == previous.id || it.creditId == previous.id }) to "Блокировка отменена"
            }
        }
        val booked = same.filter { !it.pending && it.kind != Kind.VOID && it.source == Source.STATEMENT && it.noticeId == null }
        if (booked.size == 1 && item.kind != Kind.VOID && booked[0].day == item.day &&
            (booked[0].amount == item.amount || booked[0].approximate || item.approximate ||
                booked[0].originalAmount==item.originalAmount && booked[0].originalCurrency==item.originalCurrency) &&
                booked[0].minute == item.minute && item.minute >= 0) {
            val confirmed=booked[0].withPriceEvidence(item).copy(noticeId=item.noticeId)
            return state.copy(transactions=state.transactions.map { if (it.id == confirmed.id) confirmed else it },
                splits=if(confirmed.amount!=booked[0].amount) state.splits.filterNot { it.transactionId==confirmed.id } else state.splits
            ) to "Уже есть в выписке"
        }
        val new = state.copy(transactions=(state.transactions + item).sortedWith(transactionOrder))
        return TransferMatcher.autoLink(new,setOf(item.id)) to if (item.kind == Kind.VOID) "Отмена без пары" else "Ожидает подтверждения выпиской"
    }
}

data class TransferCandidate(val debit: Transaction, val credit: Transaction, val score: Int, val reason: String)
object TransferMatcher {
    private val marker = Regex("""(?:перевод|пераклад|внутрен|собствен|своих|своими|transfer|przelew|wlasn|обмен|exchange|wymiana|walut|снятие|наличн|cash|банкомат|atm|погашение|splata|пополнение|przekaz)""")
    private val ownMarker = Regex("""(?:собствен|своих|своими|между счетами|przelew wlasn|internal transfer|own account|валютн.{0,6}обмен|обмен валют|wymiana walut)""")
    fun candidates(state: Ledger, only: Set<String>? = null): List<TransferCandidate> {
        val rates=Rates(state)
        val linked=state.linkedIds()
        val acc=state.accounts.associateBy { it.id }
        val candidates=state.transactions.filter { it.id !in linked && it.amount != null && it.amount != 0L &&
            it.kind !in listOf(Kind.FEE,Kind.REFUND,Kind.VOID) && it.categoryId != "salary" }
        val credits=candidates.filter { it.amount!! > 0L }.groupBy { it.day }
        val out=mutableListOf<TransferCandidate>()
        for (debit in candidates) {
            if (debit.amount!! >= 0L) continue
            val aText=normalize(debit.merchant+" "+debit.description)
            val markerA=marker.containsMatchIn(aText) || debit.kind == Kind.TRANSFER
            if (!markerA && debit.categoryId !in setOf("other","credit","transfer")) continue
            for (day in debit.day-1..debit.day+4) for (credit in credits[day].orEmpty()) {
                if (only != null && debit.id !in only && credit.id !in only) continue
                if (debit.accountId == credit.accountId) continue
                val bText=normalize(credit.merchant+" "+credit.description)
                val markerB=marker.containsMatchIn(bText) || credit.kind == Kind.TRANSFER
                if (!markerA && !markerB) continue
                val cashCredit=acc[credit.accountId]?.type in setOf(AccountType.CASH,AccountType.CREDIT)
                val fx=rates.convert(-debit.amount,debit.currency,credit.currency,debit.day)
                val target = when {
                    credit.originalCurrency == debit.currency && credit.originalAmount != null -> -debit.amount
                    else -> fx
                }
                val amt=if (credit.originalCurrency == debit.currency && credit.originalAmount != null) abs(credit.originalAmount) else credit.amount!!
                val exact=target == amt
                if (target != null && !exact && abs(target-amt) > maxOf(1L,target / if (debit.currency == credit.currency) 50 else 12)) continue
                if (target == null && (!markerA || !markerB)) continue
                val ownership = ownMarker.containsMatchIn(aText) || ownMarker.containsMatchIn(bText) || cashCredit
                val score = (if (exact) 42 else if (target != null) 32 else 10) +
                    (if (day == debit.day) 15 else 8) + (if (markerA && markerB) 24 else 10) +
                    (if (ownership) 19 else 0)
                if (score >= 55) out += TransferCandidate(debit,credit,score,buildList {
                    add(if(exact) "Совпадает сумма" else if(target != null) "Близкие суммы с учётом курса" else "Курс неизвестен")
                    if (day == debit.day) add("один день")
                    if (ownership) add("свои счета")
                }.joinToString(", "))
            }
        }
        return out.sortedByDescending { it.score }
    }
    fun autoLink(state: Ledger, changed: Set<String>): Ledger {
        if (changed.isEmpty() || state.accounts.size < 2) return state
        val cs = candidates(state,changed)
        val frequency = cs.flatMap { listOf(it.debit.id,it.credit.id) }.groupingBy { it }.eachCount()
        val auto = cs.filter { it.score >= 90 && frequency[it.debit.id] == 1 && frequency[it.credit.id] == 1 }
        return if (auto.isEmpty()) state else state.copy(transfers=state.transfers+auto.map {
            TransferLink(debitId=it.debit.id,creditId=it.credit.id,score=it.score)
        })
    }
}
fun Ledger.link(debit: String,credit: String): Ledger {
    val d=transactions.first { it.id == debit }
    val c=transactions.first { it.id == credit }
    require(d.accountId != c.accountId && (d.amount ?: 0) < 0 && (c.amount ?: 0) > 0)
    require(debit !in linkedIds() && credit !in linkedIds())
    return copy(transfers=transfers+TransferLink(debitId=debit,creditId=credit,confirmed=true))
}
fun Ledger.withoutTransaction(id: String): Ledger {
    val ids=transactions.filter { it.id == id || it.relatedId == id && it.kind == Kind.FEE }.mapTo(hashSetOf()) { it.id }
    return copy(transactions=transactions.filterNot { it.id in ids },
        transfers=transfers.filterNot { it.debitId in ids || it.creditId in ids },
        splits=splits.filterNot { it.transactionId in ids },balances=balances.filterNot { it.transactionId in ids },
        occurrences=occurrences.filterNot { it.transactionId in ids })
}
