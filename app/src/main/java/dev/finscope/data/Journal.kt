package dev.finscope.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.finscope.Edition
import dev.finscope.core.*
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Overview(val currency: String,val count: Int,val balance: Long,val income: Long,val spent: Long,
    val daily: Long,val required: Long,val series: Int)

class Book(val data: Ledger,val today: Long,val dataset: String,val previous: Overview?=null) {
    val analysis=AnalyticsEngine(data,today)
    val forecast=ForecastEngine(analysis)
    val plan=forecast.budget
    val code=data.settings.currency
    val demo=dataset=="demo"
    val hidden=data.settings.hideAmounts
    val overview=Overview(code,data.transactions.size,analysis.portfolio.total,analysis.month.income,
        analysis.month.spent,plan.daily,forecast.nextRequired+forecast.nextProbable,forecast.active.size)
    fun money(amount: Long?,code: String=this.code,compact: Boolean=true)=amountText(amount,code,hidden,compact)
    fun asOf(amount: Long?,from: String,day: Long=today)=analysis.rates.convert(amount,from,code,day)
    fun tx(id: String?)=analysis.byId[id] ?: data.transactions.firstOrNull { it.id==id }
}

class UserMessage(val label: String): Exception()
fun ensure(value: Boolean,explanation: String) { if (!value) throw UserMessage(explanation) }

