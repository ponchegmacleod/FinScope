package dev.finscope.core

import org.junit.Test
import org.junit.Assert.*
import java.time.*
import java.nio.charset.Charset

val refDay = LocalDate.of(2026,12,21).day()
val pln = Account("a",PKO,"Основной","PLN",100_000)
val byn = Account("b",BB,"Белорусский","BYN",50_000)
fun base() = Ledger(accounts=listOf(pln,byn),cards=listOf(Card("c","a","1234"),Card("d","b","3456")),
    rates=listOf(ExchangeRate("PLN","BYN",refDay-30,"8",10,"НБРБ"),ExchangeRate("USD","PLN",refDay-30,"4",1,"NBP")))
fun parsed(text: String, account: Account = pln, state: Ledger=base(), name: String="Файл.csv") =
    StatementImporter(state).parse(StatementFiles.read(name,text.trimIndent().toByteArray()),account)
fun buy(id:String="1",amount:Long=-10000,day:Long=refDay,name:String="Żabka",category:String="food",account:Account=pln) =
    Transaction(id,account.id,day,720,name,amount,account.currency,category,if (amount<0) Kind.EXPENSE else Kind.INCOME)

class ImportTest {
    @Test fun exactMoney() {
        assertEquals(123456L,minor("1 234,56 zł","PLN"))
        assertEquals(-123456L,minor("(1,234.56)","USD"))
        assertEquals(-123456L,minor("−1.234,56 EUR","EUR"))
        assertEquals(1234L,minor("1.234","KWD"))
        assertEquals(100L,minor("100","JPY"))
        assertNull(minor("2-15","USD"))
        assertNull(minor("1,2.3","USD"))
    }
    @Test fun bankPriorityAndScale() {
        val x=parsed("""
            PKO Bank Polski
            Data operacji;Data waluty;Kwota;Waluta;Opis transakcji;Original amount;Original currency;Saldo po transakcji
            21.12.2026;2026-12-22;-405,00;PLN;Żabka 123;100;USD;595
        """)
        assertEquals(PKO,x.table.bank)
        val t=x.transactions.single()
        assertEquals(-40500L,t.amount)
        assertEquals("4.05",t.rate)
        assertEquals("food",t.categoryId)
        assertEquals(refDay+1,t.bookingDay)
        val fx=Rates(base())
        repeat(30) {
            assertEquals(-32400L,fx.value(t,"BYN"))
            assertEquals(-40500L,fx.value(t,"PLN"))
            assertNull(fx.value(t,"EUR"))
        }
        assertEquals(32000L,fx.convert(10000,"USD","BYN",refDay))
        assertEquals(33998L,Rates(base().copy(rates=listOf(ExchangeRate("PLN","BYN",refDay,"8.3946",10,"НБРБ")))).convert(40500,"PLN","BYN",refDay))
    }
    @Test fun linkedAccountsAndTransferFee() {
        val s=base()
        val f1=parsed("date;amount;merchant;fee\n2026-12-21;-100;Перевод между своими счетами;1,25")
        val f2=parsed("date;amount;merchant\n2026-12-21;80;Перевод между своими счетами",byn)
        val step=Reconciler.import(s,listOf(f1),pln,refDay).ledger
        val t=Reconciler.import(step,listOf(f2),byn,refDay).ledger
        assertEquals(3,t.transactions.size)
        assertEquals(-125L,t.transactions.single { it.kind==Kind.FEE }.amount)
        assertEquals(1,t.transfers.size)
        assertEquals(step.transactions,Reconciler.undoLast(t).transactions)
    }
    @Test fun csvWindowsAndBrokenDates() {
        val table=StatementFiles.read("Беларусбанк.csv","Дата;Приход;Расход;Описание\n29.02.2024;;12,03;\"Евроопт\nМинск\"\n29.02.2025;100;;ошибка\n02.03.2024;100,01;;Зарплата".toByteArray(Charset.forName("windows-1251")))
        val x=StatementImporter(base()).parse(table,byn)
        assertEquals(BB,table.bank)
        assertEquals(2,x.transactions.size)
        assertEquals(1,x.skipped)
        assertEquals(-1203L,x.transactions.first().amount)
        assertEquals("Евроопт Минск",x.transactions.first().merchant)
        assertEquals("salary",x.transactions.last().categoryId)
    }
    @Test fun polishWindows() {
        val bytes="Data operacji;Kwota;Opis transakcji\n2026-12-21;-2;Żabka Łódź".toByteArray(Charset.forName("windows-1250"))
        assertTrue(decodeText(bytes).contains("Żabka Łódź"))
    }
    @Test fun unknownCurrencyCannotFabricate() {
        val f=parsed("date;amount;currency;merchant\n2026-12-21;-10;CHF;Lidl")
        assertNull(f.transactions.single().amount)
        assertEquals(-1000L,f.transactions.single().originalAmount)
        assertTrue(f.problems.isNotEmpty())
    }
    @Test fun overlapAndIdenticalPurchases() {
        val row="2026-12-20;-10;Biedronka"
        val a=parsed("date;amount;merchant\n$row\n$row")
        val b=parsed("date;amount;merchant\n$row\n$row\n2026-12-21;20;Zwrot")
        val s=Reconciler.import(base(),listOf(a,a,b),pln,refDay)
        assertEquals(3,s.ledger.transactions.size)
        assertEquals(4,s.duplicates)
        assertEquals(2,s.ledger.transactions.count { it.amount == -1000L })
        assertEquals(1,s.ledger.transactions.count { it.kind == Kind.REFUND })
        val repeated=Reconciler.import(s.ledger,listOf(a,b),pln,refDay)
        assertEquals(s.ledger,repeated.ledger)
        assertEquals(0,Reconciler.undoLast(repeated.ledger).transactions.size)
    }
    @Test fun referenceIdPriority() {
        val p=parsed("date;amount;merchant;ID\n2026-12-20;-10;ABC;1\n2026-12-20;-10;ABC;1\n2026-12-20;-10;ABC;2")
        val result=Reconciler.import(base(),listOf(p),pln,refDay)
        assertEquals(2,result.added.size)
        assertEquals(1,result.duplicates)
    }
    @Test fun noticePlusChangedAmount() {
        val n=BankNoticeParser.parse(PKO,"Blokada 100,00 PLN, karta *1234, sklep: Żabka; saldo 900 PLN",
            refDay.date().atTime(12,0),"first")
        assertNotNull(n.event)
        val event=n.event!!
        assertEquals("Żabka",event.merchant)
        assertEquals(90000L,event.balance)
        val s=BankNoticeParser.apply(base(),event).state
        assertEquals(-10000L,s.transactions.single().amount)
        val x=BankNoticeParser.apply(s,event)
        assertEquals(1,x.state.transactions.size)
        val f=parsed("date;amount;merchant\n2026-12-21;-95;Zabka 12")
        val result=Reconciler.import(s,listOf(f),pln,refDay)
        assertEquals(1,result.matched.size)
        assertEquals(-9500L,result.ledger.transactions.single().amount)
        assertFalse(result.ledger.transactions.single().pending)
        assertEquals(s.transactions,Reconciler.undoLast(result.ledger).transactions)
    }
    @Test fun salaryAndAuthFilter() {
        val time=refDay.date().atTime(12,0)
        val n=BankNoticeParser.parse(PKO,"Зачисление 5 000 PLN *1234; Получатель: Зарплата",time,"salary")
        val s=BankNoticeParser.apply(base(),n.event!!).state
        assertEquals(500000L,s.transactions.single().amount)
        assertTrue(s.transactions.single().pending)
        val f=parsed("date;amount;merchant\n2026-12-21;5000;Зарплата")
        val result=Reconciler.import(s,listOf(f),pln,refDay)
        assertEquals(500000L,result.ledger.transactions.single().amount)
        for (msg in listOf("Код подтверждения 123456, оплата 99 BYN","Login code 12345 PLN","Kod BLIK 123456, 50 PLN","Passwort", "OTP: 7777 credit 1 USD"))
            assertNull(BankNoticeParser.parse(PKO,msg,time,"key").event)
        assertFalse(clean("4111 1111 1111 1111").contains("4111"))
    }
    @Test fun categories() {
        val c=Categorizer(base())
        assertEquals("food",c.category("ŻABKA 022 WARSZAWA"))
        assertEquals("food",c.category("Евроопт №123"))
        assertEquals("fuel",c.category("ORLEN 107"))
        assertEquals("car",c.category("Other",mcc="7538"))
        assertEquals("other",c.category("BPQ"))
        val changed=base().copy(transactions=listOf(buy())).categorize(setOf("1"),"gift",true)
        assertEquals("gift",Categorizer(changed).category("ŻABKA 234"))
    }
    @Test fun xmlAndPdfAndSwift() {
        val xml=parsed("<docs><operation id='7'><date>2026-12-20</date><amount>-10.48</amount><merchant>TEST</merchant></operation></docs>")
        assertEquals(-1048L,xml.transactions.single().amount)
        val pdf=PdfStatementParser.parse("pko.pdf","Data operacji\n2026-12-21 11:15 Orlen -120,00 PLN 880,00 PLN")
        val result=StatementImporter(base()).parse(pdf,pln)
        assertEquals(-12000L,result.transactions.single().amount)
        val swift=parsed(":20:EXAMPLE\n:60F:C261220PLN123,45\n:61:2612211221D13,45NTRFNONREF//ABC\n:86:Lidl\n:62F:C261221PLN110,00")
        assertEquals(-1345L,swift.transactions.single().amount)
        assertEquals(11000L,swift.closing)
    }
    @Test fun rejectsBadInputs() {
        listOf("", "not an xlsx", "<transactions>not closed","<!DOCTYPE sample><r/>").forEach {
            assertTrue(runCatching { StatementFiles.read("t.xlsx",it.toByteArray()) }.isFailure)
        }
    }
}
