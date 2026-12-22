@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
package dev.finscope.core

import java.io.*
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlin.math.abs

const val ARCHIVE_LIMIT=64*1024*1024
fun InputStream.bounded(maximum: Int=MAX_FILE_SIZE): ByteArray {
    val dst=ByteArrayOutputStream()
    val block=ByteArray(32*1024)
    while(true) {
        val n=read(block)
        if(n<0) break
        require(dst.size()+n<=maximum) { "Файл больше ${maximum/(1024*1024)} МБ" }
        dst.write(block,0,n)
    }
    return dst.toByteArray()
}
private class Limited(input: InputStream,private var remaining: Long=256L shl 20): FilterInputStream(input) {
    override fun read(): Int {
        require(remaining>0)
        return super.read().also { if(it>=0) remaining-- }
    }
    override fun read(b: ByteArray,off: Int,len: Int): Int {
        require(remaining>0)
        return super.read(b,off,minOf(len,remaining.toInt())).also { if (it>=0) remaining-=it }
    }
}
fun Ledger.validate(): Ledger {
    require(version==1 && settings.id=="main" && settings.currency in displayCurrencies && isCurrency(settings.planCurrency))
    require(settings.payday in 1..31 && settings.reminderDays in setOf(1,3,7) && settings.lockSeconds in 0..86400)
    require(settings.reserve in 0..90_000_000_000_000L && (settings.dailyEssentials ?: 0) in 0..900_000_000_000L)
    fun validDay(d: Long?) = d==null || d in -25567L..84371L
    fun validAmount(v: Long?) = v==null || v in -90_000_000_000_000L..90_000_000_000_000L
    val pricePattern=Regex("""\d{1,15}([.]\d{1,32})?""")
    val lastFour=Regex("[0-9]{4}")
    fun validPrice(v: String?) = v==null || v.matches(pricePattern) && v.toBigDecimal().signum()>0
    fun <T> List<T>.keys(by: (T)->String): Set<String> = mapTo(hashSetOf(),by).also { ids ->
        require(ids.size==size && ids.all { it.isNotBlank() && it.length<500 })
    }
    require(validDay(settings.virtualDay) && validDay(settings.customEnd) && validDay(settings.frozenDay))
    val b=banks.keys(Bank::id)
    val a=accounts.keys(Account::id)
    val cats=categories.keys(Category::id)
    require(cats.containsAll(standardCategories().map { it.id }))
    val accountCodes=accounts.associate { it.id to it.currency }
    val cc=hashMapOf<String,Boolean>()
    fun currency(code: String)=cc.getOrPut(code) { isCurrency(code) }
    require(accounts.all { it.bankId in b && currency(it.currency) && validAmount(it.opening) && validDay(it.openedDay) })
    require(cards.all { it.accountId in a && it.last4.matches(lastFour) })
    cards.keys(Card::id)
    require(categories.all { it.parentId==null || it.parentId in cats && it.parentId!=it.id })
    require(merchants.all { it.categoryId in cats } && rules.all { it.categoryId in cats })
    require(rates.all { currency(it.base) && currency(it.quote) && validPrice(it.value) && it.nominal>0 && validDay(it.day) })
    require(transactions.size<=1_000_000)
    val tx=transactions.keys(Transaction::id)
    require(transactions.all {
        it.accountId in a && it.currency==accountCodes[it.accountId] && it.categoryId in cats && currency(it.originalCurrency) &&
            (it.cardLast4.isEmpty() || it.cardLast4.matches(lastFour)) &&
            it.merchant.length<=2048 && it.note.length<=8192 && it.description.length<=8192 && it.minute in -1..1439 &&
            validDay(it.day) && validDay(it.rateDay) && validDay(it.bookingDay) && validPrice(it.rate) &&
            validAmount(it.amount) && validAmount(it.originalAmount) && (it.amount!=null || it.originalAmount!=null)
    })
    require(transfers.all { it.debitId in tx && it.creditId in tx } && linkedIds().size==transfers.size*2)
    require(splits.all { it.transactionId in tx && it.categoryId in cats && it.amount>0 && validAmount(it.amount) })
    val divided=splits.groupBy { it.transactionId }
    for (t in transactions) divided[t.id]?.let { require(it.sumOf { p -> p.amount }==abs(t.amount ?: 0L)) }
    require(balances.all {
        it.accountId in a && validDay(it.day) && validAmount(it.balance) && it.minute in -1..1439 &&
            (it.includedLocal==null || it.includedLocal.length<=400_000 &&
                json.decodeFromString<Set<String>>(it.includedLocal).all { id -> id.isNotBlank() && id.length<500 })
    })
    require(recurring.all { it.accountId in a && it.categoryId in cats && validAmount(it.amount) && it.amount>0 &&
        currency(it.currency) && validDay(it.firstDay) && validDay(it.endDay) })
    require(budgets.all { it.categoryId in cats && it.limit>0 && validAmount(it.limit) && currency(it.currency) })
    require(goals.all { validAmount(it.target) && validAmount(it.saved) && currency(it.currency) && validDay(it.deadline) })
    require(sessions.all { validDay(it.day) } && forecasts.all { validDay(it.day) && validDay(it.endDay) && currency(it.currency) })
    require(occurrences.all { validDay(it.day) })
    return this
}
fun Ledger.packed(): ByteArray {
    val buffer=ByteArrayOutputStream()
    GZIPOutputStream(buffer).use { json.encodeToStream(this,it) }
    return buffer.toByteArray()
}
fun unpack(input: InputStream): Ledger = Limited(GZIPInputStream(input)).use { json.decodeFromStream<Ledger>(it).validate() }

