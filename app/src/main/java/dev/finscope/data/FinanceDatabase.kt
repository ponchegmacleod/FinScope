package dev.finscope.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.finscope.core.*
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

// Bound individual CursorWindow rows even for a very large batch undo.
@Entity(tableName="import_undo")
data class UndoPart(@PrimaryKey val part: Int, val sessionId: String, val data: String)

@Dao
interface JournalDao {
    @Query("SELECT * FROM banks ORDER BY rowid") fun banks(): List<Bank>
    @Upsert fun saveBank(items: List<Bank>)
    @Query("DELETE FROM banks WHERE id IN (:ids)") fun deleteBank(ids: List<String>)

    @Query("SELECT * FROM categories ORDER BY rowid") fun categories(): List<Category>
    @Upsert fun saveCategory(items: List<Category>)
    @Query("DELETE FROM categories WHERE id IN (:ids)") fun deleteCategory(ids: List<String>)

    @Query("SELECT * FROM accounts ORDER BY rowid") fun accounts(): List<Account>
    @Upsert fun saveAccount(items: List<Account>)
    @Query("DELETE FROM accounts WHERE id IN (:ids)") fun deleteAccount(ids: List<String>)

    @Query("SELECT * FROM cards ORDER BY rowid") fun cards(): List<Card>
    @Upsert fun saveCard(items: List<Card>)
    @Query("DELETE FROM cards WHERE id IN (:ids)") fun deleteCard(ids: List<String>)

    @Query("SELECT * FROM merchants ORDER BY rowid") fun merchants(): List<Merchant>
    @Upsert fun saveMerchant(items: List<Merchant>)
    @Query("DELETE FROM merchants WHERE id IN (:ids)") fun deleteMerchant(ids: List<String>)

    @Query("SELECT * FROM rules ORDER BY rowid") fun rules(): List<CategorizationRule>
    @Upsert fun saveCategorizationRule(items: List<CategorizationRule>)
    @Query("DELETE FROM rules WHERE id IN (:ids)") fun deleteCategorizationRule(ids: List<String>)

    @Query("SELECT * FROM exchange_rates ORDER BY rowid") fun rates(): List<ExchangeRate>
    @Upsert fun saveExchangeRate(items: List<ExchangeRate>)
    @Query("DELETE FROM exchange_rates WHERE id IN (:ids)") fun deleteExchangeRate(ids: List<String>)

    @Query("SELECT * FROM import_sessions ORDER BY time DESC, rowid DESC") fun sessions(): List<ImportSession>
    @Upsert fun saveImportSession(items: List<ImportSession>)
    @Query("DELETE FROM import_sessions WHERE id IN (:ids)") fun deleteImportSession(ids: List<String>)

    @Query("SELECT * FROM import_templates ORDER BY rowid") fun templates(): List<ImportTemplate>
    @Upsert fun saveImportTemplate(items: List<ImportTemplate>)
    @Query("DELETE FROM import_templates WHERE id IN (:ids)") fun deleteImportTemplate(ids: List<String>)

    @Query("SELECT * FROM transactions ORDER BY day DESC, minute DESC, id") fun transactions(): List<Transaction>
    @Upsert fun saveTransaction(items: List<Transaction>)
    @Query("DELETE FROM transactions WHERE id IN (:ids)") fun deleteTransaction(ids: List<String>)

    @Query("SELECT * FROM splits ORDER BY rowid") fun splits(): List<TransactionSplit>
    @Upsert fun saveTransactionSplit(items: List<TransactionSplit>)
    @Query("DELETE FROM splits WHERE id IN (:ids)") fun deleteTransactionSplit(ids: List<String>)

    @Query("SELECT * FROM transfers ORDER BY rowid") fun transfers(): List<TransferLink>
    @Upsert fun saveTransferLink(items: List<TransferLink>)
    @Query("DELETE FROM transfers WHERE id IN (:ids)") fun deleteTransferLink(ids: List<String>)

    @Query("SELECT * FROM recurring ORDER BY rowid") fun recurring(): List<RecurringPayment>
    @Upsert fun saveRecurringPayment(items: List<RecurringPayment>)
    @Query("DELETE FROM recurring WHERE id IN (:ids)") fun deleteRecurringPayment(ids: List<String>)

