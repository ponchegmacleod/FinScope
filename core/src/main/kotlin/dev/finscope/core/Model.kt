package dev.finscope.core

import androidx.room.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.*
import java.util.UUID

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
fun uid() = UUID.randomUUID().toString()
fun LocalDate.day() = toEpochDay()
fun Long.date(): LocalDate = LocalDate.ofEpochDay(this)
fun Long.month(): YearMonth = YearMonth.from(date())
fun YearMonth.first() = atDay(1).day()
fun YearMonth.last() = atEndOfMonth().day()
interface TimeProvider { fun today(): LocalDate }
class AppClock(private val clock: Clock = Clock.systemDefaultZone()) : TimeProvider {
    @Volatile var overrideDay: Long? = null
    override fun today(): LocalDate = overrideDay?.date() ?: LocalDate.now(clock)
    fun realToday(): LocalDate = LocalDate.now(clock)
}
val displayCurrencies = listOf("BYN", "PLN", "EUR")
const val PKO = "pko"
const val BB = "belarusbank"
const val CASH = "cash"
enum class Kind { EXPENSE, INCOME, REFUND, TRANSFER, FEE, VOID }
enum class Source { MANUAL, STATEMENT, NOTICE, DEMO, TEST }
enum class Cadence(val months: Int, val title: String) {
    WEEK(0, "Каждую неделю"), MONTH(1, "Ежемесячно"), QUARTER(3, "Раз в квартал"), YEAR(12, "Ежегодно")
}
enum class Level { REQUIRED, PROBABLE, OPTIONAL, INCOME, DISABLED }
enum class Horizon { PAYDAY, MONTH, THIRTY, CUSTOM }
enum class AccountType { CURRENT, SAVING, CASH, CREDIT }

@Serializable @Entity(tableName = "banks")
data class Bank(@PrimaryKey val id: String = uid(), val name: String, val packageId: String = "")

@Serializable
@Entity(tableName = "accounts", indices = [Index("bankId")], foreignKeys = [
    ForeignKey(entity = Bank::class, parentColumns = ["id"], childColumns = ["bankId"])
])
data class Account(
    @PrimaryKey val id: String = uid(), val bankId: String, val name: String,
    val currency: String, val opening: Long = 0, val type: AccountType = AccountType.CURRENT,
    val included: Boolean = true, val creditLimit: Long = 0,
    val openedDay: Long = 0, val color: Long = 0, val openingKnown: Boolean = true
)

@Serializable
@Entity(tableName = "cards", indices = [Index("accountId")], foreignKeys = [
    ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.CASCADE)
])
data class Card(@PrimaryKey val id: String = uid(), val accountId: String, val last4: String, val name: String = "")

@Serializable
@Entity(tableName = "categories", indices = [Index("parentId")])
data class Category(@PrimaryKey val id: String = uid(), val name: String, val color: Long, val icon: String, val parentId: String? = null)

@Serializable
@Entity(tableName = "merchants", indices = [Index("categoryId")])
data class Merchant(@PrimaryKey val id: String = uid(), val pattern: String, val categoryId: String, val title: String = "")

@Serializable
@Entity(tableName = "rules", indices = [Index("categoryId")])
data class CategorizationRule(@PrimaryKey val id: String = uid(), val contains: String, val categoryId: String, val mcc: String = "")

@Serializable
@Entity(tableName = "transactions", indices = [Index("accountId", "day"), Index("day"), Index("categoryId"),
    Index("accountId","day","minute"), Index("accountId", "externalId"), Index("sessionId"), Index("merchant"), Index("noticeId")],
    foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"]),
        ForeignKey(entity = Category::class, parentColumns = ["id"], childColumns = ["categoryId"])])
