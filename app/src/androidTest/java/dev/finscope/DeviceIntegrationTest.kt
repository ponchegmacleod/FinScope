package dev.finscope

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.finscope.core.*
import dev.finscope.data.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceIntegrationTest {
    private inline fun FinanceDatabase.withDatabase(block: (FinanceDatabase)->Unit) {
        try { block(this) } finally { close() }
    }
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val app=instrumentation.targetContext
    private val today=LocalDate.of(2026,12,22).day()
    private val bb=Account(bankId=BB,name="Тест BYN",currency="BYN")
    private val pk=Account(bankId=PKO,name="Test PLN",currency="PLN")
    private val input=Ledger(accounts=listOf(bb,pk),rates=listOf(ExchangeRate("PLN","BYN",0,"0.80",source="Вручную")))
    private fun statement(name: String,a: Account): ParsedFile {
        val bytes=instrumentation.context.assets.open(name).use { it.readBytes() }
        val table=StatementFiles.read(name,bytes,AndroidPdf(app))
        return StatementImporter(input).parse(table,a)
    }

    @Test fun belarusbankLayoutAndBalances() {
        val rows=statement("TEST-layout-Belarusbank.pdf",bb)
        assertEquals(5,rows.transactions.size)
        assertTrue("Unexpected PDF warnings",rows.problems.isEmpty())
        assertEquals(59540L,rows.closing)
        val fx=rows.transactions.single { it.originalCurrency=="EUR" }
        assertEquals(-18500L,fx.amount)
        assertEquals(-5000L,fx.originalAmount)
        assertEquals("1234",fx.cardLast4)
        val synced=Reconciler.import(input,listOf(rows),bb,today)
        assertEquals(5,synced.report.inserted)
        val result=AnalyticsEngine(synced.ledger,today)
        assertEquals(59540L,result.portfolio.accounts.first { it.account.id==bb.id }.balance)
        assertEquals(0,Reconciler.import(synced.ledger,listOf(rows),bb,today).report.inserted)
        assertTrue(Reconciler.undoLast(synced.ledger).transactions.isEmpty())
    }

    @Test fun polishControlReport() {
        val report=statement("TEST-PKO-JPK-WB.xml",pk)
        assertEquals(PKO,report.table.bank)
        assertEquals(290901L,report.closing)
        assertEquals(listOf(265000L,-10799L,1700L),report.transactions.map { it.amount })
        assertTrue(report.problems.isEmpty())
        assertFalse(report.table.toString().contains("IGNORED-OWNER"))
    }

    @Test fun bothBanksAndFiveFormats() {
        for(a in listOf(bb,pk)) {
            val prefix=if(a.bankId==BB) "TEST-Belarusbank-BYN" else "TEST-PKO-Bank-PLN"
            val csv=statement("$prefix.csv",a)
            assertTrue(csv.transactions.size>10)
            val one=Reconciler.import(input,listOf(csv),a,today)
            for(extension in listOf("xml","xlsx","pdf","mt940")) {
                val rows=statement("$prefix.$extension",a)
                assertEquals(extension,csv.transactions.size,rows.transactions.size)
                assertEquals(extension,csv.transactions.sumOf { it.amount!! },rows.transactions.sumOf { it.amount!! })
                assertEquals(extension,0,Reconciler.import(one.ledger,listOf(rows),a,today).report.inserted)
            }
        }
    }

    @Test fun notificationParserAndCurrencyCycle() {
        val date=today.date().atTime(14,1)
        val raw=listOf(
            PKO to "Płatność kartą *4321 42,90 PLN, sklep: Biedronka, 14:01",
            BB to "Покупка *1234 31,52 BYN, магазин: Евроопт, 18:25",
            PKO to "Поступление 7460,00 PLN, получатель: Зарплата, карта *4321",
            PKO to "Покупка 100 USD, списано 405 PLN, магазин: Amazon, карта *4321")
        var state=input
        for((i,record) in raw.withIndex()) {
            val event=BankNoticeParser.parse(record.first,record.second,date,"event-$i").event
            assertNotNull("template $i",event)
            state=BankNoticeParser.apply(state,requireNotNull(event),if(record.first==PKO) pk.id else bb.id).state
            assertEquals(i+1,state.transactions.size)
        }
        assertEquals(4,state.transactions.count { it.pending })
        assertEquals(-40500L,state.transactions.last { it.originalCurrency=="USD" }.amount)
        val baseline=AnalyticsEngine(state,today).portfolio
        assertEquals(701210L,baseline.accounts.first { it.account.id==pk.id }.balance)
        assertEquals(-3152L,baseline.accounts.first { it.account.id==bb.id }.balance)
        assertEquals(697270L,baseline.total)
        repeat(5) {
            for(code in listOf("BYN","EUR","PLN")) {
                state=state.copy(settings=state.settings.copy(currency=code))
                val view=AnalyticsEngine(state,today).portfolio
                if(code=="PLN") assertEquals(baseline,view)
                if(code=="EUR") assertTrue(view.missing>0)
            }
        }
        assertNull(BankNoticeParser.parse(PKO,"Kod 000000. Płatność 15 PLN",date,"skip").event)
    }

    @Test fun encryptedRoomAtomicBatchAndMigration() {
        val vault=Vault(app)
        val name="test-"+uid()
        val path=app.getDatabasePath("$name.db")
        val key=vault.databaseKey(name)
        try {
            val copies=listOf(bb to statement("TEST-Belarusbank-BYN.csv",bb),pk to statement("TEST-PKO-Bank-PLN.csv",pk))
            val combined=Reconciler.batch(input,copies,today)
            assertTrue(combined.added>20)
            val state=combined.ledger.validate()
            FinanceDatabase.open(app,name,key).withDatabase { db ->
                assertNull(db.read())
                db.applyChanges(null,state)
                val sql=db.openHelper.writableDatabase
                val count=state.transactions.size
                try {
                    db.runInTransaction {
                        sql.execSQL("DELETE FROM transactions")
                        throw IllegalStateException("rollback")
                    }
                    fail("Expected rollback")
                } catch (_: IllegalStateException) {}
                assertEquals(count,db.read()!!.transactions.size)
                // Recreate both differences from v1 without discarding the encrypted data.
                sql.execSQL("ALTER TABLE balances DROP COLUMN includedLocal")
                sql.execSQL("DROP INDEX index_transactions_accountId_day_minute")
                sql.execSQL("PRAGMA user_version=1")
            }
            assertTrue(path.exists())
            val header=ByteArray(16)
            path.inputStream().use { assertEquals(16,it.read(header)) }
            assertFalse(header.decodeToString().startsWith("SQLite format"))
            FinanceDatabase.open(app,name,vault.databaseKey(name)).withDatabase { db ->
                val loaded=requireNotNull(db.read()).validate()
                assertEquals(state.transactions.toSet(),loaded.transactions.toSet())
                assertEquals(state.sessions.toSet(),loaded.sessions.toSet())
                assertEquals(3,db.openHelper.readableDatabase.version)
                db.openHelper.readableDatabase.query("PRAGMA index_list(transactions)").use { cursor ->
                    var migrated=false
                    while(cursor.moveToNext()) if(cursor.getString(1)=="index_transactions_accountId_day_minute") migrated=true
                    assertTrue(migrated)
                }
                val checked=loaded.reconcileBalance(bb.id,today,12345L,today)
                db.applyChanges(loaded,checked)
                val reread=requireNotNull(db.read())
                assertEquals("[]",reread.balances.single { it.includedLocal!=null }.includedLocal)
                assertEquals(12345L,AnalyticsEngine(reread,today).portfolio.accounts.single { it.account.id==bb.id }.balance)
                val reverted=Reconciler.undoLast(reread)
                db.applyChanges(reread,reverted)
                assertTrue(db.read()!!.transactions.isEmpty())
            }
        } finally {
            key.fill(0)
            app.deleteDatabase("$name.db")
            vault.remove("db-$name")
        }
    }

    @Test fun portableBackupAndKeyStore() {
        val l=input.record(Movement(pk,today,780,"Проверка",40500L,"PLN",Kind.EXPENSE))
        val vault=Vault(app)
        val slot="test-"+uid()
        try {
            vault.write(slot,l.packed())
            assertEquals(l,unpack(vault.read(slot).inputStream()))
            val pass=("test-"+uid()).toCharArray()
            val archive=SecureArchive.seal(l,pass.copyOf())
            assertEquals(l,SecureArchive.open(archive,pass.copyOf()))
            pass.fill('0')
        } finally { vault.remove(slot) }
    }
}
