package dev.finscope.core

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class JpkBankStatementTest {
    private val source=File("../samples/TEST-PKO-JPK-WB.xml").readText()
    private fun read(xml: String=source)=StatementFiles.read("example.xml",xml.toByteArray())

    @Test fun parseAndReconcilePolishStatement() {
        val t=read()
        assertEquals(PKO,t.bank)
        assertEquals("PLN",t.accountCode)
        assertEquals("XML · JPK_WB",t.format)
        assertFalse(t.toString().contains("IGNORED-OWNER"))
        assertFalse(t.toString().contains("PL00"))
        val data=base()
        val p=StatementImporter(data).parse(t,pln)
        assertEquals(emptyList<String>(),p.problems)
        assertEquals(listOf(265000L,-10799L,1700L),p.transactions.map { it.amount })
        assertTrue(p.transactions.all { it.externalId==null })
        assertEquals("Żółta Łąka",p.transactions[1].merchant)
        assertEquals(Kind.REFUND,p.transactions.last().kind)
        assertEquals(35000L,p.opening)
        assertEquals(290901L,p.closing)
        val saved=Reconciler.import(data,listOf(p),pln,refDay)
        val snapshot=saved.ledger.balances.last()
        assertEquals(parseDate("2026-11-30"),snapshot.day)
        assertEquals(290901L,AnalyticsEngine(saved.ledger,refDay).portfolio.accounts.first { it.account==pln }.balance)
        assertEquals(0,Reconciler.import(saved.ledger,listOf(p),pln,refDay).report.inserted)
        assertTrue(Reconciler.undoLast(saved.ledger).transactions.isEmpty())
        assertTrue(StatementImporter(data).parse(t,byn).transactions.isEmpty())
    }

    @Test fun unsignedAmountUsesVerifiedBalanceDifferenceAndBankIsNotAssumed() {
        val t=read(source.replace("-107.99","107.99").replace("1020 0000","1240 0000"))
        assertNull(t.bank)
        val parsed=StatementImporter(base()).parse(t,pln)
        assertTrue(parsed.problems.isEmpty())
        assertEquals(-10799L,parsed.transactions[1].amount)
    }

    @Test fun identifiersAreRemovedFromRecipientAndMemo() {
        val number="00 1020 0000 0000 0000 0000 0000"
        val t=read(source.replace("Pracownia Testowa","Pracownia Testowa $number")
            .replace("Wynagrodzenie","Wynagrodzenie "+number.replace(" ","")))
        assertFalse(t.rows.toString().contains("1020"))
        assertTrue(t.rows[0][1].contains("Pracownia Testowa"))
        assertTrue(t.rows[0][2].contains("Wynagrodzenie"))
    }

    @Test fun declinesIncompleteAndContradictoryReports() {
        for((from,to) in listOf(
            "WariantFormularza>1" to "WariantFormularza>2",
            "SaldoOperacji>2892.01" to "SaldoOperacji>2893.01",
            "KwotaOperacji>17.00" to "KwotaOperacji>-17.00",
            "NumerWiersza>2" to "NumerWiersza>4",
            "LiczbaWierszy>3" to "LiczbaWierszy>11",
            "SumaUznan>2667.00" to "SumaUznan>2668.00",
            "2026-11-30" to "2026-11-15",
            "SaldoKoncowe>2909.01" to "SaldoKoncowe>2908.01",
            "PLN</" to "FAKE</"
        )) {
            assertTrue(from,runCatching { read(source.replace(from,to)) }.isFailure)
        }
    }
}