    @Query("SELECT * FROM occurrences ORDER BY rowid") fun occurrences(): List<PaymentOccurrence>
    @Upsert fun savePaymentOccurrence(items: List<PaymentOccurrence>)
    @Query("DELETE FROM occurrences WHERE id IN (:ids)") fun deletePaymentOccurrence(ids: List<String>)

    @Query("SELECT * FROM budgets ORDER BY rowid") fun budgets(): List<Budget>
    @Upsert fun saveBudget(items: List<Budget>)
    @Query("DELETE FROM budgets WHERE id IN (:ids)") fun deleteBudget(ids: List<String>)

    @Query("SELECT * FROM goals ORDER BY rowid") fun goals(): List<SavingsGoal>
    @Upsert fun saveSavingsGoal(items: List<SavingsGoal>)
    @Query("DELETE FROM goals WHERE id IN (:ids)") fun deleteSavingsGoal(ids: List<String>)

    @Query("SELECT * FROM balances ORDER BY rowid") fun balances(): List<BalanceSnapshot>
    @Upsert fun saveBalanceSnapshot(items: List<BalanceSnapshot>)
    @Query("DELETE FROM balances WHERE id IN (:ids)") fun deleteBalanceSnapshot(ids: List<String>)

    @Query("SELECT * FROM notice_rules ORDER BY rowid") fun noticeRules(): List<NoticeRule>
    @Upsert fun saveNoticeRule(items: List<NoticeRule>)
    @Query("DELETE FROM notice_rules WHERE id IN (:ids)") fun deleteNoticeRule(ids: List<String>)

    @Query("SELECT * FROM forecasts ORDER BY rowid") fun forecasts(): List<Forecast>
    @Upsert fun saveForecast(items: List<Forecast>)
    @Query("DELETE FROM forecasts WHERE id IN (:ids)") fun deleteForecast(ids: List<String>)

    @Query("SELECT * FROM settings WHERE id='main'") fun settings(): UserSettings?
    @Upsert fun saveSettings(item: UserSettings)
    @Query("SELECT * FROM import_undo ORDER BY part") fun undo(): List<UndoPart>
    @Query("DELETE FROM import_undo") fun clearUndo()
    @Upsert fun saveUndo(items: List<UndoPart>)
}

@Database(entities=[
    Bank::class,
    Category::class,
    Account::class,
    Card::class,
    Merchant::class,
    CategorizationRule::class,
    ExchangeRate::class,
    ImportSession::class,
    ImportTemplate::class,
    Transaction::class,
    TransactionSplit::class,
    TransferLink::class,
    RecurringPayment::class,
    PaymentOccurrence::class,
    Budget::class,
    SavingsGoal::class,
    BalanceSnapshot::class,
    NoticeRule::class,
    Forecast::class,
    UndoPart::class,UserSettings::class
], version=3, exportSchema=true)
abstract class FinanceDatabase: RoomDatabase() {
    abstract fun journal(): JournalDao

