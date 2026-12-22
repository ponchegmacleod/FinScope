package dev.finscope.core

import org.junit.Assert.*
import org.junit.Test

class BalanceCaptureTest {
    private val hold=buy(id="hold",amount=-1000).copy(source=Source.NOTICE,pending=true,noticeId="n0")
    private val close=BalanceSnapshot(accountId=pln.id,day=refDay,balance=86000,sessionId="statement")
    private fun balance(l: Ledger,day: Long=refDay)=AnalyticsEngine(l,day).portfolio.accounts.single { it.account.id==pln.id }

    @Test fun manualVerificationWinsOverSameDayStatementWithoutReapplyingHolds() {
        val history=base().copy(transactions=listOf(hold),balances=listOf(close))
        assertEquals(85000L,balance(history).balance)
        assertTrue(balance(history).incomplete)
        val checked=history.reconcileBalance(pln.id,refDay,85000,refDay)
        assertEquals(85000L,balance(checked).balance)
        assertFalse(balance(checked).incomplete)
        assertEquals(85000L,balance(checked.copy(balances=checked.balances.reversed())).balance)
        val repeated=checked.reconcileBalance(pln.id,refDay,85300,refDay)
        assertEquals(2,repeated.balances.size)
        assertEquals(85300L,balance(repeated).balance)
        assertEquals(85000L,balance(repeated.copy(balances=listOf(close))).balance)
    }

    @Test fun sameMinutePaymentsAndDelayedIncomeChangeAvailableMoneyOnlyOnce() {
        val l=base().copy(transactions=listOf(hold)).reconcileBalance(pln.id,refDay,80000,refDay)
        val expense=hold.copy(id="expense",noticeId="n1",amount=-1200)
        val income=hold.copy(id="salary",noticeId="n2",amount=22000,kind=Kind.INCOME,minute=670)
        val item=buy(id="cash",amount=-50)
        val active=l.copy(transactions=listOf(hold,expense,income,item))
        assertEquals(100750L,balance(active).balance)
        val confirmed=active.copy(transactions=active.transactions.map {
            if(it.pending) it.copy(source=Source.STATEMENT,pending=false,sessionId="confirmed") else it
        })
        assertEquals(100750L,balance(confirmed).balance)
        assertEquals(100750L,balance(unpack(confirmed.packed().inputStream()),refDay+1).balance)
        assertEquals(0,AnalyticsEngine(confirmed,refDay).portfolio.pending)
    }

    @Test fun olderVerificationAndNewerStatementKeepTheirCalendarBoundaries() {
        val older=base().copy(transactions=listOf(hold)).reconcileBalance(pln.id,refDay,47000L,refDay+1)
        assertEquals(47000L,balance(older).balance)
        val l=older.copy(balances=older.balances+close.copy(day=refDay+1))
        assertEquals(86000L,balance(l,refDay+1).balance)
        assertEquals(47000L,balance(l).balance)
        assertTrue(runCatching { older.reconcileBalance(pln.id,refDay+1,0,refDay) }.isFailure)
    }

    @Test fun userCorrectionKeepsOperationLevelBalance() {
        val operation=buy().copy(balanceAfter=90000)
        val existing=BalanceSnapshot(accountId=pln.id,day=refDay,minute=operation.minute,
            balance=90000,transactionId=operation.id)
        val l=base().copy(transactions=listOf(operation),balances=listOf(existing))
            .reconcileBalance(pln.id,refDay,92000,refDay)
        assertEquals(92000L,balance(l).balance)
        assertEquals(90000L,balance(l.copy(balances=l.balances.filter { it.transactionId!=null })).balance)
        val invalid=l.copy(balances=listOf(existing.copy(includedLocal="{")))
        assertTrue(runCatching { invalid.validate() }.isFailure)
    }
}