object SecureArchive {
    private val marker="FINSCOPE\u0001".toByteArray()
    private val rng=SecureRandom()
    private const val SALT=16
    private const val IV=12
    fun derive(pass: CharArray,salt: ByteArray,iterations: Int=600000): ByteArray {
        val spec=PBEKeySpec(pass,salt,iterations,256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }
    private fun crypt(mode: Int,pass: CharArray,header: ByteArray,payload: ByteArray): ByteArray {
        val salt=header.copyOfRange(marker.size,marker.size+SALT)
        val key=derive(pass,salt)
        return try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,header,marker.size+SALT,IV))
            cipher.updateAAD(header)
            cipher.doFinal(payload)
        } finally { key.fill(0) }
    }
    fun seal(ledger: Ledger,pass: CharArray): ByteArray {
        require(pass.size in 10..512) { "Пароль копии должен содержать от 10 до 512 символов" }
        val header=marker+ByteArray(SALT+IV).also(rng::nextBytes)
        val plain=ledger.packed()
        return try {
            val result=header+crypt(Cipher.ENCRYPT_MODE,pass,header,plain)
            require(result.size<=ARCHIVE_LIMIT) { "Сжатая копия больше 64 МБ" }
            result
        } finally { plain.fill(0) }
    }
    fun open(bytes: ByteArray,pass: CharArray): Ledger {
        val offset=marker.size+SALT+IV
        require(bytes.size in offset+16..ARCHIVE_LIMIT && bytes.copyOfRange(0,marker.size).contentEquals(marker))
        val data=crypt(Cipher.DECRYPT_MODE,pass,bytes.copyOfRange(0,offset),bytes.copyOfRange(offset,bytes.size))
        return try { unpack(data.inputStream()) } finally { data.fill(0) }
    }
}
fun Ledger.writeCsv(out: OutputStream) {
    val accounts=accounts.associateBy { it.id }
    val banks=banks.associateBy { it.id }
    val cats=categories.associateBy { it.id }
    val internal=linkedIds()
    val writer=out.bufferedWriter()
    fun line(vararg values: Any?) {
        writer.write(values.joinToString(";") {
            val s=it?.toString().orEmpty().replace("\"","\"\"")
            val escaped=if (s.trimStart().firstOrNull() in listOf('=','+','-','@') && s.toBigDecimalOrNull()==null &&
                s.replace(',','.').toBigDecimalOrNull()==null) "'$s" else s
            "\"$escaped\""
        }+"\r\n")
    }
    writer.write("\uFEFF")
    line("Дата","Время","Банк","Счёт","Магазин","Сумма по счёту","Валюта счёта","Сумма покупки","Валюта покупки","Категория",
        "Вид операции","Курс банка","Дата курса","Источник","MCC","Карта","Статус","Описание","Заметка")
    for (t in transactions) {
        val a=accounts.getValue(t.accountId)
        val kind=if (t.id in internal) Kind.TRANSFER else t.kind
        line(t.day.date(),t.minute.takeIf { it>=0 }?.let { java.time.LocalTime.of(it/60,it%60) },banks[a.bankId]?.name,a.name,t.merchant,
            t.amount?.decimal(t.currency),t.currency,t.originalAmount?.decimal(t.originalCurrency),t.originalCurrency,cats[t.categoryId]?.name,
            kind.title,t.rate,t.rateDay?.date(),t.rateSource,t.mcc,t.cardLast4,when {
                t.pending -> "Ожидает подтверждения выпиской"; t.approximate -> "Оценка"; else -> "Учтено"
            },t.description,t.note)
    }
    writer.flush()
}
val Kind.title get()=when(this) {
    Kind.INCOME -> "Доход"; Kind.EXPENSE -> "Расход"; Kind.FEE -> "Комиссия"
    Kind.REFUND -> "Возврат"; Kind.TRANSFER -> "Перевод"; Kind.VOID -> "Отмена"
}
