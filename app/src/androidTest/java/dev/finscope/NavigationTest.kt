package dev.finscope

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.finscope.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Only for a disposable emulator with synthetic data. Does not grant Android permissions. */
@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    private val app get()=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as FinScopeApp
    private fun until(m: SemanticsMatcher) {
        compose.waitUntil(150_000L) { compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun press(label: String,scroll: Boolean=false) {
        val matcher=hasText(label) and hasClickAction()
        until(matcher)
        val node=compose.onAllNodes(matcher).onFirst()
        if(scroll) node.performScrollTo()
        node.performClick()
    }
    private fun back() {
        until(hasContentDescription("Назад") and hasClickAction())
        compose.onAllNodes(hasContentDescription("Назад") and hasClickAction()).onFirst().performClick()
    }
    private fun selectCurrency(code: String) {
        press(code)
        until(hasText(code) and isSelected())
        compose.waitUntil(120_000L) { app.journal.current.code==code }
        assertEquals(code,app.journal.current.analysis.code)
    }
    private fun ready() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("synthetic")=="true")
        until(hasText("Общий баланс"))
        val b=app.journal.current
        assumeTrue(b.demo || b.data.transactions.isEmpty() || Edition.lab &&
            b.data.transactions.all { it.source==Source.TEST || it.source==Source.DEMO })
    }

    @Test fun sevenCurrencySwitchesAndPersistence() {
        ready()
        val starting=app.journal.current
        val initial=starting.code
        val txs=starting.data.transactions
        val codes=buildList { repeat(4) { addAll(displayCurrencies) } }.drop(displayCurrencies.indexOf(initial)+1)
        var i=0
        fun next() { selectCurrency(codes[i++]) }
        next()
        for(name in listOf("Операции","Аналитика","Прогноз")) {
            press(name)
            until(hasText("Валюта итогов"))
            until(hasText(codes[i-1]) and isSelected())
            next()
        }
        press("Ещё")
        until(hasText("Банки и счета"))
        if(!Edition.lab) compose.onAllNodes(hasText("Лаборатория")).assertCountEquals(0)
        for(name in listOf("Бюджеты","Регулярные платежи","Финансовый отчёт")) {
            press(name,true)
            until(hasText("Валюта итогов"))
            until(hasText(codes[i-1]) and isSelected())
            next()
            back()
            until(hasText("Банки и счета"))
        }
        press("Главная")
        until(hasText(codes[i-1]) and isSelected())
        compose.activityRule.scenario.recreate()
        until(hasText("Общий баланс"))
        until(hasText(codes[i-1]) and isSelected())
        assertEquals(txs,app.journal.current.data.transactions)
        selectCurrency(initial)
        assertEquals(starting.overview,app.journal.current.overview)
    }

    @Test fun sharedStatementsAndUndo() {
        assumeTrue(!Edition.lab)
        ready()
        val journal=app.journal
        if(journal.current.demo) {
            press("Выйти")
            compose.waitUntil(120_000L) { !journal.current.demo }
            until(hasText("Общий баланс"))
        }
        val initial=journal.current.data
        assumeTrue(!journal.current.demo && initial.accounts.isEmpty() && initial.transactions.isEmpty() &&
            initial.sessions.isEmpty() && initial.balances.isEmpty())
        val resolver=app.contentResolver
        val uris=arrayListOf<Uri>()
        val auto=runBlocking { journal.vault.initial().autoRates }
        val bb=Account(bankId=BB,name="QA BYN",currency="BYN")
        val pk=Account(bankId=PKO,name="QA PLN",currency="PLN")
        val now=journal.current.today
        val rate=ExchangeRate("PLN","BYN",0,"0.80",source="Вручную")
        val assets=InstrumentationRegistry.getInstrumentation().context.assets
        fun stagedFile(name: String,type: String) {
            val values=ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME,"FinScope-QA-$name")
                put(MediaStore.MediaColumns.MIME_TYPE,type)
                put(MediaStore.MediaColumns.IS_PENDING,1)
            }
            val uri=requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
            uris.add(uri)
            assets.open(name).use { input -> requireNotNull(resolver.openOutputStream(uri)).use(input::copyTo) }
        }
        try {
            runBlocking {
                journal.vault.rates(false)
                journal.replace(initial.copy(accounts=listOf(bb,pk),rates=listOf(rate)),false)
            }
            stagedFile("TEST-layout-Belarusbank.pdf","application/pdf")
            stagedFile("TEST-PKO-Bank-PLN.csv","text/csv")
            val csvCount=assets.open("TEST-PKO-Bank-PLN.csv").bufferedReader().useLines { rows ->
                rows.count { it.isNotBlank() }-1
            }
            val expected=csvCount+5
            compose.activityRule.scenario.onActivity { activity ->
                val request=Intent(activity,MainActivity::class.java).apply {
                    action=Intent.ACTION_SEND_MULTIPLE
                    type="*/*"
                    clipData=ClipData.newUri(resolver,"QA",uris[0]).apply { addItem(ClipData.Item(uris[1])) }
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris)
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(request)
            }
            until(hasText("Предпросмотр"))
            assertTrue(journal.current.data.transactions.isEmpty())
            press("Импортировать · $expected",true)
            until(hasText("Импорт завершён"))
            val saved=journal.current.data
            assertEquals(expected,saved.transactions.size)
            assertEquals(setOf(bb.id,pk.id),saved.sessions.map { it.accountId }.toSet())
            assertEquals(5,saved.transactions.count { it.accountId==bb.id })
            assertEquals(csvCount,saved.transactions.count { it.accountId==pk.id })
            assertTrue(saved.sessions.all { it.errors.isBlank() })
            if(now>=java.time.LocalDate.of(2026,12,21).day()) {
                assertEquals(59540L,journal.current.analysis.portfolio.accounts.single { it.account.id==bb.id }.balance)
            }
            press("История и отмена импорта",true)
            press("Отменить последний импорт")
            press("Отменить импорт")
            compose.waitUntil(120_000L) { journal.current.data.undo==null }
            val after=journal.current.data
            assertTrue(after.transactions.isEmpty() && after.balances.isEmpty())
            assertEquals(2,after.sessions.count { it.undone })
            assertEquals(setOf(bb.id,pk.id),after.accounts.map { it.id }.toSet())
        } finally {
            uris.forEach { resolver.delete(it,null,null) }
            runBlocking {
                journal.replace(initial,false)
                journal.vault.rates(auto)
            }
        }
    }

    @Test fun allToolsOpen() {
        assumeTrue(Edition.lab)
        ready()
        until(hasContentDescription("Лаборатория"))
        compose.onAllNodes(hasContentDescription("Лаборатория")).onFirst().performClick()
        val titles=listOf("15 сценариев" to "Сценарии","Генератор истории" to "Генератор",
            "Быстрые действия" to "Быстрые действия","Машина времени" to "Машина времени",
            "Банковские уведомления" to "Симулятор уведомлений","Симулятор выписок" to "Симулятор выписок",
            "Курсы валют" to "Курсы валют","Инспектор аналитики" to "Инспектор","Тестовая база" to "Тестовая база")
        for((label,title) in titles) {
            until(hasText("15 сценариев"))
            press(label,true)
            until(hasText(title) and hasClickAction().not())
            back()
            until(hasText("15 сценариев"))
        }
        back()
        until(hasText("Общий баланс"))
    }
}