@Singleton class Journal @Inject constructor(
    @ApplicationContext private val context: Context,
    val vault: Vault, private val network: RateDownloader
) {
    private val clock=AppClock()
    private val changes=Mutex()
    private val remote=Mutex()
    private val book=MutableStateFlow<Book?>(null)
    val books=book.asStateFlow()
    val current get()=checkNotNull(book.value)
    private var db: FinanceDatabase?=null
    private var revision=0L
    val syncing=MutableStateFlow(false)
    val realDay get()=clock.realToday().day()
    private fun demo(): Ledger {
        val l=context.assets.open("demo.packed").use(::unpack)
        val day=l.settings.rateUpdated ?: l.transactions.maxOf { it.day }
        val offset=realDay-day
        return l.copy(
            accounts=l.accounts.map { it.copy(openedDay=it.openedDay+offset) },
            transactions=l.transactions.map { it.copy(day=it.day+offset,rateDay=it.rateDay?.plus(offset)) },
            recurring=l.recurring.map { it.copy(firstDay=it.firstDay+offset) },
            goals=l.goals.map { it.copy(deadline=it.deadline?.plus(offset)) },
            rates=l.rates.map { ExchangeRate(it.base,it.quote,it.day+offset,it.value,it.nominal,it.source) },
            settings=l.settings.copy(rateUpdated=realDay,payday=l.transactions.firstOrNull { it.categoryId=="salary" }
                ?.let { (it.day+offset).date().dayOfMonth } ?: 10))
    }

    private fun dayOf(data: Ledger): Long {
        clock.overrideDay=if (Edition.lab) data.settings.virtualDay else null
        return clock.today().day()
    }

    private suspend fun select(name: String,clean: Boolean=false): Book {
        require(name=="personal" || name=="demo")
        val key=vault.databaseKey(name)
        val opened=try { FinanceDatabase.open(context,name,key) } finally { key.fill(0) }
        try {
            val existing=opened.read()
            val data=existing ?: when {
                clean -> Ledger()
                name=="demo" -> demo()
                else -> Edition.initial(realDay)
            }
            val ready=Book(data,dayOf(data),name)
            if (existing==null) opened.applyChanges(null,data)
            vault.choose(name)
            db?.close()
            db=opened
            revision++
            book.value=ready
            return ready
        } catch(e: Throwable) {
            opened.close()
            throw e
        }
    }
    suspend fun open(): Book = withContext(Dispatchers.IO) {
        changes.withLock {
            val prev=book.value ?: return@withLock select(vault.initial().dataset)
            val date=dayOf(prev.data)
            if (prev.today==date) prev else Book(prev.data,date,prev.dataset,prev.overview).also { book.value=it }
        }
    }
    suspend fun switch(demo: Boolean) = withContext(Dispatchers.IO) {
        changes.withLock {
            val target=if(demo) "demo" else "personal"
            if (book.value?.dataset!=target) select(target)
        }
    }
    suspend fun eraseAll() = withContext(Dispatchers.IO) {
        changes.withLock {
            db?.close()
            db=null
            book.value=null
            for (name in listOf("personal","demo")) context.deleteDatabase("$name.db")
            vault.wipe()
            select("personal",true)
        }
    }
    private fun apply(before: Book,data: Ledger,checkpoint: Boolean,refresh: Boolean=false): Book {
        if (data===before.data && !refresh) return before
        val next=Book(data,dayOf(data),before.dataset,before.overview)
        if (checkpoint && Edition.lab && !before.demo) Edition.remember(vault,before.data)
        if (before.data!==data) checkNotNull(db).applyChanges(before.data,data)
        book.value=next
        return next
    }
    suspend fun change(checkpoint: Boolean=true,refresh: Boolean=false,expected: String?=null,
                       operation: (Book)->Ledger): Book = withContext(Dispatchers.IO) {
        changes.withLock {
            val before=current
            ensure(expected==null || expected==before.dataset,"Набор данных изменился")
            apply(before,operation(before),checkpoint,refresh)
        }
    }
    suspend fun settings(checkpoint: Boolean=false,action: (UserSettings)->UserSettings)=
        change(checkpoint) { it.data.copy(settings=action(it.data.settings)) }

    suspend fun replace(data: Ledger,checkpoint: Boolean=true) = withContext(Dispatchers.IO) {
        changes.withLock {
            data.validate()
            val target=current
            if (!Edition.lab && !target.demo) {
                ensure(data.transactions.none { it.source==Source.TEST || it.source==Source.DEMO } &&
                    data.rates.none { it.source=="Тест" || it.source=="LAB" },"Учебная копия доступна в деморежиме")
            }
            val clean=if (Edition.lab) data else data.copy(settings=data.settings.copy(offline=false,
                missingRates=false,frozenDay=null,virtualDay=null))
            val ready=apply(target,clean.ordered(),checkpoint,true)
            revision++
            ready
        }
    }
    suspend fun handleNotice(packageName: String,time: Long,key: String,content: String) = withContext(Dispatchers.IO) {
        val bankId=knownBankApps[packageName] ?: return@withContext
        val config=vault.initial()
        if (packageName !in config.packages || config.dataset!="personal") return@withContext
        val ready=open()
        if (ready.demo) return@withContext
        val local=LocalDateTime.ofInstant(Instant.ofEpochMilli(time),ZoneId.systemDefault())
        val received=if (Edition.lab && ready.data.settings.virtualDay!=null) ready.today.date().atTime(local.toLocalTime()) else local
        val event=BankNoticeParser.parse(bankId,content,received,key,ready.data.noticeRules).event ?: return@withContext
        change(false,expected=ready.dataset) { BankNoticeParser.apply(it.data,event).state }
    }
    suspend fun refreshRates(full: Boolean=true,restore: Boolean=false): String = withContext(Dispatchers.IO) {
        if (!remote.tryLock()) return@withContext "Курсы уже обновляются"
        syncing.value=true
        try {
            val initial=changes.withLock { current to revision }
            val (b,token)=initial
            val l=b.data
            ensure(!l.settings.offline || restore,"Включён режим без интернета")
            val day=realDay
            val start=if (full) l.transactions.minOfOrNull { it.day }?.month()?.first() ?: day-30 else day-7
            val result=network.download(l.usedCurrencies(),minOf(day,start),day,extended=full)
            ensure(result.rows.isNotEmpty(),"Не удалось скачать курсы. Сохранённые значения доступны офлайн")
            changes.withLock {
                val now=current
                ensure(token==revision && now.dataset==b.dataset,"Набор данных изменился. Обновите курсы ещё раз")
                val active=now.data
                val rates=if (restore) active.rates.filter { it.source in setOf("НБРБ","NBP","ЕЦБ") } else active.rates
                val prefs=if (restore) active.settings.copy(missingRates=false,frozenDay=null,offline=false) else active.settings
                apply(now,active.copy(rates=rates.merge(result.rows,ExchangeRate::id),settings=prefs.copy(rateUpdated=day)),restore)
            }
            val sources=result.received.joinToString()
            if(result.failed.isEmpty()) "Курсы обновлены · $sources"
            else "Получены курсы · $sources. Неполные данные · ${result.failed.joinToString()}"
        } finally { syncing.value=false; remote.unlock() }
    }
}
