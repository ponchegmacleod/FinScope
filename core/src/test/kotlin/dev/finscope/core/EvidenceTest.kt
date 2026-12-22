package dev.finscope.core

import org.junit.Assert.*
import org.junit.Test

class EvidenceTest {
    private val notice=buy(id="notice",amount=-40500, name="Amazon").copy(source=Source.NOTICE,pending=true,noticeId="n",
        originalAmount=-10000,originalCurrency="USD",cardLast4="1234",rate="4.05",rateSource="Банк",rateDay=refDay)
    private fun statement(amount: String,code: String)=parsed("""
        date;time;merchant;amount;currency;id
        2026-12-21;12:00;Amazon;$amount;$code;TEST123
    """)
    @Test fun missingDebitDoesNotOverwriteNotification() {
        val history=base().copy(transactions=listOf(notice))
        val statement=statement("-100","USD")
        assertTrue(statement.transactions.single().approximate)
        val result=Reconciler.import(history,listOf(statement),pln,refDay)
        val confirmed=result.ledger.transactions.single()
        assertEquals(-40500L,confirmed.amount)
        assertFalse(confirmed.pending)
        assertFalse(confirmed.approximate)
        assertEquals("4.05",confirmed.rate)
        assertEquals(40500L,AnalyticsEngine(result.ledger,refDay).month.spent)
        assertEquals(notice,Reconciler.undoLast(result.ledger).transactions.single())
    }
    @Test fun changedDebitKeepsOriginalCurrency() {
        val start=base().copy(transactions=listOf(notice))
        val l=Reconciler.import(start,listOf(statement("-401.35","PLN")),pln,refDay).ledger
        val confirmed=l.transactions.single()
        assertEquals(-40135L,confirmed.amount)
        assertEquals("USD",confirmed.originalCurrency)
        assertEquals(-10000L,confirmed.originalAmount)
        assertEquals("4.0135",confirmed.rate)
        assertEquals(-32108L,Rates(l).value(confirmed,"BYN"))
    }
    @Test fun noticeReceivedAfterStatementAddsPriceEvidenceOnlyOnce() {
        val s=Reconciler.import(base(),listOf(statement("-100","USD")),pln,refDay).ledger
        val event=Reconciler.notice(s,notice).first
        assertEquals(-40500L,event.transactions.single().amount)
        assertEquals("n",event.transactions.single().noticeId)
        assertFalse(event.transactions.single().pending)
        assertEquals(event,Reconciler.notice(event,notice).first)
    }
    @Test fun estimatedPriceCanBeConfirmedAtTheSameAmount() {
        val raw=Movement(pln,refDay,720,"Shop",10000L,"USD",Kind.EXPENSE,bankRate="4.05".toBigDecimal())
        val l=base().record(raw)
        val initial=l.transactions.single()
        assertTrue(initial.approximate)
        assertEquals(-40500L,Rates(l).movement(initial))
        val updated=l.record(raw.copy(charged=40500L,edit=initial)).transactions.single()
        assertFalse(updated.approximate)
        assertEquals(initial.id,updated.id)
    }
    @Test fun linkedFeeIsUpdatedOnce() {
        val m=Movement(pln,refDay,720,"Shop",10000L,"USD",Kind.EXPENSE,charged=40500,fee=125)
        val l=base().record(m)
        val t=l.transactions.single { it.kind==Kind.EXPENSE }
        val fee=l.transactions.single { it.kind==Kind.FEE }
        val updated=l.record(m.copy(edit=t,fee=150))
        assertEquals(fee.id,updated.transactions.single { it.kind==Kind.FEE }.id)
        assertEquals(40650L,AnalyticsEngine(updated,refDay).month.spent)
        val without=updated.record(m.copy(edit=t,fee=0))
        assertEquals(1,without.transactions.size)
        assertEquals(40500L,AnalyticsEngine(without,refDay).month.spent)
    }
    @Test fun inverseRatesSurviveBackup() {
        val tiny=base().copy(rates=listOf(ExchangeRate("PLN","JPY",refDay,"39.3521",source="NBP")))
        val tx=parsed("""
            date;amount;currency;merchant
            21.12.2026;-10000;JPY;Sample
        """,pln,tiny).transactions.single()
        val snapshot=tiny.copy(transactions=listOf(tx)).validate()
        assertEquals(snapshot,unpack(snapshot.packed().inputStream()))
    }
}
