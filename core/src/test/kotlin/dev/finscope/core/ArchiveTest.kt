package dev.finscope.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class ArchiveTest {
    private val acc=Account(bankId=BB,name="Тестовый счёт",currency="BYN")
    private val tx=Transaction(accountId=acc.id,day=20000,merchant="Условный магазин",amount=-5100,currency="BYN",kind=Kind.EXPENSE,categoryId="food",
        note="=1+1")
    private val state=Ledger(accounts=listOf(acc),transactions=listOf(tx))
    private val password="Синтетический пароль для тестового архива".toCharArray()
    @Test fun demoAsset() {
        val l=java.io.File("../app/src/main/assets/demo.packed").inputStream().use(::unpack)
        assertTrue(l.transactions.size>=1500)
        assertTrue(l.transactions.all { it.source==Source.DEMO })
        assertTrue(l.accounts.size>=2)
    }
    @Test fun encrypted() {
        val a=SecureArchive.seal(state,password)
        val b=SecureArchive.seal(state,password)
        assertFalse(a.contentEquals(b))
        assertEquals(state,SecureArchive.open(a,password))
        assertTrue(runCatching { SecureArchive.open(a,"что-то другое".toCharArray()) }.isFailure)
        a[a.lastIndex]=(a.last()+1).toByte()
        assertTrue(runCatching { SecureArchive.open(a,password) }.isFailure)
        assertTrue(runCatching { SecureArchive.open(byteArrayOf(1,2),password) }.isFailure)
    }
    @Test fun invalidForeignKeysAndCurrencies() {
        assertTrue(runCatching { state.copy(cards=listOf(Card(accountId=acc.id,last4="123456789"))).validate() }.isFailure)
        assertTrue(runCatching { state.copy(accounts=emptyList()).validate() }.isFailure)
        assertTrue(runCatching { state.copy(transactions=listOf(tx.copy(currency="EUR"))).validate() }.isFailure)
        assertTrue(runCatching { state.copy(transactions=listOf(tx,tx)).validate() }.isFailure)
    }
    @Test fun csvEscapesFormula() {
        val out=ByteArrayOutputStream()
        state.writeCsv(out)
        assertTrue(out.toString("UTF-8").contains("'=1+1"))
        assertTrue(out.toString("UTF-8").contains("\"-51,00\""))
    }
}