    companion object {
        init {
            System.loadLibrary("sqlcipher")
            Logger.setTarget(NoopTarget())
        }
        val migration1to2=object : Migration(1,2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_accountId_day_minute ON transactions(accountId,day,minute)")
            }
        }
        val migration2to3=object : Migration(2,3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE balances ADD COLUMN includedLocal TEXT")
            }
        }
        fun open(context: Context,name: String,secret: ByteArray): FinanceDatabase {
            return Room.databaseBuilder(context,FinanceDatabase::class.java,"$name.db")
                .addMigrations(migration1to2,migration2to3)
                .openHelperFactory(SupportOpenHelperFactory(secret.copyOf()))
                .build()
        }
    }

    fun read(): Ledger? {
        val q=journal()
        val settings=q.settings() ?: return null
        val parts=q.undo()
        return Ledger(
            banks=q.banks(),
            categories=q.categories(),
            accounts=q.accounts(),
            cards=q.cards(),
            merchants=q.merchants(),
            rules=q.rules(),
            rates=q.rates(),
            sessions=q.sessions(),
            templates=q.templates(),
            transactions=q.transactions(),
            splits=q.splits(),
            transfers=q.transfers(),
            recurring=q.recurring(),
            occurrences=q.occurrences(),
            budgets=q.budgets(),
            goals=q.goals(),
            balances=q.balances(),
            noticeRules=q.noticeRules(),
            forecasts=q.forecasts(),
            undo=parts.firstOrNull()?.let { ImportUndo(it.sessionId,parts.joinToString("") { part -> part.data }) },
            settings=settings)
    }

    /** Caller holds the repository mutex. A change to the currency only writes settings. */
    fun applyChanges(previous: Ledger?,current: Ledger) {
        val q=journal()
        val deletes=mutableListOf<()->Unit>()
        val writes=mutableListOf<()->Unit>()
        fun <T> diff(before: List<T>?,after: List<T>,id: (T)->String,delete: (List<String>)->Unit,save: (List<T>)->Unit) {
            if (before===after) return
            val old=before.orEmpty().associateByTo(HashMap(),id)
            val delta=after.filter { old.remove(id(it))!=it }
            if (old.isNotEmpty()) deletes.add { old.keys.chunked(400).forEach(delete) }
            if (delta.isNotEmpty()) writes.add { save(delta) }
        }
        diff(previous?.banks,current.banks,Bank::id,q::deleteBank,q::saveBank)
        diff(previous?.categories,current.categories,Category::id,q::deleteCategory,q::saveCategory)
        diff(previous?.accounts,current.accounts,Account::id,q::deleteAccount,q::saveAccount)
        diff(previous?.cards,current.cards,Card::id,q::deleteCard,q::saveCard)
        diff(previous?.merchants,current.merchants,Merchant::id,q::deleteMerchant,q::saveMerchant)
        diff(previous?.rules,current.rules,CategorizationRule::id,q::deleteCategorizationRule,q::saveCategorizationRule)
        diff(previous?.rates,current.rates,ExchangeRate::id,q::deleteExchangeRate,q::saveExchangeRate)
        diff(previous?.sessions,current.sessions,ImportSession::id,q::deleteImportSession,q::saveImportSession)
        diff(previous?.templates,current.templates,ImportTemplate::id,q::deleteImportTemplate,q::saveImportTemplate)
        diff(previous?.transactions,current.transactions,Transaction::id,q::deleteTransaction,q::saveTransaction)
        diff(previous?.splits,current.splits,TransactionSplit::id,q::deleteTransactionSplit,q::saveTransactionSplit)
        diff(previous?.transfers,current.transfers,TransferLink::id,q::deleteTransferLink,q::saveTransferLink)
        diff(previous?.recurring,current.recurring,RecurringPayment::id,q::deleteRecurringPayment,q::saveRecurringPayment)
        diff(previous?.occurrences,current.occurrences,PaymentOccurrence::id,q::deletePaymentOccurrence,q::savePaymentOccurrence)
        diff(previous?.budgets,current.budgets,Budget::id,q::deleteBudget,q::saveBudget)
        diff(previous?.goals,current.goals,SavingsGoal::id,q::deleteSavingsGoal,q::saveSavingsGoal)
        diff(previous?.balances,current.balances,BalanceSnapshot::id,q::deleteBalanceSnapshot,q::saveBalanceSnapshot)
        diff(previous?.noticeRules,current.noticeRules,NoticeRule::id,q::deleteNoticeRule,q::saveNoticeRule)
        diff(previous?.forecasts,current.forecasts,Forecast::id,q::deleteForecast,q::saveForecast)
        runInTransaction {
            openHelper.writableDatabase.execSQL("PRAGMA defer_foreign_keys=ON")
            deletes.asReversed().forEach { it() }
            writes.forEach { it() }
            if (previous?.undo!=current.undo) {
                q.clearUndo()
                current.undo?.let { undo ->
                    q.saveUndo(undo.data.chunked(128*1024).mapIndexed { i,text -> UndoPart(i,undo.sessionId,text) })
                }
            }
            if (previous?.settings!=current.settings) q.saveSettings(current.settings)
        }
    }
}