data class Transaction(
    @PrimaryKey val id: String = uid(), val accountId: String, val day: Long, val minute: Int = -1,
    val merchant: String, val amount: Long?, val currency: String, val categoryId: String,
    val kind: Kind, val source: Source = Source.MANUAL, val pending: Boolean = false,
    val originalAmount: Long? = null, val originalCurrency: String = currency,
    val rate: String? = null, val rateDay: Long? = null, val rateSource: String? = null,
    val approximate: Boolean = false, val description: String = "", val mcc: String = "",
    val cardLast4: String = "", val externalId: String? = null, val noticeId: String? = null,
    val sessionId: String? = null, val balanceAfter: Long? = null,
    val note: String = "", val manualCategory: Boolean = false,
    val relatedId: String? = null, val bookingDay: Long? = null, val confidence: Int = 100
)

@Serializable
@Entity(tableName = "splits", indices = [Index("transactionId"), Index("categoryId")],
    foreignKeys = [ForeignKey(entity = Transaction::class, parentColumns = ["id"], childColumns = ["transactionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Category::class, parentColumns = ["id"], childColumns = ["categoryId"])])
data class TransactionSplit(@PrimaryKey val id: String = uid(), val transactionId: String, val categoryId: String, val amount: Long)

@Serializable
@Entity(tableName = "transfers", indices = [Index(value = ["debitId"], unique = true), Index(value = ["creditId"], unique = true)],
    foreignKeys = [ForeignKey(entity = Transaction::class, parentColumns = ["id"], childColumns = ["debitId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Transaction::class, parentColumns = ["id"], childColumns = ["creditId"], onDelete = ForeignKey.CASCADE)])
data class TransferLink(@PrimaryKey val id: String = uid(), val debitId: String, val creditId: String, val confirmed: Boolean = false, val score: Int = 100)

@Serializable
@Entity(tableName = "exchange_rates", indices = [Index("base", "quote", "day")])
data class ExchangeRate(
    val base: String, val quote: String, val day: Long, val value: String, val nominal: Int = 1,
    val source: String, @PrimaryKey val id: String = "$base/$quote/$day/$source"
)

@Serializable
@Entity(tableName = "recurring", indices = [Index("accountId")])
data class RecurringPayment(
    @PrimaryKey val id: String = uid(), val name: String, val accountId: String, val amount: Long,
    val currency: String, val firstDay: Long, val cadence: Cadence = Cadence.MONTH,
    val level: Level = Level.REQUIRED, val endDay: Long? = null, val key: String = "",
    val confidence: Int = 100, val low: Long = amount, val high: Long = amount, val categoryId: String = "other",
    val reason: String = "Добавлено вручную", val sampleCount: Int = 0
)
@Serializable
@Entity(tableName = "occurrences", indices = [Index("paymentId", "day")])
data class PaymentOccurrence(val paymentId: String, val day: Long, val paid: Boolean = true, val transactionId: String? = null,
    @PrimaryKey val id: String = "$paymentId/$day")

@Serializable @Entity(tableName = "budgets")
data class Budget(@PrimaryKey val id: String = uid(), val categoryId: String, val limit: Long, val currency: String, val warnAt: Int = 80)
@Serializable @Entity(tableName = "goals")
data class SavingsGoal(@PrimaryKey val id: String = uid(), val name: String, val target: Long, val saved: Long, val currency: String, val deadline: Long? = null)

@Serializable @Entity(tableName = "balances", indices = [Index("accountId", "day")],
    foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.CASCADE)])
data class BalanceSnapshot(
    @PrimaryKey val id: String = uid(), val accountId: String, val day: Long, val balance: Long, val minute: Int = 1439,
    val sessionId: String? = null, val transactionId: String? = null, val verified: Boolean = true,
    val includedLocal: String? = null
)

@Serializable @Entity(tableName = "import_sessions")
data class ImportSession(
    @PrimaryKey val id: String = uid(), val accountId: String, val day: Long, val files: String,
    val inserted: Int, val matched: Int, val skipped: Int, val errors: String, val hashes: String,
    val undone: Boolean = false, val time: Long = System.currentTimeMillis()
)
@Serializable @Entity(tableName = "import_templates")
data class ImportTemplate(@PrimaryKey val id: String = uid(), val name: String, val header: String, val mapping: String)
@Serializable @Entity(tableName = "import_undo")
data class ImportUndo(@PrimaryKey val sessionId: String, val data: String)

@Serializable @Entity(tableName = "notice_rules")
data class NoticeRule(@PrimaryKey val id: String = uid(), val bankId: String, val marker: String, val income: Boolean,
    val merchant: String = "", val currency: String = "", val ignore: Boolean = false)
@Serializable @Entity(tableName = "forecasts")
data class Forecast(@PrimaryKey val id: String = uid(), val day: Long, val endDay: Long,
    val currency: String, val projectedBalance: Long, val obligations: Long, val predictedSpend: Long, val actualBalance: Long? = null)

@Serializable @Entity(tableName = "settings")
data class UserSettings(
    @PrimaryKey val id: String = "main", val currency: String = "PLN", val horizon: Horizon = Horizon.MONTH,
    val payday: Int = 10, val customEnd: Long? = null, val reserve: Long = 0,
    val planCurrency: String = "PLN", val dailyEssentials: Long? = null, val hideAmounts: Boolean = false,
    val theme: String = "dark", val alerts: String = "", val reminderDays: Int = 3,
    val showLockAmounts: Boolean = false, val rateUpdated: Long? = null,
    val lockSeconds: Int = 60, val blockScreenshots: Boolean = false,
    val frozenDay: Long? = null, val missingRates: Boolean = false, val offline: Boolean = false,
    val virtualDay: Long? = null, val lastNoticeReport: Long? = null, val labSeed: Long = 7241
)

@Serializable
data class Ledger(
    val version: Int = 1, val banks: List<Bank> = standardBanks(), val accounts: List<Account> = emptyList(),
    val cards: List<Card> = emptyList(), val transactions: List<Transaction> = emptyList(),
    val categories: List<Category> = standardCategories(), val merchants: List<Merchant> = standardMerchants(),
    val rules: List<CategorizationRule> = emptyList(), val splits: List<TransactionSplit> = emptyList(),
    val rates: List<ExchangeRate> = emptyList(), val transfers: List<TransferLink> = emptyList(),
    val recurring: List<RecurringPayment> = emptyList(), val occurrences: List<PaymentOccurrence> = emptyList(),
    val budgets: List<Budget> = emptyList(), val goals: List<SavingsGoal> = emptyList(),
    val balances: List<BalanceSnapshot> = emptyList(), val sessions: List<ImportSession> = emptyList(),
    val templates: List<ImportTemplate> = emptyList(), val undo: ImportUndo? = null,
    val noticeRules: List<NoticeRule> = emptyList(), val forecasts: List<Forecast> = emptyList(),
    val settings: UserSettings = UserSettings()
) {
    fun account(id: String) = accounts.firstOrNull { it.id == id }
    fun bank(id: String) = banks.firstOrNull { it.id == id }
    fun category(id: String) = categories.firstOrNull { it.id == id } ?: defaultCategory
    fun currency() = settings.currency
    fun linkedIds(): Set<String> = transfers.flatMapTo(hashSetOf()) { listOf(it.debitId, it.creditId) }
    fun ordered() = copy(transactions = transactions.sortedWith(transactionOrder))
}
val transactionOrder = compareByDescending<Transaction> { it.day }.thenByDescending { it.minute }.thenBy { it.id }
fun <T> List<T>.put(item: T, key: (T) -> String): List<T> {
    val id = key(item)
    return if (none { key(it) == id }) this + item else map { if (key(it) == id) item else it }
}
fun <T> List<T>.merge(items: Collection<T>, key: (T) -> String): List<T> {
    if (items.isEmpty()) return this
    val newer = items.associateByTo(linkedMapOf(), key)
    return map { newer.remove(key(it)) ?: it } + newer.values
}
fun standardBanks() = listOf(Bank(PKO, "PKO Bank Polski"), Bank(BB, "Беларусбанк"), Bank(CASH, "Наличные"))
interface ReadOnlyBankConnector {
    val bankId: String
    suspend fun listAccounts(): List<Account>
    suspend fun statement(account: String, start: LocalDate, end: LocalDate): ByteArray
}
