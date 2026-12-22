package dev.finscope

import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.finscope.core.*
import dev.finscope.data.*
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

@HiltViewModel
class FinanceVm @Inject constructor(
    @ApplicationContext val context: Context,val repo: Journal,val vault: Vault,val docs: Documents
): ViewModel() {
    val books=repo.books
    val current get()=repo.current
    val device=vault.settings.stateIn(viewModelScope,SharingStarted.Eagerly,null)
    val busy=MutableStateFlow<String?>(null)
    val fatal=MutableStateFlow(false)
    val locked=MutableStateFlow(true)
    val incoming=MutableStateFlow<List<Uri>>(emptyList())
    val draft=MutableStateFlow<Batch?>(null)
    val report=MutableStateFlow<BatchResult?>(null)
    private val events=Channel<String>(Channel.BUFFERED)
    val messages=events.receiveAsFlow()
    val updates=AppUpdates(context,viewModelScope)
    private var stopped: Long?=null
    private var idleJob: Job?=null

    init {
        viewModelScope.launch {
            try {
                val config=vault.initial()
                locked.value=config.pin
                if (!config.pin) load()
            } catch (e:Exception) { diagnose(e);fatal.value=true }
        }
    }
    private fun diagnose(e: Exception) {
        if (BuildConfig.DEBUG) {
            val type=e.javaClass.simpleName
            val frames=e.stackTrace.take(9).joinToString(" ") { it.className+"."+it.methodName+"@"+it.lineNumber }
            android.util.Log.w("FinScopeCheck","$type $frames")
        }
    }
    fun notify(message: String) { events.trySend(message) }
    fun load() {
        fatal.value=false
        viewModelScope.launch {
            try {
                val book=repo.open()
                if (book.data.settings.alerts.isNotEmpty() || !Edition.lab && book.data.accounts.isNotEmpty())
                    AlertWork.schedule(context)
                if (shouldFetch(book) && book.data.settings.rateUpdated!=repo.realDay) refresh(false,true)
            } catch (e: CancellationException) { throw e }
            catch (e:Exception) { diagnose(e);fatal.value=true }
        }
    }
    private fun shouldFetch(b: Book)=!Edition.lab && !b.demo && b.data.accounts.isNotEmpty() && device.value?.autoRates==true
    fun unlock() {
        locked.value=false
        stopped=null
        load()
    }
    fun pause() {
        stopped=android.os.SystemClock.elapsedRealtime()
        val device=device.value ?: return
        if (!device.pin) return
        idleJob?.cancel()
        if (device.delay<=0) locked.value=true else idleJob=viewModelScope.launch {
            delay(device.delay*1000L)
            if (stopped!=null) locked.value=true
        }
    }
    fun resume() {
        idleJob?.cancel()
        val config=device.value
        val time=stopped
        stopped=null
        if (config?.pin==true && time!=null && android.os.SystemClock.elapsedRealtime()-time>=config.delay*1000L)
            locked.value=true
        if (!locked.value && books.value!=null) viewModelScope.launch { repo.open() }
    }
    fun attempt(pin: String) = action("Проверяем PIN") {
        ensure(vault.verify(pin.toCharArray()),"Неверный PIN или временная блокировка")
        withContext(Dispatchers.Main) { unlock() }
    }
    fun action(label: String="Сохраняем",done: ()->Unit={},block: suspend FinanceVm.()->Unit): Job =
        viewModelScope.launch {
            if(!busy.compareAndSet(null,label)) return@launch
            var success=false
            try {
                withContext(Dispatchers.IO) { block(this@FinanceVm) }
                success=true
            } catch (e: CancellationException) { throw e }
            catch (e: UserMessage) { notify(e.label) }
            catch (e: IOException) { diagnose(e); notify("Не удалось прочитать или записать файл. Проверьте доступ и свободное место") }
            catch (e: Exception) { diagnose(e); notify("Не удалось завершить действие. Проверьте данные и повторите") }
            finally { busy.value=null }
            if(success) done()
        }
    fun edit(done: ()->Unit={},checkpoint: Boolean=true,label: String="Сохраняем",change: (Book)->Ledger)=action(label,done) {
        val result=repo.change(checkpoint,operation=change)
        if(result.data.settings.alerts.isNotEmpty()) { AlertWork.schedule(context); AlertWork.soon(context) }
        if (shouldFetch(result) && result.data.settings.rateUpdated==null) refresh(true,true)
    }
    fun setting(action: (UserSettings)->UserSettings)=edit(checkpoint=false) { it.data.copy(settings=action(it.data.settings)) }
    fun chooseCurrency(code: String) {
        if (code !in displayCurrencies) return
        viewModelScope.launch {
            try {
                val b=repo.settings { it.copy(currency=code) }
                if (shouldFetch(b) && b.analysis.portfolio.missing>0 && b.data.settings.rateUpdated==null) refresh(true,true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notify("Не удалось переключить валюту") }
        }
    }
    fun refresh(full: Boolean=true,silent: Boolean=false,restore: Boolean=false) {
        viewModelScope.launch {
            try {
                val message=repo.refreshRates(full,restore)
                if (!silent) notify(message)
            } catch(e: CancellationException) { throw e }
            catch (e: Exception) { if (!silent) notify((e as? UserMessage)?.label ?: "Не удалось обновить курсы") }
        }
    }
    fun switch(demo: Boolean)=action("Открываем данные") {
        draft.value=null
        report.value=null
        repo.switch(demo)
    }
    fun erase()=action("Удаляем локальные данные") {
        draft.value=null
        report.value=null
        incoming.value=emptyList()
        context.getSystemService(NotificationManager::class.java).cancelAll()
        repo.eraseAll()
        locked.value=false
        fatal.value=false
        notify("Локальные данные удалены")
    }
    fun preview(uris: List<Uri>)=action("Читаем выписки") {
        report.value=null
        draft.value=docs.read(uris,current)
    }
    fun reparse(index: Int,account: String?,mapping: Map<Field,Int>?=null,sep: Char?=null,reopen: Boolean=false)=
        action("Проверяем колонки") {
            val original=draft.value ?: return@action
            val row=original.files[index]
            val reParsed=docs.parse(current,row.input,account,mapping,sep,if (reopen) null else row.parsed?.table)
            draft.value=original.copy(files=original.files.toMutableList().apply { set(index,reParsed) })
        }
    fun importFiles()=action("Сверяем операции и остатки") {
        val batch=draft.value ?: return@action
        val inputs=batch.files.filter { it.selected && it.parsed!=null }
        ensure(inputs.isNotEmpty(),"Выберите хотя бы одну выписку")
        var summary: BatchResult?=null
        val after=repo.change(expected=batch.dataset) { b ->
            val pairs=inputs.map { row ->
                val account=b.data.account(row.account.orEmpty()) ?: throw UserMessage("Укажите счёт для каждой выписки")
                val parsed=row.parsed!!
                ensure(parsed.transactions.isNotEmpty() && parsed.transactions.all { it.currency==account.currency && it.accountId==account.id },
                    "Проверьте выбранный счёт и сопоставление колонок")
                account to parsed
            }
            val r=Reconciler.batch(b.data,pairs,b.today)
            summary=r
            r.ledger
        }
        report.value=summary
        draft.value=null
        if (shouldFetch(after)) { AlertWork.schedule(context); refresh(true,true) }
        if (after.data.settings.alerts.isNotEmpty()) AlertWork.soon(context)
    }
}
